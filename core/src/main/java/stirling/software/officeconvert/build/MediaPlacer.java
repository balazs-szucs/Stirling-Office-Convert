package stirling.software.officeconvert.build;

import java.awt.geom.AffineTransform;
import java.awt.geom.Point2D;
import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;

import stirling.software.officeconvert.Pictures;
import stirling.software.officeconvert.extract.AltTexts;
import stirling.software.officeconvert.extract.PageData;
import stirling.software.officeconvert.extract.PageGraphics.ImageDraw;
import stirling.software.officeconvert.extract.PageGraphics;
import stirling.software.officeconvert.layout.Box;
import stirling.software.officeconvert.layout.PageLayout;
import stirling.software.officeconvert.layout.ParaDraft;
import stirling.software.officeconvert.model.Inline;
import stirling.software.officeconvert.model.Paragraph;
import stirling.software.officeconvert.model.Picture;

final class MediaPlacer {

    private final PDDocument document;
    private final MediaEncoder media;
    private final DocSink sink;
    private final ParagraphFactory paragraphs;

    private final Map<Integer, List<AltTexts.Alt>> harvestedAlts = new HashMap<>();

    MediaPlacer(PDDocument document, float figureDpi, Pictures pictures, DocSink sink, ParagraphFactory paragraphs) {
        this(document, figureDpi, pictures, sink, paragraphs, false);
    }

    MediaPlacer(PDDocument document, float figureDpi, Pictures pictures, DocSink sink, ParagraphFactory paragraphs,
            boolean slantedAsArt) {
        this.document = document;
        this.media = new MediaEncoder(document, figureDpi, pictures).slantedTextAsArt(slantedAsArt);
        this.sink = sink;
        this.paragraphs = paragraphs;
    }

    private static final float OVERFLOW = 1f;

    Inline.TextBox textBox(PageLayout.TextBoxItem tb) {
        List<Paragraph> paras = new ArrayList<>();
        float prev = tb.box().top();
        float flow = prev;
        for (ParaDraft d : tb.paras()) {
            float sb = Math.max(0, paragraphs.wordTop(d) - prev);
            paras.add(paragraphs.detached(d, tb.textLeft(), tb.textRight(), sb));
            flow += sb + paragraphs.wordBottom(d) - paragraphs.wordTop(d);
            prev = paragraphs.wordBottom(d);
        }
        if (tb.turn() != null) {
            Box on = tb.turn().onPage();
            return new Inline.TextBox(on.x(), on.top(), on.width(), on.height(), tb.fillRgb(), 0, 0, tb.gap(), paras,
                    tb.lineRgb(), tb.lineWidth(), tb.rounded(), tb.overlay(), tb.turn().direction(), tb.groundRgb(),
                    tb.turn().upright());
        }
        Box b = tb.box();
        return new Inline.TextBox(b.x(), b.top(), b.width(), flow - b.bottom() > OVERFLOW ? flow - b.top() : b.height(), tb.fillRgb(),
                tb.textLeft() - b.x(), Math.max(0, b.right() - tb.textRight()), tb.gap(), paras,
                tb.lineRgb(), tb.lineWidth(), tb.rounded(), tb.overlay(), 0, tb.groundRgb(), false);
    }

    void endPage() {
        media.endPage();
    }

    private static Object mediaKey(ImageDraw d) {
        if (d.key() == null) {
            return new Object();
        }
        int opacity = Math.round(d.alpha() * 255);
        return d.stencilRgb() >= 0 || opacity < 255 ? List.of(d.key(), d.stencilRgb(), opacity) : d.key();
    }

    Picture picture(PageLayout.Item item, PageLayout layout, java.awt.geom.AffineTransform toDisplay)
            throws IOException {
        PageData page = layout.page();
        if (item instanceof PageLayout.ImageItem im) {
            ImageDraw d = im.draw();
            if (d.skewed()) {
                Box box = new Box(d.clipX(), d.clipTop(), d.clipRight(), d.clipBottom());
                Picture pic = figurePicture(box, page, toDisplay, false);
                applyHarvestedAlt(pic, page, toDisplay, box, d.key());
                return pic;
            }
            Object key = mediaKey(d);
            Picture.MediaRef ref = sink.media(key);
            if (ref == null) {
                MediaEncoder.Encoded enc = media.image(d);
                if (enc == null) {
                    return null;
                }
                ref = sink.media(enc.bytes(), enc.ext(), enc.width(), enc.height(), key);
            }
            boolean quarter = d.quarterTurns() % 2 == 1;
            float fullW = d.right() - d.x();
            float fullH = d.bottom() - d.top();
            Picture pic = new Picture(ref, quarter ? fullH : fullW, quarter ? fullW : fullH);
            int order = page.graphics().order(d);
            pic.paintOrder = order == Integer.MAX_VALUE ? -1 : order;
            pic.rotation = d.quarterTurns() * 90;
            pic.flipH = d.flipH();
            if (d.quarterTurns() == 0 && !d.flipH()) {
                pic.cropLeft = clamp((d.clipX() - d.x()) / fullW);
                pic.cropRight = clamp((d.right() - d.clipRight()) / fullW);
                pic.cropTop = clamp((d.clipTop() - d.top()) / fullH);
                pic.cropBottom = clamp((d.bottom() - d.clipBottom()) / fullH);
                pic.width = d.clipRight() - d.clipX();
                pic.height = d.clipBottom() - d.clipTop();
            }
            applyHarvestedAlt(pic, page, toDisplay,
                    new Box(d.clipX(), d.clipTop(), d.clipRight(), d.clipBottom()), d.key());
            return pic;
        }
        if (item instanceof PageLayout.FigureItem fi && fi.paper()) {
            MediaEncoder.Encoded enc = media.paper(document.getPage(page.index()), page.index(), toDisplay, fi.box());
            Picture pic = enc == null ? null : stored(enc, fi.box());
            if (pic != null && fi.order() != Integer.MAX_VALUE) {
                pic.paintOrder = fi.order();
            }
            return pic;
        }
        if (item instanceof PageLayout.FigureItem fi) {
            Picture pic = figurePicture(fi.box(), page, toDisplay, !fi.backdrop());
            if (pic != null && !fi.backdrop()) {
                pic.description = FigureWords.text(page, fi.box());
                applyHarvestedAlt(pic, page, toDisplay, fi.box(), null);
            }
            return pic;
        }
        return null;
    }

    // Alternative text carried outside the structure tree: a marked-content
    // /Alt or an annotation lying over this picture wins over the XObject's
    // own /Alt. Glyphs painted inside a figure box (chart labels) still win
    // over all three, as they are the visible description already collected.
    private void applyHarvestedAlt(Picture pic, PageData page, AffineTransform toDisplay, Box box, COSBase key) {
        if (pic == null || pic.description != null && !pic.description.isBlank()) {
            return;
        }
        String alt = harvestedAlt(page, toDisplay, box);
        if (alt == null) {
            alt = AltTexts.xObjectAlt(key);
        }
        if (alt != null) {
            pic.description = alt;
        }
    }

    private String harvestedAlt(PageData page, AffineTransform toDisplay, Box box) {
        if (toDisplay == null) {
            return null;
        }
        List<AltTexts.Alt> alts = harvestedAlts.computeIfAbsent(page.index(),
                i -> AltTexts.onPage(document, i));
        String best = null;
        int bestRank = Integer.MAX_VALUE;
        float bestScore = 0f;
        for (AltTexts.Alt alt : alts) {
            Box shown = userBox(alt, toDisplay);
            if (shown == null) {
                continue;
            }
            // A page-wide annotation centred on the page must not claim every
            // picture it happens to cover; an annotation describing one
            // picture has a comparable extent.
            if (alt.rank() == AltTexts.RANK_ANNOT && shown.area() > 9f * box.area()) {
                continue;
            }
            float score;
            if (box.grow(4f).contains(shown.centreX(), shown.centreY())) {
                score = 1f;
            } else {
                float area = Math.min(shown.area(), box.area());
                score = area <= 0 ? 0f : shown.overlapArea(box) / area;
            }
            if (score >= 0.5f && (alt.rank() < bestRank || alt.rank() == bestRank && score > bestScore)) {
                bestRank = alt.rank();
                bestScore = score;
                best = alt.text();
            }
        }
        return best;
    }

    private static Box userBox(AltTexts.Alt alt, AffineTransform toDisplay) {
        float minX = Float.MAX_VALUE;
        float minY = Float.MAX_VALUE;
        float maxX = -Float.MAX_VALUE;
        float maxY = -Float.MAX_VALUE;
        for (float[] corner : new float[][] {
            {alt.left(), alt.bottom()}, {alt.right(), alt.bottom()},
            {alt.left(), alt.top()}, {alt.right(), alt.top()}}) {
            Point2D p = toDisplay.transform(
                    new Point2D.Float(corner[0], corner[1]), null);
            minX = Math.min(minX, (float) p.getX());
            minY = Math.min(minY, (float) p.getY());
            maxX = Math.max(maxX, (float) p.getX());
            maxY = Math.max(maxY, (float) p.getY());
        }
        return new Box(minX, minY, maxX, maxY);
    }

    Picture veil(PageLayout.Veil veil, PageData page, List<Box> shown) throws IOException {
        List<PageGraphics.Outline> outlines = new ArrayList<>();
        for (PageGraphics.VectorMark m : veil.marks()) {
            PageGraphics.Outline o = page.graphics().outline(m);
            if (o != null) {
                outlines.add(o);
            }
        }
        MediaEncoder.Encoded enc = outlines.isEmpty() ? null : media.veil(outlines, veil.box(), shown);
        if (enc == null) {
            return null;
        }
        String key = "veil:" + digest(enc.bytes());
        Picture.MediaRef ref = sink.media(key);
        if (ref == null) {
            ref = sink.media(enc.bytes(), enc.ext(), enc.width(), enc.height(), key);
        }
        Picture pic = new Picture(ref, veil.box().width(), veil.box().height());
        pic.paintOrder = veil.order() == Integer.MAX_VALUE ? -1 : veil.order();
        return pic;
    }

    Picture figurePicture(Box box, PageData page, java.awt.geom.AffineTransform toDisplay, boolean withText)
            throws IOException {
        PDPage pdPage = document.getPage(page.index());
        MediaEncoder.Encoded enc = media.figure(pdPage, page.index(), toDisplay, box, withText);
        return enc == null ? null : stored(enc, box);
    }

    private Picture stored(MediaEncoder.Encoded enc, Box box) throws IOException {
        String key = "figure:" + digest(enc.bytes());
        Picture.MediaRef ref = sink.media(key);
        if (ref == null) {
            ref = sink.media(enc.bytes(), enc.ext(), enc.width(), enc.height(), key);
        }
        return new Picture(ref, box.width(), box.height());
    }

    private static String digest(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is part of every Java runtime", e);
        }
    }

    private static float clamp(float v) {
        return v < 0.002f ? 0 : Math.min(v, 0.95f);
    }
}

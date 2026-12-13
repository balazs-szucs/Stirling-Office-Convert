package stirling.software.officeconvert.build;

import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;

import stirling.software.officeconvert.Pictures;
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
                return figurePicture(new Box(d.clipX(), d.clipTop(), d.clipRight(), d.clipBottom()), page, toDisplay, false);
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
            // Clip fractions are display-space; srcRect fractions are source-space, so a
            // turned or mirrored picture swaps which display edges its source edges meet.
            float dispL = clamp((d.clipX() - d.x()) / fullW);
            float dispR = clamp((d.right() - d.clipRight()) / fullW);
            float dispT = clamp((d.clipTop() - d.top()) / fullH);
            float dispB = clamp((d.bottom() - d.clipBottom()) / fullH);
            boolean flip = d.flipH();
            switch (Math.floorMod(d.quarterTurns(), 4)) {
                case 1 -> {
                    pic.cropLeft = flip ? dispB : dispT;
                    pic.cropRight = flip ? dispT : dispB;
                    pic.cropTop = dispR;
                    pic.cropBottom = dispL;
                }
                case 2 -> {
                    pic.cropLeft = flip ? dispL : dispR;
                    pic.cropRight = flip ? dispR : dispL;
                    pic.cropTop = dispB;
                    pic.cropBottom = dispT;
                }
                case 3 -> {
                    pic.cropLeft = flip ? dispT : dispB;
                    pic.cropRight = flip ? dispB : dispT;
                    pic.cropTop = dispL;
                    pic.cropBottom = dispR;
                }
                default -> {
                    pic.cropLeft = flip ? dispR : dispL;
                    pic.cropRight = flip ? dispL : dispR;
                    pic.cropTop = dispT;
                    pic.cropBottom = dispB;
                }
            }
            pic.width = quarter ? d.clipBottom() - d.clipTop() : d.clipRight() - d.clipX();
            pic.height = quarter ? d.clipRight() - d.clipX() : d.clipBottom() - d.clipTop();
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
            }
            return pic;
        }
        return null;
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

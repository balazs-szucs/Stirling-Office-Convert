package stirling.software.officeconvert.build;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSBoolean;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSNull;
import org.apache.pdfbox.cos.COSNumber;
import org.apache.pdfbox.cos.COSObject;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.cos.COSString;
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

    // Raw image streams past this size keep their object key: hashing them for
    // sharing would cost more than the occasional duplicate copy it saves.
    private static final long MAX_IDENTITY_BYTES = 64L * 1024 * 1024;

    private static final int MAX_IDENTITY_DEPTH = 4;

    private final PDDocument document;
    private final MediaEncoder media;
    private final DocSink sink;
    private final ParagraphFactory paragraphs;
    private final Map<COSBase, String> imageIds = new IdentityHashMap<>();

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

    private Object mediaKey(ImageDraw d) {
        if (d.key() == null) {
            return new Object();
        }
        Object base = sharedKey(d.key());
        int opacity = Math.round(d.alpha() * 255);
        return d.stencilRgb() >= 0 || opacity < 255 ? List.of(base, d.stencilRgb(), opacity) : base;
    }

    // Separate XObjects carrying identical image data are the same picture as
    // one shared XObject, so they share the first encoding instead of being
    // re-encoded (at each drawn size) and stored again. Anything that cannot
    // be identified safely keeps its object key, as before.
    private Object sharedKey(COSBase key) {
        String id = imageId(key);
        return id != null ? id : key;
    }

    private String imageId(COSBase key) {
        if (imageIds.containsKey(key)) {
            return imageIds.get(key);
        }
        String id = null;
        try {
            id = digestImage(key);
        } catch (IOException | RuntimeException e) {
            id = null;
        }
        imageIds.put(key, id);
        return id;
    }

    private static String digestImage(COSBase key) throws IOException {
        COSBase base = key instanceof COSObject o ? o.getObject() : key;
        if (!(base instanceof COSStream stream) || stream.containsKey(COSName.F)
                || stream.containsKey(COSName.F_FILTER)) {
            return null;
        }
        MessageDigest md = sha256();
        if (!hashDictionary(stream, md, 0)) {
            return null;
        }
        String raw = hashRaw(stream);
        if (raw == null) {
            return null;
        }
        md.update(raw.getBytes(StandardCharsets.UTF_8));
        return "image:" + HexFormat.of().formatHex(md.digest());
    }

    private static boolean hashDictionary(COSDictionary dict, MessageDigest md, int depth) {
        List<COSName> keys = new ArrayList<>(dict.keySet());
        keys.sort(Comparator.comparing(COSName::getName));
        for (COSName name : keys) {
            put(md, name.getName().getBytes(StandardCharsets.UTF_8));
            if (!hashValue(dict.getItem(name), md, depth)) {
                return false;
            }
        }
        return true;
    }

    private static boolean hashValue(COSBase value, MessageDigest md, int depth) {
        if (depth > MAX_IDENTITY_DEPTH || value == null) {
            return false;
        }
        if (value instanceof COSObject ref) {
            // Hash the referenced content, not its object number: identical
            // referenced objects (masks, colour profiles) renumbered between
            // copies still identify the same picture. Depth-bounded above.
            COSBase target = ref.getObject();
            if (target == null) {
                return false;
            }
            md.update((byte) '<');
            if (!hashValue(target, md, depth + 1)) {
                return false;
            }
            md.update((byte) '>');
        } else if (value instanceof COSName name) {
            put(md, name.getName().getBytes(StandardCharsets.UTF_8));
        } else if (value instanceof COSNumber number) {
            put(md, number.toString().getBytes(StandardCharsets.UTF_8));
        } else if (value instanceof COSBoolean bool) {
            put(md, bool.getValue() ? "true".getBytes(StandardCharsets.UTF_8)
                    : "false".getBytes(StandardCharsets.UTF_8));
        } else if (value instanceof COSString string) {
            put(md, string.getBytes());
        } else if (value instanceof COSNull) {
            put(md, "null".getBytes(StandardCharsets.UTF_8));
        } else if (value instanceof COSArray array) {
            md.update((byte) '[');
            for (int i = 0; i < array.size(); i++) {
                if (!hashValue(array.get(i), md, depth + 1)) {
                    return false;
                }
            }
            md.update((byte) ']');
        } else if (value instanceof COSDictionary dict) {
            md.update((byte) '{');
            if (!hashDictionary(dict, md, depth + 1)) {
                return false;
            }
            if (value instanceof COSStream stream) {
                String raw;
                try {
                    raw = hashRaw(stream);
                } catch (IOException e) {
                    return false;
                }
                if (raw == null) {
                    return false;
                }
                put(md, raw.getBytes(StandardCharsets.UTF_8));
            }
            md.update((byte) '}');
        } else {
            return false;
        }
        return true;
    }

    // Length-prefixed leaves keep names and strings from spilling into the
    // next entry when they happen to contain separator bytes.
    private static void put(MessageDigest md, byte[] bytes) {
        md.update((byte) (bytes.length >>> 24));
        md.update((byte) (bytes.length >>> 16));
        md.update((byte) (bytes.length >>> 8));
        md.update((byte) bytes.length);
        md.update(bytes);
    }

    private static String hashRaw(COSStream stream) throws IOException {
        MessageDigest md = sha256();
        byte[] buffer = new byte[8192];
        long total = 0;
        try (InputStream in = stream.createRawInputStream()) {
            for (int n; (n = in.read(buffer)) >= 0;) {
                total += n;
                if (total > MAX_IDENTITY_BYTES) {
                    return null;
                }
                md.update(buffer, 0, n);
            }
        }
        return total + ":" + HexFormat.of().formatHex(md.digest());
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is part of every Java runtime", e);
        }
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
            if (d.quarterTurns() == 0 && !d.flipH()) {
                pic.cropLeft = clamp((d.clipX() - d.x()) / fullW);
                pic.cropRight = clamp((d.right() - d.clipRight()) / fullW);
                pic.cropTop = clamp((d.clipTop() - d.top()) / fullH);
                pic.cropBottom = clamp((d.bottom() - d.clipBottom()) / fullH);
                pic.width = d.clipRight() - d.clipX();
                pic.height = d.clipBottom() - d.clipTop();
            }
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

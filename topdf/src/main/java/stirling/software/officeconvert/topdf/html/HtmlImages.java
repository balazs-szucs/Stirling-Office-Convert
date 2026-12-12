package stirling.software.officeconvert.topdf.html;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import javax.imageio.ImageIO;
import javax.imageio.stream.ImageOutputStream;
import javax.imageio.stream.MemoryCacheImageOutputStream;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.parser.Parser;

import stirling.software.officeconvert.build.DocSink;
import stirling.software.officeconvert.json.MediaBytes;
import stirling.software.officeconvert.model.Picture;
import stirling.software.officeconvert.topdf.io.PictureDecoder;

/** Pictures given inline: data: URIs and SVG drawn in the page. */
final class HtmlImages {

    static final String NOT_FETCHED = "Pictures linked from the web or from disk were left out: only pictures inside"
            + " the HTML file (data: URIs) are drawn";

    private static final long MAX_DATA_CHARS = 96L << 20;

    // Painting SVG costs time and memory, so a page gets this many and no more
    private static final int MAX_SVGS = 3_000;
    private static final long MAX_SVG_PIXELS = 300_000_000L;
    private static final int MAX_SVG_CHARS = 2 << 20;
    private static final long SVG_WORK = 600_000_000L;
    private static final long MAX_GRADIENT_PIXELS = 300_000_000L;

    private final DocSink sink;
    private final List<String> warnings;
    private final Map<String, Picture.MediaRef> seen = new HashMap<>();
    private final Map<String, Svg.Painted> painted = new HashMap<>();
    private final Map<String, Picture.MediaRef> gradients = new HashMap<>();
    private final Map<String, Picture.MediaRef> fittedPads = new HashMap<>();
    private long gradientPixels;
    private long dataChars;
    private int added;
    private int svgs;
    private long svgPixels;
    private final long[] svgWork = {SVG_WORK};
    private Map<String, Element> documentIds;

    static final String NOT_IN_PACKAGE = "Left out pictures that could not be found beside the HTML file";

    private final Linked linked;

    private record LinkedSvg(Element svg, Map<String, Element> ids, float[] natural) {}

    static final long MAX_LINKED_SVG_CHARS = 4L * MAX_SVG_CHARS;

    private final Map<String, LinkedSvg> linkedSvgs = new HashMap<>();
    private long linkedSvgChars;

    HtmlImages(DocSink sink, List<String> warnings, Linked linked) {
        this.sink = sink;
        this.warnings = warnings;
        this.linked = linked;
    }

    Picture picture(Element img, Map<String, String> d, Look look, float maxWidth, float maxHeight) throws IOException {
        String src = img.attr("src").strip();
        if (src.isEmpty()) {
            src = firstCandidate(img.attr("srcset"));
        }
        if (src.regionMatches(true, 0, "data:image/svg", 0, 14)) {
            return svgImage(src, img, d, look, maxWidth, maxHeight);
        }
        if (!src.isEmpty() && !src.regionMatches(true, 0, "data:", 0, 5) && !linked.none()) {
            return linkedImage(src, img, d, look, maxWidth, maxHeight);
        }
        Picture.MediaRef ref = media(src);
        if (ref == null) {
            return null;
        }
        float[] box = box(d, look, ref.pixelWidth() * 0.75f, ref.pixelHeight() * 0.75f, maxWidth, maxHeight);
        Picture p = new Picture(ref, box[0], box[1]);
        p.description = img.attr("alt");
        String source = src;
        return fitted(p, d, look, ref, maxWidth, maxHeight, () -> dataBytes(source), source);
    }

    /** An inline svg element painted at the size its CSS or attributes give it. */
    Picture inlineSvg(Element svg, Map<String, String> d, Look look, float maxWidth, float maxHeight) throws IOException {
        return painted(svg, ids(svg.ownerDocument()), svgBox(svg, d, look, maxWidth, maxHeight), look, null);
    }

    record Labelled(Picture picture, List<Svg.Label> labels) {}

    Labelled labelledSvg(Element svg, Map<String, String> d, Look look, float maxWidth, float maxHeight)
            throws IOException {
        List<Svg.Label> labels = new ArrayList<>();
        Picture p = painted(svg, ids(svg.ownerDocument()), svgBox(svg, d, look, maxWidth, maxHeight), look, null, labels);
        return p == null ? null : new Labelled(p, labels);
    }

    Picture gradient(Gradient g, float width, float height, float corner) throws IOException {
        if (!(width >= 1) || !(height >= 1)) {
            return null;
        }
        String key = g.key(width, height, corner);
        Picture.MediaRef ref = gradients.get(key);
        if (ref == null) {
            long pixels = Gradient.pixelCount(width, height);
            if (gradientPixels + pixels > MAX_GRADIENT_PIXELS) {
                warn("Only the first gradient backgrounds of a very large page were painted; the rest show their first"
                        + " colour");
                return null;
            }
            Gradient.Painted p = g.paint(width, height, corner);
            if (p == null) {
                return null;
            }
            gradientPixels += pixels;
            ref = sink.media(p.bytes(), p.ext(), p.pixelWidth(), p.pixelHeight(), "gradient:" + (++added));
            gradients.put(key, ref);
        }
        return new Picture(ref, width, height);
    }

    private static float[] svgBox(Element svg, Map<String, String> d, Look look, float maxWidth, float maxHeight) {
        float[] natural = Svg.size(svg);
        if (percent(d.get("width")) || percent(d.get("height"))) {
            // a percentage is of a box this flow does not have; the drawing's own size is the better guess
            d = new HashMap<>(d);
            d.remove("width");
            d.remove("height");
        }
        return box(d, look, natural[0] * 0.75f, natural[1] * 0.75f, maxWidth, maxHeight);
    }

    private Picture svgImage(String src, Element img, Map<String, String> d, Look look, float maxWidth, float maxHeight)
            throws IOException {
        Element svg = parseSvg(src);
        if (svg == null) {
            return null;
        }
        float[] natural = Svg.size(svg);
        float[] box = box(d, look, natural[0] * 0.75f, natural[1] * 0.75f, maxWidth, maxHeight);
        Map<String, Element> ids = new HashMap<>();
        collectIds(svg, ids);
        Picture p = painted(svg, ids, box, look, src.length() < (1 << 16) ? src : null);
        if (p != null) {
            p.description = img.attr("alt");
        }
        return p;
    }

    private Picture linkedImage(String src, Element img, Map<String, String> d, Look look, float maxWidth,
            float maxHeight) throws IOException {
        String reference = linked.resolve(linked.base(), src);
        byte[] bytes = reference == null ? null : linked.read(reference);
        if (bytes == null) {
            warn(linked.exhausted() ? "Left out pictures past the limit of linked files" : NOT_IN_PACKAGE);
            return null;
        }
        if (svgFile(reference, bytes)) {
            LinkedSvg linkedSvg = linkedSvg(reference, bytes);
            if (linkedSvg == null) {
                return null;
            }
            float[] natural = linkedSvg.natural();
            float[] box = box(d, look, natural[0] * 0.75f, natural[1] * 0.75f, maxWidth, maxHeight);
            Picture p = painted(linkedSvg.svg(), linkedSvg.ids(), box, look, "linked:" + reference);
            if (p != null) {
                p.description = img.attr("alt");
            }
            return p;
        }
        Picture.MediaRef ref = seen.get(reference);
        if (ref == null) {
            ref = decoded(bytes, "linked:" + reference);
            if (ref == null) {
                return null;
            }
            seen.put(reference, ref);
        }
        float[] box = box(d, look, ref.pixelWidth() * 0.75f, ref.pixelHeight() * 0.75f, maxWidth, maxHeight);
        Picture p = new Picture(ref, box[0], box[1]);
        p.description = img.attr("alt");
        byte[] raster = bytes;
        return fitted(p, d, look, ref, maxWidth, maxHeight, () -> raster, reference);
    }

    record Source(MediaBytes raster, Element svg, Map<String, Element> ids, float width, float height, String key) {}

    private final Map<String, Source> sources = new HashMap<>();

    Source source(String url) {
        if (url == null || url.isBlank() || url.equalsIgnoreCase("none")) {
            return null;
        }
        if (sources.containsKey(url)) {
            return sources.get(url);
        }
        Source s = null;
        try {
            s = load(url.strip());
        } catch (IOException | RuntimeException e) {
            s = null;
        }
        sources.put(url, s);
        return s;
    }

    private Source load(String url) throws IOException {
        if (url.regionMatches(true, 0, "data:image/svg", 0, 14)) {
            Element svg = parseSvg(url);
            return svg == null ? null : svgSource(svg, "bgsvg:" + (++added));
        }
        byte[] bytes;
        String key;
        if (url.regionMatches(true, 0, "data:", 0, 5)) {
            int comma = url.indexOf(',');
            if (comma < 0 || !url.substring(5, comma).toLowerCase(Locale.ROOT).endsWith(";base64")) {
                return null;
            }
            dataChars += url.length() - comma;
            if (dataChars > MAX_DATA_CHARS) {
                warn("Left out pictures past the first 96 MB of picture data");
                return null;
            }
            bytes = Base64.getMimeDecoder().decode(url.substring(comma + 1));
            key = "bg:" + (++added);
        } else {
            if (linked.none()) {
                warn(NOT_FETCHED);
                return null;
            }
            String reference = linked.resolve(linked.base(), url);
            bytes = reference == null ? null : linked.read(reference);
            if (bytes == null) {
                warn(linked.exhausted() ? "Left out pictures past the limit of linked files" : NOT_IN_PACKAGE);
                return null;
            }
            key = "linked:" + reference;
            if (svgFile(reference, bytes)) {
                LinkedSvg l = linkedSvg(reference, bytes);
                return l == null ? null
                        : new Source(null, l.svg(), l.ids(), l.natural()[0] * 0.75f, l.natural()[1] * 0.75f, key);
            }
        }
        MediaBytes pic = WebP.is(bytes) ? WebP.redraw(bytes) : MediaBytes.of(bytes);
        if (pic == null) {
            warn("Left out a picture that could not be read (AVIF is not drawn), or was too large to draw");
            return null;
        }
        return new Source(pic, null, null, pic.pixelWidth() * 0.75f, pic.pixelHeight() * 0.75f, key);
    }

    private static Source svgSource(Element svg, String key) {
        Map<String, Element> ids = new HashMap<>();
        collectIds(svg, ids);
        float[] natural = Svg.size(svg);
        return new Source(null, svg, ids, natural[0] * 0.75f, natural[1] * 0.75f, key);
    }

    Picture picture(Source s, float width, float height, Look look) throws IOException {
        if (s.svg() != null) {
            return painted(s.svg(), s.ids(), new float[] {width, height}, look, s.key());
        }
        Picture.MediaRef ref = sink.media(s.key());
        if (ref == null) {
            MediaBytes m = s.raster();
            ref = sink.media(m.bytes(), m.ext(), m.pixelWidth(), m.pixelHeight(), s.key());
        }
        return new Picture(ref, width, height);
    }

    BufferedImage pixels(Source s, float width, float height, Look look) {
        try {
            byte[] png;
            if (s.svg() != null) {
                if (svgs >= MAX_SVGS || svgPixels > MAX_SVG_PIXELS) {
                    return null;
                }
                svgs++;
                Svg.Painted p = Svg.paint(s.svg(), s.ids(), width, height, look.color, svgWork);
                if (p == null) {
                    return null;
                }
                svgPixels += (long) p.pixelWidth() * p.pixelHeight();
                png = p.png();
            } else {
                if ((long) s.raster().pixelWidth() * s.raster().pixelHeight() > MAX_TILE_PIXELS) {
                    return null;
                }
                png = s.raster().bytes();
            }
            return PictureDecoder.readRaster(png, MAX_TILE_PIXELS);
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    private static final long MAX_TILE_PIXELS = 4_000_000L;

    private static final long MAX_TILED_PIXELS = 64_000_000L;

    private long tiledPixels;

    Picture.MediaRef tile(String key) {
        return sink.media(key);
    }

    boolean chargeTile(long pixels) {
        tiledPixels += pixels;
        if (tiledPixels > MAX_TILED_PIXELS) {
            warn("Left out repeating background pictures past the first 64 million pixels of them");
            return false;
        }
        return true;
    }

    Picture.MediaRef png(byte[] png, int pixelWidth, int pixelHeight, String key) throws IOException {
        return sink.media(png, "png", pixelWidth, pixelHeight, key);
    }

    private LinkedSvg linkedSvg(String reference, byte[] bytes) {
        if (linkedSvgs.containsKey(reference)) {
            return linkedSvgs.get(reference);
        }
        if (bytes.length > MAX_SVG_CHARS) {
            return null;
        }
        if (linkedSvgChars + bytes.length > MAX_LINKED_SVG_CHARS) {
            warn("Left out pictures past the limit of linked files");
            return null;
        }
        linkedSvgChars += bytes.length;
        Element svg = Jsoup.parse(new String(bytes, StandardCharsets.UTF_8), "", Parser.xmlParser()).selectFirst("svg");
        LinkedSvg parsed = null;
        if (svg != null) {
            Map<String, Element> ids = new HashMap<>();
            collectIds(svg, ids);
            parsed = new LinkedSvg(svg, ids, Svg.size(svg));
        }
        linkedSvgs.put(reference, parsed);
        return parsed;
    }

    private static boolean svgFile(String reference, byte[] bytes) {
        if (HtmlRefs.extension(reference).equals("svg")) {
            return true;
        }
        String head = new String(bytes, 0, Math.min(bytes.length, 256), StandardCharsets.ISO_8859_1).stripLeading();
        return head.startsWith("<svg") || head.startsWith("<?xml") && head.contains("<svg");
    }

    static String firstCandidate(String srcset) {
        String s = srcset.strip();
        if (s.isEmpty()) {
            return "";
        }
        int end = 0;
        while (end < s.length() && !Character.isWhitespace(s.charAt(end)) && s.charAt(end) != ',') {
            end++;
        }
        return s.substring(0, end);
    }

    private static Element parseSvg(String src) {
        int comma = src.indexOf(',');
        if (comma < 0 || src.length() > MAX_SVG_CHARS) {
            return null;
        }
        String head = src.substring(5, comma).toLowerCase(Locale.ROOT);
        String data = src.substring(comma + 1);
        String text;
        try {
            text = head.endsWith(";base64") ? new String(Base64.getMimeDecoder().decode(data), StandardCharsets.UTF_8)
                    : percentDecoded(data);
        } catch (IllegalArgumentException e) {
            return null;
        }
        // The XML parser reads no DTD and resolves no external entity
        Document doc = Jsoup.parse(text, "", Parser.xmlParser());
        return doc.selectFirst("svg");
    }

    // data:image/svg+xml,%3Csvg... spells markup with %XX escapes
    private static String percentDecoded(String s) {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            int hi = i + 2 < s.length() ? Character.digit(s.charAt(i + 1), 16) : -1;
            int lo = i + 2 < s.length() ? Character.digit(s.charAt(i + 2), 16) : -1;
            if (c == '%' && hi >= 0 && lo >= 0) {
                out.write(hi << 4 | lo);
                i += 2;
            } else {
                byte[] b = String.valueOf(c).getBytes(StandardCharsets.UTF_8);
                out.write(b, 0, b.length);
            }
        }
        return out.toString(StandardCharsets.UTF_8);
    }

    private Picture painted(Element svg, Map<String, Element> ids, float[] box, Look look, String key) throws IOException {
        return painted(svg, ids, box, look, key, null);
    }

    private Picture painted(Element svg, Map<String, Element> ids, float[] box, Look look, String key,
            List<Svg.Label> labels) throws IOException {
        if (svgs >= MAX_SVGS || svgPixels > MAX_SVG_PIXELS) {
            warn("Only the first SVG pictures of a very large page were drawn");
            return null;
        }
        String cacheKey = key == null ? null : key + "|" + box[0] + "x" + box[1] + "|" + look.color;
        Svg.Painted p = cacheKey == null ? null : painted.get(cacheKey);
        if (p == null) {
            svgs++;
            p = Svg.paint(svg, ids, box[0], box[1], look.color, svgWork, labels != null);
            if (p == null) {
                return null;
            }
            svgPixels += (long) p.pixelWidth() * p.pixelHeight();
            if (labels != null) {
                labels.addAll(p.labels());
            }
            if (cacheKey != null) {
                painted.put(cacheKey, p);
            }
        }
        Object mediaKey = cacheKey != null ? cacheKey : "svg:" + (++added);
        Picture.MediaRef ref = sink.media(mediaKey);
        if (ref == null) {
            ref = sink.media(p.png(), "png", p.pixelWidth(), p.pixelHeight(), mediaKey);
        }
        return new Picture(ref, p.width(), p.height());
    }

    private Map<String, Element> ids(Document doc) {
        if (documentIds == null) {
            documentIds = new HashMap<>();
            if (doc != null) {
                collectIds(doc, documentIds);
            }
        }
        return documentIds;
    }

    private static void collectIds(Element root, Map<String, Element> into) {
        for (Element e : root.select("[id]")) {
            if (into.size() >= 50_000) {
                return;
            }
            into.putIfAbsent(e.id(), e);
        }
    }

    // The size a picture is shown at, in points, from its CSS and its natural size
    private static float[] box(Map<String, String> d, Look look, float natW, float natH, float maxWidth, float maxHeight) {
        float ratio = aspectRatio(d.get("aspect-ratio"));
        if (ratio > 0) {
            natH = natW / ratio;
        }
        Float w = size(d.get("width"), look, maxWidth);
        // A percentage height needs a container of known height, which flowing content never has
        Float h = percent(d.get("height")) ? null : size(d.get("height"), look, maxHeight);
        String fit = d.getOrDefault("object-fit", "fill").strip().toLowerCase(Locale.ROOT);
        if (w != null && h != null && fit.equals("contain")) {
            float s = Math.min(w / natW, h / natH);
            w = natW * s;
            h = natH * s;
        } else if (w != null && h != null && fit.equals("scale-down")) {
            float s = Math.min(1, Math.min(w / natW, h / natH));
            w = natW * s;
            h = natH * s;
        } else if (w != null && h != null && fit.equals("none")) {
            w = natW;
            h = natH;
        } else if (w == null && h == null) {
            w = natW;
            h = natH;
        } else if (w == null) {
            w = h * natW / natH;
        } else if (h == null) {
            h = w * natH / natW;
        }
        Float maxW = size(d.get("max-width"), look, maxWidth);
        Float maxH = percent(d.get("max-height")) ? null : size(d.get("max-height"), look, maxHeight);
        float room = Math.min(maxWidth, maxW == null ? Float.MAX_VALUE : maxW);
        float tall = Math.min(maxHeight, maxH == null ? Float.MAX_VALUE : maxH);
        float scale = Math.min(1f, Math.min(room / Math.max(0.1f, w), tall / Math.max(0.1f, h)));
        return new float[] {Math.max(0.5f, w * scale), Math.max(0.5f, h * scale)};
    }

    private interface Bytes {
        byte[] get() throws IOException;
    }

    // object-fit with both sizes set: cover crops the picture to the box, contain and scale-down centre it inside the box on
    private Picture fitted(Picture p, Map<String, String> d, Look look, Picture.MediaRef ref, float maxWidth,
            float maxHeight, Bytes bytes, String key) throws IOException {
        Float w = size(d.get("width"), look, maxWidth);
        Float h = percent(d.get("height")) ? null : size(d.get("height"), look, maxHeight);
        if (w == null || h == null) {
            return p;
        }
        float natW = ref.pixelWidth() * 0.75f;
        float natH = ref.pixelHeight() * 0.75f;
        if (!(natW > 0) || !(natH > 0)) {
            return p;
        }
        String fit = d.getOrDefault("object-fit", "fill").strip().toLowerCase(Locale.ROOT);
        if (fit.equals("cover")) {
            float bw = p.width;
            float bh = p.height;
            float s = Math.max(bw / natW, bh / natH);
            if (!(s > 0)) {
                return p;
            }
            float[] pos = objectPosition(d.get("object-position"), look, natW * s - bw, natH * s - bh);
            float visW = Math.min(1, bw / (natW * s));
            float visH = Math.min(1, bh / (natH * s));
            p.cropLeft = clamp01((1 - visW) * pos[0]);
            p.cropTop = clamp01((1 - visH) * pos[1]);
            p.cropRight = clamp01((1 - visW) * (1 - pos[0]));
            p.cropBottom = clamp01((1 - visH) * (1 - pos[1]));
            return p;
        }
        if (!fit.equals("contain") && !fit.equals("scale-down")) {
            return p;
        }
        float s = Math.min(w / natW, h / natH);
        if (fit.equals("scale-down")) {
            s = Math.min(1, s);
        }
        float fittedW = natW * s;
        float fittedH = natH * s;
        if (!(fittedW > 0) || !(fittedH > 0)) {
            return p;
        }
        float clamp = Math.min(p.width / fittedW, p.height / fittedH);
        float contW = w * clamp;
        float contH = h * clamp;
        if (Math.abs(contW - p.width) < 0.51f && Math.abs(contH - p.height) < 0.51f) {
            return p;
        }
        float[] pos = objectPosition(d.get("object-position"), look, contW - p.width, contH - p.height);
        String padKey = key + "|" + Math.round(contW * 10) + "x" + Math.round(contH * 10) + "|"
                + Math.round(p.width * 10) + "x" + Math.round(p.height * 10) + "|" + Math.round(pos[0] * 100)
                + "," + Math.round(pos[1] * 100);
        Picture.MediaRef padded = fittedPads.get(padKey);
        if (padded == null) {
            if (fittedPads.size() >= 64) {
                return p;
            }
            padded = paddedPicture(bytes.get(), ref, contW, contH, p.width, p.height, pos);
            if (padded == null) {
                return p;
            }
            fittedPads.put(padKey, padded);
        }
        Picture placed = new Picture(padded, contW, contH);
        placed.description = p.description;
        placed.cropLeft = p.cropLeft;
        placed.cropTop = p.cropTop;
        placed.cropRight = p.cropRight;
        placed.cropBottom = p.cropBottom;
        return placed;
    }

    private Picture.MediaRef paddedPicture(byte[] bytes, Picture.MediaRef ref, float contW, float contH,
            float fitW, float fitH, float[] pos) throws IOException {
        if (bytes == null || (long) ref.pixelWidth() * ref.pixelHeight() > 32_000_000L) {
            return null;
        }
        byte[] raw = bytes;
        if (WebP.is(bytes)) {
            MediaBytes redrawn = WebP.redraw(bytes);
            if (redrawn == null) {
                return null;
            }
            raw = redrawn.bytes();
        }
        int canvasW = Math.max(1, Math.round(contW / 0.75f));
        int canvasH = Math.max(1, Math.round(contH / 0.75f));
        if (canvasW > 16_384 || canvasH > 16_384 || (long) canvasW * canvasH > 32_000_000L) {
            return null;
        }
        int innerW = Math.max(1, Math.min(canvasW, Math.round(fitW / 0.75f)));
        int innerH = Math.max(1, Math.min(canvasH, Math.round(fitH / 0.75f)));
        BufferedImage source = PictureDecoder.readRaster(raw, (long) ref.pixelWidth() * ref.pixelHeight());
        if (source == null) {
            return null;
        }
        int x = Math.max(0, Math.min(canvasW - innerW, Math.round((canvasW - innerW) * pos[0])));
        int y = Math.max(0, Math.min(canvasH - innerH, Math.round((canvasH - innerH) * pos[1])));
        BufferedImage canvas = new BufferedImage(canvasW, canvasH, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = canvas.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g.drawImage(source, x, y, innerW, innerH, null);
        } finally {
            g.dispose();
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ImageOutputStream ios = new MemoryCacheImageOutputStream(out)) {
            if (!ImageIO.write(canvas, "png", ios)) {
                return null;
            }
        }
        return sink.media(out.toByteArray(), "png", canvasW, canvasH, "fit:" + (++added));
    }

    private static byte[] dataBytes(String src) {
        if (!src.regionMatches(true, 0, "data:", 0, 5)) {
            return null;
        }
        int comma = src.indexOf(',');
        if (comma < 0 || !src.substring(5, comma).toLowerCase(Locale.ROOT).endsWith(";base64")) {
            return null;
        }
        try {
            return Base64.getMimeDecoder().decode(src.substring(comma + 1));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    // The fractions of the spare room at the left and top that object-position leaves; keywords and percents mostly, lengths
    private static float[] objectPosition(String value, Look look, float excessW, float excessH) {
        float x = 0.5f;
        float y = 0.5f;
        boolean setX = false;
        boolean setY = false;
        if (value != null) {
            for (String token : Css.tokens(value.strip().toLowerCase(Locale.ROOT))) {
                if (token.equals("left") || token.equals("right")) {
                    x = token.equals("left") ? 0 : 1;
                    setX = true;
                } else if (token.equals("top") || token.equals("bottom")) {
                    y = token.equals("top") ? 0 : 1;
                    setY = true;
                } else if (token.equals("center")) {
                    if (!setX) {
                        x = 0.5f;
                        setX = true;
                    } else if (!setY) {
                        y = 0.5f;
                        setY = true;
                    }
                } else {
                    Float frac = fraction(token, look, !setX ? excessW : excessH);
                    if (frac != null) {
                        if (!setX) {
                            x = frac;
                            setX = true;
                        } else if (!setY) {
                            y = frac;
                            setY = true;
                        }
                    }
                }
            }
        }
        return new float[] {clamp01(x), clamp01(y)};
    }

    private static Float fraction(String token, Look look, float excess) {
        if (token.endsWith("%")) {
            try {
                return clamp01(Float.parseFloat(token.substring(0, token.length() - 1)) / 100f);
            } catch (NumberFormatException e) {
                return null;
            }
        }
        if (!(excess > 0)) {
            return null;
        }
        Float pt = Css.length(token, look.size, excess);
        return pt == null ? null : clamp01(pt / excess);
    }

    private static float clamp01(float v) {
        return Math.max(0, Math.min(1, v));
    }

    static float aspectRatio(String v) {
        if (v == null) {
            return 0;
        }
        String s = v.strip().toLowerCase(Locale.ROOT).replace("auto", "").strip();
        String[] parts = s.split("/");
        try {
            float w = Float.parseFloat(parts[0].strip());
            float h = parts.length > 1 ? Float.parseFloat(parts[1].strip()) : 1f;
            float r = w / h;
            return parts.length <= 2 && r > 0.001f && r < 1000f ? r : 0;
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static boolean percent(String v) {
        return v != null && v.strip().endsWith("%");
    }

    private static Float size(String v, Look look, float room) {
        if (v == null || v.equalsIgnoreCase("auto")) {
            return null;
        }
        Float pt = Css.length(v, look.size, room);
        return pt == null || pt <= 0 ? null : pt;
    }

    private Picture.MediaRef media(String src) throws IOException {
        if (src.isEmpty()) {
            return null;
        }
        if (!src.regionMatches(true, 0, "data:", 0, 5)) {
            warn(NOT_FETCHED);
            return null;
        }
        Picture.MediaRef known = seen.get(src);
        if (known != null) {
            return known;
        }
        int comma = src.indexOf(',');
        if (comma < 0) {
            return null;
        }
        String head = src.substring(5, comma).toLowerCase(Locale.ROOT);
        if (!head.endsWith(";base64")) {
            warn("Left out pictures that are not base64 PNG, JPEG, GIF, BMP or SVG data");
            return null;
        }
        dataChars += src.length() - comma;
        if (dataChars > MAX_DATA_CHARS) {
            warn("Left out pictures past the first 96 MB of picture data");
            return null;
        }
        byte[] bytes;
        try {
            bytes = Base64.getMimeDecoder().decode(src.substring(comma + 1));
        } catch (IllegalArgumentException e) {
            warn("Left out a picture whose data is not valid base64");
            return null;
        }
        Picture.MediaRef ref = decoded(bytes, "html:" + (++added));
        if (ref == null) {
            return null;
        }
        if (src.length() < (1 << 20)) {
            seen.put(src, ref);
        }
        return ref;
    }

    private Picture.MediaRef decoded(byte[] bytes, Object key) throws IOException {
        MediaBytes pic = WebP.is(bytes) ? WebP.redraw(bytes) : MediaBytes.of(bytes);
        if (pic == null) {
            warn("Left out a picture that could not be read (AVIF is not drawn), or was too large to draw");
            return null;
        }
        return sink.media(pic.bytes(), pic.ext(), pic.pixelWidth(), pic.pixelHeight(), key);
    }

    private void warn(String w) {
        if (!warnings.contains(w)) {
            warnings.add(w);
        }
    }
}

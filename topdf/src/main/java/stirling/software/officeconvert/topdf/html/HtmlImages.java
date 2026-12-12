package stirling.software.officeconvert.topdf.html;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.parser.Parser;

import stirling.software.officeconvert.build.DocSink;
import stirling.software.officeconvert.json.MediaBytes;
import stirling.software.officeconvert.model.Picture;
import stirling.software.officeconvert.topdf.io.PictureDecoder;

/** Pictures given inline: data: URIs and SVG drawn in the page. Nothing else is loaded: a picture on the web or on
 * disk is left out. */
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

    // The width media queries see, the page's text width in CSS pixels, as in Cascade
    private final float viewportPx;

    HtmlImages(DocSink sink, List<String> warnings, Linked linked) {
        this(sink, warnings, linked, 0);
    }

    HtmlImages(DocSink sink, List<String> warnings, Linked linked, float viewportPx) {
        this.sink = sink;
        this.warnings = warnings;
        this.linked = linked;
        this.viewportPx = viewportPx;
    }

    Picture picture(Element img, Map<String, String> d, Look look, float maxWidth, float maxHeight) throws IOException {
        String src = selectedSrc(img, look, maxWidth);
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
        return p;
    }

    // The URL a browser picks for this img at print density 1: a matching <picture> source first, then its srcset
    private String selectedSrc(Element img, Look look, float maxWidth) {
        float viewport = viewportPx > 0 ? viewportPx : maxWidth / 0.75f;
        Element parent = img.parent();
        if (parent != null && parent.normalName().equals("picture")) {
            for (Element child : parent.children()) {
                if (child == img) {
                    break;
                }
                if (!child.normalName().equals("source")) {
                    continue;
                }
                String media = child.attr("media");
                if (!media.isBlank() && !Media.matches(media, viewport)) {
                    continue;
                }
                if (!supportedType(child.attr("type"))) {
                    continue;
                }
                String srcset = child.attr("srcset");
                if (srcset.isBlank()) {
                    continue;
                }
                String sizes = child.hasAttr("sizes") ? child.attr("sizes") : img.attr("sizes");
                String picked = pick(parseSrcset(srcset), sizes, viewport, look == null ? 12 : look.size);
                if (picked != null && !picked.isBlank()) {
                    return picked;
                }
            }
        }
        String src = img.attr("src").strip();
        List<Candidate> candidates = new ArrayList<>(parseSrcset(img.attr("srcset")));
        boolean anyWidth = candidates.stream().anyMatch(c -> c.width() > 0);
        if (!src.isEmpty() && !anyWidth) {
            candidates.add(new Candidate(src, -1, 1));
        }
        String picked = pick(candidates, img.attr("sizes"), viewport, look == null ? 12 : look.size);
        return picked != null && !picked.isBlank() ? picked : src;
    }

    private static boolean supportedType(String type) {
        String t = type.strip().toLowerCase(Locale.ROOT);
        int semi = t.indexOf(';');
        if (semi >= 0) {
            t = t.substring(0, semi).strip();
        }
        return switch (t) {
            case "", "image/png", "image/jpeg", "image/jpg", "image/gif", "image/bmp", "image/x-ms-bmp",
                    "image/webp", "image/svg+xml", "image/x-icon", "image/vnd.microsoft.icon" -> true;
            default -> false;
        };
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
        return p;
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

    // First srcset URL runs to whitespace; drop trailing commas
    static String firstCandidate(String srcset) {
        List<Candidate> candidates = parseSrcset(srcset);
        return candidates.isEmpty() ? "" : candidates.get(0).url();
    }

    /** One srcset choice: width descriptor (-1 when absent) and density descriptor (-1 when absent). */
    record Candidate(String url, long width, double density) {}

    private static final int MAX_CANDIDATES = 1_000;

    // A candidate URL runs to whitespace, so the comma inside a data: URI stays in it; trailing commas end a
    // descriptorless candidate. Descriptors then run to the next comma.
    static List<Candidate> parseSrcset(String srcset) {
        List<Candidate> out = new ArrayList<>();
        if (srcset == null) {
            return out;
        }
        int n = srcset.length();
        int i = 0;
        while (i < n && out.size() < MAX_CANDIDATES) {
            while (i < n && (Character.isWhitespace(srcset.charAt(i)) || srcset.charAt(i) == ',')) {
                i++;
            }
            if (i >= n) {
                break;
            }
            int start = i;
            while (i < n && !Character.isWhitespace(srcset.charAt(i))) {
                i++;
            }
            int urlEnd = i;
            boolean commaEnded = false;
            while (urlEnd > start && srcset.charAt(urlEnd - 1) == ',') {
                urlEnd--;
                commaEnded = true;
            }
            String url = srcset.substring(start, urlEnd);
            long width = -1;
            double density = -1;
            if (!commaEnded) {
                while (true) {
                    while (i < n && Character.isWhitespace(srcset.charAt(i))) {
                        i++;
                    }
                    if (i >= n) {
                        break;
                    }
                    if (srcset.charAt(i) == ',') {
                        i++;
                        break;
                    }
                    int from = i;
                    while (i < n && !Character.isWhitespace(srcset.charAt(i)) && srcset.charAt(i) != ',') {
                        i++;
                    }
                    String token = srcset.substring(from, i).toLowerCase(Locale.ROOT);
                    if (token.endsWith("w")) {
                        try {
                            long w = Long.parseLong(token.substring(0, token.length() - 1));
                            if (w > 0) {
                                width = w;
                            }
                        } catch (NumberFormatException ignored) {
                            // an unrecognised descriptor does not hide the candidate
                        }
                    } else if (token.endsWith("x")) {
                        try {
                            double x = Double.parseDouble(token.substring(0, token.length() - 1));
                            if (x > 0 && Double.isFinite(x)) {
                                density = x;
                            }
                        } catch (NumberFormatException ignored) {
                            // as above
                        }
                    }
                    // an h descriptor carries no density of its own here and is ignored
                }
            }
            if (!url.isEmpty()) {
                out.add(new Candidate(url, width, density));
            }
        }
        return out;
    }

    // The sizes slot in CSS pixels: the first entry whose condition matches, else the last; 100vw when absent
    static float sourceSizePx(String sizes, float viewportPx, float em) {
        if (sizes == null || sizes.isBlank() || !(viewportPx > 0)) {
            return viewportPx;
        }
        for (String entry : Css.splitTopLevel(sizes, ',')) {
            String e = entry.strip();
            if (e.isEmpty()) {
                continue;
            }
            String length = sizesLength(e);
            String condition = e.substring(0, e.length() - length.length()).strip();
            if (!condition.isEmpty() && !Media.matches(condition, viewportPx)) {
                continue;
            }
            Float pt = Css.length(length, em, viewportPx * 0.75f);
            if (pt != null && pt > 0) {
                return pt / 0.75f;
            }
        }
        return viewportPx;
    }

    private static String sizesLength(String entry) {
        int close = entry.lastIndexOf(')');
        if (close >= 0 && close + 1 < entry.length()) {
            return entry.substring(close + 1).strip();
        }
        int firstClose = entry.indexOf(')');
        if (firstClose >= 0 && firstClose + 1 < entry.length()) {
            String rest = entry.substring(firstClose + 1).strip();
            String lower = rest.toLowerCase(Locale.ROOT);
            if (lower.startsWith("calc(") || lower.startsWith("min(") || lower.startsWith("max(")
                    || lower.startsWith("clamp(")) {
                return rest;
            }
        }
        for (int i = entry.length() - 1; i >= 0; i--) {
            if (Character.isWhitespace(entry.charAt(i))) {
                return entry.substring(i + 1).strip();
            }
        }
        return entry;
    }

    // Print density is 1, as in a browser at DSF 1: the smallest density that reaches it, else the densest
    static String pick(List<Candidate> candidates, String sizes, float viewportPx, float em) {
        if (candidates == null || candidates.isEmpty()) {
            return null;
        }
        boolean anyWidth = candidates.stream().anyMatch(c -> c.width() > 0);
        float slotPx = sourceSizePx(sizes, viewportPx, em);
        String enough = null;
        double enoughDensity = Double.POSITIVE_INFINITY;
        String densest = null;
        double densestDensity = -1;
        java.util.Set<Long> seen = new java.util.HashSet<>();
        for (Candidate c : candidates) {
            if (anyWidth && c.width() <= 0) {
                continue;
            }
            double density = c.width() > 0 && slotPx > 0 ? c.width() / slotPx
                    : c.density() > 0 ? c.density() : 1;
            if (!seen.add(Math.round(density * 10_000))) {
                continue;
            }
            if (density >= 1 - 1e-6 && density < enoughDensity) {
                enough = c.url();
                enoughDensity = density;
            }
            if (density > densestDensity) {
                densest = c.url();
                densestDensity = density;
            }
        }
        return enough != null ? enough : densest;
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
        if (w != null && h != null && (fit.equals("cover") || fit.equals("contain") || fit.equals("scale-down"))) {
            float s = Math.min(w / natW, h / natH);
            w = natW * s;
            h = natH * s;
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

package stirling.software.officeconvert.extract;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSObject;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;

import stirling.software.officeconvert.memory.Admission;

/** The heap a conversion of a loaded PDF is likely to need, from its page tree and picture dictionaries alone: the
 * pages sampled for document statistics, what PDFBox keeps of every page read, the layout of the page with the most
 * content, the largest picture that is decoded and figures rendered finer than usual. Nothing is decoded or drawn. */
public final class PdfFootprint {

    static final int SAMPLED_PAGES = 60;

    static final long SAMPLED_PAGE_BYTES = 256L << 10;

    static final long PAGE_BYTES = 112L << 10;

    static final long MAX_RENDER_PIXELS = 16_000_000L;

    // The fixed page costs cover a page with this much content; past it, glyphs, lines and words grow with the bytes
    static final long PAGE_CONTENT_ALLOWANCE = 16L << 10;

    // Measured on dense text pages laid out to DOCX, XLSX and PPTX: about 173 heap bytes per byte while a page is laid out
    static final long CONTENT_BYTE_COST = 176;

    // A page stops being read at 200,000 characters, which this covers; vector content costs less per byte
    static final long MAX_CONTENT_CHARGE = 64L << 20;

    // What stays held of each dense sampled page for document statistics: measured 26 to 104 bytes per byte
    static final long KEPT_BYTE_COST = 96;

    // The page costs were measured with figures drawn at this resolution; only a finer one costs more
    static final float MEASURED_DPI = 150f;

    static final int MAX_SCANNED_PAGES = 2_000;

    static final int MAX_SCANNED_OBJECTS = 20_000;

    static final long MAX_SCANNED_CONTENT = 64L << 20;

    static final int MAX_NESTING = 8;

    static final long UNSCANNED_PICTURE = ImageBudget.MAX_DECODED_BYTES;

    static final long FAILED = Admission.BASE_BYTES + SAMPLED_PAGES * SAMPLED_PAGE_BYTES + UNSCANNED_PICTURE
            + 4 * MAX_RENDER_PIXELS;

    private static final int CHUNK = 1 << 20;

    private static final int INLINE_WINDOW = 4 << 10;

    private PdfFootprint() {}

    public static long estimate(PDDocument doc, int firstPage, int lastPage, float dpi) {
        try {
            return scan(doc, firstPage, lastPage, dpi);
        } catch (RuntimeException e) {
            return FAILED;
        }
    }

    private static long scan(PDDocument doc, int firstPage, int lastPage, float dpi) {
        int total = doc.getNumberOfPages();
        int first = firstPage > 0 ? Math.min(firstPage, total) - 1 : 0;
        int last = lastPage > 0 ? Math.min(lastPage, total) - 1 : total - 1;
        int pages = Math.max(1, last - first + 1);
        long model = Math.min(pages, SAMPLED_PAGES) * SAMPLED_PAGE_BYTES + pages * PAGE_BYTES;
        Scan scan = new Scan();
        Set<Integer> sampled = new LinkedHashSet<>();
        for (int[] run : PageSamples.runs(first, last)) {
            for (int page = run[0]; page <= run[1]; page++) {
                sampled.add(page);
            }
        }
        List<Integer> scanned = new ArrayList<>(sampled);
        for (int page = first; page <= last && scanned.size() < MAX_SCANNED_PAGES; page++) {
            if (!sampled.contains(page)) {
                scanned.add(page);
            }
        }
        if (scanned.size() < pages) {
            scan.unknown();
        }
        Map<Integer, PDPage> byIndex = collected(doc, scanned);
        for (int index : scanned) {
            if (scan.budget <= 0 || scan.contentLeft <= 0) {
                if (sampled.contains(index)) {
                    return Long.MAX_VALUE;
                }
                scan.unknown();
                break;
            }
            PDPage page = byIndex.get(index);
            long contentBefore = scan.read;
            try {
                PDRectangle box = page.getCropBox();
                scan.area = Math.max(scan.area, (double) box.getWidth() * box.getHeight());
                List<COSStream> contents = contents(page);
                PDResources resources = page.getResources();
                if (!contents.isEmpty()) {
                    scan.draw(resources == null ? null : resources.getCOSObject(), contents, 0);
                }
                scan.annotations(page.getCOSObject().getCOSArray(COSName.ANNOTS));
            } catch (RuntimeException e) {
                scan.unknown();
            }
            if (scan.read == Long.MAX_VALUE || sampled.contains(index)
                    && (scan.budget <= 0 || scan.contentLeft <= 0)) {
                return Long.MAX_VALUE;
            }
            long excess = Math.max(0, scan.read - contentBefore - PAGE_CONTENT_ALLOWANCE);
            scan.busiest = Math.max(scan.busiest, excess);
            if (sampled.contains(index)) {
                scan.dense = add(scan.dense, Math.min(MAX_CONTENT_CHARGE, multiply(excess, KEPT_BYTE_COST)));
            }
        }
        long render = renderBytes(scan.area, dpi) - renderBytes(scan.area, MEASURED_DPI);
        long content = add(Math.min(MAX_CONTENT_CHARGE, multiply(scan.busiest, CONTENT_BYTE_COST)),
                scan.dense);
        return add(add(add(model, scan.picture), Math.max(0, render)), content);
    }

    // doc.getPage(index) re-resolves every kid of each node it searches, so sampling a wide
    // tree costs a full kids-array resolution per sampled page (pages x sampled) before any
    // admission decision can be made. Walk the COS tree once instead: an explicit stack, so a
    // deep tree cannot overflow it, and a subtree whose /Count range holds no wanted page is
    // skipped without descending into it.
    private static Map<Integer, PDPage> collected(PDDocument doc, List<Integer> wanted) {
        Map<Integer, PDPage> found = new HashMap<>();
        if (wanted.isEmpty()) {
            return found;
        }
        Set<Integer> need = new HashSet<>(wanted);
        int min = Collections.min(need);
        int max = Collections.max(need);
        COSDictionary root = doc.getDocumentCatalog().getPages().getCOSObject();
        if (root == null) {
            throw new IllegalStateException("The document has no page tree");
        }
        long[] leaf = {0};
        Set<COSDictionary> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        Deque<Frame> stack = new ArrayDeque<>();
        if (intermediate(root)) {
            enter(root, kidsOf(root), stack, visited);
        } else {
            leaf(root, leaf, need, found);
        }
        while (!stack.isEmpty() && found.size() < need.size() && leaf[0] <= max) {
            Frame frame = stack.peek();
            if (frame.at >= frame.kids.size()) {
                stack.pop();
                continue;
            }
            COSDictionary kid = dict(frame.kids.getObject(frame.at++));
            if (kid == null) {
                continue;
            }
            if (intermediate(kid)) {
                long count = kid.getInt(COSName.COUNT, -1);
                if (count >= 0 && (leaf[0] + count <= min || leaf[0] > max)) {
                    leaf[0] += count;
                    continue;
                }
                enter(kid, kidsOf(kid), stack, visited);
            } else {
                leaf(kid, leaf, need, found);
            }
        }
        if (found.size() != need.size()) {
            throw new IllegalStateException("A sampled page was not found in the page tree");
        }
        return found;
    }

    private static void enter(COSDictionary node, COSArray kids, Deque<Frame> stack, Set<COSDictionary> visited) {
        if (!visited.add(node)) {
            throw new IllegalStateException("The page tree repeats a node");
        }
        stack.push(new Frame(kids));
    }

    private static void leaf(COSDictionary page, long[] leaf, Set<Integer> need,
            Map<Integer, PDPage> found) {
        if (need.contains((int) leaf[0])) {
            found.put((int) leaf[0], new PDPage(page));
        }
        leaf[0]++;
    }

    private static boolean intermediate(COSDictionary node) {
        return COSName.PAGES.equals(node.getCOSName(COSName.TYPE)) || node.containsKey(COSName.KIDS);
    }

    private static COSArray kidsOf(COSDictionary node) {
        return dictArray(node.getDictionaryObject(COSName.KIDS));
    }

    private static COSArray dictArray(COSBase base) {
        if (base instanceof COSObject o) {
            base = o.getObject();
        }
        return base instanceof COSArray a ? a : new COSArray();
    }

    private static COSDictionary dict(COSBase base) {
        if (base instanceof COSObject o) {
            base = o.getObject();
        }
        return base instanceof COSDictionary d ? d : null;
    }

    private static final class Frame {

        final COSArray kids;

        int at;

        Frame(COSArray kids) {
            this.kids = kids;
        }
    }

    private static List<COSStream> contents(PDPage page) {
        COSBase c = page.getCOSObject().getDictionaryObject(COSName.CONTENTS);
        List<COSStream> out = new ArrayList<>();
        if (c instanceof COSStream s) {
            out.add(s);
        } else if (c instanceof COSArray a) {
            for (COSBase b : a) {
                if (b instanceof COSObject o) {
                    b = o.getObject();
                }
                if (b instanceof COSStream s) {
                    out.add(s);
                }
            }
        }
        return out;
    }

    private static long renderBytes(double area, float dpi) {
        double scale = dpi / 72.0;
        return 4 * (long) Math.min(MAX_RENDER_PIXELS, area * scale * scale);
    }

    private static long samples(long width, long height, int perPixel) {
        if (width <= 0 || height <= 0) {
            return 0;
        }
        if (width > Long.MAX_VALUE / height || width * height > Long.MAX_VALUE / perPixel) {
            return Long.MAX_VALUE;
        }
        return width * height * perPixel;
    }

    private static long affordable(long bytes) {
        return bytes > ImageBudget.MAX_DECODED_BYTES || bytes < 0 ? 0 : bytes;
    }

    static int components(COSBase space) {
        if (space instanceof COSArray a && a.size() > 0 && a.getObject(0) instanceof COSName family) {
            if (COSName.ICCBASED.equals(family) && a.size() > 1 && a.getObject(1) instanceof COSStream icc) {
                return Math.max(1, Math.min(4, icc.getInt(COSName.N, 4)));
            }
            if (COSName.DEVICEN.equals(family) && a.size() > 1 && a.getObject(1) instanceof COSArray names) {
                return Math.max(1, Math.min(32, names.size())) + alternate(a);
            }
            if (COSName.SEPARATION.equals(family)) {
                return 1 + alternate(a);
            }
            return components(family);
        }
        if (!(space instanceof COSName n)) {
            return 4;
        }
        return switch (n.getName()) {
            case "DeviceGray", "G", "CalGray", "Indexed", "I", "Separation", "Pattern" -> 1;
            case "DeviceRGB", "RGB", "CalRGB", "Lab" -> 3;
            default -> 4;
        };
    }

    private static int alternate(COSArray special) {
        COSBase alternate = special.size() > 2 ? special.getObject(2) : null;
        return alternate == null ? 4 : Math.min(4, components(alternate));
    }

    private static int channels(COSBase space) {
        if (space instanceof COSArray a && a.size() > 1 && a.getObject(0) instanceof COSName family) {
            if (COSName.DEVICEN.equals(family) && a.getObject(1) instanceof COSArray names) {
                return Math.max(1, Math.min(32, names.size()));
            }
            if (COSName.SEPARATION.equals(family)) {
                return 1;
            }
        }
        return components(space);
    }

    static long decoded(COSStream image) {
        if ("JPXDecode".equals(last(image))) {
            return Math.min(ImageBudget.MAX_DECODED_BYTES, decoded(image, 1));
        }
        for (int step = 1; step <= ImageBudget.MAX_SUBSAMPLING; step++) {
            long cost = decoded(image, step);
            if (cost <= ImageBudget.MAX_DECODED_BYTES) {
                return cost;
            }
        }
        return 0;
    }

    static long decoded(COSStream image, int step) {
        long width = image.getInt(COSName.WIDTH, 0);
        long height = image.getInt(COSName.HEIGHT, 0);
        boolean stencil = image.getBoolean(COSName.IMAGE_MASK, false);
        COSBase space = image.getDictionaryObject(COSName.COLORSPACE);
        int components = stencil ? 1 : components(space);
        COSBase mask = image.getDictionaryObject(COSName.MASK);
        int perPixel = components + 4 + (mask instanceof COSArray ? 5 : 0);
        long base = add(samples(shrunk(width, step), shrunk(height, step), perPixel),
                packed(image, width, height, stencil ? 1 : channels(space), step));
        COSStream applied = image.getCOSStream(COSName.SMASK);
        if (applied == null && mask instanceof COSStream m && m.getBoolean(COSName.IMAGE_MASK, false)) {
            applied = m;
        }
        if (applied == null) {
            return base;
        }
        long mw = applied.getInt(COSName.WIDTH, 0);
        long mh = applied.getInt(COSName.HEIGHT, 0);
        long masked = samples(Math.max(shrunk(width, step), shrunk(mw, step)),
                Math.max(shrunk(height, step), shrunk(mh, step)), 4);
        long own = add(samples(shrunk(mw, step), shrunk(mh, step), 5), packed(applied, mw, mh, 1, step));
        return add(add(base, own), masked);
    }

    private static long packed(COSStream image, long width, long height, int channels, int step) {
        if (image.getFilters() == null) {
            return 0;
        }
        int bits = image.getBoolean(COSName.IMAGE_MASK, false) ? 1
                : Math.max(1, image.getInt(COSName.BITS_PER_COMPONENT, 8));
        int at = subsampledByFilter(image) ? step : 1;
        long rowBits = samples(shrunk(width, at), 1, Math.min(32, bits) * channels);
        return rowBits == Long.MAX_VALUE ? Long.MAX_VALUE : samples((rowBits + 7) / 8, shrunk(height, at), 1);
    }

    private static boolean subsampledByFilter(COSStream image) {
        return switch (last(image)) {
            case "DCTDecode", "DCT", "JPXDecode", "JBIG2Decode" -> true;
            default -> false;
        };
    }

    private static String last(COSStream image) {
        COSBase filters = image.getFilters();
        if (filters instanceof COSArray a && a.size() > 0) {
            filters = a.getObject(a.size() - 1);
        }
        return filters instanceof COSName n ? n.getName() : "";
    }

    private static long shrunk(long length, int step) {
        return length <= 0 ? length : (length + step - 1) / step;
    }

    static long add(long a, long b) {
        return a > Long.MAX_VALUE - b ? Long.MAX_VALUE : a + b;
    }

    static long multiply(long a, long b) {
        return b != 0 && a > Long.MAX_VALUE / b ? Long.MAX_VALUE : a * b;
    }

    static long inline(Map<String, String> params) {
        long width = number(params, "W", "Width");
        long height = number(params, "H", "Height");
        boolean stencil = "true".equals(value(params, "IM", "ImageMask"));
        String space = value(params, "CS", "ColorSpace");
        int components;
        if (stencil) {
            components = 1;
        } else if (space == null) {
            components = 4;
        } else if (space.startsWith("[")) {
            String family = space.substring(1);
            components = family.equals("/I") || family.equals("/Indexed") ? 1 : 4;
        } else {
            components = space.startsWith("/") ? components(COSName.getPDFName(space.substring(1))) : 4;
        }
        return affordable(samples(width, height, components + 4));
    }

    private static String value(Map<String, String> params, String abbreviated, String full) {
        String v = params.get(abbreviated);
        return v != null ? v : params.get(full);
    }

    private static long number(Map<String, String> params, String abbreviated, String full) {
        String v = value(params, abbreviated, full);
        if (v == null) {
            return 0;
        }
        try {
            double d = Double.parseDouble(v);
            return d > Integer.MAX_VALUE ? Integer.MAX_VALUE : (long) d;
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static final class Scan {

        final Set<COSBase> seen = Collections.newSetFromMap(new IdentityHashMap<>());

        // Content bytes under each resources dictionary or form, charged for each referencing page
        final Map<COSBase, Long> held = new IdentityHashMap<>();

        // Content bytes drawn so far, read or repeated
        long read;

        int budget = MAX_SCANNED_OBJECTS;

        long contentLeft = MAX_SCANNED_CONTENT;

        long busiest;

        long dense;

        long picture;

        double area;

        private byte[] buffer;

        void unknown() {
            picture = Math.max(picture, UNSCANNED_PICTURE);
        }

        void picture(long bytes) {
            picture = Math.max(picture, bytes);
        }

        boolean visit(COSBase object) {
            if (object == null || seen.contains(object)) {
                return false;
            }
            if (budget-- <= 0) {
                unknown();
                return false;
            }
            return seen.add(object);
        }

        void draw(COSDictionary resources, List<COSStream> streams, int depth) {
            Drawn drawn = new Drawn(resources == null ? null : resources.getCOSDictionary(COSName.XOBJECT));
            for (COSStream stream : streams) {
                try (InputStream in = StreamGuard.head(stream, contentLeft)) {
                    content(in, drawn);
                } catch (IOException | RuntimeException e) {
                    unknown();
                    drawn.all = true;
                }
            }
            resources(resources, depth, drawn);
        }

        void resources(COSDictionary resources, int depth, Drawn drawn) {
            if (resources == null) {
                return;
            }
            if (depth > MAX_NESTING) {
                unknown();
                return;
            }
            if (seen.contains(resources)) {
                repeat(resources);
            } else if (visit(resources)) {
                long before = read;
                walk(resources, depth);
                held.put(resources, read - before);
            }
            xobjects(drawn, depth);
        }

        private void xobjects(Drawn drawn, int depth) {
            if (drawn.xobjects == null) {
                return;
            }
            for (COSName name : drawn.all ? drawn.xobjects.keySet() : drawn.names) {
                if (!(drawn.xobjects.getDictionaryObject(name) instanceof COSStream s)) {
                    continue;
                }
                if (seen.contains(s)) {
                    repeat(s);
                    continue;
                }
                if (COSName.FORM.equals(s.getCOSName(COSName.SUBTYPE)) && visit(s)) {
                    form(s, depth + 1);
                }
            }
        }

        void repeat(COSBase object) {
            read = add(read, held.getOrDefault(object, 0L));
        }

        private void walk(COSDictionary resources, int depth) {
            COSDictionary xobjects = resources.getCOSDictionary(COSName.XOBJECT);
            if (xobjects != null) {
                for (COSName name : xobjects.keySet()) {
                    if (xobjects.getDictionaryObject(name) instanceof COSStream s
                            && COSName.IMAGE.equals(s.getCOSName(COSName.SUBTYPE)) && visit(s)) {
                        picture(decoded(s));
                    }
                }
            }
            COSDictionary patterns = resources.getCOSDictionary(COSName.PATTERN);
            if (patterns != null) {
                for (COSName name : patterns.keySet()) {
                    if (patterns.getDictionaryObject(name) instanceof COSStream s) {
                        if (visit(s)) {
                            form(s, depth + 1);
                        } else {
                            repeat(s);
                        }
                    }
                }
            }
            COSDictionary states = resources.getCOSDictionary(COSName.EXT_G_STATE);
            if (states != null) {
                for (COSName name : states.keySet()) {
                    if (states.getDictionaryObject(name) instanceof COSDictionary gs
                            && gs.getDictionaryObject(COSName.SMASK) instanceof COSDictionary mask
                            && mask.getDictionaryObject(COSName.G) instanceof COSStream group) {
                        if (visit(group)) {
                            form(group, depth + 1);
                        } else {
                            repeat(group);
                        }
                    }
                }
            }
            COSDictionary fonts = resources.getCOSDictionary(COSName.FONT);
            if (fonts != null) {
                for (COSName name : fonts.keySet()) {
                    if (fonts.getDictionaryObject(name) instanceof COSDictionary font
                            && COSName.TYPE3.equals(font.getCOSName(COSName.SUBTYPE)) && visit(font)) {
                        type3(font, depth + 1);
                    }
                }
            }
        }

        void type3(COSDictionary font, int depth) {
            List<COSStream> glyphs = new ArrayList<>();
            COSDictionary procs = font.getCOSDictionary(COSName.CHAR_PROCS);
            if (procs != null) {
                for (COSName glyph : procs.keySet()) {
                    if (procs.getDictionaryObject(glyph) instanceof COSStream proc && visit(proc)) {
                        glyphs.add(proc);
                    }
                }
            }
            draw(font.getCOSDictionary(COSName.RESOURCES), glyphs, depth);
        }

        void form(COSStream form, int depth) {
            long before = read;
            draw(form.getCOSDictionary(COSName.RESOURCES), List.of(form), depth);
            held.put(form, read - before);
        }

        void annotations(COSArray annots) {
            if (annots == null) {
                return;
            }
            for (int i = 0; i < annots.size(); i++) {
                if (budget <= 0) {
                    break;
                }
                if (!(annots.getObject(i) instanceof COSDictionary annot) || !visit(annot)
                        || !(annot.getDictionaryObject(COSName.AP) instanceof COSDictionary ap)) {
                    continue;
                }
                for (COSName kind : new COSName[] {COSName.N, COSName.R, COSName.D}) {
                    COSBase appearance = ap.getDictionaryObject(kind);
                    if (appearance instanceof COSStream s) {
                        if (visit(s)) {
                            form(s, 1);
                        }
                    } else if (appearance instanceof COSDictionary states) {
                        for (COSName state : states.keySet()) {
                            if (states.getDictionaryObject(state) instanceof COSStream s && visit(s)) {
                                form(s, 1);
                            }
                        }
                    }
                }
            }
        }

        void content(InputStream in, Drawn drawn) throws IOException {
            if (buffer == null) {
                buffer = new byte[CHUNK + INLINE_WINDOW];
            }
            byte[] buf = buffer;
            int len = 0;
            int from = 0;
            boolean start = true;
            while (true) {
                int want = (int) Math.min(buf.length - len, contentLeft);
                int n = in.readNBytes(buf, len, want);
                contentLeft -= n;
                read = add(read, n);
                len += n;
                boolean full = len == buf.length;
                if (!full && contentLeft <= 0 && in.read() >= 0) {
                    unknown();
                    return;
                }
                int limit = full ? len - INLINE_WINDOW : len;
                for (int i = from; i < limit && i + 1 < len; i++) {
                    if (buf[i] == '/') {
                        drawn.name(buf, i + 1, len);
                    } else if (buf[i] == 'B' && buf[i + 1] == 'I' && (i == 0 ? start : boundary(buf[i - 1]))
                            && (i + 2 >= len || boundary(buf[i + 2]))) {
                        inline(buf, i + 2, len, !full);
                    }
                }
                if (!full) {
                    return;
                }
                int keep = len - limit + 1;
                System.arraycopy(buf, limit - 1, buf, 0, keep);
                len = keep;
                from = 1;
                start = false;
            }
        }

        private void inline(byte[] buf, int at, int end, boolean whole) {
            Tokens tokens = new Tokens(buf, at, end);
            Map<String, String> params = new HashMap<>();
            while (true) {
                String key = tokens.next();
                if (key == null) {
                    if (!whole) {
                        unknown();
                    }
                    return;
                }
                if (key.equals("ID")) {
                    picture(PdfFootprint.inline(params));
                    return;
                }
                if (!key.startsWith("/") || key.length() < 2) {
                    return;
                }
                String value = tokens.next();
                if (value == null) {
                    if (!whole) {
                        unknown();
                    }
                    return;
                }
                params.put(key.substring(1), value);
            }
        }
    }

    static final class Drawn {

        private static final int MAX_NAME = 256;

        final COSDictionary xobjects;

        final Set<COSName> names = new LinkedHashSet<>();

        boolean all;

        private final Map<String, COSName> byName = new HashMap<>();

        Drawn(COSDictionary xobjects) {
            this.xobjects = xobjects;
            if (xobjects != null) {
                for (COSName name : xobjects.keySet()) {
                    byName.put(name.getName(), name);
                }
            }
        }

        void name(byte[] buf, int from, int end) {
            if (byName.isEmpty()) {
                return;
            }
            int to = from;
            while (to < end && !boundary(buf[to])) {
                if (to - from >= MAX_NAME) {
                    return;
                }
                to++;
            }
            if (to == from) {
                return;
            }
            byte[] raw = unescape(buf, from, to);
            COSName hit = byName.get(new String(raw, StandardCharsets.ISO_8859_1));
            if (hit == null) {
                hit = byName.get(new String(raw, StandardCharsets.UTF_8));
            }
            if (hit != null) {
                names.add(hit);
            }
        }

        private static byte[] unescape(byte[] buf, int from, int to) {
            byte[] out = new byte[to - from];
            int n = 0;
            for (int i = from; i < to; i++) {
                int hi = i + 2 < to && buf[i] == '#' ? Character.digit(buf[i + 1], 16) : -1;
                int lo = hi >= 0 ? Character.digit(buf[i + 2], 16) : -1;
                if (lo >= 0) {
                    out[n++] = (byte) (hi << 4 | lo);
                    i += 2;
                } else {
                    out[n++] = buf[i];
                }
            }
            return Arrays.copyOf(out, n);
        }
    }

    static boolean boundary(byte b) {
        return switch (b) {
            case ' ', '\n', '\r', '\t', '\f', 0, '(', ')', '<', '>', '[', ']', '{', '}', '/', '%' -> true;
            default -> false;
        };
    }

    static final class Tokens {

        private final byte[] buf;

        private int at;

        private final int end;

        Tokens(byte[] buf, int at, int end) {
            this.buf = buf;
            this.at = at;
            this.end = end;
        }

        String next() {
            skipSpace();
            if (at >= end) {
                return null;
            }
            byte c = buf[at];
            if (c == '[' || c == '<' && at + 1 < end && buf[at + 1] == '<') {
                String first = c == '[' ? firstInside(at + 1) : null;
                if (!skipNested()) {
                    return null;
                }
                return c == '[' ? "[" + (first == null ? "" : first) : "<<";
            }
            if (c == '(') {
                return skipString() ? "(" : null;
            }
            if (c == '<') {
                while (at < end && buf[at] != '>') {
                    at++;
                }
                if (at >= end) {
                    return null;
                }
                at++;
                return "<";
            }
            int begin = at;
            at++;
            while (at < end && !boundary(buf[at])) {
                at++;
            }
            if (at >= end) {
                return null;
            }
            return new String(buf, begin, at - begin, StandardCharsets.ISO_8859_1);
        }

        private String firstInside(int from) {
            Tokens inner = new Tokens(buf, from, end);
            String t = inner.next();
            return t != null && t.startsWith("/") ? t : null;
        }

        private void skipSpace() {
            while (at < end) {
                byte c = buf[at];
                if (c == '%') {
                    while (at < end && buf[at] != '\n' && buf[at] != '\r') {
                        at++;
                    }
                } else if (c == ' ' || c == '\n' || c == '\r' || c == '\t' || c == '\f' || c == 0) {
                    at++;
                } else {
                    return;
                }
            }
        }

        private boolean skipNested() {
            int depth = 0;
            while (at < end) {
                byte c = buf[at];
                if (c == '(') {
                    if (!skipString()) {
                        return false;
                    }
                    continue;
                }
                if (c == '%') {
                    skipSpace();
                    continue;
                }
                if (c == '[' || c == '<' && at + 1 < end && buf[at + 1] == '<') {
                    depth++;
                    at += c == '[' ? 1 : 2;
                } else if (c == ']' || c == '>' && at + 1 < end && buf[at + 1] == '>') {
                    depth--;
                    at += c == ']' ? 1 : 2;
                } else {
                    at++;
                }
                if (depth == 0) {
                    return true;
                }
            }
            return false;
        }

        private boolean skipString() {
            int depth = 0;
            while (at < end) {
                byte c = buf[at++];
                if (c == '\\') {
                    at++;
                } else if (c == '(') {
                    depth++;
                } else if (c == ')' && --depth == 0) {
                    return true;
                }
            }
            return false;
        }
    }
}

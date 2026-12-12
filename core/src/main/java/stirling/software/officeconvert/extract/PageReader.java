package stirling.software.officeconvert.extract;

import java.awt.geom.AffineTransform;
import java.awt.geom.Point2D;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.interactive.action.PDAction;
import org.apache.pdfbox.pdmodel.interactive.action.PDActionGoTo;
import org.apache.pdfbox.pdmodel.interactive.action.PDActionURI;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotation;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationPopup;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAppearanceDictionary;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationWidget;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.destination.PDDestination;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.destination.PDNamedDestination;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageDestination;

import stirling.software.officeconvert.extract.GlyphCollector.RawGlyph;

public final class PageReader {

    private static final Log LOG = LogFactory.getLog(PageReader.class);

    public interface PageConsumer {
        void accept(PageData page) throws IOException;
    }

    private final PDDocument document;
    private final FontResolver fonts = new FontResolver();
    private final ParsedStreams parsed = new ParsedStreams();
    private final PageIndex pages;
    private final OptionalContent layers;
    private final Map<Integer, Integer> annotationSeqs = new HashMap<>();

    private boolean slantAsArt = true;

    private boolean reading;

    // Slides turn slanted text into rotated text boxes themselves, so they keep it as text.
    public PageReader keepSlantedText() {
        if (reading) {
            throw new IllegalStateException("The slanted text policy is fixed once reading starts");
        }
        slantAsArt = false;
        return this;
    }

    public PageReader(PDDocument document) throws IOException {
        FontGuard.check(document);
        this.document = document;
        this.pages = new PageIndex(document);
        this.layers = OptionalContent.of(document);
        document.setResourceCache(new KeptResources());
        TextMaps.seed(document);
        CalibratedColours.seed(document);
    }

    private Map<COSDictionary, Integer> pageIndex;

    private NamedDestinations namedDestinations;

    public static final float MAX_PAGE_SIDE = 1584f;

    static final int MAX_LINKS = 5_000;

    public void read(int first, int last, boolean withGraphics, PageConsumer consumer)
            throws IOException {
        reading = true;
        GlyphCollector.read(
                document,
                first,
                last,
                fonts,
                withGraphics ? parsed : null,
                slantAsArt,
                (index, page, raw, annotationSeq) -> consumer.accept(build(index, page, raw, annotationSeq, withGraphics)));
    }

    private PageData build(int index, PDPage page, List<RawGlyph> raw, int annotationSeq, boolean withGraphics)
            throws IOException {
        if (!withGraphics) {
            annotationSeqs.put(index, annotationSeq);
        }
        int direction = raw.isEmpty() ? Math.floorMod(page.getRotation(), 360) / 90 * 90 : dominantDirection(raw);
        PDRectangle crop = page.getCropBox();
        boolean swapped = direction == 90 || direction == 270;
        float k = fitScale(crop);
        float width = (swapped ? crop.getHeight() : crop.getWidth()) * k;
        float height = (swapped ? crop.getWidth() : crop.getHeight()) * k;
        AffineTransform toDisplay = displayTransform(crop, direction);

        List<Glyph> glyphs = new ArrayList<>(raw.size());
        List<Glyph> hidden = new ArrayList<>();
        List<Glyph> rotated = new ArrayList<>();
        List<RawGlyph> turnedRaw = new ArrayList<>();
        List<Glyph> turned = new ArrayList<>();
        Map<Integer, List<Glyph>> byDirection = new HashMap<>();
        for (RawGlyph r : raw) {
            Glyph g = k == 1 ? r.glyph() : r.glyph().scaled(k);
            g.invisible = r.invisible();
            if (r.direction() != direction) {
                turnedRaw.add(r);
                turned.add(g);
                if (!r.invisible()) {
                    byDirection.computeIfAbsent(r.direction(), d -> new ArrayList<>()).add(g);
                }
            } else if (r.invisible()) {
                hidden.add(g);
            } else {
                glyphs.add(g);
            }
        }
        Set<Glyph> doubled = Collections.newSetFromMap(new IdentityHashMap<>());
        for (List<Glyph> run : byDirection.values()) {
            doubled.addAll(run);
            dedupe(ShadowText.drop(run), false).forEach(doubled::remove);
        }
        for (int i = 0; i < turned.size(); i++) {
            if (!doubled.contains(turned.get(i))) {
                rotated.add(relocate(turned.get(i), turnedRaw.get(i), toDisplay, crop, direction));
            }
        }
        if (direction == 0) {
            VerticalText.lift(glyphs, rotated);
        }
        glyphs = dedupe(ShadowText.drop(Clusters.join(glyphs)), false);
        hidden = hidden.isEmpty() ? hidden : dedupeHidden(Clusters.join(hidden));
        PageGraphics graphics =
                withGraphics
                        ? GraphicsCollector.read(page, toDisplay, width, height, parsed, layers, slantAsArt)
                        : new PageGraphics(List.of(), List.of(), List.of(), List.of());
        List<PageData.Link> links = withGraphics ? links(page, toDisplay, width, height) : List.of();
        return new PageData(
                index, width, height, direction, glyphs, hidden, rotated, graphics, links,
                withGraphics && Annotations.any(page) ? widgets(page, toDisplay, content(glyphs, annotationSeq)) : List.of());
    }

    public PageData unreadable(int index) {
        float width = 612;
        float height = 792;
        try {
            PDRectangle crop = pages.cropBox(index);
            width = crop.getWidth() * fitScale(crop);
            height = crop.getHeight() * fitScale(crop);
        } catch (RuntimeException e) {
        }
        return new PageData(index, width, height, 0, List.of(), List.of(), List.of(),
                new PageGraphics(List.of(), List.of(), List.of(), List.of()), List.of());
    }

    public PDRectangle cropBox(int index) {
        return pages.cropBox(index);
    }

    public PageData complete(PageData glyphsOnly) throws IOException {
        PDPage page = document.getPage(glyphsOnly.index());
        AffineTransform toDisplay = displayTransform(page.getCropBox(), glyphsOnly.direction());
        PageGraphics graphics =
                GraphicsCollector.read(page, toDisplay, glyphsOnly.width(), glyphsOnly.height(), parsed, layers, slantAsArt);
        return new PageData(
                glyphsOnly.index(),
                glyphsOnly.width(),
                glyphsOnly.height(),
                glyphsOnly.direction(),
                glyphsOnly.glyphs(),
                glyphsOnly.hidden(),
                glyphsOnly.rotated(),
                graphics,
                links(page, toDisplay, glyphsOnly.width(), glyphsOnly.height()),
                widgets(page, toDisplay, content(glyphsOnly.glyphs(),
                        annotationSeqs.getOrDefault(glyphsOnly.index(), Integer.MAX_VALUE))));
    }

    private static Glyph relocate(Glyph g, RawGlyph r, AffineTransform toDisplay, PDRectangle crop, int direction) {
        Point2D.Float p = new Point2D.Float();
        toDisplay.transform(
                new Point2D.Double(
                        r.originX() + crop.getLowerLeftX(), r.originY() + crop.getLowerLeftY()),
                p);
        Glyph moved =
                new Glyph(
                        g.text, p.x, g.width, p.y, g.size, g.ascent, g.descent, g.font, g.rgb,
                        g.seq, g.spaceWidth, g.bold, g.italic);
        moved.vertAlign = Math.floorMod(r.direction() - direction, 360);
        moved.hscale = g.hscale;
        moved.invisible = g.invisible;
        return moved;
    }

    private static int dominantDirection(List<RawGlyph> raw) {
        Map<Integer, Integer> counts = new HashMap<>();
        int visible = 0;
        for (RawGlyph r : raw) {
            if (!r.invisible()) {
                counts.merge(r.direction(), 1, Integer::sum);
                visible++;
            }
        }
        if (visible * 10 < raw.size()) {
            counts.clear();
            for (RawGlyph r : raw) {
                counts.merge(r.direction(), 1, Integer::sum);
            }
        }
        int best = 0;
        int bestCount = -1;
        for (Map.Entry<Integer, Integer> e : counts.entrySet()) {
            if (e.getValue() > bestCount || e.getValue() == bestCount && e.getKey() == 0) {
                best = e.getKey();
                bestCount = e.getValue();
            }
        }
        return best;
    }

    private static List<Glyph> dedupe(List<Glyph> glyphs, boolean hiddenLayer) throws IOException {
        Cells grid = new Cells(glyphs.size());
        Set<Glyph> dropped = new HashSet<>();
        long remaining = 10_000_000;
        for (Glyph g : glyphs) {
            if (g.isSpace()) {
                continue;
            }
            int gx = (int) Math.floor(g.x);
            int gy = (int) Math.floor(g.baseline);
            float reachX = Math.max(0.6f, g.width * (hiddenLayer ? 0.45f : 0.25f));
            float reachY = Math.max(0.6f, g.size * (hiddenLayer ? 0.3f : 0.1f));
            long x0 = (int) Math.floor(g.x - reachX);
            long x1 = (int) Math.floor(g.x + reachX);
            long y0 = (int) Math.floor(g.baseline - reachY);
            long y1 = (int) Math.floor(g.baseline + reachY);
            // Font sizes and text matrices are supplied by the PDF, independent of its page dimensions.
            if (!Float.isFinite(reachX) || !Float.isFinite(reachY)
                    || (double) (x1 - x0 + 1) * (y1 - y0 + 1) > 1_000_000) {
                throw new IOException("Text geometry exceeds the duplicate-detection work limit");
            }
            Glyph twin = null;
            outer:
            for (long cx = x0; cx <= x1; cx++) {
                for (long cy = y0; cy <= y1; cy++) {
                    if (--remaining < 0) {
                        throw new IOException("Page exceeds the duplicate-detection work limit");
                    }
                    if ((remaining & 1023) == 0) {
                        PdfFiles.stopIfInterrupted();
                    }
                    List<Glyph> cell = grid.get(key((int) cx, (int) cy));
                    if (cell == null) {
                        continue;
                    }
                    for (Glyph o : cell) {
                        if (--remaining < 0) {
                            throw new IOException("Page exceeds the duplicate-detection work limit");
                        }
                        if ((remaining & 1023) == 0) {
                            PdfFiles.stopIfInterrupted();
                        }
                        if (o.text.equals(g.text)
                                && Math.abs(o.x - g.x) < reachX
                                && Math.abs(o.baseline - g.baseline) < reachY
                                && Math.abs(o.size - g.size) < 0.5f
                                && !(o.seq == g.seq - 1 && g.x - o.x > Math.max(0.75f * o.width, 0.12f * o.size))) {
                            twin = o;
                            break outer;
                        }
                    }
                }
            }
            if (twin != null && twin.rgb != g.rgb) {
                dropped.add(twin);
                grid.get(key((int) Math.floor(twin.x), (int) Math.floor(twin.baseline))).remove(twin);
                grid.add(key(gx, gy), g);
            } else if (twin != null) {
                if (!hiddenLayer
                        && (Math.abs(twin.x - g.x) > 0.05f || Math.abs(twin.baseline - g.baseline) > 0.05f)) {
                    twin.bold = true;
                }
                dropped.add(g);
            } else {
                grid.add(key(gx, gy), g);
            }
        }
        if (dropped.isEmpty()) {
            return glyphs;
        }
        List<Glyph> out = new ArrayList<>(glyphs.size() - dropped.size());
        for (Glyph g : glyphs) {
            if (!dropped.contains(g)) {
                out.add(g);
            }
        }
        return out;
    }

    // Hidden (OCR) layers are not deduped by the visible pass: a producer that stacked the same
    // recognition twice (exact copy, or shifted by a few points) otherwise interleaves both
    // copies character by character downstream. Drop glyph twins, then duplicated runs: a run
    // of glyphs whose text and geometry repeat an earlier run at a constant small shift.
    private static List<Glyph> dedupeHidden(List<Glyph> glyphs) throws IOException {
        List<Glyph> out = dedupe(glyphs, true);
        List<Glyph> all = new ArrayList<>(out.size());
        for (Glyph g : out) {
            if (g.vertAlign == 0) {
                all.add(g);
            }
        }
        if (all.size() < 2) {
            return out;
        }
        Map<String, List<Integer>> byText = new HashMap<>();
        Set<Glyph> dropped = new HashSet<>();
        long budget = 10_000_000;
        int n = all.size();
        for (int i = 0; i < n && budget >= 0; i++) {
            Glyph g = all.get(i);
            if (dropped.contains(g)) {
                continue;
            }
            int run = runTwin(all, i, byText, dropped);
            if (run > 0) {
                for (int k = i; k < i + run; k++) {
                    dropped.add(all.get(k));
                }
                i += run - 1;
                continue;
            }
            int row = Math.round(g.baseline / 4f);
            byText.computeIfAbsent(g.text + '|' + row, k -> new ArrayList<>()).add(i);
            budget -= 1;
        }
        if (dropped.isEmpty()) {
            return out;
        }
        List<Glyph> kept = new ArrayList<>(out.size() - dropped.size());
        for (Glyph g : out) {
            if (!dropped.contains(g)) {
                kept.add(g);
            }
        }
        return kept;
    }

    // Length of the run starting at all[i] that repeats an earlier indexed run at a constant
    // shift small against the run width (a shifted duplicate layer), or 0 if there is none.
    // Legitimate repeats (same word again later in the line, doubled letters) fail the run
    // continuation or the shift-vs-width test: for them the shift is at least the run width.
    private static final int MAX_PRIORS = 512;

    private static int runTwin(List<Glyph> all, int i, Map<String, List<Integer>> byText, Set<Glyph> dropped) {
        Glyph g = all.get(i);
        int row = Math.round(g.baseline / 4f);
        int best = 0;
        int checked = 0;
        for (int r = row - 1; r <= row + 1 && checked <= MAX_PRIORS; r++) {
            List<Integer> priors = byText.get(g.text + '|' + r);
            if (priors == null) {
                continue;
            }
            for (int p = priors.size() - 1; p >= 0 && checked <= MAX_PRIORS; p--, checked++) {
                int j = priors.get(p);
                Glyph h = all.get(j);
                float dx = h.x - g.x;
                float dy = h.baseline - g.baseline;
                float size = Math.max(h.size, g.size);
                if (Math.abs(dx) > 2f * size || Math.abs(dy) > 0.3f * size
                        || Math.abs(h.size - g.size) >= 0.5f) {
                    continue;
                }
                int run = 0;
                while (i + run < all.size() && j + run < i) {
                    Glyph a = all.get(j + run);
                    Glyph b = all.get(i + run);
                    if (dropped.contains(a) || !a.text.equals(b.text)
                            || Math.abs(a.x - b.x - dx) > 0.75f
                            || Math.abs(a.baseline - b.baseline - dy) > 0.75f
                            || Math.abs(a.size - b.size) >= 0.5f) {
                        break;
                    }
                    run++;
                }
                if (run >= 2) {
                    float width = all.get(i + run - 1).right() - g.x;
                    if (Math.abs(dx) < 0.75f * width && run > best) {
                        best = run;
                    }
                }
            }
        }
        return best;
    }

    private static long key(int x, int y) {
        return (((long) x << 32) ^ (y & 0xFFFFFFFFL)) * 0x9E3779B97F4A7C15L;
    }

    // Glyphs by whole-point cell, looked up without boxing: open addressing on the already mixed keys
    private static final class Cells {

        private long[] keys;

        private List<?>[] lists;

        private int size;

        Cells(int expected) {
            int capacity = Integer.highestOneBit(Math.max(8, expected) * 2 - 1) << 1;
            keys = new long[capacity];
            lists = new List<?>[capacity];
        }

        @SuppressWarnings("unchecked")
        List<Glyph> get(long key) {
            int mask = keys.length - 1;
            for (int i = slot(key, mask); lists[i] != null; i = (i + 1) & mask) {
                if (keys[i] == key) {
                    return (List<Glyph>) lists[i];
                }
            }
            return null;
        }

        void add(long key, Glyph g) {
            List<Glyph> cell = get(key);
            if (cell == null) {
                if (2 * (size + 1) > keys.length) {
                    grow();
                }
                cell = new ArrayList<>(2);
                put(key, cell);
                size++;
            }
            cell.add(g);
        }

        private void put(long key, List<?> list) {
            int mask = keys.length - 1;
            int i = slot(key, mask);
            while (lists[i] != null) {
                i = (i + 1) & mask;
            }
            keys[i] = key;
            lists[i] = list;
        }

        private void grow() {
            long[] oldKeys = keys;
            List<?>[] oldLists = lists;
            keys = new long[oldKeys.length * 2];
            lists = new List<?>[oldKeys.length * 2];
            for (int i = 0; i < oldKeys.length; i++) {
                if (oldLists[i] != null) {
                    put(oldKeys[i], oldLists[i]);
                }
            }
        }

        private static int slot(long key, int mask) {
            return (int) (key >>> 32 ^ key) & mask;
        }
    }

    private static float[][] content(List<Glyph> glyphs, int annotationSeq) {
        List<float[]> out = new ArrayList<>();
        for (Glyph g : glyphs) {
            if (g.seq < annotationSeq) {
                out.add(new float[] {g.baseline - g.size * 0.3f, g.x + g.width / 2});
            }
        }
        float[][] centres = out.toArray(new float[0][]);
        Arrays.sort(centres, (a, b) -> Float.compare(a[0], b[0]));
        return centres;
    }

    private List<PageData.Widget> widgets(PDPage page, AffineTransform toDisplay, float[][] content) {
        List<PageData.Widget> out = new ArrayList<>();
        try {
            for (PDAnnotation a : page.getAnnotations()) {
                if (a.isHidden() || a.isNoView() || layers.hidden(a.getCOSObject().getDictionaryObject(COSName.OC))) {
                    continue;
                }
                if (a instanceof PDAnnotationWidget) {
                    out.add(widget(a, toDisplay, false));
                } else if (!(a instanceof PDAnnotationLink) && !(a instanceof PDAnnotationPopup) && drawn(a)) {
                    PageData.Widget note = widget(a, toDisplay, true);
                    if (!overText(note, content)) {
                        out.add(note);
                    }
                }
            }
        } catch (IOException | RuntimeException e) {
            return List.of();
        }
        return out;
    }

    private static boolean overText(PageData.Widget note, float[][] content) {
        int lo = 0;
        int hi = content.length;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (content[mid][0] < note.top()) {
                lo = mid + 1;
            } else {
                hi = mid;
            }
        }
        for (int i = lo; i < content.length && content[i][0] <= note.bottom(); i++) {
            if (content[i][1] >= note.x() && content[i][1] <= note.right()) {
                return true;
            }
        }
        return false;
    }

    private static boolean drawn(PDAnnotation a) {
        PDAppearanceDictionary ap = a.getAppearance();
        return ap != null && ap.getNormalAppearance() != null;
    }

    private static PageData.Widget widget(PDAnnotation a, AffineTransform toDisplay, boolean note) {
        PDRectangle r = a.getRectangle();
        if (r == null) {
            return new PageData.Widget(0, 0, 0, 0, false, note);
        }
        Point2D.Float p0 = new Point2D.Float();
        Point2D.Float p1 = new Point2D.Float();
        toDisplay.transform(new Point2D.Double(r.getLowerLeftX(), r.getLowerLeftY()), p0);
        toDisplay.transform(new Point2D.Double(r.getUpperRightX(), r.getUpperRightY()), p1);
        return new PageData.Widget(Math.min(p0.x, p1.x), Math.min(p0.y, p1.y), Math.max(p0.x, p1.x),
                Math.max(p0.y, p1.y), !note && COSName.CH.equals(fieldType(a.getCOSObject())), note);
    }

    private static COSName fieldType(COSDictionary field) {
        for (int depth = 0; field != null && depth < 32; depth++) {
            if (field.getDictionaryObject(COSName.FT) instanceof COSName type) {
                return type;
            }
            field = field.getCOSDictionary(COSName.PARENT);
        }
        return null;
    }

    private List<PageData.Link> links(PDPage page, AffineTransform toDisplay, float width, float height)
            throws IOException {
        List<PageData.Link> out = new ArrayList<>();
        List<PDAnnotation> annotations;
        try {
            annotations = page.getAnnotations();
        } catch (IOException e) {
            return out;
        }
        int seen = 0;
        for (PDAnnotation a : annotations) {
            if (++seen % 4096 == 0) {
                PdfFiles.stopIfInterrupted();
            }
            if (!(a instanceof PDAnnotationLink link) || link.getRectangle() == null) {
                continue;
            }
            String uri = null;
            int target = -1;
            try {
                PDAction action = link.getAction();
                if (action instanceof PDActionURI u) {
                    uri = u.getURI();
                } else if (action instanceof PDActionGoTo g) {
                    target = pageOf(g.getDestination());
                }
                if (uri == null && target < 0) {
                    target = pageOf(link.getDestination());
                }
            } catch (IOException | RuntimeException e) {
                continue;
            }
            if (uri == null && target < 0) {
                continue;
            }
            PDRectangle r = link.getRectangle();
            Point2D.Float p0 = new Point2D.Float();
            Point2D.Float p1 = new Point2D.Float();
            toDisplay.transform(new Point2D.Double(r.getLowerLeftX(), r.getLowerLeftY()), p0);
            toDisplay.transform(new Point2D.Double(r.getUpperRightX(), r.getUpperRightY()), p1);
            out.add(
                    new PageData.Link(
                            Math.min(p0.x, p1.x),
                            Math.min(p0.y, p1.y),
                            Math.max(p0.x, p1.x),
                            Math.max(p0.y, p1.y),
                            uri,
                            target));
        }
        return out.size() <= MAX_LINKS ? out : onPage(out, width, height);
    }

    private static List<PageData.Link> onPage(List<PageData.Link> links, float width, float height) {
        List<PageData.Link> kept = new ArrayList<>(MAX_LINKS);
        for (PageData.Link l : links) {
            if (l.right() >= -1 && l.x() <= width + 1 && l.bottom() >= -1 && l.top() <= height + 1) {
                kept.add(l);
                if (kept.size() == MAX_LINKS) {
                    break;
                }
            }
        }
        Warnings.leftOut(LOG, "A page has " + links.size() + " links; kept the first " + kept.size() + " that lie on it");
        return kept;
    }

    private int pageOf(PDDestination dest) throws IOException {
        if (dest instanceof PDNamedDestination named) {
            if (namedDestinations == null) {
                namedDestinations = new NamedDestinations(document);
            }
            dest = namedDestinations.find(named.getNamedDestination());
        }
        if (dest instanceof PDPageDestination pd) {
            PDPage target = pd.getPage();
            if (target == null) {
                return pd.getPageNumber();
            }
            Integer n = pageIndex().get(target.getCOSObject());
            return n == null ? -1 : n;
        }
        return -1;
    }

    private Map<COSDictionary, Integer> pageIndex() {
        if (pageIndex == null) {
            pageIndex = new HashMap<>();
            int i = 0;
            for (PDPage p : document.getPages()) {
                pageIndex.putIfAbsent(p.getCOSObject(), i++);
            }
        }
        return pageIndex;
    }

    public static AffineTransform displayTransform(PDRectangle crop, int direction) {
        double llx = crop.getLowerLeftX();
        double lly = crop.getLowerLeftY();
        double w = crop.getWidth();
        double h = crop.getHeight();
        AffineTransform t = AffineTransform.getScaleInstance(fitScale(crop), fitScale(crop));
        t.concatenate(switch (direction) {
            case 90 -> new AffineTransform(0, 1, 1, 0, -lly, -llx);
            case 180 -> new AffineTransform(-1, 0, 0, 1, w + llx, -lly);
            case 270 -> new AffineTransform(0, -1, -1, 0, h + lly, w + llx);
            default -> new AffineTransform(1, 0, 0, -1, -llx, h + lly);
        });
        return t;
    }

    static float fitScale(PDRectangle crop) {
        float side = Math.max(crop.getWidth(), crop.getHeight());
        return side > MAX_PAGE_SIDE ? MAX_PAGE_SIDE / side : 1f;
    }
}

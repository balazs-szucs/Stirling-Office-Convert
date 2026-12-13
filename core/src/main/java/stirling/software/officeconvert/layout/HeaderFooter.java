package stirling.software.officeconvert.layout;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import stirling.software.officeconvert.extract.PageData;
import stirling.software.officeconvert.extract.PdfOutline;

public final class HeaderFooter {

    private static final float ZONE = 0.13f;
    // A page this crowded at its edges has no running lines worth sampling.
    private static final int MAX_ZONE_LINES = 1000;
    private static final Pattern MARK_TEXT = Pattern.compile("[0-9*]{1,3}");
    private static final float MIN_SHARE = 0.4f;
    private static final Pattern DIGITS = Pattern.compile("[0-9]+");
    private static final Pattern ROMAN_ONLY = Pattern.compile("(?i)^[-– ]*[ivxlc]{1,6}[-– ]*$");
    private static final Pattern FIRST_PAGE_NUMBER =
            Pattern.compile("(?i)^(page|p\\.|pg\\.?)?\\s*[-\\u2013\\u2014(]?\\s*1\\s*[-\\u2013\\u2014)]?(\\s*(of|/)\\s*1)?$");
    private static final float NUMBER_GAP_LINES = 2f;
    private static final float SLIDE_TITLE_SIZE = 1.2f;

    private final Map<String, RunningLine> candidates = new HashMap<>();
    private final Map<String, List<float[]>> anchors = new HashMap<>();
    private final Set<Integer> sampledPages = new HashSet<>();
    private final Map<Integer, List<Seen>> seen = new HashMap<>();

    private record Seen(String signature, float top, float bottom, Line line) {}
    private final List<RunningLine> accepted = new ArrayList<>();
    private final Set<String> furniture = new HashSet<>();
    // Page+text keys of outline entries: a line the outline names is a heading on that page,
    // even when it sits in the top zone or repeats like a running head, so it is never furniture.
    private Set<String> outlined = Set.of();
    private final Map<Integer, Integer> numberOffsets = new HashMap<>();
    private final Map<Integer, int[]> numberZones = new HashMap<>();
    private Boolean numbersOnTop;
    private Integer pageNumberOffset;
    private int pageCount;
    private int landscapePages;

    void addPage(PageData page, List<Line> segments) {
        float h = page.height();
        int inZones = 0;
        for (Line seg : segments) {
            inZones += seg.bottom < h * ZONE || seg.top > h * (1 - ZONE) ? 1 : 0;
        }
        if (inZones > MAX_ZONE_LINES) {
            return;
        }
        sampledPages.add(page.index());
        landscapePages += page.width() > page.height() ? 1 : 0;
        List<Seen> onPage = seen.computeIfAbsent(page.index(), k -> new ArrayList<>());
        for (int i = 0; i < segments.size(); i++) {
            Polls.check(i);
            Line seg = segments.get(i);
            boolean top = seg.bottom < h * ZONE;
            boolean bottom = seg.top > h * (1 - ZONE);
            if (!top && !bottom || marksText(seg, segments) || isOutline(page.index(), seg)) {
                onPage.add(new Seen(null, seg.top, seg.bottom, seg));
                continue;
            }
            String sig = signature(seg, top, page.width());
            onPage.add(new Seen(sig, seg.top, seg.bottom, seg));
            RunningLine r = candidates.computeIfAbsent(sig, k -> new RunningLine(k, top, seg.baseline));
            if (r.occurrences.putIfAbsent(page.index(), seg) == null && buried(seg, top, segments)) {
                r.buried++;
            }
            for (int n : PageNumbers.in(seg)) {
                numberOffsets.merge(n - page.index(), 1, Integer::sum);
                numberZones.computeIfAbsent(n - page.index(), k -> new int[2])[top ? 0 : 1]++;
            }
        }
    }

    void outlined(List<PdfOutline.Entry> entries) {
        if (entries == null || entries.isEmpty()) {
            outlined = Set.of();
            return;
        }
        Set<String> keys = new HashSet<>();
        for (PdfOutline.Entry entry : entries) {
            keys.addAll(PdfOutline.keys(entry));
        }
        outlined = keys;
    }

    private boolean isOutline(int page, Line seg) {
        if (outlined.isEmpty()) {
            return false;
        }
        for (String key : PdfOutline.queryKeys(page, seg.text())) {
            if (outlined.contains(key)) {
                return true;
            }
        }
        return false;
    }

    private static boolean marksText(Line seg, List<Line> segments) {
        if (seg.words.size() != 1 || !MARK_TEXT.matcher(seg.text().strip()).matches()) {
            return false;
        }
        for (Line o : segments) {
            if (o != seg && o.size > seg.size * 1.2f && o.x >= seg.right && o.x - seg.right < 1.5f * o.size
                    && o.baseline > seg.baseline && o.baseline - seg.baseline < 0.6f * o.size) {
                return true;
            }
        }
        return false;
    }

    // Three lines past it bury a line; stopping there keeps a crowded zone linear.
    private static boolean buried(Line seg, boolean top, List<Line> segments) {
        int n = 0;
        for (Line o : segments) {
            if (o == seg || Math.abs(o.baseline - seg.baseline) < 2f) {
                continue;
            }
            float mid = (o.top + o.bottom) / 2f;
            if ((top ? mid < seg.bottom : mid > seg.top) && ++n >= 3) {
                return true;
            }
        }
        return false;
    }

    void finish(int pageCount) {
        decide(pageCount);
        candidates.clear();
        seen.clear();
    }

    private void decide(int pageCount) {
        this.pageCount = pageCount;
        int sampled = sampledPages.size();
        if (sampled == 1 && pageCount == 1) {
            acceptLonePageNumbers();
            return;
        }
        if (sampled < 2) {
            return;
        }
        int needed = Math.max(2, (int) Math.ceil(sampled * MIN_SHARE));
        long evenSampled = sampledPages.stream().filter(p -> p % 2 == 0).count();
        boolean sparse = sampled * 2 < pageCount;
        Map<String, Set<Integer>> sightings = new HashMap<>();
        for (RunningLine r : candidates.values()) {
            sightings.computeIfAbsent(unplaced(r.signature), k -> new HashSet<>()).addAll(r.pages());
        }
        float body = medianSize();
        for (RunningLine r : candidates.values()) {
            if (titleSized(r, body, landscapePages * 2 > sampled)) {
                continue;
            }
            long even = r.occurrences.keySet().stream().filter(p -> p % 2 == 0).count();
            long odd = r.occurrences.size() - even;
            long ofParity = even == 0 ? sampled - evenSampled : odd == 0 ? evenSampled : sampled;
            int neededHere = Math.max(2, (int) Math.ceil(ofParity * MIN_SHARE));
            boolean buried = r.buried * 2 > r.occurrences.size();
            if (!buried && r.occurrences.size() >= Math.min(needed, neededHere)) {
                r.resolveNumbers(pageCount);
                accepted.add(r);
            } else {
                int seen = sightings.get(unplaced(r.signature)).size();
                boolean figure = buried && r.signature.split("\\|", 4)[3].chars().noneMatch(Character::isLetter)
                        && r.occurrences.values().stream().map(Line::text).distinct().count() > 1;
                if (!figure && (seen >= 3 || seen == 2 && (sparse || r.signature.contains("#")))) {
                    furniture.add(r.signature);
                }
            }
        }
        dropInconsistent(true);
        dropInconsistent(false);
        dropOverlapped();
        if (sampled >= 4) {
            numberOffsets.entrySet().stream().max(Map.Entry.comparingByValue())
                    .filter(e -> e.getValue() >= Math.max(3, 0.3f * sampled))
                    .ifPresent(e -> {
                        pageNumberOffset = e.getKey();
                        int[] z = numberZones.get(e.getKey());
                        numbersOnTop = z[0] >= 3 * z[1] ? Boolean.TRUE : z[1] >= 3 * z[0] ? Boolean.FALSE : null;
                    });
        }
    }

    // On slides a repeated line at the top above body size is the slide title, not a running head.
    private static boolean titleSized(RunningLine r, float body, boolean slides) {
        return slides && r.top && body > 0 && r.occurrences.values().stream().allMatch(l -> l.size > SLIDE_TITLE_SIZE * body);
    }

    private float medianSize() {
        java.util.TreeMap<Float, Integer> chars = new java.util.TreeMap<>();
        int total = 0;
        for (List<Seen> page : seen.values()) {
            for (Seen s : page) {
                int n = s.line().text().length();
                chars.merge(Math.round(s.line().size * 2f) / 2f, n, Integer::sum);
                total += n;
            }
        }
        int half = total / 2;
        for (Map.Entry<Float, Integer> e : chars.entrySet()) {
            half -= e.getValue();
            if (half < 0) {
                return e.getKey();
            }
        }
        return 0f;
    }

    private void acceptLonePageNumbers() {
        List<Seen> page = seen.getOrDefault(0, List.of());
        for (RunningLine r : candidates.values()) {
            Line line = r.occurrences.get(0);
            if (line == null || r.buried > 0 || !FIRST_PAGE_NUMBER.matcher(line.text().strip()).matches()
                    || !standsApart(line, r.top, page)) {
                continue;
            }
            r.resolveLonePage();
            accepted.add(r);
        }
    }

    private static boolean standsApart(Line line, boolean top, List<Seen> page) {
        float gap = Float.MAX_VALUE;
        for (Seen s : page) {
            if (s.line() == line) {
                continue;
            }
            if (s.top() < line.bottom && s.bottom() > line.top) {
                return false;
            }
            gap = Math.min(gap, top ? s.top() - line.bottom : line.top - s.bottom());
        }
        return gap >= NUMBER_GAP_LINES * line.size;
    }

    private void dropInconsistent(boolean top) {
        Set<Integer> covered = new HashSet<>();
        Set<Integer> other = new HashSet<>();
        for (RunningLine r : accepted) {
            if (r.top == top) {
                covered.addAll(r.pages());
            }
        }
        for (RunningLine r : candidates.values()) {
            if (r.top == top && furniture.contains(r.signature)) {
                other.addAll(r.pages());
            }
        }
        other.removeAll(covered);
        if (covered.isEmpty() || other.size() <= 0.15f * covered.size()) {
            return;
        }
        for (RunningLine r : List.copyOf(accepted)) {
            if (r.top == top) {
                accepted.remove(r);
                furniture.add(r.signature);
            }
        }
    }

    public List<Line> furniture(PageData page, List<Line> segments) {
        float h = page.height();
        List<Line> out = new ArrayList<>();
        List<Float> numberRows = new ArrayList<>();
        for (Line seg : segments) {
            boolean top = seg.bottom < h * ZONE;
            if (!top && seg.top <= h * (1 - ZONE) || marksText(seg, segments) || isOutline(page.index(), seg)) {
                continue;
            }
            if (carriesPageNumber(seg, page.index()) && (numbersOnTop == null || numbersOnTop == top)) {
                numberRows.add(seg.baseline);
                out.add(seg);
            } else if (furniture.contains(signature(seg, top, page.width()))) {
                out.add(seg);
            }
        }
        for (Line seg : segments) {
            if (!out.contains(seg) && !isOutline(page.index(), seg)
                    && numberRows.stream().anyMatch(b -> Math.abs(b - seg.baseline) < 2f)) {
                out.add(seg);
            }
        }
        return out;
    }

    private boolean carriesPageNumber(Line seg, int pageIndex) {
        return pageNumberOffset != null && PageNumbers.in(seg).contains(pageIndex + pageNumberOffset);
    }

    public List<RunningLine> headers() {
        return accepted.stream().filter(r -> r.top).toList();
    }

    public List<RunningLine> footers() {
        return accepted.stream().filter(r -> !r.top).toList();
    }

    public boolean any() {
        return !accepted.isEmpty();
    }

    private void dropOverlapped() {
        Set<String> running = new HashSet<>();
        accepted.forEach(r -> running.add(r.signature));
        for (RunningLine r : List.copyOf(accepted)) {
            float edge = r.top ? -Float.MAX_VALUE : Float.MAX_VALUE;
            for (Line line : r.occurrences.values()) {
                edge = r.top ? Math.max(edge, line.bottom) : Math.min(edge, line.top);
            }
            boolean overlapped = false;
            for (List<Seen> page : seen.values()) {
                for (Seen s : page) {
                    if (s.signature() == null || !running.contains(s.signature())) {
                        overlapped |= r.top ? s.top() < edge - 1 : s.bottom() > edge + 1;
                    }
                }
            }
            if (overlapped) {
                accepted.remove(r);
                furniture.add(r.signature);
            }
        }
    }

    public boolean firstPageDiffers() {
        if (accepted.isEmpty() || !sampledPages.contains(0)) {
            return false;
        }
        for (RunningLine r : accepted) {
            if (r.onPage(0)) {
                return false;
            }
        }
        return true;
    }

    public RunningLine match(PageData page, Line seg) {
        if (isOutline(page.index(), seg)) {
            return null;
        }
        return match(page.width(), page.height(), seg);
    }

    RunningLine match(float w, float h, Line seg) {
        if (accepted.isEmpty()) {
            return null;
        }
        boolean top = seg.bottom < h * ZONE;
        boolean bottom = seg.top > h * (1 - ZONE);
        if (!top && !bottom) {
            return null;
        }
        String sig = signature(seg, top, w);
        for (RunningLine r : accepted) {
            if (r.signature.equals(sig)) {
                return r;
            }
        }
        return null;
    }

    private static String unplaced(String signature) {
        String[] parts = signature.split("\\|", 4);
        return parts[0] + "|" + parts[1] + "|" + parts[3];
    }

    private String signature(Line seg, boolean top, float pageWidth) {
        String text = seg.text().strip().toLowerCase(Locale.ROOT);
        if (ROMAN_ONLY.matcher(text).matches()) {
            text = text.replaceAll("(?i)[ivxlc]+", "#");
        }
        text = DIGITS.matcher(text).replaceAll("#").replaceAll("\\s+", " ");
        float slotWidth = pageWidth / 12f;
        float[] at = anchor((top ? "H|" : "F|") + text, seg.baseline, seg.centre(), slotWidth);
        int y = Math.round(at[0] / 4f);
        int slot = Math.round(at[1] / slotWidth);
        return (top ? "H|" : "F|") + y + "|" + slot + "|" + text;
    }

    private float[] anchor(String key, float baseline, float centre, float slotWidth) {
        if (!key.chars().anyMatch(Character::isLetter)) {
            return new float[] {baseline, centre};
        }
        List<float[]> places = anchors.computeIfAbsent(key, k -> new ArrayList<>());
        for (float[] a : places) {
            if (Math.abs(a[0] - baseline) <= 2f && Math.abs(a[1] - centre) <= slotWidth / 2f) {
                return a;
            }
        }
        float[] a = {baseline, centre};
        places.add(a);
        return a;
    }
}

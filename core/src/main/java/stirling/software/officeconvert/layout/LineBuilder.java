package stirling.software.officeconvert.layout;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

import stirling.software.officeconvert.extract.Glyph;

public final class LineBuilder {

    private static final float SEGMENT_GAP_EM = 0.9f;
    private static final float MAX_TRACKING_EM = 1.5f;

    private static final Comparator<Line> BY_BASELINE_THEN_X = (a, b) -> {
        int c = Double.compare(a.baseline, b.baseline);
        return c != 0 ? c : Double.compare(a.x, b.x);
    };

    private static final Comparator<Glyph> BY_X = (a, b) -> Double.compare(a.x, b.x);

    private LineBuilder() {}

    public static List<Line> build(List<Glyph> glyphs) {
        List<Glyph> ink = new ArrayList<>(glyphs.size());
        List<Glyph> spaces = new ArrayList<>();
        for (Glyph g : glyphs) {
            (g.isSpace() ? spaces : ink).add(g);
        }
        if (ink.isEmpty()) {
            return List.of();
        }
        List<Line> segments = new ArrayList<>();
        for (GlyphRows.Row row : GlyphRows.of(ink, spaces)) {
            segments.addAll(segment(row));
        }
        segments.sort(BY_BASELINE_THEN_X);
        return segments;
    }

    private static List<Line> segment(GlyphRows.Row row) {
        float tracking = trackingOf(row.glyphs);
        List<Word> words = words(row, tracking);
        if (words.isEmpty()) {
            return List.of();
        }
        float drawnSpace = medianSpace(row.spaces);
        List<Line> out = new ArrayList<>();
        int start = 0;
        for (int i = 1; i < words.size(); i++) {
            Word prev = words.get(i - 1);
            Word w = words.get(i);
            float size = Math.min(prev.size(), w.size());
            float gap = w.x - prev.right;
            if (gap > SEGMENT_GAP_EM * size + tracking && !isLeaderRun(words, start, i)) {
                out.add(toLine(words.subList(start, i)));
                start = i;
            }
        }
        out.add(toLine(words.subList(start, words.size())));
        for (Line l : out) {
            l.drawnSpace = drawnSpace;
        }
        return out;
    }

    private static float medianSpace(List<Glyph> spaces) {
        if (spaces.isEmpty()) {
            return Float.NaN;
        }
        float[] w = new float[spaces.size()];
        for (int i = 0; i < w.length; i++) {
            w[i] = spaces.get(i).width;
        }
        Arrays.sort(w);
        float m = w[w.length / 2];
        return m > 0.5f ? m : Float.NaN;
    }

    private static boolean isLeaderRun(List<Word> words, int start, int i) {
        return Leaders.isLeader(words.get(i - 1).text) || Leaders.isLeader(words.get(i).text);
    }

    // A separator-less gap wider than the word threshold is letter tracking, not a word
    // break, when the gaps beside it are themselves wide and of a similar size: TJ/Tc
    // spacing inside a word, or a whole letterspaced word too short for a row-wide
    // tracking estimate. A word gap at the edge of such a run still breaks, because the
    // gap on its other side is an ordinary intra-word gap. Real space glyphs always break.
    private static final float TRACK_SIMILARITY = 0.6f;

    private static List<Word> words(GlyphRows.Row row, float tracking) {
        List<Glyph> glyphs = row.glyphs;
        List<Glyph> spaces = row.spaces;
        spaces.sort(BY_X);
        int n = glyphs.size();
        float[] gap = new float[n];
        float[] size = new float[n];
        float[] baseThreshold = new float[n];
        float[] trackedThreshold = new float[n];
        boolean[] spaceBetween = new boolean[n];
        int si = 0;
        for (int i = 1; i < n; i++) {
            Glyph prev = glyphs.get(i - 1);
            Glyph g = glyphs.get(i);
            while (si < spaces.size() && spaces.get(si).x < g.x - 0.1f) {
                Glyph sp = spaces.get(si++);
                if (sp.x >= prev.x + prev.width * 0.5f) {
                    spaceBetween[i] = true;
                }
            }
            gap[i] = g.x - prev.right();
            size[i] = Math.max(Math.min(prev.size, g.size), 1f);
            baseThreshold[i] = threshold(prev, g, gap[i], 0f);
            trackedThreshold[i] = threshold(prev, g, gap[i], tracking);
        }
        List<Word> words = new ArrayList<>();
        List<Glyph> current = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            if (i > 0 && splitAt(i, glyphs, gap, size, baseThreshold, trackedThreshold, spaceBetween, tracking)) {
                words.add(new Word(current));
                current = new ArrayList<>();
            }
            current.add(glyphs.get(i));
        }
        if (!current.isEmpty()) {
            words.add(new Word(current));
        }
        return words;
    }

    private static float threshold(Glyph prev, Glyph g, float gap, float tracking) {
        float size = Math.max(Math.min(prev.size, g.size), 1f);
        float threshold = Math.max(0.1f * size, 0.4f * Math.min(prev.spaceWidth, g.spaceWidth));
        threshold = Math.max(threshold, tracking + 0.1f * size);
        if (prev.vertAlign != g.vertAlign && gap > 0.05f * size) {
            threshold = Math.min(threshold, 0.18f * size);
        }
        if (ideographic(prev) != ideographic(g)) {
            threshold = Math.max(threshold, 0.3f * size);
        }
        return threshold;
    }

    private static boolean splitAt(int i, List<Glyph> glyphs, float[] gap, float[] size, float[] baseThreshold,
            float[] trackedThreshold, boolean[] spaceBetween, float tracking) {
        if (spaceBetween[i]) {
            return gap[i] > -0.05f * size[i];
        }
        if (gap[i] <= baseThreshold[i]) {
            return false;
        }
        return !trackingGap(i, glyphs, gap, size, baseThreshold, trackedThreshold, tracking);
    }

    private static boolean trackingGap(int i, List<Glyph> glyphs, float[] gap, float[] size, float[] baseThreshold,
            float[] trackedThreshold, float tracking) {
        // Gaps between symbols, punctuation or leader dots are word or token breaks, not
        // tracking: a run of single-character tokens ("x + y = 10", dot leaders) has the
        // same uniform wide gaps as a letterspaced word, but only letters and digits glue.
        if (!wordGlyph(glyphs.get(i - 1)) || !wordGlyph(glyphs.get(i))) {
            return false;
        }
        if (gap[i] > MAX_TRACKING_EM * size[i]) {
            return false;
        }
        int n = gap.length;
        boolean hasLeft = i >= 2;
        boolean hasRight = i + 1 < n;
        boolean leftLarge = hasLeft && gap[i - 1] > baseThreshold[i - 1];
        boolean rightLarge = hasRight && gap[i + 1] > baseThreshold[i + 1];
        boolean leftSimilar = leftLarge && gap[i - 1] >= TRACK_SIMILARITY * gap[i]
                && gap[i - 1] <= MAX_TRACKING_EM * size[i - 1];
        boolean rightSimilar = rightLarge && gap[i + 1] >= TRACK_SIMILARITY * gap[i]
                && gap[i + 1] <= MAX_TRACKING_EM * size[i + 1];
        boolean neighbour;
        if (!hasLeft && !hasRight) {
            neighbour = false;
        } else if (!hasLeft) {
            neighbour = rightSimilar;
        } else if (!hasRight) {
            neighbour = leftSimilar;
        } else {
            neighbour = leftLarge && rightLarge && (leftSimilar || rightSimilar);
        }
        if (neighbour) {
            return true;
        }
        // Row-wide tracking keeps irregular tracked gaps whole, but not a word gap at the
        // edge of a tracked run, whose ordinary neighbour on one side gives it away.
        return tracking > 0 && gap[i] <= trackedThreshold[i]
                && (!hasLeft || !hasRight || leftLarge && rightLarge);
    }

    private static boolean wordGlyph(Glyph glyph) {
        return !glyph.text.isEmpty() && Character.isLetterOrDigit(glyph.text.codePointAt(0));
    }

    private static boolean ideographic(Glyph g) {
        if (g.text.isEmpty() || g.text.charAt(0) < 0x1100) {
            return false;
        }
        Character.UnicodeScript script = Character.UnicodeScript.of(g.text.codePointAt(0));
        return script == Character.UnicodeScript.HAN || script == Character.UnicodeScript.HIRAGANA
                || script == Character.UnicodeScript.KATAKANA || script == Character.UnicodeScript.HANGUL;
    }

    private static float trackingOf(List<Glyph> glyphs) {
        if (glyphs.size() < 8) {
            return 0f;
        }
        float[] all = new float[glyphs.size() - 1];
        int n = 0;
        for (int i = 1; i < glyphs.size(); i++) {
            if (glyphs.get(i).icon != null || glyphs.get(i - 1).icon != null) {
                continue;
            }
            if (!Leaders.isLeader(glyphs.get(i).text) || !Leaders.isLeader(glyphs.get(i - 1).text)) {
                all[n++] = glyphs.get(i).x - glyphs.get(i - 1).right();
            }
        }
        if (n < 7) {
            return 0f;
        }
        float[] gaps = Arrays.copyOf(all, n);
        // Lower third, not median: in rows of two-letter cells half the gaps are word gaps.
        float tracking = select(gaps, gaps.length / 3);
        // Gaps wider than an em and a half are cell or word gaps between single characters, not letter spacing.
        float size = glyphs.getFirst().size;
        return tracking > 0.05f * size && tracking < MAX_TRACKING_EM * size ? tracking : 0f;
    }

    static float select(float[] a, int k) {
        int lo = 0;
        int hi = a.length - 1;
        int budget = 2 * (32 - Integer.numberOfLeadingZeros(a.length));
        while (lo < hi) {
            if (budget-- == 0) {
                Arrays.sort(a, lo, hi + 1);
                return a[k];
            }
            float pivot = middle(a[lo], a[(lo + hi) >>> 1], a[hi]);
            int lt = lo;
            int i = lo;
            int gt = hi;
            while (i <= gt) {
                int c = Float.compare(a[i], pivot);
                if (c < 0) {
                    swap(a, lt++, i++);
                } else if (c > 0) {
                    swap(a, i, gt--);
                } else {
                    i++;
                }
            }
            if (k < lt) {
                hi = lt - 1;
            } else if (k > gt) {
                lo = gt + 1;
            } else {
                return a[k];
            }
        }
        return a[k];
    }

    private static float middle(float x, float y, float z) {
        if (Float.compare(x, y) > 0) {
            float t = x;
            x = y;
            y = t;
        }
        return Float.compare(y, z) <= 0 ? y : Float.compare(x, z) >= 0 ? x : z;
    }

    private static void swap(float[] a, int i, int j) {
        float t = a[i];
        a[i] = a[j];
        a[j] = t;
    }

    private static Line toLine(List<Word> words) {
        List<Word> ws = new ArrayList<>(words);
        byte[] gaps = new byte[ws.size()];
        return new Line(ws, gaps);
    }

    public static Line join(List<Line> segments) {
        if (segments.size() == 1) {
            return Leaders.classifyLeaders(segments.getFirst());
        }
        List<Line> sorted = new ArrayList<>(segments);
        sorted.sort(Comparator.comparingDouble(l -> l.x));
        List<Word> words = new ArrayList<>();
        List<Byte> gaps = new ArrayList<>();
        for (Line seg : sorted) {
            for (int i = 0; i < seg.words.size(); i++) {
                Word w = seg.words.get(i);
                if (words.isEmpty()) {
                    gaps.add(Line.SPACE);
                } else if (i == 0) {
                    Word prev = words.getLast();
                    float size = Math.max(prev.size(), w.size());
                    gaps.add(w.x - prev.right > Leaders.TAB_GAP_EM * size ? Line.TAB : Line.SPACE);
                } else {
                    gaps.add(seg.gaps[i]);
                }
                words.add(w);
            }
        }
        byte[] g = new byte[gaps.size()];
        for (int i = 0; i < g.length; i++) {
            g[i] = gaps.get(i);
        }
        Line joined = new Line(words, g);
        joined.drawnSpace = sorted.getFirst().drawnSpace;
        return Leaders.classifyLeaders(joined);
    }
}

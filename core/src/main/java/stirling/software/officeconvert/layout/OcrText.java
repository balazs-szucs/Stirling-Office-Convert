package stirling.software.officeconvert.layout;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import stirling.software.officeconvert.extract.Glyph;
import stirling.software.officeconvert.extract.PageData;

public final class OcrText {

    private OcrText() {}

    // Confidence at or below this is garbage-class OCR (consonant salad,
    // repeated-letter filler, one mega-token). It only loses when a visible
    // alternative exists, so hidden-only pages keep whatever layer they have.
    private static final double GARBAGE_MAX = 0.30;

    // Samples too short to judge, non-Latin scripts, and digit-heavy code
    // layers score here: never dropped on statistics alone.
    private static final double NEUTRAL = 0.55;

    private static final String VOWELS = "aeiouàáâäæèéêëìíîïòóôöœùúûüýÿ";

    public static boolean dominates(PageData page) {
        if (page.glyphs().isEmpty()) {
            return !page.hidden().isEmpty();
        }
        int hidden = printing(page.hidden());
        return hidden > 0 && hidden > 4 * printing(page.glyphs());
    }

    public static List<Glyph> pageGlyphs(PageData page) {
        if (!dominates(page)) {
            return page.glyphs();
        }
        List<Glyph> hidden = glyphs(page.hidden());
        if (!page.glyphs().isEmpty() && isGarbage(hidden, page.glyphs())) {
            return page.glyphs();
        }
        List<Glyph> out = new ArrayList<>(hidden);
        Grid grid = new Grid(hidden);
        for (Glyph g : page.glyphs()) {
            if (!grid.covers(g.centreX(), g.baseline - g.size * 0.35f)) {
                out.add(g);
            }
        }
        return out;
    }

    private static boolean isGarbage(List<Glyph> hidden, List<Glyph> visible) {
        double hiddenConfidence = confidence(hidden);
        return hiddenConfidence < GARBAGE_MAX && hiddenConfidence < confidence(visible);
    }

    /**
     * Coherence confidence in [0,1] for one text layer: vowel share against
     * the usual ~0.4 for Latin prose, penalised for a dominant repeated
     * letter and for single mega-tokens. Misspellings barely move it (that
     * needs a dictionary); consonant-salad and filler layers score near 0.
     * Short samples, non-Latin-majority text, and digit-heavy layers return
     * {@link #NEUTRAL} because the statistics cannot judge them.
     */
    public static double confidence(List<Glyph> glyphs) {
        int letters = 0;
        int latin = 0;
        int vowels = 0;
        int digits = 0;
        int tokens = 0;
        int token = 0;
        int maxToken = 0;
        Map<Character, Integer> frequency = new HashMap<>();
        for (Glyph glyph : glyphs) {
            String text = glyph.text;
            for (int i = 0; i < text.length(); i++) {
                char c = text.charAt(i);
                if (Character.isDigit(c)) {
                    digits++;
                    token = 0;
                    continue;
                }
                if (!Character.isLetter(c)) {
                    token = 0;
                    continue;
                }
                letters++;
                if (c >= 0x0250) {
                    token = 0;
                    continue;
                }
                latin++;
                if (token++ == 0) {
                    tokens++;
                }
                maxToken = Math.max(maxToken, token);
                char lower = Character.toLowerCase(c);
                if (VOWELS.indexOf(lower) >= 0) {
                    vowels++;
                }
                frequency.merge(lower, 1, Integer::sum);
            }
        }
        int nonLatin = letters - latin;
        int alnum = letters + digits;
        double digitShare = alnum == 0 ? 0 : (double) digits / alnum;
        if (latin < 8 || (double) nonLatin / Math.max(1, letters) >= 0.25 || digitShare >= 0.35) {
            return NEUTRAL;
        }
        double vowelShare = (double) vowels / latin;
        double score;
        if (vowelShare <= 0.15) {
            score = 0.05;
        } else if (vowelShare < 0.30) {
            score = 0.05 + (vowelShare - 0.15) / 0.15 * 0.55;
        } else if (vowelShare <= 0.48) {
            score = 0.60 + (vowelShare - 0.30) / 0.18 * 0.35;
        } else {
            score = Math.max(0.3, 0.95 - (vowelShare - 0.48) * 1.5);
        }
        int most = 0;
        for (int count : frequency.values()) {
            most = Math.max(most, count);
        }
        double mostShare = (double) most / latin;
        if (mostShare > 0.22) {
            score *= Math.max(0.4, 1 - (mostShare - 0.22) * 2);
        }
        if (maxToken > 15) {
            score *= 0.7;
        } else if (maxToken > 10 && tokens <= 2) {
            score *= 0.85;
        }
        return Math.max(0, Math.min(1, score));
    }

    private static final class Grid {

        private static final float CELL = 24f;
        private static final int MAX_CELLS = 64;

        private final Map<Long, List<Glyph>> cells = new HashMap<>();
        private final List<Glyph> large = new ArrayList<>();

        Grid(List<Glyph> glyphs) {
            for (Glyph h : glyphs) {
                if (h.isSpace()) {
                    continue;
                }
                long x0 = cell(h.x);
                long x1 = cell(h.right());
                long y0 = cell(h.top());
                long y1 = cell(h.bottom());
                long w = x1 - x0 + 1;
                long ht = y1 - y0 + 1;
                if (w <= 0 || ht <= 0 || w > MAX_CELLS || ht > MAX_CELLS || w * ht > MAX_CELLS) {
                    large.add(h);
                    continue;
                }
                for (long cx = x0; cx <= x1; cx++) {
                    for (long cy = y0; cy <= y1; cy++) {
                        cells.computeIfAbsent(cx << 32 ^ (cy & 0xFFFFFFFFL), k -> new ArrayList<>()).add(h);
                    }
                }
            }
        }

        private static long cell(float v) {
            return (long) Math.floor(v / CELL);
        }

        boolean covers(float x, float y) {
            List<Glyph> near = cells.get(cell(x) << 32 ^ (cell(y) & 0xFFFFFFFFL));
            return near != null && contains(near, x, y) || contains(large, x, y);
        }

        private static boolean contains(List<Glyph> glyphs, float x, float y) {
            for (Glyph h : glyphs) {
                if (x >= h.x && x <= h.right() && y >= h.top() && y <= h.bottom()) {
                    return true;
                }
            }
            return false;
        }
    }

    private static int printing(List<Glyph> glyphs) {
        int n = 0;
        for (Glyph g : glyphs) {
            n += g.isSpace() ? 0 : 1;
        }
        return n;
    }

    private record Placed(String text, float x, float baseline, float size) {}

    public static List<Glyph> glyphs(List<Glyph> hidden) {
        List<Glyph> out = new ArrayList<>(hidden.size());
        // Scanner/phone OCR layers often carry the same word twice at the
        // same place (paragraph box plus line box). Visible glyphs are
        // deduped in PageReader but hidden ones never were; the duplicates
        // flow into line building and can lose or double the word downstream.
        // Drop exact re-emissions, keeping first occurrence and order.
        Set<Placed> seen = new HashSet<>();
        for (Glyph g : hidden) {
            if ((g.isSpace() || g.width >= 0.12f * g.size) && seen.add(new Placed(g.text, g.x, g.baseline, g.size))) {
                out.add(g);
            }
        }
        return out;
    }
}

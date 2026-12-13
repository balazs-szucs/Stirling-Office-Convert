package stirling.software.officeconvert.topdf.html;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import stirling.software.officeconvert.model.Inline;
import stirling.software.officeconvert.topdf.font.FontFace;
import stirling.software.officeconvert.topdf.font.FontLibrary;
import stirling.software.officeconvert.topdf.font.FontRun;

final class Glyphs {

    private static final String SAMPLE = "The quick brown fox jumps over the lazy dog 0123456789";

    private static final ThreadLocal<FontLibrary> FONTS = new ThreadLocal<>();

    private static final ThreadLocal<Map<String, Float>> FACTORS = ThreadLocal.withInitial(HashMap::new);

    private Glyphs() {}

    static void fonts(FontLibrary fonts) {
        FONTS.set(fonts);
        FACTORS.get().clear();
    }

    static void clearFonts() {
        FONTS.remove();
        FACTORS.remove();
    }

    static float factor(String family, boolean bold) {
        FontLibrary fonts = FONTS.get();
        if (fonts == null || family == null) {
            return 1f;
        }
        return FACTORS.get().computeIfAbsent(family + (bold ? "|b" : "|r"), k -> {
            FontFace face = fonts.find(family, bold, false);
            if (face == null || face.unitsPerEm() <= 0) {
                return 1f;
            }
            float actual = 0;
            float guessed = 0;
            for (int i = 0; i < SAMPLE.length(); i++) {
                int cp = SAMPLE.charAt(i);
                actual += face.advance(cp) / (float) face.unitsPerEm();
                guessed += cp == ' ' ? 0.25f : advance(cp) * (bold ? 1.08f : 1f);
            }
            float f = guessed <= 0 ? 1f : actual / guessed;
            return Float.isFinite(f) ? Math.max(0.8f, Math.min(1.35f, f)) : 1f;
        });
    }

    static float estimate(String text, float size, String family, boolean bold) {
        return Math.max(estimate(text, size) * Math.max(1f, factor(family, bold)),
                measured(text, size, family, bold, false));
    }

    static float word(String word, float size, boolean bold, String family) {
        float estimate = word(word, size, bold) * Math.max(1f, factor(family, bold));
        FontLibrary fonts = FONTS.get();
        FontFace face = fonts == null ? null : fonts.find(family, bold, false);
        if (face == null) {
            return estimate;
        }
        float widest = 0;
        float run = 0;
        for (int i = 0; i < word.length();) {
            int cp = word.codePointAt(i);
            i += Character.charCount(cp);
            // A codepoint this face lacks is drawn by its fallback, so it is measured there, not at the
            // missing-glyph advance (nothing, for most marks and symbols)
            FontFace used = face.covers(cp) ? face : fonts.fallback(cp, face);
            float width = (used == null ? face : used).advance(cp, size);
            if (wide(cp)) {
                widest = Math.max(widest, Math.max(run, width));
                run = 0;
            } else {
                run += width;
            }
        }
        return Math.max(estimate, Math.max(widest, run) + 1f);
    }

    static float lineHeight(float size, String family, boolean bold, boolean italic) {
        FontLibrary fonts = FONTS.get();
        FontFace face = fonts == null || family == null ? null : fonts.find(family, bold, italic);
        if (face == null) {
            return 0;
        }
        var metrics = face.metrics();
        float height;
        if (metrics.useTypoMetrics() && metrics.typoAscender() - metrics.typoDescender() > 0) {
            height = metrics.typoLineHeight(size);
        } else if (metrics.winAscent() + metrics.winDescent() > 0) {
            height = metrics.gdiLineHeight(size);
        } else {
            height = metrics.hheaLineHeight(size);
        }
        return face.eastAsian() ? height * 1.15f : height;
    }

    static float drawn(int cp, float size, String family, boolean bold, boolean italic) {
        FontLibrary fonts = FONTS.get();
        FontFace face = fonts == null || family == null ? null : fonts.find(family, bold, italic);
        FontFace used = face == null || face.covers(cp) ? face : fonts.fallback(cp, face);
        return used == null ? 0 : used.width(Character.toString(cp), size);
    }

    static float measured(String text, float size, String family, boolean bold, boolean italic) {
        FontLibrary fonts = FONTS.get();
        FontFace face = fonts == null || family == null ? null : fonts.find(family, bold, italic);
        if (face == null) {
            return 0;
        }
        // As drawn: runs the primary face cannot show are measured in the fallback that shows them,
        // the same splitting FontLibrary.runs applies when the text is painted
        float width = 0;
        for (FontRun run : fonts.runs(text, face)) {
            width += run.face().width(run.text(), size);
        }
        return width;
    }

    /**
     * Splits a text run at codepoints the run's own face lacks, giving each part the next family of the
     * element's CSS font stack that has it. Text no family in the stack has keeps the run's face, for the
     * drawing stage to box and report. One piece, unchanged, when the run's face covers the text or no
     * stack is known.
     */
    static List<Inline.Text> split(Inline.Text t, List<String> stack) {
        FontLibrary fonts = FONTS.get();
        String primary = t.style().font();
        if (fonts == null || primary == null || stack == null || stack.size() < 2) {
            return List.of(t);
        }
        boolean bold = t.style().bold();
        boolean italic = t.style().italic();
        FontFace primaryFace = fonts.find(primary, bold, italic);
        Map<String, FontFace> exact = new HashMap<>();
        List<Inline.Text> out = new ArrayList<>();
        String current = primary;
        FontFace currentFace = primaryFace;
        int start = 0;
        String text = t.text();
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            String family = primary;
            FontFace face = primaryFace;
            if (!covers(primaryFace, cp)) {
                if (currentFace != null && (mark(cp) || !current.equals(primary) && common(cp))
                        && currentFace.covers(cp)) {
                    family = current;
                    face = currentFace;
                } else {
                    for (String candidate : stack) {
                        if (candidate.equals(primary)) {
                            continue;
                        }
                        FontFace f = exact.computeIfAbsent(candidate,
                                k -> fonts.exact(k, bold, italic));
                        if (f != null && f.covers(cp)) {
                            family = candidate;
                            face = f;
                            break;
                        }
                    }
                }
            }
            if (!family.equals(current)) {
                if (i > start) {
                    out.add(new Inline.Text(text.substring(start, i), t.style().withFont(current), t.link(),
                            t.anchorPage()));
                }
                start = i;
                current = family;
                currentFace = face;
            }
            i += Character.charCount(cp);
        }
        if (out.isEmpty() && current.equals(primary)) {
            return List.of(t);
        }
        out.add(new Inline.Text(text.substring(start), t.style().withFont(current), t.link(), t.anchorPage()));
        return out;
    }

    private static boolean covers(FontFace face, int cp) {
        return face.covers(cp) || ignorable(cp) || cp == FontFace.SOFT_HYPHEN;
    }

    private static boolean ignorable(int cp) {
        return Character.getType(cp) == Character.FORMAT || Character.isISOControl(cp)
                || cp >= 0xFE00 && cp <= 0xFE0F || cp >= 0xE0100 && cp <= 0xE01EF;
    }

    private static boolean mark(int cp) {
        int type = Character.getType(cp);
        return type == Character.NON_SPACING_MARK || type == Character.COMBINING_SPACING_MARK
                || type == Character.ENCLOSING_MARK;
    }

    private static boolean common(int cp) {
        try {
            Character.UnicodeScript script = Character.UnicodeScript.of(cp);
            return script == Character.UnicodeScript.COMMON || script == Character.UnicodeScript.INHERITED;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    static float estimate(String text, float size) {
        float ems = 0;
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            ems += wide(cp) ? 1f : 0.5f;
            i += Character.charCount(cp);
        }
        return ems * size;
    }

    static float word(String word, float size, boolean bold) {
        float widest = 0;
        float run = 0;
        for (int i = 0; i < word.length(); ) {
            int cp = word.codePointAt(i);
            i += Character.charCount(cp);
            if (wide(cp)) {
                widest = Math.max(Math.max(widest, run), 1f);
                run = 0;
                continue;
            }
            run += advance(cp);
        }
        widest = Math.max(widest, run);
        return widest == 0 ? 0 : (widest * (bold ? 1.08f : 1f)) * size + 1f;
    }

    private static float advance(int cp) {
        if (cp >= '0' && cp <= '9') {
            return 0.56f;
        }
        if (cp == 'm' || cp == 'w' || cp == 'M' || cp == 'W') {
            return 0.9f;
        }
        if ("iljtfrI.,:;'!|".indexOf(cp) >= 0) {
            return 0.33f;
        }
        if (Character.isUpperCase(cp)) {
            return 0.7f;
        }
        return Character.isLetter(cp) ? 0.5f : 0.56f;
    }

    static boolean wide(int cp) {
        Character.UnicodeScript s = Character.UnicodeScript.of(cp);
        return s == Character.UnicodeScript.HAN || s == Character.UnicodeScript.HIRAGANA
                || s == Character.UnicodeScript.KATAKANA || s == Character.UnicodeScript.HANGUL
                || cp >= 0x3000 && cp <= 0x303F || cp >= 0xFF00 && cp <= 0xFF60;
    }
}

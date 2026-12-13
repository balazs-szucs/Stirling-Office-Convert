package stirling.software.officeconvert.topdf.html;

import java.util.HashMap;
import java.util.Map;

import stirling.software.officeconvert.topdf.font.FontFace;
import stirling.software.officeconvert.topdf.font.FontLibrary;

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
        return factor(family, bold, 100);
    }

    static float factor(String family, boolean bold, int stretch) {
        FontLibrary fonts = FONTS.get();
        if (fonts == null || family == null) {
            return 1f;
        }
        return FACTORS.get().computeIfAbsent(family + (bold ? "|b" : "|r") + "|" + stretch, k -> {
            FontFace face = fonts.find(family, bold, false, stretch);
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
        return estimate(text, size, family, bold, 100);
    }

    static float estimate(String text, float size, String family, boolean bold, int stretch) {
        return Math.max(estimate(text, size) * Math.max(1f, factor(family, bold, stretch))
                        * (stretch == 100 ? 1f : stretch / 100f),
                measured(text, size, family, bold, false, stretch));
    }

    static float word(String word, float size, boolean bold, String family) {
        return word(word, size, bold, family, 100);
    }

    static float word(String word, float size, boolean bold, String family, int stretch) {
        float estimate = word(word, size, bold) * Math.max(1f, factor(family, bold, stretch))
                * (stretch == 100 ? 1f : stretch / 100f);
        FontLibrary fonts = FONTS.get();
        FontFace face = fonts == null ? null : fonts.find(family, bold, false, stretch);
        if (face == null) {
            return estimate;
        }
        float widest = 0;
        float run = 0;
        for (int i = 0; i < word.length();) {
            int cp = word.codePointAt(i);
            i += Character.charCount(cp);
            float width = face.advance(cp, size) * stretchFactor(face, stretch);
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
        return drawn(cp, size, family, bold, italic, 100);
    }

    static float drawn(int cp, float size, String family, boolean bold, boolean italic, int stretch) {
        FontLibrary fonts = FONTS.get();
        FontFace face = fonts == null || family == null ? null : fonts.find(family, bold, italic, stretch);
        FontFace used = face == null || face.covers(cp) ? face : fonts.fallback(cp, face);
        return used == null ? 0 : used.width(Character.toString(cp), size) * stretchFactor(face, stretch);
    }

    static float measured(String text, float size, String family, boolean bold, boolean italic) {
        return measured(text, size, family, bold, italic, 100);
    }

    static float measured(String text, float size, String family, boolean bold, boolean italic, int stretch) {
        FontLibrary fonts = FONTS.get();
        FontFace face = fonts == null || family == null ? null : fonts.find(family, bold, italic, stretch);
        return face == null ? 0 : face.width(text, size) * stretchFactor(face, stretch);
    }

    // What is left of a stretch once the face found already carries part of it: a true condensed face needs no
    // scaling, a normal one drawn condensed or expanded is scaled by the whole stretch. 100 asks for nothing.
    private static float stretchFactor(FontFace face, int stretch) {
        if (stretch == 100 || face == null || face.widthPercent() <= 0) {
            return 1f;
        }
        float k = stretch / (float) face.widthPercent();
        return Math.max(0.1f, Math.min(4f, k));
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

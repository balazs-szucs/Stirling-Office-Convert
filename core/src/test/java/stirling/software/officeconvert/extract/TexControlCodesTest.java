package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import stirling.software.officeconvert.extract.GlyphCollector.RawGlyph;

class TexControlCodesTest {

    private static final FontInfo TEXT = new FontInfo("Times New Roman", false, false, true, false, false,
            "CMR10", false);
    private static final FontInfo MATH = new FontInfo("Cambria Math", false, false, false, false, false,
            "CMSY10", false);

    private static Glyph glyph(String text, float x, FontInfo font, int seq) {
        return new Glyph(text, x, 6, 100, 10, 7.5f, 2.5f, font, 0, seq, 3, false, false);
    }

    private static String ligature(int code) {
        return String.valueOf((char) ('\uF700' + code));
    }

    private static String resolve(FontInfo font, String... tokens) {
        List<RawGlyph> glyphs = new ArrayList<>();
        java.util.Set<Glyph> placeholders = new java.util.HashSet<>();
        float x = 0;
        for (String token : tokens) {
            Glyph g = glyph(token, x, font, glyphs.size());
            glyphs.add(new RawGlyph(g, 0, false, x, 100));
            if (token.length() == 1 && token.charAt(0) >= '\uF700') {
                placeholders.add(g);
            }
            x += token.equals(" ") ? 3 : 6;
        }
        TexControlCodes.resolve(glyphs, placeholders);
        StringBuilder out = new StringBuilder();
        for (RawGlyph r : glyphs) {
            out.append(r.glyph().text);
        }
        return out.toString();
    }

    @Test
    void standaloneLigaturesInTextFontsExpand() {
        // Specimen/alphabet lines: ligature glyphs with space neighbours only.
        assertEquals("ff fi fl ffi ffl", resolve(TEXT,
                ligature(0x0B), " ", ligature(0x0C), " ", ligature(0x0D), " ", ligature(0x0E), " ",
                ligature(0x0F)));
    }

    @Test
    void standaloneLigatureInMathFontKeepsBulletSlot() {
        assertEquals("•", resolve(MATH, ligature(0x0F)));
        assertEquals("", resolve(MATH, ligature(0x0C)));
    }

    @Test
    void wordInternalLigaturesStillExpand() {
        assertEquals("infinite", resolve(TEXT, "i", "n", ligature(0x0C), "n", "i", "t", "e"));
        assertEquals("infinite", resolve(MATH, "i", "n", ligature(0x0C), "n", "i", "t", "e"));
    }
}

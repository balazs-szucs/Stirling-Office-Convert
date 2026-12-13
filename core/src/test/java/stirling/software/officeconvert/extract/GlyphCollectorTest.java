package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.text.Normalizer;

import org.junit.jupiter.api.Test;

class GlyphCollectorTest {

    @Test
    void mapsWindows1252BytesPassedThroughAsC1Controls() {
        assertEquals("’", GlyphCollector.clean("\u0092"));
        assertEquals("“A”", GlyphCollector.clean("\u0093A\u0094"));
        assertEquals("–", GlyphCollector.clean("\u0096"));
    }

    @Test
    void dropsUndefinedAndControlCharacters() {
        assertNull(GlyphCollector.clean("\u0081"));
        assertEquals("a b", GlyphCollector.clean("a\tb"));
        assertNull(GlyphCollector.clean(""));
    }

    @Test
    void decomposesLigatures() {
        assertEquals("fi", GlyphCollector.clean("ﬁ"));
    }

    @Test
    void foldsCjkCompatibilityIdeographsToTheirUnifiedForms() {
        assertEquals("\u8C48", GlyphCollector.clean("\uF900"));
        assertEquals("\u8AAA", GlyphCollector.clean("\uF96F"));
        assertEquals("\u4FAE", GlyphCollector.clean("\uFA30"));
        assertEquals("x\u8C48y", GlyphCollector.clean("x\uF900y"));
        // Folds even when the rebuild path only runs because of a neighbour.
        assertEquals("fi\u8C48", GlyphCollector.clean("\uFB01\uF900"));
        // Compat-block characters with no decomposition are unified ideographs already.
        assertEquals("\uFA0E", GlyphCollector.clean("\uFA0E"));
    }

    @Test
    void everyCjkCompatibilityIdeographFoldsToItsNfkcFormWithoutExpanding() {
        for (int cp = 0xF900; cp <= 0xFAFF; cp++) {
            final int codePoint = cp;
            String folded = GlyphCollector.clean(String.valueOf((char) cp));
            assertEquals(Normalizer.normalize(String.valueOf((char) cp), Normalizer.Form.NFKC), folded,
                    () -> "U+%04X".formatted(codePoint));
            // One codepoint out: a few targets are supplementary-plane ideographs (a surrogate pair in UTF-16).
            assertEquals(1, folded.codePointCount(0, folded.length()), () -> "U+%04X".formatted(codePoint));
        }
    }

    @Test
    void keepsEnclosedAlphanumericsAsDrawn() {
        String enclosed = "\u2460\u24B6\u2474\u32B1\u3230";
        assertEquals(enclosed, GlyphCollector.clean(enclosed));
        assertEquals("fi\u2460", GlyphCollector.clean("\uFB01\u2460"));
    }

    @Test
    void keepsFullwidthAndHalfwidthFormsAsDrawn() {
        assertEquals("\uFF21\uFF11", GlyphCollector.clean("\uFF21\uFF11"));
        assertEquals("\uFF71", GlyphCollector.clean("\uFF71"));
        assertEquals("ff\uFF21\u8C48", GlyphCollector.clean("\uFB00\uFF21\uF900"));
    }
}

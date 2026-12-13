package stirling.software.officeconvert.topdf.font;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.topdf.pdf.TextStyle;

/**
 * Kerning for accented letters. In Liberation Sans (bundled-only Arial) Á and é
 * are composite glyphs (A/e plus an accent) with the base letter's advance, and
 * the kern table lists only the plain pairs: A-v, T-e, V-a. The accented pairs
 * must kern by those, not by nothing.
 */
class CompositeKerningTest {

    @TempDir
    Path dir;

    private FontFace face() throws Exception {
        FontFace face = FontLibrary.of(List.of(Files.createDirectories(dir.resolve("bundled-only"))))
                .find("Arial", false, false);
        assertEquals("Liberation Sans", face.family());
        return face;
    }

    @Test
    void accentedPairsKernByTheirBaseLetter() throws Exception {
        FontFace face = face();
        int[][] pairs = {
            {'A', 'v'},
            {'A', 'V'},
            {'T', 'e'},
            {'V', 'a'},
        };
        int[][] accented = {
            {'\u00C1', 'v'},
            {'\u00C1', 'V'},
            {'T', '\u00E9'},
            {'V', '\u00E1'},
        };
        for (int i = 0; i < pairs.length; i++) {
            int at = i;
            assertNotEquals(0, face.kerning(pairs[i][0], pairs[i][1]),
                    () -> "plain pair must kern: " + at);
            assertEquals(face.kerning(pairs[i][0], pairs[i][1]),
                    face.kerning(accented[i][0], accented[i][1]),
                    () -> "accented pair " + at + " kerns by its base letter");
            assertEquals(face.pairKerning(pairs[i][0], pairs[i][1]),
                    face.pairKerning(accented[i][0], accented[i][1]),
                    () -> "accented GPOS pair " + at + " kerns by its base letter");
        }
        // Other accents over the same base kern the same way.
        assertEquals(face.kerning('T', 'e'), face.kerning('T', '\u00E8'));
        assertEquals(face.kerning('T', 'e'), face.kerning('T', '\u00EA'));
        assertEquals(face.kerning('A', 'y'), face.kerning('\u00C1', 'y'));
        assertEquals(face.kerning('A', 'e'), face.kerning('\u00C1', '\u00E9'));
    }

    @Test
    void accentedWidthEqualsPlainWidthWhenAdvancesMatch() throws Exception {
        FontFace face = face();
        // The accent is drawn over the base and adds no advance in this font.
        assertEquals(face.advance('A'), face.advance('\u00C1'));
        assertEquals(face.advance('e'), face.advance('\u00E9'));
        TextStyle style = TextStyle.of(face, 72).kerning(true);
        assertEquals(style.width("Av"), style.width("\u00C1v"), 0.001f);
        assertEquals(style.width("Te"), style.width("T\u00E9"), 0.001f);
        assertEquals(style.width("Va"), style.width("V\u00E1"), 0.001f);
        float unkerned = (face.advance('T') + face.advance('\u00E9')) * 72f / face.unitsPerEm();
        assertTrue(style.width("T\u00E9") < unkerned, "kern pulls é towards the T");
    }

    @Test
    void noKernIsInventedWhereTheBasePairHasNone() throws Exception {
        FontFace face = face();
        assertEquals(0, face.kerning('L', 'E'));
        assertEquals(0, face.kerning('L', '\u00C9'));
        assertEquals(0, face.kerning('r', 'e'));
        assertEquals(0, face.kerning('r', '\u00E9'));
        assertEquals(0, face.pairKerning('\u00C9', 't'));
    }

    @Test
    void starterOfADecompositionIsTheLetterUnderTheAccent() {
        assertEquals('A', FontFace.baseCodePoint('\u00C1'));
        assertEquals('e', FontFace.baseCodePoint('\u00E9'));
        assertEquals('n', FontFace.baseCodePoint('\u00F1'));
        assertEquals('e', FontFace.baseCodePoint('\u1EBF'), "ế keeps e under circumflex and acute");
        assertEquals('A', FontFace.baseCodePoint('A'));
        assertEquals('\u00E6', FontFace.baseCodePoint('\u00E6'), "æ has no canonical decomposition");
        assertEquals(0xAC00, FontFace.baseCodePoint(0xAC00), "Hangul syllables are not their jamo");
        assertEquals(0xAC00 + 1, FontFace.baseCodePoint(0xAC00 + 1));
    }
}

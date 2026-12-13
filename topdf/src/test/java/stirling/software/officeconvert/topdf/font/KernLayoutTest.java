package stirling.software.officeconvert.topdf.font;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.topdf.pdf.TextStyle;
import stirling.software.officeconvert.topdf.testing.TestFonts;

class KernLayoutTest {

    @TempDir
    Path dir;

    private FontLibrary bundledOnly() throws IOException {
        return FontLibrary.of(List.of(Files.createDirectories(dir.resolve("no-fonts"))));
    }

    private static int sum(FontFace face, String text) {
        int units = 0;
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            units += face.advance(cp);
            i += Character.charCount(cp);
        }
        return units;
    }

    @Test
    void kernPairsTightenMeasuredWidths() throws Exception {
        FontFace face = bundledOnly().find("Arial", false, false);
        float upm = face.unitsPerEm();
        for (String pair : new String[] {"AV", "To", "Yo"}) {
            int kern = face.kerning(pair.charAt(0), pair.charAt(1));
            assertTrue(kern < 0, pair + " kerns in Liberation Sans/Arial, was " + kern);
            assertEquals(sum(face, pair) + kern, face.width(pair, upm), 0.01f, pair);
            assertEquals(sum(face, pair) + kern,
                    TextStyle.of(face, upm).kerning(true).width(pair), 0.01f, pair);
            assertEquals(sum(face, pair), TextStyle.of(face, upm).width(pair), 0.01f,
                    pair + " without kerning stays at the advances");
        }
    }

    @Test
    void shapedRunsCarryTheKernInTheirPositions() throws Exception {
        FontFace face = bundledOnly().find("Arial", false, false);
        assertTrue(face.shapeable(), face + " shapes here");
        for (String pair : new String[] {"AV", "To", "Yo"}) {
            int kern = face.kerning(pair.charAt(0), pair.charAt(1));
            GlyphRun run = face.shape(pair, false);
            assertTrue(run.shaped(), run.toString());
            assertEquals(sum(face, pair) + kern, run.advance(), 0.01f, pair);
            assertEquals(face.advance(pair.charAt(0)) + kern, run.x(1), 0.01f,
                    pair + ": the second glyph sits kern-tight");
        }
        GlyphRun both = face.shape("AVAV", false);
        assertEquals(2 * sum(face, "AV") + face.kerning('A', 'V') + face.kerning('V', 'A')
                + face.kerning('A', 'V'), both.advance(), 0.01f);
    }

    @Test
    void simpleRunsCarryTheKernToo() throws Exception {
        FontLibrary lib = FontLibrary.of(List.of(Files.createDirectories(dir.resolve("none"))))
                .withFonts(List.of(TestFonts.renamed("Doc Font")));
        FontFace face = lib.find("Doc Font", false, false);
        assertFalse(face.shapeable(), "embedded document fonts take the simple path");
        GlyphRun run = face.shape("AV To", false);
        float expected = face.width("AV To", face.unitsPerEm());
        assertEquals(expected, run.advance(), 0.01f);
        assertTrue(run.advance() < sum(face, "AV To"), "AV and To kerns are inside the advance");
        assertEquals(face.advance('A') + face.kerning('A', 'V'), run.x(1), 0.01f);
    }

    // Liberation Sans with its kern table's directory tag renamed away: only its GPOS pairs remain,
    // as in Calibri and most modern faces, and it is no metric clone with an eagerly read GPOS table
    @Test
    void gposOnlyFontsKernThroughTheLayoutPaths() throws Exception {
        byte[] ttf = TestFonts.bundled().clone();
        ByteBuffer directory = ByteBuffer.wrap(ttf);
        int tables = directory.getShort(4) & 0xFFFF;
        boolean renamed = false;
        for (int i = 0; i < tables; i++) {
            int at = 12 + 16 * i;
            if (ttf[at] == 'k' && ttf[at + 1] == 'e' && ttf[at + 2] == 'r' && ttf[at + 3] == 'n') {
                ttf[at] = (byte) 'x';
                renamed = true;
            }
        }
        assertTrue(renamed, "the bundled font has a kern table to strip");
        FontLibrary lib = FontLibrary.of(List.of(Files.createDirectories(dir.resolve("empty"))))
                .withFonts(List.of(ttf));
        FontFace face = lib.find("Liberation Sans", false, false);
        assertEquals("Liberation Sans", face.family());
        assertTrue(face.kerning('A', 'V') < 0,
                "GPOS pair for AV, was " + face.kerning('A', 'V'));
        assertEquals(face.kerning('A', 'V'), face.pairKerning('A', 'V'));
        float upm = face.unitsPerEm();
        assertEquals(sum(face, "AV") + face.kerning('A', 'V'), face.width("AV", upm), 0.01f);
        assertEquals(sum(face, "To") + face.kerning('T', 'o'),
                TextStyle.of(face, upm).kerning(true).width("To"), 0.01f);
    }
}

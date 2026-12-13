package stirling.software.officeconvert.topdf.font;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.model.Figures;
import stirling.software.officeconvert.topdf.testing.TestFonts;

class FigureVariantsTest {

    @TempDir
    Path dir;

    private FontFace figureFont() throws Exception {
        FontLibrary library = FontLibrary.of(List.of(Files.createDirectories(dir.resolve("none"))))
                .withFonts(List.of(TestFonts.withFigures("Figure Font")));
        return library.find("Figure Font", false, false);
    }

    @Test
    void aFaceDrawsTheGlyphsAndWidthsOfItsFigures() throws Exception {
        FontFace face = figureFont();
        FontFace tabular = face.withFigures(Figures.TABULAR);
        FontFace oldstyle = face.withFigures(Figures.OLDSTYLE);

        assertEquals(face.glyph('m'), tabular.glyph('1'), "tabular ones are drawn as the m glyph here");
        assertEquals(face.glyph('m'), tabular.glyph('7'));
        assertEquals(face.advance('m'), tabular.advance('1'));
        assertNotEquals(face.advance('1'), tabular.advance('1'));
        assertEquals(face.glyph('b'), oldstyle.glyph('1'));
        assertEquals(face.advance('b'), oldstyle.advance('1'));
        assertEquals(face.glyph('a'), oldstyle.glyph('0'));

        assertEquals(3f * tabular.advance('1'), tabular.width("111", face.unitsPerEm()), 0.01f);
        assertEquals(face.width("111", face.unitsPerEm()), face.width("111", face.unitsPerEm()));

        GlyphRun run = tabular.shape("012", false);
        assertEquals(3, run.size());
        for (int i = 0; i < run.size(); i++) {
            assertEquals(face.glyph('m'), run.glyph(i), "simple runs draw the variant glyph too");
            assertEquals(i, run.cluster(i), "the variant keeps its character's place");
        }
        assertEquals(3f * tabular.advance('1'), run.advance(), 0.01f);

        assertEquals(face.glyph('1'), face.withFigures(Figures.PROPORTIONAL).glyph('1'),
                "a feature the font does not carry changes nothing");
        assertEquals(face.glyph('1'), face.withFigures(Figures.NONE).glyph('1'));
        assertNotEquals(face, tabular);
        assertEquals(tabular, face.withFigures(Figures.TABULAR));
        assertEquals(Figures.TABULAR, tabular.figures());
        assertEquals(Figures.NONE, face.figures());
    }

    @Test
    void shapedRunsSubstituteFigureGlyphsAndKeepTheirPlaces() throws Exception {
        FontFace face = FontLibrary.system().find(".New York", false, false);
        assumeTrue(!face.substituted() && face.shapeable(), "no installed .New York font here: " + face);
        FontFace tabular = face.withFigures(Figures.TABULAR);
        FontFace oldstyle = face.withFigures(Figures.OLDSTYLE);
        assumeTrue(tabular.glyph('1') != face.glyph('1'), ".New York has no tnum here");

        GlyphRun plain = face.shape("0123456789", false);
        GlyphRun tabs = tabular.shape("0123456789", false);
        assertTrue(tabs.shaped());
        assertEquals(plain.size(), tabs.size());
        for (int i = 0; i < tabs.size(); i++) {
            char digit = (char) ('0' + i);
            assertEquals(tabular.glyph(digit), tabs.glyph(i), "glyph of " + digit);
            assertEquals(plain.cluster(i), tabs.cluster(i));
            if (i > 0) {
                assertTrue(tabs.x(i) > tabs.x(i - 1), "tabular positions still run left to right");
            }
        }
        assertNotEquals(plain.advance(), tabs.advance());
        for (char d = '0'; d <= '9'; d++) {
            assertEquals(tabular.advance('0'), tabular.advance(d), "tabular figures are one width: " + d);
            assertNotEquals(face.glyph(d), oldstyle.glyph(d), "old style glyph of " + d);
        }
        GlyphRun olds = oldstyle.shape("0123456789", false);
        for (int i = 0; i < olds.size(); i++) {
            assertEquals(oldstyle.glyph((char) ('0' + i)), olds.glyph(i));
        }
        assertNotEquals(plain.advance(), olds.advance());
    }
}

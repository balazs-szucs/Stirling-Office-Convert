package stirling.software.officeconvert.topdf.font;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.util.Arrays;

import org.junit.jupiter.api.Test;

import stirling.software.officeconvert.model.Figures;

class GsubFiguresTest {

    private static final class Bytes {

        private final ByteArrayOutputStream out = new ByteArrayOutputStream();

        Bytes u16(int... values) {
            for (int v : values) {
                out.write(v >> 8 & 0xFF);
                out.write(v & 0xFF);
            }
            return this;
        }

        Bytes tag(String t) {
            for (char c : t.toCharArray()) {
                out.write(c);
            }
            return this;
        }

        byte[] bytes() {
            return out.toByteArray();
        }
    }

    // tnum: format 2, 5->50 and 7->51. onum: format 1 delta +10 over the range 5..9.
    // lnum: format 2 (9->90) behind an extension subtable.
    private static byte[] gsub() {
        return new Bytes()
                .u16(1, 0, 10, 12, 50)
                .u16(0)
                .u16(3)
                .tag("tnum").u16(20)
                .tag("onum").u16(26)
                .tag("lnum").u16(32)
                .u16(0, 1, 0)
                .u16(0, 1, 1)
                .u16(0, 1, 2)
                .u16(3, 8, 34, 58)
                .u16(1, 0, 1, 8)
                .u16(2, 10, 2, 50, 51)
                .u16(1, 2, 5, 7)
                .u16(1, 0, 1, 8)
                .u16(1, 6, 10)
                .u16(2, 1, 5, 9, 0)
                .u16(7, 0, 1, 8)
                .u16(1, 1, 0, 8)
                .u16(2, 8, 1, 90)
                .u16(1, 1, 9)
                .bytes();
    }

    @Test
    void singleSubstitutionsOfEachFigureFeatureAreRead() {
        GsubFigures figures = GsubFigures.of(gsub(), 100);
        assertTrue(figures != null, "a GSUB with figure features must parse");
        assertEquals(50, figures.substitute(Figures.TABULAR, 5));
        assertEquals(51, figures.substitute(Figures.TABULAR, 7));
        assertEquals(9, figures.substitute(Figures.TABULAR, 9), "a glyph the feature leaves alone stays");
        assertEquals(15, figures.substitute(Figures.OLDSTYLE, 5));
        assertEquals(16, figures.substitute(Figures.OLDSTYLE, 6));
        assertEquals(19, figures.substitute(Figures.OLDSTYLE, 9));
        assertEquals(90, figures.substitute(Figures.LINING, 9), "behind an extension subtable");
        assertEquals(5, figures.substitute(Figures.PROPORTIONAL, 5), "no pnum feature in this font");
        assertEquals(5, figures.substitute(Figures.NONE, 5));
        assertEquals(0, figures.substitute(Figures.TABULAR, 0));
    }

    @Test
    void variantsOutsideTheFontAreNotDrawn() {
        GsubFigures figures = GsubFigures.of(gsub(), 40);
        assertTrue(figures != null);
        assertEquals(5, figures.substitute(Figures.TABULAR, 5), "glyph 50 is not in a 40-glyph font");
        assertEquals(15, figures.substitute(Figures.OLDSTYLE, 5));
    }

    @Test
    void damagedTablesGiveNoVariantsInsteadOfFailing() {
        byte[] data = gsub();
        for (int cut = 0; cut < data.length; cut++) {
            GsubFigures figures = GsubFigures.of(Arrays.copyOf(data, cut), 100);
            if (figures != null) {
                figures.substitute(Figures.TABULAR, 5);
                figures.substitute(Figures.OLDSTYLE, 6);
                figures.substitute(Figures.LINING, 9);
            }
        }
        byte[] wild = gsub();
        for (int i = 10; i < wild.length; i += 2) {
            byte[] copy = wild.clone();
            copy[i] = (byte) 0xFF;
            GsubFigures figures = GsubFigures.of(copy, 100);
            if (figures != null) {
                figures.substitute(Figures.TABULAR, 5);
            }
        }
        assertNull(GsubFigures.of(new byte[4], 100));
        assertNull(GsubFigures.of(null, 100));
        assertNull(GsubFigures.of(data, 0));
    }
}

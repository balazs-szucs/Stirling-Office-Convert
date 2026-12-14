package stirling.software.officeconvert.sheet;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import stirling.software.officeconvert.extract.FontInfo;
import stirling.software.officeconvert.extract.Glyph;
import stirling.software.officeconvert.layout.DocStats;
import stirling.software.officeconvert.layout.Line;
import stirling.software.officeconvert.layout.LineBuilder;
import stirling.software.officeconvert.layout.ParaDraft;

class CellTextHyphenTest {

    private static final FontInfo TIMES = new FontInfo("Times New Roman", false, false, true, false, false, "NimbusRomNo9L-Regu", true);

    private static String cell(boolean dropHyphens, DocStats stats, String... rows) {
        List<Glyph> glyphs = new ArrayList<>();
        for (int r = 0; r < rows.length; r++) {
            float x = 72;
            for (char c : rows[r].toCharArray()) {
                glyphs.add(new Glyph(String.valueOf(c), x, 5f, 100 + 12 * r, 10, 7f, 2f, TIMES, 0, glyphs.size(), 2.5f,
                        false, false));
                x += 5f;
            }
        }
        ParaDraft p = new ParaDraft(72, 540);
        for (Line l : LineBuilder.build(glyphs)) {
            p.lines.add(l);
        }
        return CellText.of(List.of(p), dropHyphens, stats).text();
    }

    @Test
    void aSoftHyphenBeforeACapitalStaysVisible() {
        assertEquals("the Smith-Jones family", cell(true, new DocStats(), "the Smith­", "Jones family"));
    }

    @Test
    void aSoftHyphenBeforeADigitStaysVisible() {
        assertEquals("the 2014-2015 season", cell(true, new DocStats(), "the 2014­", "2015 season"));
    }

    @Test
    void aSyllableSoftHyphenBreakJoins() {
        assertEquals("sequence transduction models", cell(true, new DocStats(), "sequence trans­", "duction models"));
    }

    @Test
    void aMidLineSoftHyphenInAHyphenatingDocumentIsVisible() {
        assertEquals("the well-known pair", cell(true, new DocStats(), "the well­known pair"));
    }

    @Test
    void aHyphenCompoundBreakIsNotFused() {
        assertEquals("the English-to-German task", cell(true, new DocStats(), "the English-", "to-German task"));
    }
}

package stirling.software.officeconvert.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;

import org.junit.jupiter.api.Test;

import stirling.software.officeconvert.extract.FontInfo;
import stirling.software.officeconvert.extract.Glyph;
import stirling.software.officeconvert.layout.DocStats;
import stirling.software.officeconvert.layout.Line;
import stirling.software.officeconvert.layout.LineBuilder;
import stirling.software.officeconvert.model.Inline;
import stirling.software.officeconvert.model.Paragraph;

/**
 * A word rejoined across a dropped line-end hyphen must shape as one continuous word in
 * DOCX/EPUB: the pair across the join stays in one run even when the per-line justified
 * squeeze (letter spacing) differs between the two source lines.
 */
class HyphenJoinKerningTest {

    private static final FontInfo CALIBRI = new FontInfo("Calibri", false, false, false, false, false, "Calibri", false);
    private static final FontInfo TIMES = new FontInfo("Times New Roman", false, false, true, false, false, "NimbusRomNo9L-Regu", true);

    private static List<Glyph> glyphs(FontInfo font, float width, float advance, float size, float spaceWidth,
            boolean boldSecondRow, String... rows) {
        List<Glyph> glyphs = new ArrayList<>();
        for (int r = 0; r < rows.length; r++) {
            float x = 72;
            for (int i = 0; i < rows[r].length(); i++) {
                char c = rows[r].charAt(i);
                if (c == ' ') {
                    x += spaceWidth + advance - width + width;
                    continue;
                }
                boolean bold = boldSecondRow && r == 1;
                glyphs.add(new Glyph(String.valueOf(c), x, width, 100 + 12 * r, size, size * 0.7f, size * 0.2f, font, 0,
                        glyphs.size(), spaceWidth, bold, false));
                x += advance;
            }
        }
        return glyphs;
    }

    private static List<Inline.Text> runs(Paragraph p) {
        List<Inline.Text> out = new ArrayList<>();
        for (Inline in : p.inlines) {
            if (in instanceof Inline.Text t) {
                out.add(t);
            }
        }
        return out;
    }

    private static String joined(Paragraph p) {
        StringBuilder sb = new StringBuilder();
        for (Inline.Text t : runs(p)) {
            sb.append(t.text());
        }
        return sb.toString();
    }

    @Test
    void justifiedSqueezeKeepsCrossJoinPairInOneRun() {
        List<Line> lines = LineBuilder.build(glyphs(TIMES, 5f, 5f, 10f, 2.5f, false,
                "the quick brown fox develop-", "ing the new reporting tool"));
        float edge = lines.get(0).right - 6f;
        Paragraph p = new Paragraph();
        new RunBuilder(true, new DocStats()).fill(p, lines, 0, 72, 540, 10, new BitSet(), new BitSet(), false,
                new RunBuilder.Fit(edge, 0f, true));
        assertEquals("the quick brown fox develop\u00ADing the new reporting tool", joined(p));
        // The pair across the join (p-i) must live in a single run, not on either side of
        // a run boundary where DOCX/EPUB shaping stops.
        assertTrue(runs(p).stream().anyMatch(t -> t.text().contains("develop\u00ADi")), joined(p));
        assertFalse(runs(p).stream().anyMatch(t -> t.text().endsWith("\u00AD")), joined(p));
    }

    @Test
    void trackedJoinStaysOneRunWithUniformSpacing() {
        List<Glyph> glyphs = glyphs(CALIBRI, 14f, 13.5f, 28f, 6.3f, false,
                "Annual Operations Re-", "port Summary");
        Paragraph p = new Paragraph();
        new RunBuilder(true, new DocStats()).fill(p, LineBuilder.build(glyphs), 0, 72, 540, 28);
        assertEquals(1, runs(p).size());
        assertEquals(-0.5f, runs(p).get(0).style().spacing(), 0.001f);
        assertTrue(runs(p).get(0).text().contains("Re\u00ADport"));
    }

    @Test
    void keptCompoundHyphenKeepsCrossJoinPairInOneRun() {
        List<Line> lines = LineBuilder.build(glyphs(TIMES, 5f, 5f, 10f, 2.5f, false,
                "the quick brown English-", "to-German task for today"));
        float edge = lines.get(0).right - 25f;
        Paragraph p = new Paragraph();
        new RunBuilder(true, new DocStats()).fill(p, lines, 0, 72, 540, 10, new BitSet(), new BitSet(), false,
                new RunBuilder.Fit(edge, 0f, true));
        assertEquals("the quick brown English-to-German task for today", joined(p));
        assertTrue(runs(p).stream().anyMatch(t -> t.text().contains("English-t")), joined(p));
        assertFalse(runs(p).stream().anyMatch(t -> t.text().endsWith("-")), joined(p));
    }

    @Test
    void genuineStyleChangeAtJoinStillSplits() {
        List<Glyph> glyphs = glyphs(TIMES, 5f, 5f, 10f, 2.5f, true,
                "sequence trans-", "duction models");
        Paragraph p = new Paragraph();
        new RunBuilder(true, new DocStats()).fill(p, LineBuilder.build(glyphs), 0, 72, 540, 10);
        assertEquals("sequence trans\u00ADduction models", joined(p));
        assertTrue(runs(p).stream().anyMatch(t -> t.text().endsWith("\u00AD")), joined(p));
    }
}

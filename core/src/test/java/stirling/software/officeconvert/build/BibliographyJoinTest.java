package stirling.software.officeconvert.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import stirling.software.officeconvert.extract.FontInfo;
import stirling.software.officeconvert.extract.Glyph;
import stirling.software.officeconvert.layout.DocStats;
import stirling.software.officeconvert.layout.Line;
import stirling.software.officeconvert.layout.LineBuilder;
import stirling.software.officeconvert.layout.ParaDraft;
import stirling.software.officeconvert.layout.ParagraphBuilder;
import stirling.software.officeconvert.model.Inline;
import stirling.software.officeconvert.model.Paragraph;

class BibliographyJoinTest {

    private static final FontInfo TIMES = new FontInfo("Times New Roman", false, false, true, false, false,
            "NimbusRomNo9L-Regu", true);
    private static final FontInfo COURIER = new FontInfo("Courier New", false, false, false, true, false,
            "NimbusMonoPS-Regu", true);
    private static final FontInfo SMALLCAPS = new FontInfo("Times New Roman", false, false, true, false, false,
            "CMCSC10", true, true, false, false);

    private record Seg(FontInfo font, String text) {}

    private static Seg seg(FontInfo font, String text) {
        return new Seg(font, text);
    }

    // One baseline row of glyphs starting at x; every character is 5pt wide.
    private static void row(List<Glyph> glyphs, float x, float baseline, Seg... segs) {
        float cx = x;
        for (Seg s : segs) {
            for (char c : s.text.toCharArray()) {
                glyphs.add(new Glyph(String.valueOf(c), cx, 5f, baseline, 10, 7f, 2f, s.font, 0, glyphs.size(), 2.5f,
                        s.font.bold(), s.font.italic()));
                cx += 5f;
            }
        }
    }

    private static String filled(String seed) {
        StringBuilder sb = new StringBuilder(seed);
        while (sb.length() * 5f < 450) {
            sb.append(" lorem");
        }
        return sb.toString();
    }

    private static String joinedText(List<Line> lines) {
        Paragraph p = new Paragraph();
        new RunBuilder(true, new DocStats()).fill(p, lines, 0, 72, 540, 10);
        StringBuilder sb = new StringBuilder();
        for (Inline in : p.inlines) {
            if (in instanceof Inline.Text t) {
                sb.append(t.text());
            }
        }
        return sb.toString();
    }

    @Test
    void doiBrokenAfterTheDotIsJoinedWithoutASpace() {
        List<Glyph> glyphs = new ArrayList<>();
        row(glyphs, 72, 100, seg(TIMES, filled("Perlis")), seg(TIMES, " doi:10.1145/367177."));
        row(glyphs, 90, 112, seg(TIMES, "367562. New York, 1958."));
        String text = joinedText(LineBuilder.build(glyphs));
        assertTrue(text.contains("doi:10.1145/367177.367562."), text);
    }

    @Test
    void urlBrokenAfterASlashIsJoinedWithoutASpace() {
        List<Glyph> glyphs = new ArrayList<>();
        row(glyphs, 72, 100, seg(TIMES, "W3C available at "), seg(COURIER, "https://www.w3.org/Protocols/rfc2616/"));
        row(glyphs, 90, 112, seg(COURIER, "rfc2616.txt"), seg(TIMES, ". Done, 1999."));
        String text = joinedText(LineBuilder.build(glyphs));
        assertTrue(text.contains("https://www.w3.org/Protocols/rfc2616/rfc2616.txt"), text);
    }

    @Test
    void aCompleteUrlAtALineEndIsNotGluedToTheNextWord() {
        List<Glyph> glyphs = new ArrayList<>();
        row(glyphs, 72, 100, seg(TIMES, "Doe available at "), seg(COURIER, "https://example.org/paper_final.pdf"));
        row(glyphs, 90, 112, seg(TIMES, "for reuse by others."));
        String text = joinedText(LineBuilder.build(glyphs));
        assertTrue(text.contains("paper_final.pdf for reuse"), text);
    }

    @Test
    void ordinaryWrappedProseStillGetsASpace() {
        List<Glyph> glyphs = new ArrayList<>();
        row(glyphs, 72, 100, seg(TIMES, filled("Alpha beta gamma.")));
        row(glyphs, 90, 112, seg(TIMES, "Delta continues here."));
        String text = joinedText(LineBuilder.build(glyphs));
        assertTrue(text.contains("Delta"), text);
        assertTrue(!text.contains("gamma.Delta") && !text.contains("loremDelta"), text);
    }

    @Test
    void aTypewriterContinuationDoesNotStartANewParagraph() {
        List<Glyph> glyphs = new ArrayList<>();
        row(glyphs, 72, 100, seg(TIMES, filled("Bourbaki available at")), seg(COURIER, " https://example.org/bourbaki/elementsdemath"));
        row(glyphs, 90, 112, seg(COURIER, "ematique-2024.pdf"), seg(TIMES, ". Paris."));
        List<Line> lines = LineBuilder.build(glyphs);
        List<ParaDraft> paras = new ParagraphBuilder(new DocStats()).build(lines, 72, 540);
        assertEquals(1, paras.size(), paras.toString());
        assertTrue(joinedText(paras.getFirst().lines)
                .contains("https://example.org/bourbaki/elementsdemathematique-2024.pdf"));
    }

    @Test
    void aFullSingleLineHangingEntryIsNotJoinedToTheNextEntry() {
        List<Glyph> glyphs = new ArrayList<>();
        float y = 100;
        // Two ordinary two-line hanging entries establish the hanging style.
        for (String name : new String[] {"Alpha, A.", "Beta, B."}) {
            row(glyphs, 72, y, seg(TIMES, filled(name + " A study of examples and methods.")));
            y += 12;
            row(glyphs, 90, y, seg(TIMES, "Short continuation line."));
            y += 12;
        }
        // A single-line entry that fills its line, then another hanging entry.
        row(glyphs, 72, y, seg(TIMES, filled("Fuller, Lisa M. A comprehensive survey of scanned papers.")));
        y += 12;
        row(glyphs, 72, y, seg(TIMES, filled("Doe, John. Short studies in conversion topics.")));
        y += 12;
        row(glyphs, 90, y, seg(TIMES, "Berlin: Springer."));
        y += 12;
        // One more two-line entry so the page carries four hanging pairs.
        row(glyphs, 72, y, seg(TIMES, filled("Tobin, Geoffrey. Bibliography style files for authors.")));
        y += 12;
        row(glyphs, 90, y, seg(TIMES, "Providence."));
        List<Line> lines = LineBuilder.build(glyphs);
        List<ParaDraft> paras = new ParagraphBuilder(new DocStats()).build(lines, 72, 540);
        assertEquals(5, paras.size(), paras.toString());
        assertTrue(paras.get(2).text().startsWith("Fuller,"), paras.toString());
        assertTrue(paras.get(3).text().startsWith("Doe,"), paras.toString());
    }

    @Test
    void allCapsSmallCapsWordsRecoverMixedCaseUnlessAlreadyMixed() {
        List<Glyph> glyphs = new ArrayList<>();
        row(glyphs, 72, 100, seg(SMALLCAPS, "SMITH"), seg(TIMES, ", John wrote."));
        String text = joinedText(LineBuilder.build(glyphs));
        assertTrue(text.startsWith("Smith,"), text);

        List<Glyph> mixed = new ArrayList<>();
        row(mixed, 72, 100, seg(SMALLCAPS, "Smith,"), seg(TIMES, " John wrote."));
        assertTrue(joinedText(LineBuilder.build(mixed)).startsWith("Smith,"), "mixed case is left alone");

        List<Glyph> plain = new ArrayList<>();
        row(plain, 72, 100, seg(TIMES, "SMITH,"), seg(TIMES, " John wrote."));
        assertTrue(joinedText(LineBuilder.build(plain)).startsWith("SMITH,"), "non-small-caps caps are left alone");
    }
}

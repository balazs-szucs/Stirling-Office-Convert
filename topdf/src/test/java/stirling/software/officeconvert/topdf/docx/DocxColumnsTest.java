package stirling.software.officeconvert.topdf.docx;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DocxColumnsTest {

    // Letter page with 1in margins: text width 468pt starting at x=72
    private static final String MAR = "<w:pgSz w:w=\"12240\" w:h=\"15840\"/><w:pgMar w:top=\"1440\""
            + " w:right=\"1440\" w:bottom=\"1440\" w:left=\"1440\" w:header=\"720\" w:footer=\"720\" w:gutter=\"0\"/>";

    @TempDir
    Path dir;

    private static String sect(String inner, String type) {
        String t = type == null ? "" : "<w:type w:val=\"" + type + "\"/>";
        return "<w:sectPr>" + t + MAR + inner + "</w:sectPr>";
    }

    private static String marks(int n) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < n; i++) {
            b.append(DocxDoc.p("MARK" + i + " alpha beta gamma delta epsilon zeta eta theta"));
        }
        return b.toString();
    }

    private static List<DocxDoc.Word> marksIn(DocxDoc.Rendered r, float fromX) throws IOException {
        return r.words().stream().filter(w -> w.text().startsWith("MARK") && w.x() >= fromX).toList();
    }

    @Test
    void twoColumnGapPlacesTheSecondColumn() throws IOException {
        // space 360 twips = 18pt: each column (468-18)/2 = 225pt wide, second starts at 72+225+18
        DocxDoc.Rendered r = DocxDoc.render(dir, "twogap", new DocxDoc().body(marks(80))
                .section(sect("<w:cols w:num=\"2\" w:space=\"360\"/>", null)).bytes());
        List<DocxDoc.Word> second = marksIn(r, 200);
        assertTrue(!second.isEmpty(), "no second column text");
        assertEquals(315, second.get(0).x(), 2f);
    }

    @Test
    void threeColumnGapPlacesEveryColumn() throws IOException {
        // space 720 twips = 36pt: each column (468-72)/3 = 132pt, columns start at 240 and 408
        DocxDoc.Rendered r = DocxDoc.render(dir, "threegap", new DocxDoc().body(marks(90))
                .section(sect("<w:cols w:num=\"3\" w:space=\"720\"/>", null)).bytes());
        assertEquals(240, marksIn(r, 200).get(0).x(), 2f);
        assertEquals(408, marksIn(r, 350).get(0).x(), 2f);
    }

    @Test
    void unequalWidthsShortOfTheTextWidthScaleToFillIt() throws IOException {
        // Authored widths 100pt + 36pt gap + 100pt leave half the text width unused; the widths
        // scale in proportion (gaps stay authored) so the second column starts at 324pt
        String cols = "<w:cols w:num=\"2\" w:space=\"720\" w:equalWidth=\"0\">"
                + "<w:col w:w=\"2000\" w:space=\"720\"/><w:col w:w=\"2000\"/></w:cols>";
        DocxDoc.Rendered r = DocxDoc.render(dir, "uneqshort", new DocxDoc().body(marks(80))
                .section(sect(cols, null)).bytes());
        assertEquals(324, marksIn(r, 200).get(0).x(), 2f);
    }

    @Test
    void unequalWidthsLongerThanTheTextWidthScaleToWhatIsLeft() throws IOException {
        // Widths 200pt + 144pt gap + 200pt overflow by 76pt; scaling the widths into the
        // remaining 324pt gives 162pt columns, so the second starts at 72+162+144 = 378pt
        String cols = "<w:cols w:num=\"2\" w:space=\"2880\" w:equalWidth=\"0\">"
                + "<w:col w:w=\"4000\" w:space=\"2880\"/><w:col w:w=\"4000\"/></w:cols>";
        DocxDoc.Rendered r = DocxDoc.render(dir, "uneqlong", new DocxDoc().body(marks(80))
                .section(sect(cols, null)).bytes());
        assertEquals(378, marksIn(r, 200).get(0).x(), 2f);
    }

    @Test
    void aContinuousBreakBalancesTheColumnsAndResumesBelowThem() throws IOException {
        String cols = "<w:cols w:num=\"2\" w:space=\"720\"/>";
        String body = marks(12) + "<w:p><w:pPr>" + sect(cols, "nextPage") + "</w:pPr></w:p>"
                + DocxDoc.p("AFTERCONT alpha beta gamma");
        DocxDoc.Rendered r = DocxDoc.render(dir, "contbal", new DocxDoc().body(body)
                .section(sect("", "continuous")).bytes());
        DocxDoc.Word first = r.word("MARK0");
        DocxDoc.Word secondColumnFirst = r.word("MARK6");
        assertEquals(324, secondColumnFirst.x(), 2f);
        assertTrue(Math.abs(secondColumnFirst.y() - first.y()) < 40,
                "second column does not start at the top: " + secondColumnFirst);
        DocxDoc.Word after = r.word("AFTERCONT");
        assertEquals(1, after.page());
        assertEquals(72, after.x(), 2f);
        float balanced = after.y() - first.y();
        assertTrue(balanced > 60 && balanced < 200, "following section not below balanced columns: " + balanced);
    }

    @Test
    void separatorRulesCoverEveryGapEvenWhenLaterColumnsAreEmpty() throws IOException {
        String body = DocxDoc.p("MARK0 alpha beta gamma delta") + DocxDoc.p("MARK1 alpha beta gamma delta")
                + DocxDoc.p("MARK2 alpha beta gamma delta");
        DocxDoc.Rendered r = DocxDoc.render(dir, "sepgaps", new DocxDoc().body(body)
                .section(sect("<w:cols w:num=\"3\" w:space=\"720\" w:sep=\"1\"/>", null)).bytes());
        assertTrue(marksIn(r, 200).isEmpty(), r.text());
        java.awt.image.BufferedImage img = DocxPaginationTest.page(r, 0);
        int y = Math.round(r.word("MARK0").y()) + 10;
        for (int x : new int[] {222, 390}) {
            java.awt.Color c = new java.awt.Color(img.getRGB(x, y));
            assertTrue(c.getRed() < 128 && c.getGreen() < 128 && c.getBlue() < 128,
                    "no separator rule at x=" + x + " y=" + y + ": " + c);
        }
    }
}

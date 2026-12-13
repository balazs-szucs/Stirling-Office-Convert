package stirling.software.officeconvert.topdf.docx;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.geom.Point2D;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.apache.pdfbox.contentstream.PDFGraphicsStreamEngine;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.graphics.image.PDImage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DocxTblHeaderTest {

    private static final String FONT = "Liberation Sans";

    private static final String DEFAULTS = "<w:docDefaults><w:rPrDefault><w:rPr><w:rFonts w:ascii=\"" + FONT
            + "\" w:hAnsi=\"" + FONT + "\"/><w:sz w:val=\"20\"/></w:rPr></w:rPrDefault><w:pPrDefault><w:pPr>"
            + "<w:spacing w:after=\"0\" w:line=\"240\" w:lineRule=\"auto\"/></w:pPr></w:pPrDefault></w:docDefaults>";

    @TempDir
    Path dir;

    record Stroke(float x0, float y0, float x1, float y1, float width) {
        boolean horizontal() {
            return Math.abs(y0 - y1) < 0.01f && Math.abs(x1 - x0) > 1;
        }
    }

    // Stroked segments of one page, top-down in points
    private static final class Ink extends PDFGraphicsStreamEngine {

        final List<Stroke> strokes = new ArrayList<>();

        private final float height;

        private final List<float[]> path = new ArrayList<>();

        private Point2D.Float current = new Point2D.Float();

        Ink(PDPage page) {
            super(page);
            height = page.getMediaBox().getHeight();
        }

        @Override
        public void appendRectangle(Point2D p0, Point2D p1, Point2D p2, Point2D p3) {
            path.clear();
        }

        @Override
        public void drawImage(PDImage image) {
        }

        @Override
        public void clip(int windingRule) {
        }

        @Override
        public void moveTo(float x, float y) {
            current = new Point2D.Float(x, y);
        }

        @Override
        public void lineTo(float x, float y) {
            path.add(new float[] {current.x, current.y, x, y});
            current = new Point2D.Float(x, y);
        }

        @Override
        public void curveTo(float x1, float y1, float x2, float y2, float x3, float y3) {
            current = new Point2D.Float(x3, y3);
        }

        @Override
        public Point2D getCurrentPoint() {
            return current;
        }

        @Override
        public void closePath() {
        }

        @Override
        public void endPath() {
            path.clear();
        }

        @Override
        public void shadingFill(COSName shadingName) {
        }

        @Override
        public void strokePath() {
            float w = getGraphicsState().getLineWidth();
            for (float[] s : path) {
                strokes.add(new Stroke(s[0], height - s[1], s[2], height - s[3], w));
            }
            path.clear();
        }

        @Override
        public void fillPath(int windingRule) {
            path.clear();
        }

        @Override
        public void fillAndStrokePath(int windingRule) {
            strokePath();
        }
    }

    private static Ink ink(DocxDoc.Rendered r, int page) throws IOException {
        try (PDDocument d = r.open()) {
            Ink ink = new Ink(d.getPage(page - 1));
            ink.processPage(d.getPage(page - 1));
            return ink;
        }
    }

    private static String lines(String prefix, int n) {
        StringBuilder b = new StringBuilder();
        b.append("<w:p><w:r><w:t>").append(prefix).append("0</w:t></w:r>");
        for (int i = 1; i < n; i++) {
            b.append("<w:r><w:br/><w:t>").append(prefix).append(i).append("</w:t></w:r>");
        }
        return b.append("</w:p>").toString();
    }

    private static String cell(String tcPr, String content) {
        return "<w:tc><w:tcPr><w:tcW w:w=\"4500\" w:type=\"dxa\"/>" + tcPr + "</w:tcPr>" + content + "</w:tc>";
    }

    private static String row(String trPr, String col1Pr, String col1, String col2) {
        return "<w:tr><w:trPr>" + trPr + "</w:trPr>" + cell(col1Pr, col1) + cell("", col2) + "</w:tr>";
    }

    private static String table(String borders, String rows) {
        String pr = "<w:tblPr><w:tblW w:w=\"9000\" w:type=\"dxa\"/>"
                + (borders.isEmpty() ? "" : "<w:tblBorders>" + borders + "</w:tblBorders>") + "</w:tblPr>";
        return "<w:tbl>" + pr + "<w:tblGrid><w:gridCol w:w=\"4500\"/><w:gridCol w:w=\"4500\"/></w:tblGrid>" + rows
                + "</w:tbl><w:p/>";
    }

    private static String border(String side, int size) {
        return "<w:" + side + " w:val=\"single\" w:sz=\"" + size + "\" w:space=\"0\" w:color=\"000000\"/>";
    }

    // Sixty rows: a repeating header, two-line body rows, a vertical merge over rows 26 to 30 holding ten
    // lines, and a cantSplit row 53 of eight lines. The merge straddles the first page break and the tall
    // row starts too near the second page bottom to stay whole there, so it moves to page three.
    static String synthRows() {
        StringBuilder rows = new StringBuilder();
        rows.append(row("<w:tblHeader/>", "", DocxDoc.p("HDRLEFT"), DocxDoc.p("HDRRIGHT")));
        for (int i = 1; i <= 59; i++) {
            String trPr = "";
            String col1Pr = "";
            String col1 = DocxDoc.p("R" + i + "L");
            String col2 = lines("R" + i + "R", 2);
            if (i >= 26 && i <= 30) {
                if (i == 26) {
                    col1Pr = "<w:vMerge w:val=\"restart\"/>";
                    col1 = lines("M", 10);
                } else {
                    col1Pr = "<w:vMerge/>";
                    col1 = "<w:p/>";
                }
            } else if (i == 53) {
                trPr = "<w:cantSplit/>";
                col1 = lines("T", 8);
                col2 = lines("U", 8);
            }
            rows.append(row(trPr, col1Pr, col1, col2));
        }
        return rows.toString();
    }

    static String synthBody() {
        return table("", synthRows());
    }

    private DocxDoc.Rendered render(String name, String body) throws IOException {
        return DocxDoc.render(dir, name, new DocxDoc().styles(DEFAULTS).body(body).bytes());
    }

    private static long count(List<DocxDoc.Word> words, String text) {
        return words.stream().filter(w -> w.text().equals(text)).count();
    }

    private static long countOn(List<DocxDoc.Word> words, String text, int page) {
        return words.stream().filter(w -> w.text().equals(text) && w.page() == page).count();
    }

    @Test
    void aLongTableRepeatsItsHeaderSplitsItsMergeAndMovesItsCantSplitRowWhole() throws IOException {
        DocxDoc.Rendered r = render("tblheaderlong", synthBody());
        List<DocxDoc.Word> words = r.words();
        assertEquals(3, r.pages());
        for (int page = 1; page <= 3; page++) {
            assertEquals(1, countOn(words, "HDRLEFT", page), "left header on page " + page);
            assertEquals(1, countOn(words, "HDRRIGHT", page), "right header on page " + page);
        }
        // The merged cell's ten lines stay in order, grouped over the merge rows on pages one and two
        for (int i = 0; i <= 9; i++) {
            assertEquals(1, count(words, "M" + i), "M" + i);
            assertEquals(i < 4 ? 1 : 2, r.word("M" + i).page(), "M" + i);
        }
        assertTrue(r.word("M0").y() < r.word("M3").y() && r.word("M4").y() < r.word("M9").y()
                && r.word("M9").y() < r.word("R31L").y(), "the merged lines beside their rows in order");
        float header2 = words.stream().filter(w -> w.text().equals("HDRLEFT") && w.page() == 2)
                .findFirst().orElseThrow().y();
        assertTrue(r.word("M4").y() > header2, "the merged lines open under the repeated header");
        // The cantSplit row does not fit page two whole, so all eight lines move together to page three
        for (int i = 0; i <= 7; i++) {
            assertEquals(1, count(words, "T" + i), "T" + i);
            assertEquals(1, count(words, "U" + i), "U" + i);
            assertEquals(3, r.word("T" + i).page(), "T" + i);
            assertEquals(3, r.word("U" + i).page(), "U" + i);
        }
        assertEquals(2, r.word("R52L").page());
        assertEquals(3, r.word("R54L").page());
        // No body row is lost or repeated on the way
        for (int i = 1; i <= 59; i++) {
            if (i < 26 || i > 30) {
                if (i != 53) {
                    assertEquals(1, count(words, "R" + i + "L"), "R" + i + "L");
                }
            }
            if (i != 53) {
                assertEquals(1, count(words, "R" + i + "R0"), "R" + i + "R0");
                assertEquals(1, count(words, "R" + i + "R1"), "R" + i + "R1");
            }
        }
    }

    @Test
    void twoRepeatingHeaderRowsBothComeBackOnTheNextPage() throws IOException {
        StringBuilder rows = new StringBuilder();
        rows.append(row("<w:tblHeader/>", "", DocxDoc.p("HDRLEFT"), DocxDoc.p("HDRRIGHT")));
        rows.append(row("<w:tblHeader/>", "", DocxDoc.p("HDR2LEFT"), DocxDoc.p("HDR2RIGHT")));
        for (int i = 1; i <= 59; i++) {
            rows.append(row("", "", DocxDoc.p("R" + i + "L"), DocxDoc.p("R" + i + "R")));
        }
        DocxDoc.Rendered r = render("twoheaders", table("", rows.toString()));
        List<DocxDoc.Word> words = r.words();
        assertEquals(2, r.pages());
        for (int page = 1; page <= 2; page++) {
            assertEquals(1, countOn(words, "HDRLEFT", page), "page " + page);
            assertEquals(1, countOn(words, "HDR2LEFT", page), "page " + page);
            assertEquals(1, countOn(words, "HDR2RIGHT", page), "page " + page);
        }
    }

    @Test
    void aMergeSplitAcrossPagesClosesWithTheTableBorderAndOpensWithTheRowBorder() throws IOException {
        String borders = border("top", 24) + border("bottom", 24) + border("left", 8) + border("right", 8)
                + border("insideH", 8) + border("insideV", 8);
        StringBuilder rows = new StringBuilder();
        rows.append(row("<w:tblHeader/>", "", DocxDoc.p("HDRLEFT"), DocxDoc.p("HDRRIGHT")));
        for (int i = 1; i <= 35; i++) {
            String col1Pr = "";
            String col1 = DocxDoc.p("R" + i + "L");
            if (i >= 26 && i <= 30) {
                if (i == 26) {
                    col1Pr = "<w:vMerge w:val=\"restart\"/>";
                    col1 = lines("M", 10);
                } else {
                    col1Pr = "<w:vMerge/>";
                    col1 = "<w:p/>";
                }
            }
            rows.append(row("", col1Pr, col1, lines("R" + i + "R", 2)));
        }
        DocxDoc.Rendered r = render("mergededges", table(borders, rows.toString()));
        List<DocxDoc.Word> words = r.words();
        assertEquals(2, r.pages());
        // The merged text runs over the break: some lines on each page, none lost
        List<DocxDoc.Word> merged2 = words.stream().filter(w -> w.text().matches("M\\d") && w.page() == 2).toList();
        assertTrue(!merged2.isEmpty() && merged2.size() < 10, "merged lines on page two: " + merged2);
        for (int i = 0; i <= 9; i++) {
            assertEquals(1, count(words, "M" + i), "M" + i);
        }
        float firstMerged2 = (float) merged2.stream().mapToDouble(w -> w.y()).min().orElseThrow();
        float header2 = words.stream().filter(w -> w.text().equals("HDRLEFT") && w.page() == 2)
                .findFirst().orElseThrow().y();
        // Page one ends with the heavy table bottom border under the merged column as well as its neighbour
        boolean closing = false;
        for (Stroke s : ink(r, 1).strokes) {
            closing |= s.horizontal() && Math.abs(s.width() - 3) < 0.01f && s.y0() > 700
                    && s.x0() < 200 && s.x1() > 200;
        }
        assertTrue(closing, "the merged column closes page one with the table bottom border");
        // Page two opens the merged column with the thin border of the boundary under the repeated header
        boolean opening = false;
        for (Stroke s : ink(r, 2).strokes) {
            opening |= s.horizontal() && Math.abs(s.width() - 1) < 0.01f && s.y0() > header2
                    && s.y0() < firstMerged2 && s.x0() < 200 && s.x1() > 200;
        }
        assertTrue(opening, "the merged column opens page two under the repeated header");
    }
}

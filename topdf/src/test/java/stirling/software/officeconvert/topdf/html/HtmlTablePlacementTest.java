package stirling.software.officeconvert.topdf.html;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.model.Block;
import stirling.software.officeconvert.model.Inline;
import stirling.software.officeconvert.model.Table;
import stirling.software.officeconvert.topdf.OfficeToPdf;

/**
 * Locks the exact grid placement of spans: cells are placed left to right in
 * source order, skipping columns taken by rowspans from above, and a colspan
 * truncates before the first taken column inside it. Continuation cells for
 * rowspans sit in the originating columns on each covered row.
 */
class HtmlTablePlacementTest {

    @TempDir
    Path dir;

    Table table(String html) throws IOException {
        Path in = Files.writeString(dir.resolve("t.html"), html, StandardCharsets.UTF_8);
        HtmlTablesTest.Blocks sink = new HtmlTablesTest.Blocks();
        HtmlDocument.write(in, sink);
        for (Block b : sink.blocks) {
            if (b instanceof Table t) {
                return t;
            }
        }
        return null;
    }

    static String textOf(Table.Cell cell) {
        StringBuilder text = new StringBuilder();
        for (var p : cell.flatParagraphs()) {
            for (Inline inline : p.inlines) {
                if (inline instanceof Inline.Text t) {
                    text.append(t.text());
                }
            }
        }
        return text.toString().strip();
    }

    static List<String> rowTexts(Table t, int row) {
        List<String> texts = new ArrayList<>();
        for (Table.Cell c : t.rows.get(row).cells) {
            texts.add(textOf(c));
        }
        return texts;
    }

    @Test
    void cellsSkipColumnsTakenByRowspansAndColspanTruncatesAtTheFirstTakenColumn() throws IOException {
        Table t = table("<table>"
                + "<tr><td rowspan='2'>A</td><td>B</td><td rowspan='2'>C</td><td>D</td></tr>"
                + "<tr><td colspan='2'>E</td><td>F</td></tr>"
                + "<tr><td>G</td><td>H</td><td>I</td><td>J</td></tr>"
                + "</table>");
        assertNotNull(t);
        // Row 1 starts at the first free column (1); its colspan=2 would reach taken column 2, so it truncates to 1.
        assertEquals(List.of("", "E", "", "F"), rowTexts(t, 1));
        assertEquals(1, t.rows.get(1).cells.get(1).gridSpan);
        assertEquals(0, t.rows.get(1).cells.get(1).vMerge);
        assertEquals(2, t.rows.get(1).cells.get(0).vMerge);
        assertEquals(2, t.rows.get(1).cells.get(2).vMerge);
        // F is placed after skipping taken column 2, in column 3.
        assertEquals("F", textOf(t.rows.get(1).cellAt(3)));
        assertEquals(1, t.rows.get(0).cells.get(0).vMerge);
        assertEquals(2, t.rowSpan(0, 0));
        assertEquals(2, t.rowSpan(0, 2));
        assertEquals(4, t.columnWidths.size());
    }

    @Test
    void colspanTruncatesBeforeTheFirstOfSeveralTakenColumns() throws IOException {
        Table t = table("<table>"
                + "<tr><td rowspan='2'>A</td><td>B</td><td rowspan='2'>C</td><td rowspan='2'>D</td><td>E</td></tr>"
                + "<tr><td colspan='4'>F</td><td>G</td></tr>"
                + "</table>");
        assertNotNull(t);
        // Taken in row 1: columns 0, 2, 3. F starts at column 1; columns 2 and 3 are both inside its
        // colspan=4, and truncation is at the first of them, leaving gridSpan 1 (not 3).
        assertEquals(1, t.rows.get(1).cells.get(1).gridSpan);
        assertEquals("F", textOf(t.rows.get(1).cellAt(1)));
        assertEquals("G", textOf(t.rows.get(1).cellAt(4)));
        assertEquals(List.of("", "F", "", "", "G"), rowTexts(t, 1));
        assertEquals(5, t.columnWidths.size());
    }

    @Test
    void blockAndFullWidthSpansKeepTheirGridSpanAndContinuationShape() throws IOException {
        // The 2x2 block and full-width row are the HTML counterparts of the merged elementary
        // cells produced when vertical/horizontal rulings are missing (colspan/rowspan inference).
        Table t = table("<table>"
                + "<tr><td colspan='2' rowspan='2' style='border:2px solid #ff0000;background:#00ff00;"
                + "vertical-align:middle'>BLOCK</td><td>C</td></tr>"
                + "<tr><td>D</td></tr>"
                + "<tr><td colspan='3'>WIDE</td></tr>"
                + "<tr><td>E</td><td>F</td><td>G</td></tr>"
                + "</table>");
        assertNotNull(t);
        Table.Cell origin = t.rows.get(0).cells.get(0);
        assertEquals(2, origin.gridSpan);
        assertEquals(1, origin.vMerge);
        assertEquals(2, t.rowSpan(0, 0));
        assertEquals("C", textOf(t.rows.get(0).cellAt(2)));
        Table.Cell cont = t.rows.get(1).cells.get(0);
        assertEquals(2, cont.gridSpan);
        assertEquals(2, cont.vMerge);
        assertEquals("", textOf(cont));
        assertNotSame(origin, cont);
        assertEquals(origin.top, cont.top);
        assertEquals(origin.right, cont.right);
        assertEquals(0x00ff00, cont.shading);
        assertEquals(Table.VAlign.CENTER, cont.vAlign);
        // D sits in column 2, past the two taken columns of the block.
        assertEquals("D", textOf(t.rows.get(1).cellAt(2)));
        assertEquals(3, t.rows.get(2).cells.get(0).gridSpan);
        assertEquals(0, t.rows.get(2).cells.get(0).vMerge);
        assertEquals(3, t.columnWidths.size());
    }

    @Test
    void rowspanOverflowAndZeroClampAtTheTableEnd() throws IOException {
        Table t = table("<table>"
                + "<tr><td rowspan='99'>OVER</td><td rowspan='0'>ZERO</td><td>A</td></tr>"
                + "<tr><td>B</td></tr>"
                + "<tr><td>C</td></tr>"
                + "</table>");
        assertNotNull(t);
        assertEquals(3, t.rows.size());
        assertEquals(3, t.rowSpan(0, 0));
        assertEquals(3, t.rowSpan(0, 1));
        assertEquals(List.of("", "", "B"), rowTexts(t, 1));
        assertEquals(List.of("", "", "C"), rowTexts(t, 2));
        assertEquals(2, t.rows.get(2).cells.get(0).vMerge);
        assertEquals(2, t.rows.get(2).cells.get(1).vMerge);

        Table last = table("<table border='1'><tr><td>A</td></tr><tr><td rowspan='99'>LAST</td></tr></table>");
        assertNotNull(last);
        assertEquals(2, last.rows.size());
        assertEquals(1, last.rowSpan(1, 0));
        assertEquals(0, last.rows.get(1).cells.get(0).vMerge);
    }

    @Test
    void nestedTableStaysInItsSpannedCellAndContinuationsStayEmpty() throws IOException {
        Table t = table("<table><tr>"
                + "<td rowspan='2' colspan='2'>outer<table>"
                + "<tr><td>IN1</td><td>IN2</td></tr><tr><td>IN3</td><td>IN4</td></tr></table></td>"
                + "<td>R0</td></tr><tr><td>R1</td></tr></table>");
        assertNotNull(t);
        Table.Cell origin = t.rows.get(0).cells.get(0);
        assertEquals(2, origin.gridSpan);
        assertEquals(1, origin.vMerge);
        assertEquals(1, origin.tables.size());
        Table nested = origin.tables.get(0).table();
        assertEquals(2, nested.rows.size());
        assertEquals("IN1", textOf(nested.rows.get(0).cells.get(0)));
        assertEquals("IN4", textOf(nested.rows.get(1).cells.get(1)));
        Table.Cell cont = t.rows.get(1).cells.get(0);
        assertEquals(2, cont.vMerge);
        assertEquals(2, cont.gridSpan);
        assertTrue(cont.tables.isEmpty());
        assertTrue(cont.paragraphs.isEmpty());
        assertEquals("R1", textOf(t.rows.get(1).cellAt(2)));
    }

    @Test
    void largeSpanHeavyTablePlacesEveryRowToTheSameColumnCount() throws IOException {
        // 200 rows: every fourth row opens with a rowspan=4 colspan=2 cell, the rest are plain cells.
        StringBuilder html = new StringBuilder("<table>");
        for (int r = 0; r < 200; r++) {
            html.append("<tr>");
            if (r % 4 == 0) {
                html.append("<td rowspan='4' colspan='2'>S").append(r).append("</td>");
            }
            for (int c = 0; c < 18; c++) {
                html.append("<td>x").append(r).append('_').append(c).append("</td>");
            }
            html.append("</tr>");
        }
        Table t = table(html.append("</table>").toString());
        assertNotNull(t);
        assertEquals(200, t.rows.size());
        assertTrue(t.columnWidths.size() <= HtmlTables.MAX_COLUMNS, t.columnWidths.toString());
        int restarts = 0;
        int continuations = 0;
        for (int r = 0; r < t.rows.size(); r++) {
            int covered = 0;
            for (Table.Cell cell : t.rows.get(r).cells) {
                covered += Math.max(1, cell.gridSpan);
                if (cell.vMerge == 1) {
                    restarts++;
                } else if (cell.vMerge == 2) {
                    continuations++;
                }
            }
            assertEquals(t.columnWidths.size(), covered, "row " + r);
            if (r % 4 == 0) {
                assertEquals("S" + r, textOf(t.rows.get(r).cellAt(0)), "row " + r);
                assertEquals(4, t.rowSpan(r, 0), "row " + r);
            } else {
                assertEquals(2, t.rows.get(r).cellAt(0).vMerge, "row " + r);
            }
        }
        assertEquals(50, restarts);
        assertEquals(150, continuations);
    }

    @Test
    void syntheticFixturePdfMatchesCommittedOutputPositions() throws IOException {
        byte[] input;
        byte[] expectedPdf;
        try (InputStream in = getClass().getResourceAsStream("/synth/table-placement/input.html")) {
            assertNotNull(in, "synth/table-placement/input.html missing from test resources");
            input = in.readAllBytes();
        }
        try (InputStream in = getClass().getResourceAsStream("/synth/table-placement/output.pdf")) {
            assertNotNull(in, "synth/table-placement/output.pdf missing from test resources");
            expectedPdf = in.readAllBytes();
        }
        Path in = Files.write(dir.resolve("input.html"), input);
        Path out = dir.resolve("output.pdf");
        OfficeToPdf.convert(in, out, OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        List<String> expected = positions(expectedPdf);
        List<String> actual = positions(Files.readAllBytes(out));
        assertEquals(expected.size(), actual.size(), "extracted character counts differ");
        for (int i = 0; i < expected.size(); i++) {
            assertEquals(expected.get(i), actual.get(i), "extracted character " + i);
        }
        StringBuilder text = new StringBuilder();
        for (String entry : actual.subList(1, actual.size())) {
            text.append(entry.split("\\|")[1]);
        }
        assertTrue(text.toString().contains("BLOCK"), text.toString());
        assertTrue(text.toString().contains("HEADWIDE"), text.toString());
    }

    private static List<String> positions(byte[] pdf) throws IOException {
        List<String> out = new ArrayList<>();
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            int pages = doc.getNumberOfPages();
            out.add("pages=" + pages);
            for (int page = 1; page <= pages; page++) {
                int pageNo = page;
                PDFTextStripper stripper = new PDFTextStripper() {
                    @Override
                    protected void processTextPosition(TextPosition t) {
                        out.add(pageNo + "|" + t.getUnicode() + "|"
                                + Math.round(t.getXDirAdj() * 100) + "|" + Math.round(t.getYDirAdj() * 100));
                    }
                };
                stripper.setStartPage(page);
                stripper.setEndPage(page);
                stripper.getText(doc);
            }
        }
        return out;
    }
}

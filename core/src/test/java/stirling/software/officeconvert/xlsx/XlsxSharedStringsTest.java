package stirling.software.officeconvert.xlsx;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import stirling.software.officeconvert.sheet.CellStyle;
import stirling.software.officeconvert.sheet.CellValue;
import stirling.software.officeconvert.sheet.NumberFormat;
import stirling.software.officeconvert.sheet.Row;
import stirling.software.officeconvert.sheet.ScriptMarks;
import stirling.software.officeconvert.sheet.WorkbookSink.SheetEnd;
import stirling.software.officeconvert.sheet.WorkbookSink.SheetSetup;

// First-seen shared-string indices and sheet cell references must stay exactly
// as the uncached emission produced them, whatever the repetition pattern.
class XlsxSharedStringsTest {

    private record SST(Element root, List<String> entries) {}

    private static byte[] workbook(List<Row> rows) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (XlsxWriter w = new XlsxWriter(out)) {
            w.startSheet(new SheetSetup("Sheet1", false, true, "", ""));
            for (Row row : rows) {
                w.row(row);
            }
            w.endSheet(new SheetEnd(List.of(), 0, List.of()));
            w.finish("strings", "strings");
        }
        return out.toByteArray();
    }

    private static Row row(int index, Row.Cell... cells) {
        return new Row(index, Float.NaN, List.of(cells));
    }

    private static Row.Cell text(int col, String text) {
        return new Row.Cell(col, CellValue.text(text), CellStyle.DEFAULT);
    }

    private static Row.Cell text(int col, String text, CellStyle style) {
        return new Row.Cell(col, CellValue.text(text), style);
    }

    private static SST sharedStrings(Map<String, byte[]> parts) throws Exception {
        Document doc = XlsxWriterTest.xml(parts.get("xl/sharedStrings.xml"));
        Element root = doc.getDocumentElement();
        List<String> entries = new ArrayList<>();
        NodeList sis = root.getElementsByTagNameNS("*", "si");
        for (int i = 0; i < sis.getLength(); i++) {
            Element si = (Element) sis.item(i);
            NodeList ts = si.getElementsByTagNameNS("*", "t");
            List<String> runs = new ArrayList<>();
            for (int j = 0; j < ts.getLength(); j++) {
                runs.add(ts.item(j).getTextContent());
            }
            entries.add(String.join("|", runs));
        }
        return new SST(root, entries);
    }

    // Cell ref -> [style attribute ("" when absent), <v> text, or null when the cell has no <v>].
    private static Map<String, String[]> cells(Map<String, byte[]> parts) throws Exception {
        Document doc = XlsxWriterTest.xml(parts.get("xl/worksheets/sheet1.xml"));
        NodeList cs = doc.getElementsByTagNameNS("*", "c");
        Map<String, String[]> out = new LinkedHashMap<>();
        for (int i = 0; i < cs.getLength(); i++) {
            Element c = (Element) cs.item(i);
            NodeList vs = c.getElementsByTagNameNS("*", "v");
            out.put(c.getAttribute("r"), new String[] {
                c.getAttribute("s"), vs.getLength() == 0 ? null : vs.item(0).getTextContent()});
        }
        return out;
    }

    @Test
    void repetitiveGridKeepsFirstSeenIndices() throws Exception {
        CellStyle bold = CellStyle.DEFAULT.withBold(true);
        Map<String, byte[]> parts = XlsxWriterTest.parts(workbook(List.of(
                row(0, text(0, "beta"), text(1, "alpha"), text(2, "beta", bold), text(3, "gamma")),
                row(1, text(0, "alpha"), text(1, "beta"), text(2, ""), text(3, "gamma", bold)),
                row(2, text(0, "delta"), text(1, "alpha"), text(2, "gamma"), text(3, "beta")))));

        SST sst = sharedStrings(parts);
        assertEquals("11", sst.root().getAttribute("count"), "every non-empty text cell references a string");
        assertEquals("4", sst.root().getAttribute("uniqueCount"));
        assertEquals(List.of("beta", "alpha", "gamma", "delta"), sst.entries(), "first-seen order");

        Map<String, String[]> cells = cells(parts);
        assertEquals("0", cells.get("A1")[1]);
        assertEquals("1", cells.get("B1")[1]);
        assertEquals("0", cells.get("C1")[1], "bold repeat of beta shares beta's index");
        assertEquals("2", cells.get("D1")[1]);
        assertEquals("1", cells.get("A2")[1]);
        assertEquals("0", cells.get("B2")[1]);
        assertNull(cells.get("C2")[1], "empty cell carries no value");
        assertEquals("2", cells.get("D2")[1]);
        assertEquals("3", cells.get("A3")[1]);
        assertEquals("1", cells.get("B3")[1]);
        assertEquals("2", cells.get("C3")[1]);
        assertEquals("0", cells.get("D3")[1]);
        assertEquals("", cells.get("A1")[0], "default style needs no s attribute");
        assertEquals("1", cells.get("C1")[0], "bold is the second registered style");
        assertEquals("1", cells.get("D2")[0]);
    }

    @Test
    void uniqueStringsControlKeepsRowMajorIndices() throws Exception {
        List<Row> rows = new ArrayList<>();
        for (int r = 0; r < 30; r++) {
            List<Row.Cell> cells = new ArrayList<>();
            for (int c = 0; c < 10; c++) {
                cells.add(text(c, "U" + r + "-" + c));
            }
            rows.add(new Row(r, Float.NaN, cells));
        }
        rows.add(row(30, text(0, "U0-0")));
        Map<String, byte[]> parts = XlsxWriterTest.parts(workbook(rows));

        SST sst = sharedStrings(parts);
        assertEquals("301", sst.root().getAttribute("count"));
        assertEquals("300", sst.root().getAttribute("uniqueCount"));
        assertEquals("U0-0", sst.entries().get(0));
        assertEquals("U29-9", sst.entries().get(299));

        Map<String, String[]> cells = cells(parts);
        assertEquals("0", cells.get("A1")[1]);
        assertEquals("115", cells.get("F12")[1]);
        assertEquals("299", cells.get("J30")[1]);
        assertEquals("0", cells.get("A31")[1], "repeat of the first string points back at entry 0");
    }

    @Test
    void emptyCellsNeverEnterTheStringTable() throws Exception {
        Map<String, byte[]> parts = XlsxWriterTest.parts(workbook(List.of(
                row(0, text(0, ""), new Row.Cell(1, CellValue.number("42", 42, NumberFormat.GENERAL),
                        CellStyle.DEFAULT), text(2, "x")),
                row(1, text(0, ""), text(1, ""), text(2, "x")))));

        SST sst = sharedStrings(parts);
        assertEquals("2", sst.root().getAttribute("count"));
        assertEquals("1", sst.root().getAttribute("uniqueCount"));
        assertEquals(List.of("x"), sst.entries());

        Map<String, String[]> cells = cells(parts);
        assertNull(cells.get("A1")[1]);
        assertEquals("42", cells.get("B1")[1], "numbers stay numeric");
        assertEquals("0", cells.get("C1")[1]);
        assertNull(cells.get("A2")[1]);
        assertNull(cells.get("B2")[1]);
        assertEquals("0", cells.get("C2")[1]);
    }

    @Test
    void richRepeatsShareEntriesPerRunFont() throws Exception {
        CellStyle bold = CellStyle.DEFAULT.withBold(true);
        String rich = "H" + ScriptMarks.SUPER + "2" + ScriptMarks.END + "O";
        Map<String, byte[]> parts = XlsxWriterTest.parts(workbook(List.of(
                row(0, text(0, rich), text(1, "H2O"), text(2, rich),
                        text(3, rich, bold), text(4, rich, bold), text(5, "H2O")))));

        SST sst = sharedStrings(parts);
        assertEquals("6", sst.root().getAttribute("count"));
        assertEquals("3", sst.root().getAttribute("uniqueCount"),
                "bold changes the run font, so it is a distinct rich entry");
        assertEquals(List.of("H|2|O", "H2O", "H|2|O"), sst.entries());

        Map<String, String[]> cells = cells(parts);
        assertEquals("0", cells.get("A1")[1]);
        assertEquals("1", cells.get("B1")[1]);
        assertEquals("0", cells.get("C1")[1]);
        assertEquals("2", cells.get("D1")[1]);
        assertEquals("2", cells.get("E1")[1]);
        assertEquals("1", cells.get("F1")[1]);
    }

    @Test
    void escapeLikeAndControlTextRepeatsKeepEncodedForms() throws Exception {
        Map<String, byte[]> parts = XlsxWriterTest.parts(workbook(List.of(
                row(0, text(0, "_x0041_"), text(1, "\u0001x"), text(2, "_x0041_")))));

        SST sst = sharedStrings(parts);
        assertEquals("3", sst.root().getAttribute("count"));
        assertEquals("2", sst.root().getAttribute("uniqueCount"));
        assertEquals(List.of("_x005F_x0041_", "_x0001_x"), sst.entries());

        Map<String, String[]> cells = cells(parts);
        assertEquals("0", cells.get("A1")[1]);
        assertEquals("1", cells.get("B1")[1]);
        assertEquals("0", cells.get("C1")[1]);
    }

    @Test
    void overLongTextIsTruncatedForInterningButNotForStyle() throws Exception {
        // The only strong-directional character sits past the truncation point:
        // the style must still see it (reading order right-to-left), while the
        // shared string holds the first 32767 characters.
        String raw = "1".repeat(40_000) + "\u05D0";
        Map<String, byte[]> parts = XlsxWriterTest.parts(workbook(List.of(
                row(0, text(0, raw)), row(1, text(0, raw)))));

        SST sst = sharedStrings(parts);
        assertEquals("2", sst.root().getAttribute("count"));
        assertEquals("1", sst.root().getAttribute("uniqueCount"));
        assertEquals("1".repeat(XlsxWriter.MAX_TEXT), sst.entries().get(0));
        String styles = new String(parts.get("xl/styles.xml"), StandardCharsets.UTF_8);
        assertEquals(1, styles.split("readingOrder=\"2\"", -1).length - 1, "one right-to-left xf: " + styles);

        Map<String, String[]> cells = cells(parts);
        assertEquals("0", cells.get("A1")[1]);
        assertEquals("0", cells.get("A2")[1]);
        assertEquals(cells.get("A1")[0], cells.get("A2")[0]);
    }
}

package stirling.software.officeconvert.xlsx;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import stirling.software.officeconvert.sheet.CellStyle;
import stirling.software.officeconvert.sheet.CellValue;
import stirling.software.officeconvert.sheet.NumberFormat;
import stirling.software.officeconvert.sheet.Row;
import stirling.software.officeconvert.sheet.WorkbookSink.NamedRange;
import stirling.software.officeconvert.sheet.WorkbookSink.SheetEnd;
import stirling.software.officeconvert.sheet.WorkbookSink.SheetSetup;

/**
 * PDF-to-XLSX has no conditional-formatting path: cell shading from the PDF arrives as direct styles,
 * looked up per cell in hash maps, and merges/named ranges are emitted once at sheet/workbook end rather
 * than scanned per cell. This locks that in over a grid with many merges and named ranges.
 */
class XlsxWriterCfTest {

    private record Built(byte[] zip, int merges) {}

    private static Built largeGrid() throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        List<CellStyle> styles = new ArrayList<>();
        for (int i = 0; i < 16; i++) {
            styles.add(new CellStyle(11f, i % 2 == 0, false, false, false, -1, 0x100000 + i * 977,
                    CellStyle.Border.NONE, CellStyle.Border.NONE, CellStyle.Border.NONE, CellStyle.Border.NONE,
                    CellStyle.HAlign.GENERAL, CellStyle.VAlign.BOTTOM, false, NumberFormat.GENERAL));
        }
        int merges = 0;
        try (XlsxWriter w = new XlsxWriter(out)) {
            w.startSheet(new SheetSetup("S", false, true, "", ""));
            for (int r = 0; r < 300; r++) {
                List<Row.Cell> cells = new ArrayList<>();
                for (int c = 0; c < 20; c++) {
                    int v = r * 20 + c;
                    boolean merged = v % 10 == 0 && c + 1 < 20;
                    merges += merged ? 1 : 0;
                    cells.add(new Row.Cell(c, CellValue.number(Integer.toString(v), v, NumberFormat.GENERAL),
                            styles.get(v % styles.size()), 1, merged ? 2 : 1));
                }
                w.row(new Row(r, Float.NaN, cells));
            }
            List<NamedRange> names = new ArrayList<>();
            for (int i = 0; i < 200; i++) {
                names.add(new NamedRange("T" + i, 0, 0, Math.min(299, i), 19));
            }
            w.endSheet(new SheetEnd(List.of(), 0, names));
            w.finish("t", "");
        }
        return new Built(out.toByteArray(), merges);
    }

    @Test
    void aLargeGridEmitsDirectStylesOnlyAndNoConditionalFormats() throws Exception {
        Built built = largeGrid();
        Map<String, byte[]> parts = XlsxWriterTest.parts(built.zip());
        String sheet = new String(parts.get("xl/worksheets/sheet1.xml"), StandardCharsets.UTF_8);
        String styles = new String(parts.get("xl/styles.xml"), StandardCharsets.UTF_8);
        String workbook = new String(parts.get("xl/workbook.xml"), StandardCharsets.UTF_8);
        assertFalse(sheet.contains("conditionalFormatting"), sheet.substring(0, 200));
        assertTrue(styles.contains("<dxfs count=\"0\"/>"), styles);
        assertEquals(6000, sheet.split("<c ", -1).length - 1, "one cell element per grid cell");
        assertTrue(sheet.contains("<mergeCells count=\"" + built.merges() + "\">"), "merges emitted once");
        assertEquals(200, workbook.split("<definedName ", -1).length - 1, "named ranges emitted once");
        Built again = largeGrid();
        Map<String, byte[]> second = XlsxWriterTest.parts(again.zip());
        assertEquals(sheet, new String(second.get("xl/worksheets/sheet1.xml"), StandardCharsets.UTF_8));
        assertEquals(styles, new String(second.get("xl/styles.xml"), StandardCharsets.UTF_8));
    }
}

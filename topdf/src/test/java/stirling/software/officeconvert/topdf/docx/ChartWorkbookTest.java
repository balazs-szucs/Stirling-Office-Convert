package stirling.software.officeconvert.topdf.docx;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.junit.jupiter.api.Test;

class ChartWorkbookTest {

    private static byte[] workbook() throws IOException {
        String s = "http://schemas.openxmlformats.org/spreadsheetml/2006/main";
        String r = "http://schemas.openxmlformats.org/officeDocument/2006/relationships";
        String rel = "http://schemas.openxmlformats.org/package/2006/relationships";
        try (ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                ZipOutputStream zip = new ZipOutputStream(bytes, StandardCharsets.UTF_8)) {
            entry(zip, "xl/workbook.xml", "<workbook xmlns=\"" + s + "\" xmlns:r=\"" + r + "\"><sheets>"
                    + "<sheet name=\"Sheet1\" sheetId=\"1\" r:id=\"rId1\"/></sheets></workbook>");
            entry(zip, "xl/_rels/workbook.xml.rels", "<Relationships xmlns=\"" + rel + "\">"
                    + "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/"
                    + "relationships/worksheet\" Target=\"worksheets/sheet1.xml\"/>"
                    + "<Relationship Id=\"rId2\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/"
                    + "relationships/sharedStrings\" Target=\"sharedStrings.xml\"/></Relationships>");
            entry(zip, "xl/sharedStrings.xml", "<sst xmlns=\"" + s + "\"><si><t>SeriesWb</t></si>"
                    + "<si><t>CatAlpha</t></si><si><t>CatBeta</t></si></sst>");
            entry(zip, "xl/worksheets/sheet1.xml", "<worksheet xmlns=\"" + s + "\"><sheetData>"
                    + "<row r=\"1\"><c r=\"A1\" t=\"inlineStr\"><is><t>Plain</t></is></c>"
                    + "<c r=\"B1\" t=\"s\"><v>0</v></c></row>"
                    + "<row r=\"2\"><c r=\"A2\" t=\"s\"><v>1</v></c><c r=\"B2\"><v>10</v></c></row>"
                    + "<row r=\"3\"><c r=\"A3\" t=\"s\"><v>2</v></c>"
                    + "<c r=\"B3\"><f>1+19</f><v>20</v></c></row>"
                    + "</sheetData></worksheet>");
            zip.finish();
            return bytes.toByteArray();
        }
    }

    private static void entry(ZipOutputStream zip, String name, String xml) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(xml.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }

    @Test
    void storedValuesAreReadWithoutEvaluatingFormulas() throws IOException {
        ChartWorkbook workbook = ChartWorkbook.read(workbook());
        assertNotNull(workbook);
        assertEquals("SeriesWb", workbook.string("Sheet1!$B$1"));
        assertEquals("Plain", workbook.string("'Sheet1'!$A$1"));
        assertEquals(List.of("CatAlpha", "CatBeta"), workbook.strings("Sheet1!$A$2:$A$3"));
        assertArrayEquals(new double[] {10, 20}, workbook.numbers("Sheet1!$B$2:$B$3"), 0.0);
        assertEquals(List.of(), workbook.strings("Sheet1!$A:$A"));
        assertEquals(List.of(), workbook.strings("Missing!$A$1:$A$2"));
        assertNull(ChartWorkbook.read(new byte[] {1, 2, 3}));
        assertNull(ChartWorkbook.read(null));
    }
}

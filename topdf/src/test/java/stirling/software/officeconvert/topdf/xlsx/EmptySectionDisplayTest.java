package stirling.software.officeconvert.topdf.xlsx;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class EmptySectionDisplayTest {

    @TempDir Path dir;

    private static String styles(String... codes) {
        StringBuilder numFmts = new StringBuilder();
        StringBuilder xfs = new StringBuilder("<xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\"/>");
        for (int i = 0; i < codes.length; i++) {
            numFmts.append("<numFmt numFmtId=\"").append(164 + i).append("\" formatCode=\"")
                    .append(codes[i].replace("&", "&amp;").replace("\"", "&quot;")).append("\"/>");
            xfs.append("<xf numFmtId=\"").append(164 + i)
                    .append("\" fontId=\"0\" fillId=\"0\" borderId=\"0\" applyNumberFormat=\"1\"/>");
        }
        return "<numFmts count=\"" + codes.length + "\">" + numFmts + "</numFmts>"
                + "<fonts count=\"1\"><font><sz val=\"11\"/><name val=\"Calibri\"/></font></fonts>"
                + "<fills count=\"2\"><fill><patternFill patternType=\"none\"/></fill><fill><patternFill patternType=\"gray125\"/></fill></fills>"
                + "<borders count=\"1\"><border/></borders>"
                + "<cellStyleXfs count=\"1\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\"/></cellStyleXfs>"
                + "<cellXfs count=\"" + (codes.length + 1) + "\">" + xfs + "</cellXfs>";
    }

    @Test
    void anEmptyFormatSectionHidesNegativesAndZeroesLikeExcel() throws Exception {
        String wide = "<cols><col min=\"1\" max=\"1\" width=\"40\" customWidth=\"1\"/></cols>";
        String sheet = wide + "<sheetData>"
                + "<row r=\"1\">" + RawXlsx.number("A1", 1, "-777.5") + "</row>"
                + "<row r=\"2\">" + RawXlsx.number("A2", 1, "888.5") + "</row>"
                + "<row r=\"3\">" + RawXlsx.number("A3", 2, "0") + "</row>"
                + "<row r=\"4\">" + RawXlsx.number("A4", 2, "999") + "</row>"
                + "<row r=\"5\">" + RawXlsx.number("A5", 2, "-666") + "</row>"
                + "</sheetData>";
        byte[] xlsx = new RawXlsx().styles(styles("0.00;;@", "0.00;-0.00;;@")).sheet("S", sheet).bytes();
        String text = XlsxTesting.convert(dir, "empty-section.xlsx", xlsx).all();
        assertFalse(text.contains("777"), text);
        assertTrue(text.contains("888.50"), text);
        assertTrue(text.contains("-666.00"), text);
        assertTrue(text.contains("999.00"), text);
        assertFalse(java.util.Arrays.stream(text.split("\n")).anyMatch(line -> line.trim().equals("0.00")), text);
    }
}

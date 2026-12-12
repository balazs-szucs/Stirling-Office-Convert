package stirling.software.officeconvert.topdf.xlsx;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class FormulaWithoutCacheTest {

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

    private static String sheet(String... rows) {
        return "<cols><col min=\"1\" max=\"8\" width=\"30\" customWidth=\"1\"/></cols><sheetData>"
                + String.join("", rows) + "</sheetData>";
    }

    @Test
    void formulasWithoutCachedValuesAreCalculatedLikeCalcDoes() throws Exception {
        String[] rows = {
            "<row r=\"1\"><c r=\"A1\"><v>7</v></c><c r=\"B1\"><f>A1+A2</f></c></row>",
            "<row r=\"2\"><c r=\"A2\"><v>11</v></c><c r=\"B2\"><f>SUM(A1:A2)</f></c>"
                    + "<c r=\"C2\"><f>B1*3</f></c></row>",
            "<row r=\"3\"><c r=\"A3\" t=\"str\"><f>\"ye\"&amp;\"s-word\"</f></c></row>",
            "<row r=\"4\"><c r=\"A4\"><f>1/0</f></c></row>",
            "<row r=\"5\"><c r=\"A5\" t=\"b\"><f>TRUE()</f></c></row>",
            "<row r=\"6\"><c r=\"A6\"><f>IF(A1&gt;5,\"bigword\",\"smallword\")</f></c></row>",
            "<row r=\"7\"><c r=\"A7\"><f>1+2</f><v>99</v></c></row>",
            "<row r=\"8\"><c r=\"A8\"><f t=\"shared\" ref=\"A8:A9\" si=\"0\">A1*100</f></c></row>",
            "<row r=\"9\"><c r=\"A9\"><f t=\"shared\" si=\"0\"/></c></row>",
            "<row r=\"10\"><c r=\"A10\" s=\"1\"><f>1/8</f></c></row>",
            "<row r=\"11\"><c r=\"A11\" s=\"2\"><f>45296</f></c></row>",
            "<row r=\"12\"><c r=\"A12\"><f>Other!A1+5</f></c><c r=\"B12\"><f>VLOOKUP(A1,A1:A2,1)</f></c></row>",
            "<row r=\"13\"><c r=\"A13\"><f>B13+1</f></c><c r=\"B13\"><f>A13+1</f></c></row>",
        };
        byte[] xlsx = new RawXlsx().styles(styles("0.0%", "yyyy-mm-dd")).sheet("S", sheet(rows)).bytes();
        String text = XlsxTesting.convert(dir, "formula-nocache.xlsx", xlsx).all();
        assertTrue(text.contains("18"), text);
        assertTrue(text.contains("54"), text);
        assertTrue(text.contains("yes-word"), text);
        assertTrue(text.contains("#DIV/0!"), text);
        assertTrue(text.contains("TRUE"), text);
        assertTrue(text.contains("bigword"), text);
        assertTrue(text.contains("99"), text);
        assertTrue(text.contains("700"), text);
        assertTrue(text.contains("1100"), text);
        assertTrue(text.contains("12.5%"), text);
        assertTrue(text.contains("2024-01-05"), text);
        assertFalse(text.contains("smallword"), text);
    }

    @Test
    void aVeryLongDependencyChainIsCappedInsteadOfOverflowingTheStack() throws Exception {
        // A1 = A2+1, A2 = A3+1, ... : each level spends little work, so the work limit
        // alone would let the recursion run until StackOverflowError instead of a result
        int chain = 5000;
        StringBuilder rows = new StringBuilder();
        for (int i = 1; i < chain; i++) {
            rows.append("<row r=\"").append(i).append("\"><c r=\"A").append(i).append("\"><f>A")
                    .append(i + 1).append("+1</f></c></row>");
        }
        rows.append("<row r=\"").append(chain).append("\"><c r=\"A").append(chain)
                .append("\"><f>1</f></c></row>");
        byte[] xlsx = new RawXlsx().sheet("S", sheet(rows.toString())).bytes();
        String text = XlsxTesting.convert(dir, "formula-deep.xlsx", xlsx).all();
        assertTrue(text.contains("1"), text);
        assertFalse(text.contains("5000"), text);
    }

    @Test
    void cachedValuesAreNeverRecalculated() throws Exception {
        String[] rows = {
            "<row r=\"1\"><c r=\"A1\"><f>1+2</f><v>424242</v></c></row>",
            "<row r=\"2\"><c r=\"A2\" t=\"str\"><f>\"calc\"</f><v>cachedword</v></c></row>",
            "<row r=\"3\"><c r=\"A3\" t=\"e\"><f>1/0</f><v>#VALUE!</v></c></row>",
        };
        byte[] xlsx = new RawXlsx().sheet("S", sheet(rows)).bytes();
        String text = XlsxTesting.convert(dir, "formula-cached.xlsx", xlsx).all();
        assertTrue(text.contains("424242"), text);
        assertTrue(text.contains("cachedword"), text);
        assertTrue(text.contains("#VALUE!"), text);
        assertFalse(text.contains("#DIV/0!"), text);
    }
}

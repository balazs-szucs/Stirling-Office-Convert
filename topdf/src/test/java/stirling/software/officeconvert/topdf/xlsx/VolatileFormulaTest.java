package stirling.software.officeconvert.topdf.xlsx;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class VolatileFormulaTest {

    @TempDir
    Path dir;

    @Test
    void volatileNamesAreFoundOnlyAsCallsOutsideQuotes() {
        for (String f : new String[] {"NOW()", "now ()", "TODAY()", "RAND()", "RANDBETWEEN(1,100)",
                "OFFSET($B$1,0,0)", "INDIRECT(\"B1\")", "NOW()+RAND()", "IF(A1>0,TODAY(),0)",
                "_xlfn.NOW()", "SUM(OFFSET(A1,1,1))"}) {
            assertTrue(VolatileFormulas.contains(f), f);
        }
        for (String f : new String[] {"", "SUM(A1:A2)", "1+1", "NOW", "NOW1()", "XNOW()", "RANDARRAY(2,2)",
                "\"NOW()\"", "\"a\"\"b\"&TODAY", "'NOW('!A1", "MYFUNC(\"RAND()\")", "RANDBETWEEN"}) {
            assertFalse(VolatileFormulas.contains(f), f);
        }
        assertFalse(VolatileFormulas.contains(null));
    }

    private static String cell(String ref, String formula, String cached) {
        return "<c r=\"" + ref + "\"><f>" + formula + "</f><v>" + cached + "</v></c>";
    }

    // Absurd stored values on purpose: each one differs from anything a recalculation would produce now
    // (today's date, a fresh random number, or the 7 in B1 that OFFSET and INDIRECT point at)
    static byte[] workbook() {
        String data = "<sheetData>"
                + "<row r=\"1\">" + RawXlsx.inline("A1", "volatile-probe") + RawXlsx.number("B1", 0, "7") + "</row>"
                + "<row r=\"2\">" + RawXlsx.inline("A2", "NOWcell") + cell("B2", "NOW()", "45000.5") + "</row>"
                + "<row r=\"3\">" + RawXlsx.inline("A3", "TODAYcell") + cell("B3", "TODAY()", "44927") + "</row>"
                + "<row r=\"4\">" + RawXlsx.inline("A4", "RANDcell") + cell("B4", "RAND()", "0.424242") + "</row>"
                + "<row r=\"5\">" + RawXlsx.inline("A5", "RANDBETWEENcell")
                + cell("B5", "RANDBETWEEN(1,100)", "42") + "</row>"
                + "<row r=\"6\">" + RawXlsx.inline("A6", "OFFSETcell") + cell("B6", "OFFSET($B$1,0,0)", "99999")
                + "</row>"
                + "<row r=\"7\">" + RawXlsx.inline("A7", "INDIRECTcell") + cell("B7", "INDIRECT(&quot;B1&quot;)",
                        "88888")
                + "</row>"
                + "<row r=\"8\">" + RawXlsx.inline("A8", "nested-cell") + cell("B8", "NOW()+RAND()", "45001.25")
                + "</row>"
                + "<row r=\"9\">" + RawXlsx.inline("A9", "plain-formula") + cell("B9", "1+1", "2") + "</row>"
                + "<row r=\"10\">" + RawXlsx.inline("A10", "shared-cell")
                + "<c r=\"B10\"><f t=\"shared\" ref=\"B10:B11\">RAND()</f><v>0.111111</v></c></row>"
                + "<row r=\"11\">" + RawXlsx.inline("A11", "shared-next")
                + "<c r=\"B11\"><f t=\"shared\" si=\"0\"/><v>0.222222</v></c></row>"
                + "<row r=\"12\">" + RawXlsx.inline("A12", "literal-cell")
                + "<c r=\"B12\" t=\"str\"><f>&quot;NOW()&quot;</f><v>NOW()</v></c></row>"
                + "</sheetData>";
        return new RawXlsx().sheet("S", data).bytes();
    }

    @Test
    void volatileCellsShowTheirStoredValuesOnEveryConversion() throws Exception {
        byte[] xlsx = workbook();
        XlsxTesting.Converted first = XlsxTesting.convert(dir, "volatile1.xlsx", xlsx);
        XlsxTesting.Converted second = XlsxTesting.convert(dir, "volatile2.xlsx", xlsx);
        for (String stored : new String[] {"45000.5", "44927", "0.424242", "42", "99999", "88888", "45001.25",
                "0.111111", "0.222222", "NOW()"}) {
            assertTrue(first.all().contains(stored), stored + " missing from:\n" + first.all());
        }
        // Recalculating instead would have shown B1's 7 for OFFSET and INDIRECT, and a fresh RAND and date
        assertEquals(first.all(), second.all());
        List<String> volatileWarnings = first.result().warnings().stream()
                .filter(w -> w.contains("volatile formulas")).toList();
        assertEquals(1, volatileWarnings.size(), first.result().warnings().toString());
        assertTrue(volatileWarnings.get(0).contains("Sheet S"), volatileWarnings.toString());
        assertTrue(volatileWarnings.get(0).contains("not recalculated"), volatileWarnings.toString());
        assertEquals(volatileWarnings, second.result().warnings().stream()
                .filter(w -> w.contains("volatile formulas")).toList());
    }

    @Test
    void aWorkbookWithoutVolatileFormulasHasNoVolatileWarning() throws Exception {
        String data = "<sheetData><row r=\"1\">" + RawXlsx.inline("A1", "plain")
                + cell("B1", "1+1", "2") + "</row>"
                + "<row r=\"2\">" + RawXlsx.inline("A2", "literal")
                + "<c r=\"B2\" t=\"str\"><f>&quot;NOW()&quot;</f><v>NOW()</v></c></row></sheetData>";
        XlsxTesting.Converted c = XlsxTesting.convert(dir, "plain.xlsx",
                new RawXlsx().sheet("S", data).bytes());
        assertTrue(c.all().contains("NOW()"), c.all());
        assertTrue(c.result().warnings().stream().noneMatch(w -> w.contains("volatile")),
                c.result().warnings().toString());
    }

    @Test
    void volatileConditionalFormatsAreNotAppliedAndAreReported() throws Exception {
        String styles = "<fonts count=\"1\"><font><sz val=\"11\"/><name val=\"Arial\"/></font></fonts><fills count=\"2\">"
                + "<fill><patternFill patternType=\"none\"/></fill><fill><patternFill patternType=\"gray125\"/></fill>"
                + "</fills><borders count=\"1\"><border/></borders><cellXfs count=\"1\"><xf numFmtId=\"0\" fontId=\"0\""
                + " fillId=\"0\" borderId=\"0\"/></cellXfs><dxfs count=\"1\"><dxf>"
                + "<fill><patternFill><bgColor rgb=\"FFFFC7CE\"/></patternFill></fill></dxf></dxfs>";
        String cf = "<conditionalFormatting sqref=\"A2:A3\"><cfRule type=\"expression\" dxfId=\"0\" priority=\"1\">"
                + "<formula>RAND()&gt;0</formula></cfRule></conditionalFormatting>"
                + "<conditionalFormatting sqref=\"A4:A5\"><cfRule type=\"cellIs\" dxfId=\"0\" priority=\"2\""
                + " operator=\"greaterThan\"><formula>TODAY()</formula></cfRule></conditionalFormatting>";
        String data = "<sheetData>"
                + "<row r=\"2\">" + RawXlsx.inline("A2", "CfRand") + RawXlsx.number("B2", 0, "1") + "</row>"
                + "<row r=\"3\">" + RawXlsx.inline("A3", "CfRand2") + RawXlsx.number("B3", 0, "2") + "</row>"
                + "<row r=\"4\">" + RawXlsx.inline("A4", "CfToday") + RawXlsx.number("B4", 0, "3") + "</row>"
                + "<row r=\"5\">" + RawXlsx.inline("A5", "CfToday2") + RawXlsx.number("B5", 0, "4") + "</row>"
                + "</sheetData>" + cf;
        byte[] xlsx = new RawXlsx().styles(styles).sheet("S", data).bytes();
        Path in = stirling.software.officeconvert.topdf.testing.Fixtures.write(dir, "cfvolatile.xlsx", xlsx);
        Path out = dir.resolve("cfvolatile.pdf");
        stirling.software.officeconvert.topdf.OfficeToPdf.convert(in, out);
        BufferedImage img = XlsxContentTest.page(out);
        for (String word : new String[] {"CfRand", "CfRand2", "CfToday", "CfToday2"}) {
            int[] at = XlsxContentTest.find(img, word, out);
            Color c = XlsxContentTest.at(img, at[0] - 2, at[1]);
            assertTrue(c.getGreen() > 240, word + " highlighted by a volatile rule: " + c);
        }
        XlsxTesting.Converted converted = XlsxTesting.convert(dir, "cfvolatile2.xlsx", xlsx);
        List<String> warnings = converted.result().warnings().stream()
                .filter(w -> w.contains("conditional formats were not applied")).toList();
        assertEquals(1, warnings.size(), converted.result().warnings().toString());
        assertTrue(warnings.get(0).contains("volatile"), warnings.toString());
    }
}

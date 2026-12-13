package stirling.software.officeconvert.topdf.xlsx;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.topdf.OfficeToPdf;
import stirling.software.officeconvert.topdf.testing.Fixtures;

class CfRangeCacheTest {

    @TempDir
    Path dir;

    private static final String STYLES = "<fonts count=\"1\"><font><sz val=\"11\"/><name val=\"Arial\"/></font></fonts><fills count=\"2\">"
            + "<fill><patternFill patternType=\"none\"/></fill><fill><patternFill patternType=\"gray125\"/></fill>"
            + "</fills><borders count=\"1\"><border/></borders><cellXfs count=\"1\"><xf numFmtId=\"0\" fontId=\"0\""
            + " fillId=\"0\" borderId=\"0\"/></cellXfs><dxfs count=\"2\"><dxf><font><color rgb=\"FF9C0006\"/></font>"
            + "<fill><patternFill><bgColor rgb=\"FFFFC7CE\"/></patternFill></fill></dxf>"
            + "<dxf><fill><patternFill><bgColor rgb=\"FFC6EFCE\"/></patternFill></fill></dxf></dxfs>";

    private Path convert(String name, byte[] xlsx) throws Exception {
        Path in = Fixtures.write(dir, name + ".xlsx", xlsx);
        Path out = dir.resolve(name + ".pdf");
        OfficeToPdf.convert(in, out);
        return out;
    }

    private static void resetCounters() {
        Overlays.rangeBuilds = 0;
        Overlays.rangeSorts = 0;
    }

    private static byte[] gridWorkbook(String cf) {
        StringBuilder data = new StringBuilder("<sheetData>");
        String[] cols = {"B", "C", "D", "E"};
        for (int r = 2; r <= 61; r++) {
            data.append("<row r=\"").append(r).append("\">");
            for (int c = 0; c < cols.length; c++) {
                data.append(RawXlsx.number(cols[c] + r, 0, Integer.toString((r * 7 + c * 131) % 1000)));
            }
            data.append("</row>");
        }
        data.append("</sheetData>");
        return new RawXlsx().styles(STYLES).sheet("S", data + cf).bytes();
    }

    @Test
    void manyRulesSharingOneRangeBuildAndSortItOnce() throws Exception {
        StringBuilder cf = new StringBuilder("<conditionalFormatting sqref=\"B2:E61\">");
        for (int i = 0; i < 120; i++) {
            cf.append("<cfRule type=\"cellIs\" dxfId=\"").append(i % 2).append("\" priority=\"").append(i + 1)
                    .append("\" operator=\"greaterThan\"><formula>").append((i * 37) % 1000)
                    .append("</formula></cfRule>");
        }
        cf.append("</conditionalFormatting>");
        cf.append("<conditionalFormatting sqref=\"B2:E61\"><cfRule type=\"colorScale\" priority=\"121\"><colorScale>"
                        + "<cfvo type=\"min\"/><cfvo type=\"max\"/><color rgb=\"FFF8696B\"/><color rgb=\"FF63BE7B\"/>"
                        + "</colorScale></cfRule></conditionalFormatting>");
        cf.append("<conditionalFormatting sqref=\"B2:E61\"><cfRule type=\"dataBar\" priority=\"122\"><dataBar>"
                        + "<cfvo type=\"min\"/><cfvo type=\"max\"/><color rgb=\"FF638EC6\"/></dataBar></cfRule>"
                        + "</conditionalFormatting>");
        cf.append("<conditionalFormatting sqref=\"B2:E61\"><cfRule type=\"iconSet\" priority=\"123\">"
                        + "<iconSet iconSet=\"3TrafficLights1\"><cfvo type=\"percent\" val=\"0\"/>"
                        + "<cfvo type=\"percent\" val=\"33\"/><cfvo type=\"percent\" val=\"67\"/></iconSet></cfRule>"
                        + "</conditionalFormatting>");
        resetCounters();
        convert("shared", gridWorkbook(cf.toString()));
        assertEquals(1, Overlays.rangeBuilds, "123 rules over one range collect its cells once");
        assertEquals(1, Overlays.rangeSorts, "colour scale, data bar and icon set sort the shared range once");

        String distinct = "<conditionalFormatting sqref=\"B2:B61\"><cfRule type=\"cellIs\" dxfId=\"0\" priority=\"1\""
                + " operator=\"greaterThan\"><formula>1</formula></cfRule></conditionalFormatting>"
                + "<conditionalFormatting sqref=\"C2:C61\"><cfRule type=\"cellIs\" dxfId=\"0\" priority=\"2\""
                + " operator=\"greaterThan\"><formula>1</formula></cfRule></conditionalFormatting>"
                + "<conditionalFormatting sqref=\"D2:D61\"><cfRule type=\"cellIs\" dxfId=\"0\" priority=\"3\""
                + " operator=\"greaterThan\"><formula>1</formula></cfRule></conditionalFormatting>";
        resetCounters();
        convert("distinct", gridWorkbook(distinct));
        assertEquals(3, Overlays.rangeBuilds, "unshared ranges are still collected per rule");
    }

    @Test
    void overlappingRangesKeepPriorityPrecedence() throws Exception {
        String cf = "<conditionalFormatting sqref=\"B2:B7\"><cfRule type=\"cellIs\" dxfId=\"0\" priority=\"2\""
                + " operator=\"greaterThan\"><formula>45</formula></cfRule></conditionalFormatting>"
                + "<conditionalFormatting sqref=\"B2:B7\"><cfRule type=\"colorScale\" priority=\"3\"><colorScale>"
                + "<cfvo type=\"min\"/><cfvo type=\"max\"/><color rgb=\"FFF8696B\"/><color rgb=\"FF63BE7B\"/>"
                + "</colorScale></cfRule></conditionalFormatting>"
                + "<conditionalFormatting sqref=\"B5:B7\"><cfRule type=\"cellIs\" dxfId=\"1\" priority=\"1\""
                + " operator=\"lessThan\"><formula>55</formula></cfRule></conditionalFormatting>";
        StringBuilder data = new StringBuilder("<sheetData>");
        for (int i = 2; i <= 7; i++) {
            data.append("<row r=\"").append(i).append("\">")
                    .append(RawXlsx.number("B" + i, 0, Integer.toString(i * 10))).append("</row>");
        }
        data.append("</sheetData>");
        byte[] xlsx = new RawXlsx().styles(STYLES).sheet("S", data + cf).bytes();
        resetCounters();
        Path out = convert("overlap", xlsx);
        assertEquals(2, Overlays.rangeBuilds, "B2:B7 shared by two rules, B5:B7 built separately");
        assertEquals(1, Overlays.rangeSorts);
        BufferedImage img = XlsxContentTest.page(out);
        Color min = at(img, XlsxContentTest.find(img, "20", out));
        assertTrue(min.getRed() > 200 && min.getGreen() < 150, "colour-scale minimum " + min);
        Color mid = at(img, XlsxContentTest.find(img, "40", out));
        assertTrue(mid.getRed() > 150 && mid.getRed() < 220 && mid.getGreen() > 110 && mid.getGreen() < 170,
                "colour-scale middle " + mid);
        Color both = at(img, XlsxContentTest.find(img, "50", out));
        assertTrue(both.getGreen() > 220 && both.getRed() < 230,
                "priority 1 rule wins where it and the priority 2 rule both match " + both);
        Color pink = at(img, XlsxContentTest.find(img, "60", out));
        assertTrue(pink.getRed() > 240 && pink.getGreen() > 170 && pink.getGreen() < 225, "pink cellIs fill " + pink);
    }

    private static Color at(BufferedImage img, int[] word) {
        return XlsxContentTest.at(img, word[0] - 4, word[1]);
    }

    @Test
    void textRulesSharingARangeApplyInPriorityOrder() throws Exception {
        String cf = "<conditionalFormatting sqref=\"A2:A7\">"
                + "<cfRule type=\"containsText\" dxfId=\"0\" priority=\"1\" text=\"apple\">"
                + "<formula>NOT(ISERROR(SEARCH(\"apple\",A2)))</formula></cfRule>"
                + "<cfRule type=\"duplicateValues\" dxfId=\"1\" priority=\"2\"/>"
                + "</conditionalFormatting>";
        String[] words = {"Apple", "banana", "Apple", "cherry", "BANANA", "date"};
        StringBuilder data = new StringBuilder("<sheetData>");
        for (int i = 0; i < words.length; i++) {
            data.append("<row r=\"").append(i + 2).append("\">")
                    .append(RawXlsx.inline("A" + (i + 2), words[i])).append("</row>");
        }
        data.append("</sheetData>");
        byte[] xlsx = new RawXlsx().styles(STYLES).sheet("S", data + cf).bytes();
        resetCounters();
        Path out = convert("text", xlsx);
        assertEquals(1, Overlays.rangeBuilds);
        BufferedImage img = XlsxContentTest.page(out);
        // "Apple" matches both rules; the priority 1 fill (pink) is applied last and wins.
        Color apple = XlsxContentTest.at(img, XlsxContentTest.find(img, "Apple", out)[0] - 2,
                XlsxContentTest.find(img, "Apple", out)[1]);
        assertTrue(apple.getRed() > 240 && apple.getGreen() < 220, "containsText fill wins on Apple " + apple);
        Color banana = XlsxContentTest.at(img, XlsxContentTest.find(img, "banana", out)[0] - 2,
                XlsxContentTest.find(img, "banana", out)[1]);
        assertTrue(banana.getGreen() > 220, "duplicateValues fill on banana " + banana);
        Color cherry = XlsxContentTest.at(img, XlsxContentTest.find(img, "cherry", out)[0] - 2,
                XlsxContentTest.find(img, "cherry", out)[1]);
        assertTrue(cherry.getGreen() > 240 && cherry.getRed() > 240, "unmatched cell stays white " + cherry);
    }

    @Test
    void aSheetWithoutConditionalFormatsBuildsNoRanges() throws Exception {
        String data = "<sheetData><row r=\"2\">" + RawXlsx.number("B2", 0, "42") + "</row></sheetData>";
        byte[] xlsx = new RawXlsx().styles(STYLES).sheet("S", data).bytes();
        resetCounters();
        Path out = convert("nocf", xlsx);
        assertEquals(0, Overlays.rangeBuilds);
        assertEquals(0, Overlays.rangeSorts);
        assertTrue(XlsxContentTest.page(out) != null);
    }
}

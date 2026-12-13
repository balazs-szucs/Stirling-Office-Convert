package stirling.software.officeconvert.topdf.xlsx;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.nio.file.Path;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// A pivot table prints from the result cells Excel cached in the sheet itself, however the cache and
// definition parts beside them are ignored; a sparkline prints from the x14 group in the sheet's extLst,
// reading its values back out of the cached cells it points at
class XlsxPivotSparklineTest {

    @TempDir
    Path dir;

    private static String sparkExt(String groups) {
        return "<extLst><ext uri=\"{05C60535-1F79-4E73-B960-9F3072372D36}\""
                + " xmlns:x14=\"http://schemas.microsoft.com/office/spreadsheetml/2009/9/main\">"
                + "<x14:sparklineGroups xmlns:xm=\"http://schemas.microsoft.com/office/excel/2006/main\">"
                + groups + "</x14:sparklineGroups></ext></extLst>";
    }

    private static String group(String type, String seriesRgb, String extra, String colorExtra, String f,
            String sqref) {
        return "<x14:sparklineGroup type=\"" + type + "\" " + extra + ">"
                + "<x14:colorSeries><xm:color rgb=\"" + seriesRgb + "\"/></x14:colorSeries>" + colorExtra
                + "<x14:sparklines><x14:sparkline><xm:f>" + f + "</xm:f><xm:sqref>" + sqref
                + "</xm:sqref></x14:sparkline></x14:sparklines></x14:sparklineGroup>";
    }

    private static RawXlsx probe() {
        String data = "<sheetData><row r=\"1\">" + RawXlsx.inline("A1", "Region")
                + RawXlsx.inline("B1", "Product") + RawXlsx.inline("C1", "Sales") + "</row>"
                + "<row r=\"2\">" + RawXlsx.inline("A2", "East") + RawXlsx.inline("B2", "Apple")
                + RawXlsx.number("C2", 0, "10") + "</row>"
                + "<row r=\"3\">" + RawXlsx.inline("A3", "East") + RawXlsx.inline("B3", "Banana")
                + RawXlsx.number("C3", 0, "20") + "</row>"
                + "<row r=\"4\">" + RawXlsx.inline("A4", "West") + RawXlsx.inline("B4", "Apple")
                + RawXlsx.number("C4", 0, "5") + "</row>"
                + "<row r=\"5\">" + RawXlsx.inline("A5", "West") + RawXlsx.inline("B5", "Banana")
                + RawXlsx.number("C5", 0, "7") + "</row></sheetData>";
        // The cells Excel calculated for the pivot below: East 10+20, West 5+7, grand total 42
        String report = "<sheetData><row r=\"1\">" + RawXlsx.inline("A1", "Sum of Sales")
                + RawXlsx.inline("B1", "Sales") + "</row>"
                + "<row r=\"2\">" + RawXlsx.inline("A2", "East") + RawXlsx.number("B2", 0, "30") + "</row>"
                + "<row r=\"3\">" + RawXlsx.inline("A3", "West") + RawXlsx.number("B3", 0, "12") + "</row>"
                + "<row r=\"4\">" + RawXlsx.inline("A4", "Grand Total") + RawXlsx.number("B4", 0, "42")
                + "</row></sheetData>"
                + "<pivotTableParts count=\"1\"><pivotTablePart r:id=\"rIdPT\"/></pivotTableParts>";
        String cacheDef = "<pivotCacheDefinition " + RawXlsx.NS
                + " r:id=\"rIdRec\" dataCaption=\"Values\" recordCount=\"4\">"
                + "<cacheSource type=\"worksheet\"><worksheetSource ref=\"A1:C5\" sheet=\"Data\"/></cacheSource>"
                + "<cacheFields count=\"3\">"
                + "<cacheField name=\"Region\" numFmtId=\"0\"><sharedItems containsSemiMixedTypes=\"0\""
                + " containsString=\"1\" containsNumber=\"0\" containsInteger=\"0\">"
                + "<s v=\"East\"/><s v=\"West\"/></sharedItems></cacheField>"
                + "<cacheField name=\"Product\" numFmtId=\"0\"><sharedItems containsSemiMixedTypes=\"0\""
                + " containsString=\"1\" containsNumber=\"0\" containsInteger=\"0\">"
                + "<s v=\"Apple\"/><s v=\"Banana\"/></sharedItems></cacheField>"
                + "<cacheField name=\"Sales\" numFmtId=\"0\"><sharedItems containsSemiMixedTypes=\"0\""
                + " containsString=\"0\" containsNumber=\"1\" containsInteger=\"1\">"
                + "<n v=\"10\"/><n v=\"20\"/><n v=\"5\"/><n v=\"7\"/></sharedItems></cacheField>"
                + "</cacheFields></pivotCacheDefinition>";
        String records = "<pivotCacheRecords " + RawXlsx.NS + " count=\"4\">"
                + "<r><x v=\"0\"/><x v=\"0\"/><n v=\"10\"/></r><r><x v=\"0\"/><x v=\"1\"/><n v=\"20\"/></r>"
                + "<r><x v=\"1\"/><x v=\"0\"/><n v=\"5\"/></r><r><x v=\"1\"/><x v=\"1\"/><n v=\"7\"/></r>"
                + "</pivotCacheRecords>";
        String table = "<pivotTableDefinition " + RawXlsx.NS
                + " name=\"PivotTable1\" cacheId=\"0\" dataCaption=\"Values\" rowGrandTotals=\"1\""
                + " colGrandTotals=\"0\" showDrill=\"1\">"
                + "<location ref=\"A1:B4\" firstHeaderRow=\"1\" firstDataRow=\"2\" firstDataCol=\"1\"/>"
                + "<pivotFields count=\"3\">"
                + "<pivotField axis=\"axisRow\" showAll=\"0\"><items count=\"3\"><item x=\"0\"/><item x=\"1\"/>"
                + "<item h=\"1\" t=\"default\"/></items></pivotField>"
                + "<pivotField showAll=\"0\"><items count=\"1\"><item h=\"1\" t=\"default\"/></items></pivotField>"
                + "<pivotField dataField=\"1\" showAll=\"0\"><items count=\"1\">"
                + "<item h=\"1\" t=\"default\"/></items></pivotField></pivotFields>"
                + "<rowFields count=\"1\"><field x=\"0\"/></rowFields>"
                + "<dataFields count=\"1\"><dataField name=\"Sum of Sales\" fldGroup=\"2\" baseField=\"0\""
                + " baseItem=\"0\"/></dataFields>"
                + "<styleInfo name=\"PivotStyleLight9\" showRowHeaders=\"1\" showColHeaders=\"1\""
                + " showRowStripes=\"0\" showColStripes=\"0\"/></pivotTableDefinition>";
        String cols = "<cols><col min=\"1\" max=\"1\" width=\"12\" customWidth=\"1\"/>"
                + "<col min=\"2\" max=\"7\" width=\"10\" customWidth=\"1\"/></cols>";
        String trends = cols + "<sheetData><row r=\"1\">" + RawXlsx.inline("A1", "Series")
                + RawXlsx.inline("B1", "M1") + RawXlsx.inline("C1", "M2") + RawXlsx.inline("D1", "M3")
                + RawXlsx.inline("E1", "M4") + RawXlsx.inline("F1", "M5")
                + RawXlsx.inline("G1", "SparkTarget") + "</row>"
                + "<row r=\"2\">" + RawXlsx.inline("A2", "LineRow") + RawXlsx.number("B2", 0, "2")
                + RawXlsx.number("C2", 0, "8") + RawXlsx.number("D2", 0, "4")
                + RawXlsx.number("E2", 0, "9") + RawXlsx.number("F2", 0, "5") + "</row>"
                + "<row r=\"3\">" + RawXlsx.inline("A3", "ColumnRow") + RawXlsx.number("B3", 0, "10")
                + RawXlsx.number("C3", 0, "3") + RawXlsx.number("D3", 0, "6")
                + RawXlsx.number("E3", 0, "2") + RawXlsx.number("F3", 0, "7") + "</row>"
                + "<row r=\"4\">" + RawXlsx.inline("A4", "WinLossRow") + RawXlsx.number("B4", 0, "3")
                + RawXlsx.number("C4", 0, "-2") + RawXlsx.number("D4", 0, "0")
                + RawXlsx.number("E4", 0, "5") + RawXlsx.number("F4", 0, "-1") + "</row></sheetData>";
        String ext = sparkExt(
                group("line", "FFFF0000",
                        "lineWeight=\"1.5\" displayEmptyCellsAs=\"gap\" markers=\"1\" high=\"1\"",
                        "<x14:colorHigh><xm:color rgb=\"FFFF00FF\"/></x14:colorHigh>",
                        "Trends!$B$2:$F$2", "G2")
                + group("column", "FF0000FF",
                        "displayEmptyCellsAs=\"gap\" minAxisType=\"group\" maxAxisType=\"group\"", "",
                        "Trends!$B$3:$F$3", "G3")
                + group("stacked", "FF00B050", "displayEmptyCellsAs=\"gap\"",
                        "<x14:colorNegative><xm:color rgb=\"FFFF0000\"/></x14:colorNegative>",
                        "Trends!$B$4:$F$4", "G4"));
        return new RawXlsx().sheet("Data", data)
                .sheet("Report", report)
                .sheet("Trends", trends + ext)
                .workbookExtra("<pivotCaches><pivotCache cacheId=\"0\" r:id=\"rIdPC\"/></pivotCaches>")
                .rel("xl/workbook.xml", "rIdPC", "pivotCacheDefinition",
                        "pivotCache/pivotCacheDefinition1.xml")
                .part("xl/pivotCache/pivotCacheDefinition1.xml",
                        "application/vnd.openxmlformats-officedocument.spreadsheetml.pivotCacheDefinition+xml",
                        cacheDef)
                .rel("xl/pivotCache/pivotCacheDefinition1.xml", "rIdRec", "pivotCacheRecords",
                        "pivotCacheRecords1.xml")
                .part("xl/pivotCache/pivotCacheRecords1.xml",
                        "application/vnd.openxmlformats-officedocument.spreadsheetml.pivotCacheRecords+xml",
                        records)
                .part("xl/pivotTables/pivotTable1.xml",
                        "application/vnd.openxmlformats-officedocument.spreadsheetml.pivotTable+xml", table)
                .rel("xl/worksheets/sheet2.xml", "rIdPT", "pivotTable", "../pivotTables/pivotTable1.xml");
    }

    @Test
    void pivotResultsAndSparklinesArePrinted() throws Exception {
        XlsxTesting.Converted c = XlsxTesting.convert(dir, "pivot.xlsx", probe().bytes());
        String text = c.all();
        assertTrue(text.contains("Sum of Sales") && text.contains("Grand Total"), text);
        assertTrue(text.contains("East") && text.contains("West"), text);
        assertTrue(text.contains("42") && text.contains("30") && text.contains("12"), text);
        assertTrue(text.contains("SparkTarget") && text.contains("LineRow"), text);
        BufferedImage img = render(dir.resolve("pivot.xlsx.pdf"), 2);
        assertTrue(count(img, px -> px.getRed() > 200 && px.getGreen() < 90 && px.getBlue() < 90) >= 20,
                "red line sparkline (and win/loss negatives)");
        assertTrue(count(img, px -> px.getRed() > 200 && px.getGreen() < 90 && px.getBlue() > 200) >= 2,
                "magenta high marker on the line sparkline");
        assertTrue(count(img, px -> px.getBlue() > 200 && px.getRed() < 90 && px.getGreen() < 90) >= 20,
                "blue column sparkline");
        assertTrue(count(img, px -> px.getGreen() > 120 && px.getRed() < 90 && px.getBlue() < 120) >= 10,
                "green win/loss positives");
    }

    @Test
    void sparklineInAnOtherwiseEmptyColumnStillPrints() throws Exception {
        String cols = "<cols><col min=\"1\" max=\"1\" width=\"12\" customWidth=\"1\"/>"
                + "<col min=\"2\" max=\"3\" width=\"10\" customWidth=\"1\"/>"
                + "<col min=\"4\" max=\"4\" width=\"24\" customWidth=\"1\"/></cols>";
        String data = cols + "<sheetData><row r=\"1\">" + RawXlsx.inline("A1", "Item")
                + RawXlsx.inline("B1", "Val") + RawXlsx.inline("C1", "Val2") + "</row>"
                + "<row r=\"2\">" + RawXlsx.inline("A2", "Trend") + RawXlsx.number("B2", 0, "4")
                + RawXlsx.number("C2", 0, "9") + "</row></sheetData>";
        String ext = sparkExt(group("line", "FFFF0000", "", "", "S!$B$2:$C$2", "D2"));
        byte[] xlsx = new RawXlsx().sheet("S", data + ext).bytes();
        XlsxTesting.convert(dir, "edge.xlsx", xlsx);
        BufferedImage img = render(dir.resolve("edge.xlsx.pdf"), 0);
        assertTrue(count(img, c -> c.getRed() > 200 && c.getGreen() < 90 && c.getBlue() < 90) >= 5,
                "sparkline in the empty column D");
    }

    @Test
    void brokenAndOversizedSparklinesDoNotBreakTheSheet() throws Exception {
        String data = "<sheetData><row r=\"1\">" + RawXlsx.inline("A1", "StillHere") + "</row>"
                + "<row r=\"2\">" + RawXlsx.number("B2", 0, "3") + RawXlsx.number("C2", 0, "7") + "</row>"
                + "</sheetData>";
        String ext = sparkExt(group("line", "FFFF0000", "", "", "NoSuchSheet!$A$1:$A$9", "B2")
                + group("line", "FFFF0000", "", "", "S!$B$2:$Z$5000", "C2")
                + group("bogus", "FFFF0000", "", "", "S!$B$2:$C$2", "D2")
                + group("line", "FFFF0000",
                        "displayEmptyCellsAs=\"zero\" minAxisType=\"group\" maxAxisType=\"group\"", "",
                        "S!$B$2:$C$2", "D2")
                + group("line", "FFFF0000",
                        "minAxisType=\"custom\" manualMin=\"0\" manualMax=\"10\" rightToLeft=\"1\"", "",
                        "S!$B$2:$C$2", "E2")
                + group("column", "FFFF0000", "displayHidden=\"0\"", "", "S!$B$2:$C$2", "F2"));
        byte[] xlsx = new RawXlsx().sheet("S", data + ext).bytes();
        String text = XlsxTesting.convert(dir, "broken.xlsx", xlsx).all();
        assertTrue(text.contains("StillHere"), text);
        BufferedImage img = render(dir.resolve("broken.xlsx.pdf"), 0);
        assertTrue(count(img, px -> px.getRed() > 200 && px.getGreen() < 90 && px.getBlue() < 90) >= 3,
                "zero/group/custom/right-to-left sparkline groups still draw");
    }

    private static BufferedImage render(Path pdf, int page) throws Exception {
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            return new PDFRenderer(doc).renderImageWithDPI(page, 72);
        }
    }

    private interface Shade {
        boolean test(Color c);
    }

    private static int count(BufferedImage img, Shade shade) {
        int n = 0;
        for (int y = 0; y < img.getHeight(); y++) {
            for (int x = 0; x < img.getWidth(); x++) {
                if (shade.test(new Color(img.getRGB(x, y)))) {
                    n++;
                }
            }
        }
        return n;
    }
}

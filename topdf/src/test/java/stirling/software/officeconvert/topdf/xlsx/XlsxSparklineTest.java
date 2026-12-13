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

class XlsxSparklineTest {

    @TempDir
    Path dir;

    private static final String X14 = "http://schemas.microsoft.com/office/spreadsheetml/2009/9/main";

    private static final String XM = "http://schemas.microsoft.com/office/excel/2006/main";

    private static String sparklineGroups(String groups) {
        return "<extLst><ext uri=\"{05C60535-1F79-4E6A-BE8B-FA7019796637}\" xmlns:x14=\"" + X14
                + "\"><x14:sparklineGroups xmlns:xm=\"" + XM + "\">" + groups
                + "</x14:sparklineGroups></ext></extLst>";
    }

    private static String sparkline(String formula, String dest) {
        return "<x14:sparkline><xm:f>" + formula + "</xm:f><xm:sqref>" + dest + "</xm:sqref></x14:sparkline>";
    }

    private static BufferedImage render(Path pdf) throws Exception {
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            return new PDFRenderer(doc).renderImageWithDPI(0, 150);
        }
    }

    private static int near(BufferedImage img, Color target, int tolerance) {
        int count = 0;
        for (int y = 0; y < img.getHeight(); y++) {
            for (int x = 0; x < img.getWidth(); x++) {
                Color c = new Color(img.getRGB(x, y));
                int d = Math.abs(c.getRed() - target.getRed()) + Math.abs(c.getGreen() - target.getGreen())
                        + Math.abs(c.getBlue() - target.getBlue());
                if (d < tolerance) {
                    count++;
                }
            }
        }
        return count;
    }

    @Test
    void lineSparklineIsDrawnFromCachedValuesAndPivotCellsArePrinted() throws Exception {
        String groups = "<x14:sparklineGroup type=\"line\" lineWeight=\"1.5\" displayEmptyCellsAs=\"gap\""
                + " markers=\"1\" high=\"1\">"
                + "<x14:colorSeries rgb=\"FFFF0000\"/><x14:colorMarkers rgb=\"FFFF0000\"/>"
                + "<x14:colorHigh rgb=\"FF00B050\"/>"
                + "<x14:sparklines>" + sparkline("$A$2:$F$2", "G2") + "</x14:sparklines></x14:sparklineGroup>";
        String pivotCells = "<row r=\"5\">" + RawXlsx.inline("A5", "East") + RawXlsx.number("B5", 0, "12345")
                + "</row><row r=\"6\">" + RawXlsx.inline("A6", "West") + RawXlsx.number("B6", 0, "6789")
                + "</row><row r=\"7\">" + RawXlsx.inline("A7", "Total") + RawXlsx.number("B7", 0, "19134")
                + "</row>";
        String data = "<sheetData><row r=\"2\">" + RawXlsx.number("A2", 0, "1") + RawXlsx.number("B2", 0, "5")
                + RawXlsx.number("C2", 0, "2") + RawXlsx.number("D2", 0, "8") + RawXlsx.number("E2", 0, "3")
                + RawXlsx.number("F2", 0, "4") + "</row>" + pivotCells + "</sheetData>" + sparklineGroups(groups);
        RawXlsx x = new RawXlsx().sheet("S", data)
                .part("xl/pivotTables/pivotTable1.xml",
                        "application/vnd.openxmlformats-officedocument.spreadsheetml.pivotTable+xml",
                        "<pivotTableDefinition xmlns=\"" + RawXlsx.MAIN + "\" name=\"Pivot1\" cacheId=\"0\""
                                + " dataCaption=\"Data\"><location ref=\"A5:B7\" firstHeaderRow=\"1\""
                                + " firstDataRow=\"2\" firstDataCol=\"1\"/></pivotTableDefinition>")
                .rel("xl/worksheets/sheet1.xml", "rIdP", "pivotTable", "../pivotTables/pivotTable1.xml");
        Path in = stirling.software.officeconvert.topdf.testing.Fixtures.write(dir, "spark.xlsx", x.bytes());
        Path out = dir.resolve("spark.xlsx.pdf");
        stirling.software.officeconvert.topdf.OfficeToPdf.convert(in, out);
        String text = XlsxTesting.convert(dir, "spark2.xlsx", x.bytes()).all();
        assertTrue(text.contains("East") && text.contains("12345") && text.contains("West")
                && text.contains("19134"), "cached pivot cells: " + text);
        BufferedImage img = render(out);
        int red = near(img, new Color(255, 0, 0), 120);
        int green = near(img, new Color(0, 176, 80), 160);
        assertTrue(red > 80, "line sparkline red pixels: " + red);
        assertTrue(green > 10, "high marker green pixels: " + green);
    }

    @Test
    void columnAndWinLossSparklinesUseTheirOwnColors() throws Exception {
        String groups = "<x14:sparklineGroup type=\"column\" displayEmptyCellsAs=\"zero\">"
                + "<x14:colorSeries rgb=\"FF00B050\"/><x14:sparklines>" + sparkline("$A$2:$F$2", "G2")
                + "</x14:sparklines></x14:sparklineGroup>"
                + "<x14:sparklineGroup type=\"winLoss\" negative=\"1\">"
                + "<x14:colorSeries rgb=\"FF0070C0\"/><x14:colorNegative rgb=\"FFFF0000\"/>"
                + "<x14:sparklines>" + sparkline("$A$3:$F$3", "G3") + "</x14:sparklines></x14:sparklineGroup>";
        String data = "<sheetData>"
                + "<row r=\"2\">" + RawXlsx.number("A2", 0, "2") + RawXlsx.number("B2", 0, "4")
                + RawXlsx.number("C2", 0, "1") + RawXlsx.number("D2", 0, "5") + RawXlsx.number("E2", 0, "3")
                + RawXlsx.number("F2", 0, "2") + "</row>"
                + "<row r=\"3\">" + RawXlsx.number("A3", 0, "3") + RawXlsx.number("B3", 0, "-2")
                + RawXlsx.number("C3", 0, "4") + RawXlsx.number("D3", 0, "-1") + RawXlsx.number("E3", 0, "2")
                + RawXlsx.number("F3", 0, "-3") + "</row></sheetData>" + sparklineGroups(groups);
        RawXlsx x = new RawXlsx().sheet("S", data);
        Path in = stirling.software.officeconvert.topdf.testing.Fixtures.write(dir, "sparkcol.xlsx", x.bytes());
        Path out = dir.resolve("sparkcol.xlsx.pdf");
        stirling.software.officeconvert.topdf.OfficeToPdf.convert(in, out);
        BufferedImage img = render(out);
        int green = near(img, new Color(0, 176, 80), 120);
        int blue = near(img, new Color(0, 112, 192), 120);
        int red = near(img, new Color(255, 0, 0), 120);
        assertTrue(green > 100, "column sparkline green pixels: " + green);
        assertTrue(blue > 50, "winLoss positive blue pixels: " + blue);
        assertTrue(red > 50, "winLoss negative red pixels: " + red);
    }

    @Test
    void synthFixtureConvertsWithSparklinesAndPivotCells() throws Exception {
        Path src = dir.resolve("synth-sparkline.xlsx");
        try (var in = getClass().getResourceAsStream("/synth/xlsx-sparkline/input.xlsx")) {
            org.junit.jupiter.api.Assertions.assertNotNull(in, "synth xlsx-sparkline/input.xlsx missing");
            java.nio.file.Files.copy(in, src);
        }
        Path out = dir.resolve("synth-sparkline.pdf");
        stirling.software.officeconvert.topdf.OfficeToPdf.convert(src, out);
        String text;
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            text = new org.apache.pdfbox.text.PDFTextStripper().getText(doc);
        }
        assertTrue(text.contains("East") && text.contains("12345") && text.contains("19134"),
                "cached pivot cells: " + text);
        BufferedImage img = render(out);
        assertTrue(near(img, new Color(255, 0, 0), 120) > 80, "line sparkline in synth fixture");
        assertTrue(near(img, new Color(0, 176, 80), 120) > 100, "column sparkline in synth fixture");
        assertTrue(near(img, new Color(0, 112, 192), 120) > 50, "winLoss sparkline in synth fixture");
        try (var in = getClass().getResourceAsStream("/synth/xlsx-sparkline/output.pdf")) {
            org.junit.jupiter.api.Assertions.assertNotNull(in, "synth xlsx-sparkline/output.pdf missing");
            Path expected = dir.resolve("synth-sparkline-expected.pdf");
            java.nio.file.Files.copy(in, expected);
            BufferedImage exp = render(expected);
            assertTrue(near(exp, new Color(255, 0, 0), 120) > 80, "line sparkline in recorded output.pdf");
            assertTrue(near(exp, new Color(0, 176, 80), 120) > 100, "column sparkline in recorded output.pdf");
            assertTrue(near(exp, new Color(0, 112, 192), 120) > 50, "winLoss sparkline in recorded output.pdf");
        }
    }

    @Test
    void malformedSparklineIsIgnored() throws Exception {
        String groups = "<x14:sparklineGroup type=\"line\"><x14:colorSeries rgb=\"FFFF0000\"/>"
                + "<x14:sparklines>" + sparkline("$A$2:$B$2", "not-a-cell")
                + sparkline("$Z$99:$Z$100", "G2") + "</x14:sparklines></x14:sparklineGroup>";
        String data = "<sheetData><row r=\"2\">" + RawXlsx.inline("A2", "TextNotNumber")
                + RawXlsx.number("B2", 0, "7") + "</row></sheetData>" + sparklineGroups(groups);
        String text = XlsxTesting.convert(dir, "sparkbad.xlsx", new RawXlsx().sheet("S", data).bytes()).all();
        assertTrue(text.contains("TextNotNumber"), text);
    }
}

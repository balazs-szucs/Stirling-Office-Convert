package stirling.software.officeconvert.topdf.xlsx;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.io.InputStream;
import java.nio.file.Path;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.topdf.testing.ChartXml;
import stirling.software.officeconvert.topdf.testing.Fixtures;

// Embedded charts (xl/charts parts on a worksheet or chart sheet): drawn from their cached values, from the
// cells behind a reference that carries no cache, or from their fallback picture; named in a warning otherwise
class XlsxChartsTest {

    @TempDir
    Path dir;

    private static final String MC = " xmlns:mc=\"http://schemas.openxmlformats.org/markup-compatibility/2006\"";

    private static byte[] resource(String name) throws Exception {
        try (InputStream in = XlsxChartsTest.class.getResourceAsStream(name)) {
            assertNotNull(in, name);
            return in.readAllBytes();
        }
    }

    private static boolean chartWarning(XlsxTesting.Converted c, String part) {
        return c.result().warnings().stream()
                .anyMatch(w -> w.contains("chart") && w.contains("could not be drawn") && w.contains(part));
    }

    @Test
    void synthWorkbookChartsAreDrawnFromTheirReferences() throws Exception {
        // openpyxl writes bar, line and pie charts with references but no cached values
        XlsxTesting.Converted c = XlsxTesting.convert(dir, "input.xlsx", resource("/synth/xlsx-charts/input.xlsx"));
        String text = c.all();
        for (String title : new String[] {"ProbeBarTitle", "ProbeLineTitle", "ProbePieTitle"}) {
            assertTrue(text.contains(title), title + " in " + text);
        }
        // The bar values run to 30, so its axis is scaled past them; an unread chart keeps the empty 0 to 1.2 scale
        assertTrue(text.contains("35"), text);
        assertFalse(text.contains("1.2"), text);
        assertTrue(c.result().warnings().stream().noneMatch(w -> w.contains("chart")), c.result().warnings().toString());

        Path committed = Fixtures.write(dir, "output.pdf", resource("/synth/xlsx-charts/output.pdf"));
        String printed;
        try (PDDocument doc = Loader.loadPDF(committed.toFile())) {
            printed = new PDFTextStripper().getText(doc);
        }
        for (String title : new String[] {"ProbeBarTitle", "ProbeLineTitle", "ProbePieTitle"}) {
            assertTrue(printed.contains(title), title + " in committed output.pdf: " + printed);
        }
        assertTrue(printed.contains("35"), printed);
    }

    @Test
    void referencesWithoutCachesAreReadFromTheCells() throws Exception {
        String chart = ChartXml.bar("RefChart").replaceAll("<c:(?:strCache|numCache)>.*?</c:(?:strCache|numCache)>", "");
        RawXlsx x = new RawXlsx().sheet("Sheet1", "<sheetData><row r=\"1\">" + RawXlsx.inline("A1", "CatAlpha")
                + RawXlsx.inline("B1", "Series") + "</row><row r=\"2\">" + RawXlsx.inline("A2", "CatAlpha")
                + RawXlsx.number("B2", 0, "10") + "</row><row r=\"3\">" + RawXlsx.inline("A3", "CatBeta")
                + RawXlsx.number("B3", 0, "30") + "</row></sheetData><drawing r:id=\"rIdD\"/>");
        drawing(x, 1, XlsxContentTest.anchor(1, 2, 6, 14, XlsxContentTest.chartFrame("rIdC"), ""));
        x.part("xl/charts/chart1.xml", "application/vnd.openxmlformats-officedocument.drawingml.chart+xml", chart)
                .rel("xl/drawings/drawing1.xml", "rIdC", "chart", "../charts/chart1.xml");
        XlsxTesting.Converted c = XlsxTesting.convert(dir, "refs.xlsx", x.bytes());
        assertTrue(c.all().contains("RefChart"), c.all());
        assertFalse(c.all().contains("1.2"), c.all());
        assertFalse(chartWarning(c, "chart1.xml"), c.result().warnings().toString());
    }

    @Test
    void aChartInAChoiceIsDrawnInsteadOfItsFallbackPicture() throws Exception {
        RawXlsx x = workbook(ChartXml.bar("ChoiceChart"),
                alternate(XlsxContentTest.chartFrame("rIdC"), "rIdPic"));
        XlsxTesting.Converted c = XlsxTesting.convert(dir, "choice.xlsx", x.bytes());
        assertTrue(c.all().contains("ChoiceChart"), c.all());
        assertEquals(0, c.images(), c.result().warnings().toString());
    }

    @Test
    void theFallbackPictureIsDrawnWhenTheChartHasNoValues() throws Exception {
        String empty = "<?xml version=\"1.0\" encoding=\"UTF-8\"?><c:chartSpace"
                + " xmlns:c=\"http://schemas.openxmlformats.org/drawingml/2006/chart\"><c:chart/></c:chartSpace>";
        RawXlsx x = workbook(empty, alternate(XlsxContentTest.chartFrame("rIdC"), "rIdPic"));
        XlsxTesting.Converted c = XlsxTesting.convert(dir, "fallback.xlsx", x.bytes());
        assertEquals(1, c.images(), c.result().warnings().toString());
        assertFalse(chartWarning(c, "chart1.xml"), c.result().warnings().toString());
    }

    @Test
    void aChartWithNoValuesAndNoFallbackIsNamedInAWarning() throws Exception {
        String chart = ChartXml.bar("NowhereChart")
                .replaceAll("<c:(?:strCache|numCache)>.*?</c:(?:strCache|numCache)>", "")
                .replace("Sheet1!", "Missing!");
        RawXlsx x = new RawXlsx().sheet("Data", "<sheetData><row r=\"1\">" + RawXlsx.inline("A1", "CellMarker")
                + "</row></sheetData><drawing r:id=\"rIdD\"/>");
        drawing(x, 1, XlsxContentTest.anchor(1, 2, 6, 14, XlsxContentTest.chartFrame("rIdC"), ""));
        x.part("xl/charts/chart1.xml", "application/vnd.openxmlformats-officedocument.drawingml.chart+xml", chart)
                .rel("xl/drawings/drawing1.xml", "rIdC", "chart", "../charts/chart1.xml");
        XlsxTesting.Converted c = XlsxTesting.convert(dir, "nowhere.xlsx", x.bytes());
        assertTrue(c.all().contains("CellMarker"), c.all());
        assertTrue(chartWarning(c, "/xl/charts/chart1.xml"), c.result().warnings().toString());
        assertTrue(c.result().warnings().stream().anyMatch(w -> w.contains("sheet Data")),
                c.result().warnings().toString());
    }

    @Test
    void aChartWhosePartIsMissingIsNamedInAWarning() throws Exception {
        RawXlsx x = new RawXlsx().sheet("Data", "<sheetData><row r=\"1\">" + RawXlsx.inline("A1", "CellMarker")
                + "</row></sheetData><drawing r:id=\"rIdD\"/>");
        drawing(x, 1, XlsxContentTest.anchor(1, 2, 6, 14, XlsxContentTest.chartFrame("rIdGone"), ""));
        XlsxTesting.Converted c = XlsxTesting.convert(dir, "gone.xlsx", x.bytes());
        assertTrue(c.all().contains("CellMarker"), c.all());
        assertTrue(c.result().warnings().stream()
                        .anyMatch(w -> w.contains("chart") && w.contains("Data") && w.contains("drawing1.xml")),
                c.result().warnings().toString());
    }

    private RawXlsx workbook(String chart, String object) {
        RawXlsx x = new RawXlsx().sheet("Data", "<sheetData><row r=\"1\">" + RawXlsx.inline("A1", "CellMarker")
                + "</row></sheetData><drawing r:id=\"rIdD\"/>");
        drawing(x, 1, XlsxContentTest.anchor(1, 2, 6, 14, object, ""));
        x.part("xl/charts/chart1.xml", "application/vnd.openxmlformats-officedocument.drawingml.chart+xml", chart)
                .rel("xl/drawings/drawing1.xml", "rIdC", "chart", "../charts/chart1.xml")
                .binary("xl/media/fallback.png", "png", "image/png", Fixtures.png(16, 16, Color.RED))
                .rel("xl/drawings/drawing1.xml", "rIdPic", "image", "../media/fallback.png");
        return x;
    }

    private static String alternate(String frame, String pic) {
        String fallback = "<xdr:pic><xdr:nvPicPr><xdr:cNvPr id=\"99\" name=\"Fallback\"/><xdr:cNvPicPr/>"
                + "</xdr:nvPicPr><xdr:blipFill><a:blip r:embed=\"" + pic + "\"/><a:stretch><a:fillRect/></a:stretch>"
                + "</xdr:blipFill><xdr:spPr><a:xfrm><a:off x=\"0\" y=\"0\"/><a:ext cx=\"0\" cy=\"0\"/></a:xfrm>"
                + "</xdr:spPr></xdr:pic>";
        return "<mc:AlternateContent><mc:Choice Requires=\"x14\">" + frame + "</mc:Choice><mc:Fallback>" + fallback
                + "</mc:Fallback></mc:AlternateContent>";
    }

    private RawXlsx drawing(RawXlsx x, int sheet, String anchors) {
        return x.part("xl/drawings/drawing1.xml", "application/vnd.openxmlformats-officedocument.drawing+xml",
                "<xdr:wsDr " + XlsxContentTest.XDR + MC + ">" + anchors + "</xdr:wsDr>")
                .rel("xl/worksheets/sheet" + sheet + ".xml", "rIdD", "drawing", "../drawings/drawing1.xml");
    }
}

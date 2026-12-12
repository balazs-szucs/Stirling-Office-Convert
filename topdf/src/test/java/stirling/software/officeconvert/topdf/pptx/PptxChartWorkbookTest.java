package stirling.software.officeconvert.topdf.pptx;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.topdf.testing.ChartXml;
import stirling.software.officeconvert.topdf.testing.Fixtures;

class PptxChartWorkbookTest {

    @TempDir
    Path dir;

    private static byte[] workbook() throws IOException {
        String s = "http://schemas.openxmlformats.org/spreadsheetml/2006/main";
        String r = "http://schemas.openxmlformats.org/officeDocument/2006/relationships";
        try (ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                ZipOutputStream zip = new ZipOutputStream(bytes, StandardCharsets.UTF_8)) {
            entry(zip, "xl/workbook.xml", "<workbook xmlns=\"" + s + "\" xmlns:r=\"" + r + "\"><sheets>"
                    + "<sheet name=\"Sheet1\" sheetId=\"1\" r:id=\"rId1\"/></sheets></workbook>");
            entry(zip, "xl/_rels/workbook.xml.rels",
                    "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                            + "<Relationship Id=\"rId1\" Type=\"" + Fixtures.REL
                            + "worksheet\" Target=\"worksheets/sheet1.xml\"/>"
                            + "<Relationship Id=\"rId2\" Type=\"" + Fixtures.REL
                            + "sharedStrings\" Target=\"sharedStrings.xml\"/></Relationships>");
            entry(zip, "xl/sharedStrings.xml", "<sst xmlns=\"" + s + "\"><si><t>SeriesWb</t></si>"
                    + "<si><t>CatAlpha</t></si><si><t>CatBeta</t></si></sst>");
            entry(zip, "xl/worksheets/sheet1.xml", "<worksheet xmlns=\"" + s + "\"><sheetData>"
                    + "<row r=\"1\"><c r=\"B1\" t=\"s\"><v>0</v></c></row>"
                    + "<row r=\"2\"><c r=\"A2\" t=\"s\"><v>1</v></c><c r=\"B2\"><v>10</v></c></row>"
                    + "<row r=\"3\"><c r=\"A3\" t=\"s\"><v>2</v></c><c r=\"B3\"><v>20</v></c></row>"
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

    private static byte[] chartWithoutCaches(boolean embedded, boolean external) throws IOException {
        Fixtures.Zip z = Fixtures.edit(Decks.deck(ppt -> ppt.createSlide()));
        String chart = ChartXml.bar("ChartNoCache").replaceAll("<c:pt[^>]*><c:v>[^<]*</c:v></c:pt>", "");
        z.put("ppt/charts/chart1.xml", chart);
        z.override("/ppt/charts/chart1.xml", "application/vnd.openxmlformats-officedocument.drawingml.chart+xml");
        z.relationship("/ppt/slides/slide1.xml", "rIdChart", Fixtures.REL + "chart", "../charts/chart1.xml", false);
        z.insertBefore("ppt/slides/slide1.xml", "</p:spTree>", "<p:graphicFrame " + Decks.NS
                + "><p:nvGraphicFramePr><p:cNvPr id=\"9\" name=\"Chart\"/><p:cNvGraphicFramePr/><p:nvPr/>"
                + "</p:nvGraphicFramePr><p:xfrm><a:off x=\"635000\" y=\"635000\"/><a:ext cx=\"6350000\""
                + " cy=\"4064000\"/></p:xfrm><a:graphic><a:graphicData"
                + " uri=\"http://schemas.openxmlformats.org/drawingml/2006/chart\"><c:chart"
                + " xmlns:c=\"http://schemas.openxmlformats.org/drawingml/2006/chart\" r:id=\"rIdChart\"/>"
                + "</a:graphicData></a:graphic></p:graphicFrame>");
        if (external) {
            z.relationship("/ppt/charts/chart1.xml", "rIdWb", Fixtures.REL + "package",
                    "https://example.com/evil.xlsx", true);
        } else if (embedded) {
            z.put("ppt/embeddings/Microsoft_Excel_Worksheet1.xlsx", workbook());
            z.override("/ppt/embeddings/Microsoft_Excel_Worksheet1.xlsx",
                    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
            z.relationship("/ppt/charts/chart1.xml", "rIdWb", Fixtures.REL + "package",
                    "../embeddings/Microsoft_Excel_Worksheet1.xlsx", false);
        }
        return z.bytes();
    }

    @Test
    void aChartWhoseCachesAreEmptyIsDrawnFromItsEmbeddedWorkbook() throws IOException {
        String text = Decks.convert(dir, "nocache.pptx", chartWithoutCaches(true, false)).text();
        assertTrue(text.contains("ChartNoCache") && text.contains("CatAlpha") && text.contains("CatBeta"), text);
        assertTrue(text.contains("20") && !text.contains("1.1"),
                "values 10 and 20 scale the axis, not the empty-cache 0..1.1: " + text);
    }

    @Test
    void withoutAnEmbeddedWorkbookTheChartStillDrawsItsTitle() throws IOException {
        String text = Decks.convert(dir, "nocache-nowb.pptx", chartWithoutCaches(false, false)).text();
        assertTrue(text.contains("ChartNoCache"), text);
        assertFalse(text.contains("CatAlpha"), text);
    }

    private static byte[] chartWithCachesAndEmbedded(byte[] embeddedWorkbook) throws IOException {
        Fixtures.Zip z = Fixtures.edit(Decks.deck(ppt -> ppt.createSlide()));
        z.put("ppt/charts/chart1.xml", ChartXml.bar("ChartWithCache"));
        z.override("/ppt/charts/chart1.xml", "application/vnd.openxmlformats-officedocument.drawingml.chart+xml");
        z.relationship("/ppt/slides/slide1.xml", "rIdChart", Fixtures.REL + "chart", "../charts/chart1.xml", false);
        z.insertBefore("ppt/slides/slide1.xml", "</p:spTree>", "<p:graphicFrame " + Decks.NS
                + "><p:nvGraphicFramePr><p:cNvPr id=\"9\" name=\"Chart\"/><p:cNvGraphicFramePr/><p:nvPr/>"
                + "</p:nvGraphicFramePr><p:xfrm><a:off x=\"635000\" y=\"635000\"/><a:ext cx=\"6350000\""
                + " cy=\"4064000\"/></p:xfrm><a:graphic><a:graphicData"
                + " uri=\"http://schemas.openxmlformats.org/drawingml/2006/chart\"><c:chart"
                + " xmlns:c=\"http://schemas.openxmlformats.org/drawingml/2006/chart\" r:id=\"rIdChart\"/>"
                + "</a:graphicData></a:graphic></p:graphicFrame>");
        z.put("ppt/embeddings/Microsoft_Excel_Worksheet1.xlsx", embeddedWorkbook);
        z.override("/ppt/embeddings/Microsoft_Excel_Worksheet1.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
        z.relationship("/ppt/charts/chart1.xml", "rIdWb", Fixtures.REL + "package",
                "../embeddings/Microsoft_Excel_Worksheet1.xlsx", false);
        return z.bytes();
    }

    @Test
    void aChartWithCompleteCachesNeverLoadsItsEmbeddedWorkbook() throws IOException {
        // The embedded workbook is not even a zip: loading it eagerly would warn and fail
        Decks.Converted converted = Decks.convert(dir, "withcache-brokenwb.pptx",
                chartWithCachesAndEmbedded("not a workbook".getBytes(StandardCharsets.UTF_8)));
        String text = converted.text();
        assertTrue(text.contains("ChartWithCache") && text.contains("CatAlpha") && text.contains("20"), text);
        assertFalse(converted.result().warnings().stream().anyMatch(w -> w.contains("workbook")),
                converted.result().warnings().toString());
    }

    @Test
    void anExternalWorkbookTargetIsNeverFollowed() throws IOException {
        String text = Decks.convert(dir, "nocache-ext.pptx", chartWithoutCaches(false, true)).text();
        assertTrue(text.contains("ChartNoCache"), text);
        assertFalse(text.contains("CatAlpha"), text);
    }
}

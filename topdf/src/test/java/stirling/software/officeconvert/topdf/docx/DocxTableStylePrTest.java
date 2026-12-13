package stirling.software.officeconvert.topdf.docx;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.topdf.testing.TestFonts;

class DocxTableStylePrTest {

    private static final String FONT = "Liberation Sans";

    private static final String DEFAULTS = "<w:docDefaults><w:rPrDefault><w:rPr><w:rFonts w:ascii=\"" + FONT
            + "\" w:hAnsi=\"" + FONT + "\"/><w:sz w:val=\"20\"/></w:rPr></w:rPrDefault><w:pPrDefault><w:pPr>"
            + "<w:spacing w:after=\"0\" w:line=\"240\" w:lineRule=\"auto\"/></w:pPr></w:pPrDefault></w:docDefaults>";

    private static final String HEADER = "203764";

    private static final String LAST = "BFBFBF";

    private static final String FIRST_COL = "C6EFCE";

    private static final String LAST_COL = "FFD966";

    private static final String BAND1 = "D9E1F2";

    private static final String BAND2 = "FCE4D6";

    private static final String VERT1 = "E06666";

    private static final String VERT2 = "6AA84F";

    @TempDir
    Path dir;

    private static String shd(String fill) {
        return "<w:tcPr><w:shd w:val=\"clear\" w:color=\"auto\" w:fill=\"" + fill + "\"/></w:tcPr>";
    }

    private static String branch(String type, String fill, String rPr) {
        return "<w:tblStylePr w:type=\"" + type + "\">" + (rPr == null ? "" : "<w:rPr>" + rPr + "</w:rPr>")
                + (fill == null ? "" : shd(fill)) + "</w:tblStylePr>";
    }

    private static String fullParts() {
        return branch("wholeTable", "EEEEEE", null)
                + branch("firstRow", HEADER, "<w:b/><w:color w:val=\"FFFFFF\"/>")
                + branch("lastRow", LAST, "<w:i/>") + branch("firstCol", FIRST_COL, "<w:b/>")
                + branch("lastCol", LAST_COL, null) + branch("band1Horz", BAND1, "<w:color w:val=\"0000FF\"/>")
                + branch("band2Horz", BAND2, null) + branch("band1Vert", VERT1, null)
                + branch("band2Vert", VERT2, null);
    }

    private static String bandParts() {
        return branch("band1Horz", BAND1, null) + branch("band2Horz", BAND2, null)
                + branch("band1Vert", VERT1, null) + branch("band2Vert", VERT2, null);
    }

    private static String style(String parts, boolean bandSizes) {
        return DEFAULTS + "<w:style w:type=\"table\" w:styleId=\"Probe\"><w:name w:val=\"Probe\"/>"
                + "<w:tblPr>" + (bandSizes
                        ? "<w:tblStyleRowBandSize w:val=\"1\"/><w:tblStyleColBandSize w:val=\"1\"/>"
                        : "")
                + "<w:tblBorders><w:top w:val=\"single\" w:sz=\"4\" w:space=\"0\" w:color=\"808080\"/>"
                + "<w:left w:val=\"single\" w:sz=\"4\" w:space=\"0\" w:color=\"808080\"/>"
                + "<w:bottom w:val=\"single\" w:sz=\"4\" w:space=\"0\" w:color=\"808080\"/>"
                + "<w:right w:val=\"single\" w:sz=\"4\" w:space=\"0\" w:color=\"808080\"/>"
                + "<w:insideH w:val=\"single\" w:sz=\"4\" w:space=\"0\" w:color=\"808080\"/>"
                + "<w:insideV w:val=\"single\" w:sz=\"4\" w:space=\"0\" w:color=\"808080\"/></w:tblBorders></w:tblPr>"
                + parts + "</w:style>";
    }

    private static String cellXml(String label) {
        return "<w:tc><w:tcPr><w:tcW w:w=\"3000\" w:type=\"dxa\"/></w:tcPr>" + DocxDoc.p(label) + "</w:tc>";
    }

    private static String row(String... labels) {
        StringBuilder b = new StringBuilder("<w:tr>");
        for (String label : labels) {
            b.append(cellXml(label));
        }
        return b.append("</w:tr>").toString();
    }

    private static String table(String look, String extraTblPr, String rows) {
        return "<w:tbl><w:tblPr><w:tblStyle w:val=\"Probe\"/><w:tblW w:w=\"9000\" w:type=\"dxa\"/>"
                + "<w:tblLayout w:type=\"fixed\"/>" + look + extraTblPr + "</w:tblPr>"
                + "<w:tblGrid><w:gridCol w:w=\"3000\"/><w:gridCol w:w=\"3000\"/><w:gridCol w:w=\"3000\"/></w:tblGrid>"
                + rows + "</w:tbl>";
    }

    private static String fourRows() {
        return row("HA", "HB", "HC") + row("R1A", "R1B", "R1C") + row("R2A", "R2B", "R2C")
                + row("LA", "LB", "LC");
    }

    private static final String ALL_ON = "<w:tblLook w:val=\"0000\" w:firstRow=\"1\" w:lastRow=\"1\""
            + " w:firstColumn=\"1\" w:lastColumn=\"1\" w:noHBand=\"0\" w:noVBand=\"1\"/>";

    private DocxDoc.Rendered render(String name, String styles, String body) throws IOException {
        return DocxDoc.render(dir, name, new DocxDoc().styles(styles).body(body).bytes());
    }

    private static BufferedImage page(DocxDoc.Rendered r) throws IOException {
        try (PDDocument d = r.open()) {
            return new PDFRenderer(d).renderImageWithDPI(0, 72);
        }
    }

    private static int hex(String fill) {
        return Integer.parseInt(fill, 16);
    }

    private void cell(DocxDoc.Rendered r, BufferedImage img, String label, String fill) throws IOException {
        DocxDoc.Word w = r.word(label);
        int x = Math.round(w.x());
        int y = Math.round(w.y());
        assertEquals(hex(fill), img.getRGB(x + 35, y - 4) & 0xFFFFFF, label + " shading");
        assertEquals(hex(fill), img.getRGB(x + 70, y - 6) & 0xFFFFFF, label + " shading");
    }

    private static Map<String, String> fonts(DocxDoc.Rendered r) throws IOException {
        Map<String, String> out = new HashMap<>();
        try (PDDocument d = r.open()) {
            PDFTextStripper s = new PDFTextStripper() {
                @Override
                protected void writeString(String text, List<TextPosition> positions) {
                    if (!positions.isEmpty()) {
                        out.put(text.strip(), positions.get(0).getFont().getName());
                    }
                }
            };
            s.getText(d);
        }
        return out;
    }

    @Test
    void headerBandingAndSpecialColumnsShadeEveryCell() throws IOException {
        DocxDoc.Rendered r = render("allOn", style(fullParts(), true), table(ALL_ON, "", fourRows()));
        BufferedImage img = page(r);
        for (String label : new String[] {"HA", "HB", "HC"}) {
            cell(r, img, label, HEADER);
        }
        cell(r, img, "R1A", FIRST_COL);
        cell(r, img, "R1B", BAND1);
        cell(r, img, "R1C", LAST_COL);
        cell(r, img, "R2A", FIRST_COL);
        cell(r, img, "R2B", BAND2);
        cell(r, img, "R2C", LAST_COL);
        for (String label : new String[] {"LA", "LB", "LC"}) {
            cell(r, img, label, LAST);
        }
        assertTrue(r.text().contains("R1B"), r.text());
    }

    @Test
    void aHexOnlyTblLookTurnsTheSameRegionsOn() throws IOException {
        DocxDoc.Rendered r = render("hexLook", style(fullParts(), true),
                table("<w:tblLook w:val=\"05E0\"/>", "", fourRows()));
        BufferedImage img = page(r);
        cell(r, img, "HA", HEADER);
        cell(r, img, "R1A", FIRST_COL);
        cell(r, img, "R1B", BAND1);
        cell(r, img, "R1C", LAST_COL);
        cell(r, img, "LB", LAST);
    }

    @Test
    void anAbsentTblLookUsesTheWordDefaultRegions() throws IOException {
        DocxDoc.Rendered r = render("noLook", style(fullParts(), true), table("", "", fourRows()));
        BufferedImage img = page(r);
        for (String label : new String[] {"HA", "HB", "HC"}) {
            cell(r, img, label, HEADER);
        }
        cell(r, img, "R1A", FIRST_COL);
        cell(r, img, "R1B", BAND1);
        cell(r, img, "R1C", BAND1);
        cell(r, img, "R2A", FIRST_COL);
        cell(r, img, "R2B", BAND2);
        cell(r, img, "R2C", BAND2);
        cell(r, img, "LA", FIRST_COL);
        cell(r, img, "LB", BAND1);
        cell(r, img, "LC", BAND1);
    }

    @Test
    void headerRowAndFirstColumnTextIsBold() throws IOException {
        TestFonts.assumeInstalled(FONT, true, FONT);
        DocxDoc.Rendered r = render("boldText", style(fullParts(), true), table(ALL_ON, "", fourRows()));
        Map<String, String> fonts = fonts(r);
        assertTrue(fonts.get("HA").contains("Bold"), fonts.toString());
        assertTrue(fonts.get("R1A").contains("Bold"), fonts.toString());
        assertFalse(fonts.get("R1B").contains("Bold"), fonts.toString());
        assertFalse(fonts.get("R2B").contains("Bold"), fonts.toString());
    }

    @Test
    void bandsPaintNothingWithoutADeclaredBandSize() throws IOException {
        String look = "<w:tblLook w:firstRow=\"0\" w:lastRow=\"0\" w:firstColumn=\"0\" w:lastColumn=\"0\""
                + " w:noHBand=\"0\" w:noVBand=\"0\"/>";
        DocxDoc.Rendered r = render("unsized", style(bandParts(), false),
                table(look, "", row("UA", "UB", "UC") + row("U1A", "U1B", "U1C")));
        BufferedImage img = page(r);
        cell(r, img, "UA", "FFFFFF");
        cell(r, img, "UB", "FFFFFF");
        cell(r, img, "U1B", "FFFFFF");
    }

    @Test
    void aLookFlagOnItsOwnDoesNotShiftTheBands() throws IOException {
        String look = "<w:tblLook w:firstRow=\"1\" w:lastRow=\"0\" w:firstColumn=\"1\" w:lastColumn=\"0\""
                + " w:noHBand=\"0\" w:noVBand=\"1\"/>";
        String rows = row("FA", "FB", "FC") + row("F1A", "F1B", "F1C") + row("F2A", "F2B", "F2C")
                + row("F3A", "F3B", "F3C");
        DocxDoc.Rendered r = render("flagAlone", style(bandParts(), true), table(look, "", rows));
        BufferedImage img = page(r);
        cell(r, img, "FA", BAND1);
        cell(r, img, "FB", BAND1);
        cell(r, img, "F1A", BAND2);
        cell(r, img, "F1B", BAND2);
        cell(r, img, "F2B", BAND1);
        cell(r, img, "F3B", BAND2);
    }

    @Test
    void aVerticalBandWinsOverAHorizontalBand() throws IOException {
        String look = "<w:tblLook w:firstRow=\"0\" w:lastRow=\"0\" w:firstColumn=\"0\" w:lastColumn=\"0\""
                + " w:noHBand=\"0\" w:noVBand=\"0\"/>";
        DocxDoc.Rendered r = render("bothBands", style(bandParts(), true),
                table(look, "", row("VA", "VB", "VC") + row("V1A", "V1B", "V1C")));
        BufferedImage img = page(r);
        cell(r, img, "VA", VERT1);
        cell(r, img, "VB", VERT2);
        cell(r, img, "V1A", VERT1);
        cell(r, img, "V1B", VERT2);
    }

    @Test
    void aBandSizeOfTwoWidensTheStripes() throws IOException {
        String look = "<w:tblLook w:firstRow=\"1\" w:lastRow=\"0\" w:firstColumn=\"0\" w:lastColumn=\"0\""
                + " w:noHBand=\"0\" w:noVBand=\"1\"/>";
        DocxDoc.Rendered r = render("wideBands", style(fullParts(), true),
                table(look, "<w:tblStyleRowBandSize w:val=\"2\"/>", fourRows()));
        BufferedImage img = page(r);
        cell(r, img, "HA", HEADER);
        cell(r, img, "R1B", BAND1);
        cell(r, img, "R2B", BAND1);
        cell(r, img, "LB", BAND2);
    }

    @Test
    void gridBeforeAndSpannedCellsUseTheirGridColumns() throws IOException {
        String rows = row("HA", "HB", "HC")
                + "<w:tr><w:trPr><w:gridBefore w:val=\"1\"/></w:trPr>" + cellXml("GBB") + cellXml("GBC") + "</w:tr>"
                + "<w:tr><w:tc><w:tcPr><w:tcW w:w=\"6000\" w:type=\"dxa\"/><w:gridSpan w:val=\"2\"/></w:tcPr>"
                + DocxDoc.p("SPA") + "</w:tc>" + cellXml("SPC") + "</w:tr>" + row("ZA", "ZB", "ZC");
        DocxDoc.Rendered r = render("gridCols", style(fullParts(), true), table(ALL_ON, "", rows));
        BufferedImage img = page(r);
        cell(r, img, "HA", HEADER);
        cell(r, img, "GBB", BAND1);
        cell(r, img, "GBC", LAST_COL);
        cell(r, img, "SPA", FIRST_COL);
        cell(r, img, "SPC", LAST_COL);
    }
}

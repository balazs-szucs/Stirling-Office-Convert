package stirling.software.officeconvert.topdf.docx;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DocxTableLayoutTest {

    private static final String FONT = "Liberation Sans";

    private static final String STYLES = "<w:docDefaults><w:rPrDefault><w:rPr><w:rFonts w:ascii=\"" + FONT
            + "\" w:hAnsi=\"" + FONT + "\"/><w:sz w:val=\"20\"/></w:rPr></w:rPrDefault><w:pPrDefault><w:pPr>"
            + "<w:spacing w:after=\"0\" w:line=\"240\" w:lineRule=\"auto\"/></w:pPr></w:pPrDefault></w:docDefaults>";

    private static final String BORD = "w:val=\"single\" w:sz=\"6\" w:space=\"0\" w:color=\"000000\"";

    private static final String BORDERS = "<w:tblBorders><w:top " + BORD + "/><w:left " + BORD + "/><w:bottom " + BORD
            + "/><w:right " + BORD + "/><w:insideH " + BORD + "/><w:insideV " + BORD + "/></w:tblBorders>";

    @TempDir
    Path dir;

    private DocxDoc.Rendered render(String name, String table) throws IOException {
        return DocxDoc.render(dir, name,
                new DocxDoc().styles(STYLES).body(DocxDoc.p("Marker") + table + DocxDoc.p("End")).bytes());
    }

    private static String cell(String text, Integer tcw) {
        String pr = tcw == null ? "" : "<w:tcPr><w:tcW w:w=\"" + tcw + "\" w:type=\"dxa\"/></w:tcPr>";
        return "<w:tc>" + pr + DocxDoc.p(text) + "</w:tc>";
    }

    private static String table(String layout, int[] grid, String tblPrExtra, Integer[] tcws, String... texts) {
        StringBuilder gridXml = new StringBuilder();
        for (int g : grid) {
            gridXml.append("<w:gridCol w:w=\"").append(g).append("\"/>");
        }
        StringBuilder cells = new StringBuilder();
        for (int i = 0; i < texts.length; i++) {
            cells.append(cell(texts[i], tcws == null ? null : tcws[i]));
        }
        return "<w:tbl><w:tblPr>" + BORDERS + tblPrExtra + "<w:tblLayout w:type=\"" + layout + "\"/></w:tblPr>"
                + "<w:tblGrid>" + gridXml + "</w:tblGrid><w:tr>" + cells + "</w:tr></w:tbl>";
    }

    private static void gaps(DocxDoc.Rendered r, float first, float second) throws IOException {
        float alpha = r.word("Alpha").x();
        assertEquals(first, r.word("Beta").x() - alpha, 1f, "first column width");
        assertEquals(second, r.word("Gamma").x() - r.word("Beta").x(), 1f, "second column width");
    }

    @Test
    void aFixedTableKeepsItsGridColumnWidthsWhateverTheContent() throws IOException {
        String t = table("fixed", new int[] {1440, 2880, 1440}, "", null,
                "Alpha filler filler filler filler", "Beta", "Gamma gamma gamma");
        gaps(render("fixedgrid", t), 72, 144);
    }

    @Test
    void aFixedTableWiderThanTheColumnKeepsItsGrid() throws IOException {
        String t = table("fixed", new int[] {3600, 3600, 3600}, "", null, "Alpha", "Beta", "Gamma");
        gaps(render("fixedwide", t), 180, 180);
    }

    @Test
    void aFixedTableStretchesItsGridToItsDeclaredDxaWidth() throws IOException {
        String t = table("fixed", new int[] {1440, 1440, 1440}, "<w:tblW w:w=\"7200\" w:type=\"dxa\"/>", null,
                "Alpha", "Beta", "Gamma");
        gaps(render("fixedstretch", t), 120, 120);
    }

    @Test
    void aFixedTableShrinksItsGridToItsDeclaredDxaWidth() throws IOException {
        String t = table("fixed", new int[] {2880, 2880, 2880}, "<w:tblW w:w=\"4320\" w:type=\"dxa\"/>", null,
                "Alpha", "Beta", "Gamma");
        gaps(render("fixedshrink", t), 72, 72);
    }

    @Test
    void anAutofitTableStretchesItsGridToItsDeclaredDxaWidth() throws IOException {
        String t = table("autofit", new int[] {1440, 1440, 1440}, "<w:tblW w:w=\"7200\" w:type=\"dxa\"/>", null,
                "Alpha", "Beta", "Gamma");
        gaps(render("autofitstretch", t), 120, 120);
    }

    @Test
    void aFixedTableSizesItsColumnsFromCellWidthsWhenTheyDisagreeWithTheGridTotal() throws IOException {
        String t = table("fixed", new int[] {1440, 1440, 1440}, "<w:tblW w:w=\"7200\" w:type=\"dxa\"/>",
                new Integer[] {1440, 2880, 2880}, "Alpha", "Beta", "Gamma");
        gaps(render("fixedtcw", t), 72, 144);
    }

    @Test
    void aFixedTableKeepsItsGridWhenCellWidthsOnlyDisagreeIndividually() throws IOException {
        String t = table("fixed", new int[] {1440, 1440, 1440}, "<w:tblW w:w=\"4320\" w:type=\"dxa\"/>",
                new Integer[] {2880, 720, 720}, "Alpha", "Beta", "Gamma");
        gaps(render("fixedgridwins", t), 72, 72);
    }

    @Test
    void aFixedTableWithoutAGridStretchesItsCellWidthsToItsDeclaredWidth() throws IOException {
        String t = table("fixed", new int[] {}, "<w:tblW w:w=\"7200\" w:type=\"dxa\"/>",
                new Integer[] {1440, 1440, 1440}, "Alpha", "Beta", "Gamma");
        gaps(render("fixednogrid", t), 120, 120);
    }

    @Test
    void aCentredFixedTableCentresOnItsDeclaredWidth() throws IOException {
        String t = table("fixed", new int[] {1440, 1440, 1440},
                "<w:tblW w:w=\"7200\" w:type=\"dxa\"/><w:jc w:val=\"center\"/>", null, "Alpha", "Beta", "Gamma");
        DocxDoc.Rendered r = render("fixedcenter", t);
        assertEquals(126 + 5.4f, r.word("Alpha").x(), 1.5f, "centred 360 pt table on a 468 pt column");
        gaps(r, 120, 120);
    }

    @Test
    void aRightAlignedFixedTablePinsItsRightEdgeToTheMargin() throws IOException {
        String t = table("fixed", new int[] {2880, 2880, 2880},
                "<w:tblW w:w=\"4320\" w:type=\"dxa\"/><w:jc w:val=\"right\"/>", null, "Alpha", "Beta", "Gamma");
        DocxDoc.Rendered r = render("fixedright", t);
        assertEquals(324 + 5.4f, r.word("Alpha").x(), 1.5f, "216 pt table pinned to the right margin");
        gaps(r, 72, 72);
    }
}

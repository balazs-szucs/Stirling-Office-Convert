package stirling.software.officeconvert.topdf.docx;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.topdf.testing.Fixtures;

/** Alternative text authored in Word (the "Edit Alt Text" pane writes wp:docPr/@descr) must be harvested when a picture is */
class DocxAltTextTest {

    private static final String STYLES = "<w:docDefaults><w:rPrDefault><w:rPr><w:rFonts w:ascii=\"Liberation Sans\""
            + " w:hAnsi=\"Liberation Sans\"/><w:sz w:val=\"20\"/></w:rPr></w:rPrDefault><w:pPrDefault><w:pPr>"
            + "<w:spacing w:after=\"0\" w:line=\"240\" w:lineRule=\"auto\"/></w:pPr></w:pPrDefault></w:docDefaults>";

    private static final String NO_ALT = "alternative text";

    @TempDir
    Path dir;

    private static long emu(float pt) {
        return Math.round(pt * 12700);
    }

    private static String inlinePic(String docPrAttrs, String cNvPrAttrs) {
        return "<w:p><w:r><w:drawing><wp:inline distT=\"0\" distB=\"0\" distL=\"0\" distR=\"0\">"
                + "<wp:extent cx=\"" + emu(100) + "\" cy=\"" + emu(80) + "\"/>"
                + "<wp:docPr id=\"1\" name=\"p\" " + docPrAttrs + "/>"
                + "<a:graphic><a:graphicData uri=\"http://schemas.openxmlformats.org/drawingml/2006/picture\">"
                + "<pic:pic><pic:nvPicPr><pic:cNvPr id=\"1\" name=\"p\" " + cNvPrAttrs + "/><pic:cNvPicPr/>"
                + "</pic:nvPicPr><pic:blipFill><a:blip r:embed=\"rIdImg\"/><a:stretch><a:fillRect/></a:stretch>"
                + "</pic:blipFill><pic:spPr><a:xfrm><a:off x=\"0\" y=\"0\"/><a:ext cx=\"" + emu(100)
                + "\" cy=\"" + emu(80) + "\"/></a:xfrm><a:prstGeom prst=\"rect\"/></pic:spPr></pic:pic>"
                + "</a:graphicData></a:graphic></wp:inline></w:drawing></w:r></w:p>";
    }

    private List<String> warningsFor(String name, String docPrAttrs, String cNvPrAttrs) throws IOException {
        DocxDoc doc = new DocxDoc().styles(STYLES).media("blue.png", Fixtures.png(4, 4, Color.BLUE), "rIdImg");
        String body = inlinePic(docPrAttrs, cNvPrAttrs) + DocxDoc.p("Marker");
        return DocxDoc.render(dir, name, doc.body(body).bytes()).result().warnings();
    }

    private static boolean lacksAlt(List<String> warnings) {
        return warnings.stream().anyMatch(w -> w.contains(NO_ALT));
    }

    @Test
    void descrOnDocPrIsHarvested() throws IOException {
        List<String> warnings = warningsFor("docpr-descr", "descr=\"Bar chart of quarterly growth\"", "");
        assertFalse(lacksAlt(warnings), "docPr descr must satisfy the alternative-text check: " + warnings);
    }

    @Test
    void descrOnCNvPrIsHarvested() throws IOException {
        List<String> warnings = warningsFor("cnvpr-descr", "", "descr=\"Bar chart of quarterly growth\"");
        assertFalse(lacksAlt(warnings), "pic:cNvPr descr must satisfy the alternative-text check: " + warnings);
    }

    @Test
    void titleFallsBackWhenDescrIsAbsent() throws IOException {
        List<String> warnings = warningsFor("docpr-title", "title=\"Quarterly growth chart\"", "");
        assertFalse(lacksAlt(warnings), "docPr title must be used when descr is absent: " + warnings);
    }

    @Test
    void pictureWithoutAltTextIsReported() throws IOException {
        List<String> warnings = warningsFor("no-alt", "", "");
        assertTrue(lacksAlt(warnings),
                "a picture with neither descr nor title must be reported: " + warnings);
    }

    @Test
    void harvestedPictureStillPaints() throws IOException {
        DocxDoc doc = new DocxDoc().styles(STYLES).media("blue.png", Fixtures.png(4, 4, Color.BLUE), "rIdImg");
        String body = inlinePic("descr=\"Bar chart of quarterly growth\"", "") + DocxDoc.p("Marker");
        DocxDoc.Rendered r = DocxDoc.render(dir, "paints", doc.body(body).bytes());
        assertTrue(r.text().contains("Marker"), "body text must survive alongside the picture");
        assertFalse(lacksAlt(r.result().warnings()));
    }
}

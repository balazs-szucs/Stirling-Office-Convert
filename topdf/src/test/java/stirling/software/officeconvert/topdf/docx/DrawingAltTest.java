package stirling.software.officeconvert.topdf.docx;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.io.IOException;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.topdf.testing.Fixtures;

/**
 * The DOCX drawing alt carriers (wp:docPr/@descr, else @title; pic:cNvPr/@descr) are the
 * segment the EPUB route passes through: HTML layout writes the intermediate DOCX with
 * descr, so the DOCX reader must harvest it and the painter must write it into the PDF
 * as the /Alt of a Figure marked-content property list around the image.
 */
class DrawingAltTest {

    private static final String ALT = "Bar chart of quarterly growth";

    private static final String STYLES = "<w:docDefaults><w:rPrDefault><w:rPr><w:rFonts w:ascii=\"Liberation Sans\""
            + " w:hAnsi=\"Liberation Sans\"/><w:sz w:val=\"20\"/></w:rPr></w:rPrDefault><w:pPrDefault><w:pPr>"
            + "<w:spacing w:after=\"0\" w:line=\"240\" w:lineRule=\"auto\"/></w:pPr></w:pPrDefault></w:docDefaults>";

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

    // /Alt entries of the pages' Figure property lists: PDFBox writes them as named
    // resources, so the content stream itself only shows /Figure /PropN BDC
    private java.util.List<String> altsFor(String name, String docPrAttrs, String cNvPrAttrs) throws IOException {
        DocxDoc doc = new DocxDoc().styles(STYLES).media("blue.png", Fixtures.png(4, 4, Color.BLUE), "rIdImg");
        String body = inlinePic(docPrAttrs, cNvPrAttrs) + DocxDoc.p("Marker");
        var rendered = DocxDoc.render(dir, name, doc.body(body).bytes());
        try (var d = rendered.open()) {
            java.util.List<String> out = new java.util.ArrayList<>();
            for (int i = 0; i < d.getNumberOfPages(); i++) {
                var props = d.getPage(i).getResources().getCOSObject()
                        .getDictionaryObject(org.apache.pdfbox.cos.COSName.PROPERTIES);
                if (props instanceof org.apache.pdfbox.cos.COSDictionary pd) {
                    for (org.apache.pdfbox.cos.COSName key : pd.keySet()) {
                        if (pd.getDictionaryObject(key) instanceof org.apache.pdfbox.cos.COSDictionary p) {
                            String alt = p.getString(org.apache.pdfbox.cos.COSName.ALT);
                            if (alt != null) {
                                out.add(alt.strip());
                            }
                        }
                    }
                }
            }
            return out;
        }
    }

    @Test
    void docPrDescrReachesThePdfFigureAlt() throws IOException {
        assertTrue(altsFor("docpr", "descr=\"" + ALT + "\"", "").contains(ALT),
                "docPr descr must become the Figure /Alt");
    }

    @Test
    void cNvPrDescrReachesThePdfFigureAlt() throws IOException {
        assertTrue(altsFor("cnvpr", "", "descr=\"" + ALT + "\"").contains(ALT),
                "cNvPr descr must become the Figure /Alt");
    }

    @Test
    void titleFallsBackWhenDescrIsAbsent() throws IOException {
        assertTrue(altsFor("title", "title=\"" + ALT + "\"", "").contains(ALT),
                "docPr title must be used when descr is absent");
    }

    @Test
    void pictureWithoutAltGainsNoFigureAlt() throws IOException {
        assertTrue(altsFor("none", "", "").isEmpty(), "no carrier, no /Alt");
    }
}

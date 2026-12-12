package stirling.software.officeconvert.topdf.docx;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSObject;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.topdf.OfficeToPdf;
import stirling.software.officeconvert.topdf.testing.Fixtures;

/**
 * Alt text authored in Word must reach the structure tree as Figure /Alt when structuring is on:
 * wp:docPr descr (else title), pic:cNvPr descr (else title), and VML imagedata/image/shape alt.
 * The same sources fed alt-harvest's per-picture warning; here they feed Figure elements.
 */
class DocxAltTextTest {

    @TempDir
    Path dir;

    private static String pic(String docPr, String cNvPr) {
        return "<w:p><w:r><w:drawing><wp:inline distT=\"0\" distB=\"0\" distL=\"0\" distR=\"0\">"
                + "<wp:extent cx=\"1270000\" cy=\"1016000\"/>"
                + "<wp:docPr id=\"1\" name=\"p\" " + docPr + "/>"
                + "<a:graphic><a:graphicData uri=\"http://schemas.openxmlformats.org/drawingml/2006/picture\">"
                + "<pic:pic><pic:nvPicPr><pic:cNvPr id=\"1\" name=\"p\" " + cNvPr + "/><pic:cNvPicPr/></pic:nvPicPr>"
                + "<pic:blipFill><a:blip r:embed=\"rIdImg\"/><a:stretch><a:fillRect/></a:stretch></pic:blipFill>"
                + "<pic:spPr><a:xfrm><a:off x=\"0\" y=\"0\"/><a:ext cx=\"1270000\" cy=\"1016000\"/></a:xfrm>"
                + "<a:prstGeom prst=\"rect\"/></pic:spPr></pic:pic></a:graphicData></a:graphic>"
                + "</wp:inline></w:drawing></w:r></w:p>";
    }

    private static String vmlShape(String shapeAttrs, String imagedataAttrs) {
        return "<w:p><w:r><w:pict><v:shape id=\"p\" style=\"width:100pt;height:80pt\" " + shapeAttrs + ">"
                + "<v:imagedata r:id=\"rIdImg\" " + imagedataAttrs + "/></v:shape></w:pict></w:r></w:p>";
    }

    private static String vmlImage(String attrs) {
        return "<w:p><w:r><w:pict><v:image style=\"width:100pt;height:80pt\" r:id=\"rIdImg\" " + attrs
                + "/></w:pict></w:r></w:p>";
    }

    private record Out(List<String> figures, String text, List<String> warnings) {}

    private Out convert(String name, String body, boolean structuring) throws IOException {
        DocxDoc doc = new DocxDoc().media("blue.png", Fixtures.png(4, 4, Color.BLUE), "rIdImg");
        Path in = Fixtures.write(dir, name + ".docx", doc.body(body + DocxDoc.p("Marker")).bytes());
        Path out = dir.resolve(name + ".pdf");
        OfficeToPdf.Result result = OfficeToPdf.convert(in, out,
                OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)).structuring(structuring));
        try (PDDocument pdf = Loader.loadPDF(out.toFile())) {
            return new Out(figures(pdf), new PDFTextStripper().getText(pdf), result.warnings());
        }
    }

    private static COSDictionary dict(COSBase base) {
        return base instanceof COSObject object ? (COSDictionary) object.getObject() : (COSDictionary) base;
    }

    private static List<String> figures(PDDocument doc) {
        List<String> out = new ArrayList<>();
        COSBase root = doc.getDocumentCatalog().getCOSObject().getDictionaryObject(COSName.STRUCT_TREE_ROOT);
        if (root != null) {
            walk(dict(root), out, 0);
        }
        return out;
    }

    private static void walk(COSDictionary dict, List<String> out, int depth) {
        if (depth > 12 || dict == null) {
            return;
        }
        COSName type = dict.getCOSName(COSName.S);
        if (type != null && "Figure".equals(type.getName())) {
            out.add(dict.getString(COSName.getPDFName("Alt")));
        }
        COSBase kids = dict.getDictionaryObject(COSName.K);
        List<COSBase> list = new ArrayList<>();
        if (kids instanceof COSArray array) {
            array.forEach(list::add);
        } else if (kids != null) {
            list.add(kids);
        }
        for (COSBase kid : list) {
            if (kid instanceof COSDictionary || kid instanceof COSObject) {
                walk(dict(kid), out, depth + 1);
            }
        }
    }

    private void assertFigureAlt(String name, String body, String alt) throws IOException {
        Out out = convert(name, body, true);
        assertEquals(List.of(alt), out.figures(), name);
        assertTrue(out.text().contains("Marker"), name + ": " + out.text());
    }

    @Test
    void docPrDescrBecomesFigureAlt() throws IOException {
        assertFigureAlt("docpr-descr", pic("descr=\"Bar chart of quarterly growth\"", ""),
                "Bar chart of quarterly growth");
    }

    @Test
    void docPrTitleFallsBackWhenDescrAbsent() throws IOException {
        assertFigureAlt("docpr-title", pic("title=\"Quarterly growth chart\"", ""), "Quarterly growth chart");
    }

    @Test
    void cNvPrDescrBecomesFigureAlt() throws IOException {
        assertFigureAlt("cnvpr-descr", pic("", "descr=\"Line chart of churn by month\""),
                "Line chart of churn by month");
    }

    @Test
    void cNvPrTitleFallsBackWhenDescrAbsent() throws IOException {
        assertFigureAlt("cnvpr-title", pic("", "title=\"Churn chart title\""), "Churn chart title");
    }

    @Test
    void vmlImagedataAltBecomesFigureAlt() throws IOException {
        assertFigureAlt("vml-imagedata-alt", vmlShape("", "alt=\"Legacy chart alt\""), "Legacy chart alt");
    }

    @Test
    void vmlImagedataDescrFallsBackWhenAltAbsent() throws IOException {
        assertFigureAlt("vml-imagedata-descr", vmlShape("", "descr=\"Legacy descr alt\""), "Legacy descr alt");
    }

    @Test
    void vmlImageAltBecomesFigureAlt() throws IOException {
        assertFigureAlt("vml-image-alt", vmlImage("alt=\"Legacy image alt\""), "Legacy image alt");
    }

    @Test
    void vmlShapeAltBecomesFigureAlt() throws IOException {
        assertFigureAlt("vml-shape-alt", vmlShape("alt=\"Legacy shape alt\"", ""), "Legacy shape alt");
    }

    @Test
    void pictureWithoutAltTextHasNoFigure() throws IOException {
        Out out = convert("no-alt", pic("", ""), true);
        assertEquals(List.of(), out.figures());
        assertTrue(out.text().contains("Marker"), out.text());
    }

    @Test
    void structuringOffLeavesAltPictureUntagged() throws IOException {
        Out out = convert("alt-off", pic("descr=\"Bar chart of quarterly growth\"", ""), false);
        assertEquals(List.of(), out.figures());
        assertTrue(out.text().contains("Marker"), out.text());
    }
}

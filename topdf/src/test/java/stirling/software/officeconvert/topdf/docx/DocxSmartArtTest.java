package stirling.software.officeconvert.topdf.docx;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.geom.Point2D;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import org.apache.pdfbox.contentstream.PDFGraphicsStreamEngine;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.graphics.image.PDImage;
import org.apache.pdfbox.util.Matrix;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.topdf.OfficeToPdf;
import stirling.software.officeconvert.topdf.testing.Fixtures;

// SmartArt in DOCX: Office caches the diagram as drawing shapes (dsp), and Word also stores a
// fallback picture for readers that cannot draw the diagram. When the cached shapes are absent
// the fallback picture is the faithful rendering; when there is no picture either, the diagram
// data nodes' text is the last resort instead of an empty placeholder box.
class DocxSmartArtTest {

    private static final String STYLES = "<w:docDefaults><w:rPrDefault><w:rPr><w:rFonts w:ascii=\"Liberation Sans\""
            + " w:hAnsi=\"Liberation Sans\"/><w:sz w:val=\"20\"/></w:rPr></w:rPrDefault><w:pPrDefault><w:pPr>"
            + "<w:spacing w:after=\"0\" w:line=\"240\" w:lineRule=\"auto\"/></w:pPr></w:pPrDefault></w:docDefaults>";

    private static final String DIAGRAM_URI = "http://schemas.openxmlformats.org/drawingml/2006/diagram";

    private static final String PICTURE_URI = "http://schemas.openxmlformats.org/drawingml/2006/picture";

    @TempDir
    Path dir;

    record Picture(float x, float y, float w, float h) {}

    private static final class Ink extends PDFGraphicsStreamEngine {

        final List<Picture> pictures = new ArrayList<>();

        private final float height;

        Ink(PDPage page) {
            super(page);
            height = page.getMediaBox().getHeight();
        }

        @Override
        public void drawImage(PDImage image) {
            Matrix m = getGraphicsState().getCurrentTransformationMatrix();
            pictures.add(new Picture(m.getTranslateX(), height - m.getTranslateY() - m.getScaleY(), m.getScaleX(),
                    m.getScaleY()));
        }

        @Override
        public void appendRectangle(Point2D p0, Point2D p1, Point2D p2, Point2D p3) {}

        @Override
        public void clip(int windingRule) {}

        @Override
        public void moveTo(float x, float y) {}

        @Override
        public void lineTo(float x, float y) {}

        @Override
        public void curveTo(float x1, float y1, float x2, float y2, float x3, float y3) {}

        @Override
        public Point2D getCurrentPoint() {
            return new Point2D.Float();
        }

        @Override
        public void closePath() {}

        @Override
        public void endPath() {}

        @Override
        public void strokePath() {}

        @Override
        public void fillPath(int windingRule) {}

        @Override
        public void fillAndStrokePath(int windingRule) {}

        @Override
        public void shadingFill(COSName shadingName) {}
    }

    private static List<Picture> pictures(DocxDoc.Rendered r) throws IOException {
        List<Picture> out = new ArrayList<>();
        try (PDDocument d = r.open()) {
            Ink ink = new Ink(d.getPage(0));
            ink.processPage(d.getPage(0));
            out.addAll(ink.pictures);
        }
        return out;
    }

    private static long emu(float pt) {
        return Math.round(pt * 12700);
    }

    private DocxDoc doc() {
        return new DocxDoc().styles(STYLES).media("red.png", Fixtures.png(4, 4, Color.RED), "rIdImg");
    }

    private static String diagramInline(float w, float h) {
        return "<wp:inline distT=\"0\" distB=\"0\" distL=\"0\" distR=\"0\"><wp:extent cx=\"" + emu(w) + "\" cy=\""
                + emu(h) + "\"/><wp:docPr id=\"5\" name=\"Diagram\"/><a:graphic><a:graphicData uri=\"" + DIAGRAM_URI
                + "\"><dgm:relIds xmlns:dgm=\"" + DIAGRAM_URI + "\" r:dm=\"rIdDm\" r:lo=\"rIdLo\" r:qs=\"rIdQs\""
                + " r:cs=\"rIdCs\"/></a:graphicData></a:graphic></wp:inline>";
    }

    private static String pictureInline(String rel, float w, float h) {
        return "<wp:inline distT=\"0\" distB=\"0\" distL=\"0\" distR=\"0\"><wp:extent cx=\"" + emu(w)
                + "\" cy=\"" + emu(h) + "\"/><wp:docPr id=\"6\" name=\"Fallback\"/><a:graphic><a:graphicData uri=\""
                + PICTURE_URI + "\"><pic:pic><pic:nvPicPr><pic:cNvPr id=\"6\" name=\"f\"/><pic:cNvPicPr/>"
                + "</pic:nvPicPr><pic:blipFill><a:blip r:embed=\"" + rel + "\"/><a:stretch><a:fillRect/>"
                + "</a:stretch></pic:blipFill><pic:spPr><a:xfrm><a:off x=\"0\" y=\"0\"/><a:ext cx=\"" + emu(w)
                + "\" cy=\"" + emu(h) + "\"/></a:xfrm><a:prstGeom prst=\"rect\"/></pic:spPr></pic:pic>"
                + "</a:graphicData></a:graphic></wp:inline>";
    }

    // Word's in-drawing form: the diagram frame, then mc:Fallback holding the picture frame
    private static String diagramWithFallback(float w, float h) {
        return "<w:p><w:r><w:drawing>" + diagramInline(w, h) + "<mc:AlternateContent><mc:Fallback><w:drawing>"
                + pictureInline("rIdImg", w, h) + "</w:drawing></mc:Fallback></mc:AlternateContent></w:drawing>"
                + "</w:r></w:p>";
    }

    private static String node(String id, String text) {
        return "<dgm:pt modelId=\"{" + id + "}\"><dgm:prSet/><dgm:t><a:bodyPr/><a:lstStyle/><a:p>"
                + "<a:pPr algn=\"ctr\"/><a:r><a:rPr lang=\"en-US\" sz=\"2000\"/><a:t>" + text
                + "</a:t></a:r></a:p></dgm:t></dgm:pt>";
    }

    private static String dataModel(String ext) {
        return "<dgm:dataModel xmlns:dgm=\"" + DIAGRAM_URI + "\" xmlns:a=\"http://schemas.openxmlformats.org/"
                + "drawingml/2006/main\"><dgm:ptLst>" + node("00000001", "NodeAlpha") + node("00000002", "NodeOmega")
                + "</dgm:ptLst>" + ext + "</dgm:dataModel>";
    }

    private DocxDoc diagramDoc(String body, String data, String drawing) {
        DocxDoc d = doc().body(body);
        d.zip().put("word/diagrams/data1.xml", data);
        d.zip().override("/word/diagrams/data1.xml",
                "application/vnd.openxmlformats-officedocument.drawingml.diagramData+xml");
        d.relationship("rIdDm", Fixtures.REL + "diagramData", "diagrams/data1.xml", false);
        if (drawing != null) {
            d.zip().put("word/diagrams/drawing1.xml", drawing);
            d.zip().override("/word/diagrams/drawing1.xml",
                    "application/vnd.ms-office.drawingml.diagramDrawing+xml");
            d.relationship("rIdDsp", "http://schemas.microsoft.com/office/2007/relationships/diagramDrawing",
                    "diagrams/drawing1.xml", false);
        }
        return d;
    }

    private static String step(float x, String text) {
        return "<dsp:sp modelId=\"{" + text + "}\"><dsp:nvSpPr><dsp:cNvPr id=\"0\" name=\"\"/><dsp:cNvSpPr/>"
                + "</dsp:nvSpPr><dsp:spPr><a:xfrm><a:off x=\"" + emu(x) + "\" y=\"0\"/><a:ext cx=\"" + emu(150)
                + "\" cy=\"" + emu(100) + "\"/></a:xfrm><a:prstGeom prst=\"roundRect\"><a:avLst/></a:prstGeom>"
                + "<a:solidFill><a:srgbClr val=\"4472C4\"/></a:solidFill></dsp:spPr><dsp:txBody><a:bodyPr"
                + " anchor=\"ctr\"/><a:lstStyle/><a:p><a:pPr algn=\"ctr\"/><a:r><a:rPr lang=\"en-US\" sz=\"2000\">"
                + "<a:solidFill><a:srgbClr val=\"FFFFFF\"/></a:solidFill></a:rPr><a:t>" + text + "</a:t></a:r></a:p>"
                + "</dsp:txBody><dsp:txXfrm><a:off x=\"" + emu(x) + "\" y=\"0\"/><a:ext cx=\"" + emu(150) + "\" cy=\""
                + emu(100) + "\"/></dsp:txXfrm></dsp:sp>";
    }

    @Test
    void fallbackPictureIsRenderedAtTheDiagramSizeWhenNoCachedDrawingExists() throws IOException {
        String body = diagramWithFallback(300, 100) + DocxDoc.p("Below");
        DocxDoc.Rendered r = DocxDoc.render(dir, "fallback",
                diagramDoc(body, dataModel(""), null).bytes());
        List<Picture> pics = pictures(r);
        assertEquals(1, pics.size(), pics.toString());
        Picture p = pics.get(0);
        assertEquals(300, p.w(), 1.5f);
        assertEquals(100, p.h(), 1.5f);
        assertEquals(72, p.x(), 1.5f);
        assertTrue(p.y() >= 72 - 1.5f && p.y() < 72 + 24, p.toString());
        // the diagram keeps its saved extent, so the next paragraph sits below it
        assertTrue(r.word("Below").y() > p.y() + 100 - 6, r.word("Below").toString());
    }

    @Test
    void diagramNodeTextIsRenderedWhenNeitherCachedDrawingNorFallbackExists() throws IOException {
        String body = "<w:p><w:r><w:drawing>" + diagramInline(300, 100) + "</w:drawing></w:r></w:p>"
                + DocxDoc.p("Below");
        DocxDoc.Rendered r = DocxDoc.render(dir, "nodetext",
                diagramDoc(body, dataModel(""), null).bytes());
        assertTrue(pictures(r).isEmpty());
        DocxDoc.Word alpha = r.word("NodeAlpha");
        DocxDoc.Word omega = r.word("NodeOmega");
        assertTrue(alpha.x() >= 72 - 1 && alpha.y() > 72 && alpha.y() < 72 + 100, alpha.toString());
        assertTrue(omega.x() >= 72 - 1 && omega.y() > 72 && omega.y() < 72 + 100, omega.toString());
        assertTrue(r.word("Below").y() > 72 + 100 - 6, r.word("Below").toString());
    }

    @Test
    void cachedDiagramShapesWinOverTheFallbackPicture() throws IOException {
        String ext = "<dgm:extLst><a:ext uri=\"http://schemas.microsoft.com/office/drawing/2008/diagram\">"
                + "<dsp:dataModelExt xmlns:dsp=\"http://schemas.microsoft.com/office/drawing/2008/diagram\""
                + " relId=\"rIdDsp\"/></a:ext></dgm:extLst>";
        String drawing = "<dsp:drawing xmlns:dsp=\"http://schemas.microsoft.com/office/drawing/2008/diagram\""
                + " xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\"><dsp:spTree><dsp:nvGrpSpPr>"
                + "<dsp:cNvPr id=\"0\" name=\"\"/><dsp:cNvGrpSpPr/></dsp:nvGrpSpPr><dsp:grpSpPr/>" + step(0, "Alpha")
                + step(150, "Omega") + "</dsp:spTree></dsp:drawing>";
        String body = diagramWithFallback(300, 100) + DocxDoc.p("Below");
        DocxDoc.Rendered r = DocxDoc.render(dir, "cached",
                diagramDoc(body, dataModel(ext), drawing).bytes());
        assertTrue(pictures(r).isEmpty(), "fallback picture must not double-render: " + pictures(r));
        DocxDoc.Word alpha = r.word("Alpha");
        DocxDoc.Word omega = r.word("Omega");
        assertTrue(omega.x() - alpha.x() > 120, alpha + " " + omega);
    }

    @Test
    void runLevelFallbackPictureIsRenderedWhenTheDiagramHasNoCachedDrawing() throws IOException {
        String body = "<w:p><w:r><mc:AlternateContent><mc:Choice Requires=\"wps\"><w:drawing>"
                + diagramInline(300, 100)
                + "</w:drawing></mc:Choice><mc:Fallback><w:pict><v:shape id=\"sa\" style=\"width:300pt;"
                + "height:100pt\"><v:imagedata r:id=\"rIdImg\"/></v:shape></w:pict></mc:Fallback>"
                + "</mc:AlternateContent></w:r></w:p>" + DocxDoc.p("Below");
        DocxDoc.Rendered r = DocxDoc.render(dir, "runfallback",
                diagramDoc(body, dataModel(""), null).bytes());
        List<Picture> pics = pictures(r);
        assertEquals(1, pics.size(), pics.toString());
        assertEquals(300, pics.get(0).w(), 1.5f);
        assertEquals(100, pics.get(0).h(), 1.5f);
        assertTrue(r.word("Below").y() > 72 + 100 - 6, r.word("Below").toString());
    }

    @Test
    void synthSmartArtDocumentRendersItsFallbackPicture() throws IOException {
        Path in = dir.resolve("synth.docx");
        try (InputStream src = getClass().getResourceAsStream("/synth/smartart/input.docx")) {
            assertTrue(src != null, "synth/smartart/input.docx missing");
            Files.copy(src, in);
        }
        Path out = dir.resolve("synth.pdf");
        OfficeToPdf.convert(in, out, OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        DocxDoc.Rendered r = new DocxDoc.Rendered(out, null);
        List<Picture> pics = pictures(r);
        assertEquals(1, pics.size(), pics.toString());
        assertEquals(300, pics.get(0).w(), 1.5f);
        assertEquals(100, pics.get(0).h(), 1.5f);
        assertEquals(72, pics.get(0).x(), 1.5f);
        assertTrue(r.text().contains("Below"), r.text());
    }
}

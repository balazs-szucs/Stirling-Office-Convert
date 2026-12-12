package stirling.software.officeconvert.topdf.pptx;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.interactive.action.PDActionURI;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotation;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageDestination;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.topdf.testing.ChartXml;
import stirling.software.officeconvert.topdf.testing.Fixtures;

class PptxSlideLinksTest {

    @TempDir
    Path dir;

    private static List<String> uris(PDDocument doc, int page) throws IOException {
        List<String> out = new ArrayList<>();
        for (PDAnnotation a : doc.getPage(page).getAnnotations()) {
            if (a instanceof PDAnnotationLink l && l.getAction() instanceof PDActionURI u) {
                out.add(u.getURI());
            }
        }
        return out;
    }

    private static List<Integer> destinations(PDDocument doc, int page) throws IOException {
        List<Integer> out = new ArrayList<>();
        for (PDAnnotation a : doc.getPage(page).getAnnotations()) {
            if (a instanceof PDAnnotationLink l && l.getDestination() instanceof PDPageDestination d) {
                out.add(doc.getPages().indexOf(d.getPage()));
            }
        }
        return out;
    }

    private static String linkedBox(int id, String text, String cNvPrInner) {
        String box = Decks.textBox(id, 914400, 914400, 2743200, 457200, "<a:bodyPr/>",
                "<a:p>" + Decks.run(text, "") + "</a:p>");
        int end = box.indexOf("/>");
        return box.substring(0, end) + ">" + cNvPrInner + "</p:cNvPr>" + box.substring(end + 2);
    }

    private static byte[] twoSlides(String shapes) {
        byte[] base = Decks.deck(ppt -> {
            ppt.createSlide();
            ppt.createSlide();
        });
        Fixtures.Zip z = Fixtures.edit(base);
        z.relationship("/ppt/slides/slide1.xml", "rIdExt", Fixtures.REL + "hyperlink",
                "https://example.com/shapeext", true);
        z.relationship("/ppt/slides/slide1.xml", "rIdSlide2", Fixtures.REL + "slide", "slide2.xml", false);
        z.insertBefore("ppt/slides/slide1.xml", "</p:spTree>", shapes);
        return z.bytes();
    }

    @Test
    void shapeHyperlinkToAnotherSlideBecomesAPageDestination() throws IOException {
        String shape = linkedBox(4, "Go", "<a:hlinkClick r:id=\"rIdSlide2\" action=\"ppaction://hlinksldjump\"/>");
        try (PDDocument doc = Decks.convert(dir, "shapejump.pptx", twoSlides(shape)).open()) {
            assertEquals(List.of(1), destinations(doc, 0));
        }
    }

    @Test
    void shapeAndRunExternalHyperlinksAreKept() throws IOException {
        String shape = linkedBox(4, "ShapeExt", "<a:hlinkClick r:id=\"rIdExt\"/>");
        String run = Decks.textBox(5, 914400, 1828800, 2743200, 457200, "<a:bodyPr/>",
                "<a:p><a:r><a:rPr lang=\"en-US\"><a:hlinkClick r:id=\"rIdExt\"/></a:rPr><a:t>RunExt</a:t></a:r>"
                        + "</a:p>");
        try (PDDocument doc = Decks.convert(dir, "extlinks.pptx", twoSlides(shape + run)).open()) {
            List<String> uris = uris(doc, 0);
            assertEquals(2, uris.stream().filter("https://example.com/shapeext"::equals).count(), uris.toString());
        }
    }

    @Test
    void runHyperlinkToAnotherSlideBecomesAPageDestination() throws IOException {
        String run = Decks.textBox(5, 914400, 914400, 2743200, 457200, "<a:bodyPr/>",
                "<a:p><a:r><a:rPr lang=\"en-US\"><a:hlinkClick r:id=\"rIdSlide2\" "
                        + "action=\"ppaction://hlinksldjump\"/></a:rPr><a:t>RunJump</a:t></a:r></a:p>");
        try (PDDocument doc = Decks.convert(dir, "runjump.pptx", twoSlides(run)).open()) {
            assertTrue(destinations(doc, 0).contains(1), destinations(doc, 0).toString());
            assertEquals(List.of(), uris(doc, 0));
        }
    }

    @Test
    void nextSlideActionWithoutARelationshipUsesTheFollowingPage() throws IOException {
        String run = Decks.textBox(5, 914400, 914400, 2743200, 457200, "<a:bodyPr/>",
                "<a:p><a:r><a:rPr lang=\"en-US\"><a:hlinkClick action=\"ppaction://hlinknextslide\"/></a:rPr>"
                        + "<a:t>Next</a:t></a:r></a:p>");
        try (PDDocument doc = Decks.convert(dir, "nextslide.pptx", twoSlides(run)).open()) {
            assertTrue(destinations(doc, 0).contains(1), destinations(doc, 0).toString());
        }
    }

    @Test
    void aLinkToAHiddenSlideHasNoDestination() throws IOException {
        byte[] base = Decks.deck(ppt -> {
            ppt.createSlide();
            ppt.createSlide();
            ppt.createSlide();
        });
        Fixtures.Zip z = Fixtures.edit(base);
        String slide3 = z.text("ppt/slides/slide3.xml").replaceFirst("<p:sld ", "<p:sld show=\"0\" ");
        z.put("ppt/slides/slide3.xml", slide3);
        z.relationship("/ppt/slides/slide1.xml", "rIdHidden", Fixtures.REL + "slide", "slide3.xml", false);
        z.relationship("/ppt/slides/slide1.xml", "rIdSlide2", Fixtures.REL + "slide", "slide2.xml", false);
        String shape = linkedBox(4, "Hidden", "<a:hlinkClick r:id=\"rIdHidden\" action=\"ppaction://hlinksldjump\"/>");
        z.insertBefore("ppt/slides/slide1.xml", "</p:spTree>", shape);
        Decks.Converted c = Decks.convert(dir, "hiddenlink.pptx", z.bytes());
        try (PDDocument doc = c.open()) {
            assertEquals(2, doc.getNumberOfPages());
            assertEquals(List.of(), destinations(doc, 0));
        }
    }

    @Test
    void tableAndChartFramesCarryTheirHyperlinks() throws IOException {
        byte[] base = Decks.deck(ppt -> {
            var slide = ppt.createSlide(ppt.getSlideMasters().get(0).getLayout(
                    org.apache.poi.xslf.usermodel.SlideLayout.TITLE_ONLY));
            var table = slide.createTable(1, 1);
            table.setAnchor(new java.awt.geom.Rectangle2D.Double(72, 72, 300, 80));
            table.getCell(0, 0).setText("CellText");
        });
        Fixtures.Zip z = Fixtures.edit(base);
        z.relationship("/ppt/slides/slide1.xml", "rIdExt", Fixtures.REL + "hyperlink",
                "https://example.com/tableext", true);
        String slide = z.text("ppt/slides/slide1.xml");
        slide = Pattern.compile("(<p:cNvPr[^>]*name=\"Table[^\"]*\"[^>]*)/>").matcher(slide)
                .replaceFirst("$1><a:hlinkClick xmlns:r=\"" + Decks.R + "\" r:id=\"rIdExt\"/></p:cNvPr>");
        z.put("ppt/slides/slide1.xml", slide);
        z.put("ppt/charts/chart1.xml", ChartXml.bar("ChartLinkTitle"));
        z.override("/ppt/charts/chart1.xml", "application/vnd.openxmlformats-officedocument.drawingml.chart+xml");
        z.relationship("/ppt/slides/slide1.xml", "rIdChart", Fixtures.REL + "chart", "../charts/chart1.xml", false);
        z.insertBefore("ppt/slides/slide1.xml", "</p:spTree>",
                "<p:graphicFrame " + Decks.NS + "><p:nvGraphicFramePr><p:cNvPr id=\"9\" name=\"Chart\">"
                        + "<a:hlinkClick r:id=\"rIdExt\"/></p:cNvPr><p:cNvGraphicFramePr/><p:nvPr/></p:nvGraphicFramePr>"
                        + "<p:xfrm><a:off x=\"914400\" y=\"2743200\"/><a:ext cx=\"5486400\" cy=\"3657600\"/></p:xfrm>"
                        + "<a:graphic><a:graphicData uri=\"http://schemas.openxmlformats.org/drawingml/2006/chart\">"
                        + "<c:chart xmlns:c=\"http://schemas.openxmlformats.org/drawingml/2006/chart\" r:id=\"rIdChart\"/>"
                        + "</a:graphicData></a:graphic></p:graphicFrame>");
        try (PDDocument doc = Decks.convert(dir, "framelinks.pptx", z.bytes()).open()) {
            List<String> uris = uris(doc, 0);
            assertEquals(2, uris.stream().filter("https://example.com/tableext"::equals).count(), uris.toString());
        }
    }
}

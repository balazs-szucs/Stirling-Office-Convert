package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.regex.Pattern;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.interactive.action.PDActionURI;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageXYZDestination;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PdfToPptxShapeLinksTest {

    @TempDir
    Path dir;

    private Path deckWithLinks() throws Exception {
        Path pdf = SlideFixtures.deck(dir, 0);
        Path linked = dir.resolve("linked.pdf");
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            PDAnnotationLink picture = new PDAnnotationLink();
            picture.setRectangle(new PDRectangle(640, 250, 240, 160));
            PDActionURI uri = new PDActionURI();
            uri.setURI("https://example.com/picturelink");
            picture.setAction(uri);
            doc.getPage(2).getAnnotations().add(picture);
            PDAnnotationLink table = new PDAnnotationLink();
            table.setRectangle(new PDRectangle(60, 330, 480, 90));
            PDPageXYZDestination home = new PDPageXYZDestination();
            home.setPage(doc.getPage(0));
            home.setTop(540);
            table.setDestination(home);
            doc.getPage(2).getAnnotations().add(table);
            doc.save(linked.toFile());
        }
        return linked;
    }

    @Test
    void pictureAndTableLinksBecomeShapeHyperlinks() throws Exception {
        Path pptx = dir.resolve("linked.pptx");
        PdfToPptx.convert(deckWithLinks(), pptx, PdfToPptx.Options.defaults());
        Map<String, byte[]> parts = SlideFixtures.parts(Files.readAllBytes(pptx));
        String slide = SlideFixtures.text(parts, "ppt/slides/slide3.xml");
        String rels = SlideFixtures.text(parts, "ppt/slides/_rels/slide3.xml.rels");
        assertTrue(Pattern.compile("<p:pic>.{0,400}?<a:hlinkClick r:id=\"[^\"]+\"/>", Pattern.DOTALL)
                .matcher(slide).find(), "the picture carries its hyperlink: " + slide);
        assertTrue(rels.contains("https://example.com/picturelink"), rels);
        assertTrue(Pattern.compile("name=\"Table[^\"]*\"[^>]*><a:hlinkClick[^>]*"
                + "action=\"ppaction://hlinksldjump\"").matcher(slide).find(),
                "the table carries its slide jump: " + slide);
        assertTrue(rels.contains("Target=\"slide1.xml\""), rels);
    }
}

package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PdfToPptxTitleDetectionTest {

    @TempDir Path dir;

    @Test
    void onlyTextOnASlideWithAPictureIsStillItsTitle() throws Exception {
        Path pdf = dir.resolve("picture-title.pdf");
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(SlideFixtures.WIDE);
            doc.addPage(page);
            BufferedImage img = new BufferedImage(120, 80, BufferedImage.TYPE_INT_RGB);
            Graphics2D g = img.createGraphics();
            g.setColor(new Color(30, 120, 200));
            g.fillRect(0, 0, 120, 80);
            g.dispose();
            PDImageXObject image = LosslessFactory.createFromImage(doc, img);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                SlideFixtures.text(cs, SlideFixtures.BOLD, 26, 60, 470, "Regional Results");
                cs.drawImage(image, 100, 150, 240, 160);
            }
            doc.save(pdf.toFile());
        }
        String slide = slideText(pdf, "picture-title");
        assertTrue(slide.contains("<p:ph type=\"title\"/>"), "the only text is the title: " + slide);
        assertTrue(slide.contains("Regional Results"), slide);
    }

    @Test
    void aTitleCentredLowerDownIsStillItsTitle() throws Exception {
        Path pdf = dir.resolve("low-title.pdf");
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(SlideFixtures.WIDE);
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                SlideFixtures.text(cs, SlideFixtures.SANS, 13, 50, 500, "Section 4 Operations");
                SlideFixtures.text(cs, SlideFixtures.BOLD, 40, 250, 190, "A Low Centred Title");
                SlideFixtures.text(cs, SlideFixtures.SANS, 18, 340, 140, "Subtitle follows below");
            }
            doc.save(pdf.toFile());
        }
        String slide = slideText(pdf, "low-title");
        assertTrue(slide.contains("<p:ph type=\"title\"/>"), "a title below 55% of the height is still the title: " + slide);
        assertTrue(slide.contains("A Low Centred Title"), slide);
    }

    private String slideText(Path pdf, String name) throws Exception {
        Path out = dir.resolve(name + ".pptx");
        PdfToPptx.convert(pdf, out, PdfToPptx.Options.defaults());
        Map<String, byte[]> parts = SlideFixtures.parts(Files.readAllBytes(out));
        String slide = SlideFixtures.text(parts, "ppt/slides/slide1.xml");
        assertNotNull(slide);
        return slide;
    }
}

package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PdfToPptxTabSegmentsTest {

    @TempDir Path dir;

    @Test
    void tabbedSegmentsAcrossASlideBecomeShapesAtTheirOwnPlaces() throws Exception {
        Path pdf = dir.resolve("footer.pdf");
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(SlideFixtures.WIDE);
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                SlideFixtures.text(cs, SlideFixtures.BOLD, 32, 60, 470, "Report");
                SlideFixtures.text(cs, SlideFixtures.SANS, 14, 50, 60, "Confidential notes");
                SlideFixtures.text(cs, SlideFixtures.SANS, 14, 700, 60, "December 2026");
                SlideFixtures.text(cs, SlideFixtures.SANS, 15, 50, 400, "Chapter One");
                SlideFixtures.text(cs, SlideFixtures.SANS, 15, 850, 400, "12");
            }
            doc.save(pdf.toFile());
        }
        Path out = dir.resolve("footer.pptx");
        PdfToPptx.convert(pdf, out, PdfToPptx.Options.defaults());
        Map<String, byte[]> parts = SlideFixtures.parts(Files.readAllBytes(out));
        String slide = SlideFixtures.text(parts, "ppt/slides/slide1.xml");
        assertNotNull(slide);
        assertFalse(slide.contains("<a:tabLst"), "no tab stops for LibreOffice to drop: " + slide);
        assertTrue(slide.contains("Confidential notes") && slide.contains("December 2026"), slide);
        assertTrue(slide.contains("Chapter One") && slide.contains(">12<"), slide);
        long december = shapeX(slide, "December 2026");
        assertTrue(december > 650L * 12700, "December starts near x=700pt, was EMU " + december);
        long chapter = shapeX(slide, "12");
        assertTrue(chapter > 800L * 12700, "page number starts near x=850pt, was EMU " + chapter);
    }

    private static long shapeX(String slide, String text) {
        Matcher shape = Pattern.compile("<p:sp>.*?<a:off x=\"(\\d+)\"[^>]*><a:ext[^>]*>.*?<a:t>"
                + Pattern.quote(text) + "</a:t>", Pattern.DOTALL).matcher(slide);
        Matcher anywhere = Pattern.compile("<a:off x=\"(\\d+)\"[^>]*>(?:(?!</p:sp>).)*<a:t>" + Pattern.quote(text)
                + "</a:t>", Pattern.DOTALL).matcher(slide);
        if (anywhere.find()) {
            return Long.parseLong(anywhere.group(1));
        }
        org.junit.jupiter.api.Assertions.assertTrue(shape.find(), text);
        return Long.parseLong(shape.group(1));
    }
}

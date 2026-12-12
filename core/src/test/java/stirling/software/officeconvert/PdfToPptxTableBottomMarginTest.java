package stirling.software.officeconvert;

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

class PdfToPptxTableBottomMarginTest {

    @TempDir Path dir;

    @Test
    void bottomAnchoredHeaderKeepsItsSourceGapAboveTheCellBottom() throws Exception {
        Path pdf = dir.resolve("tall-header.pdf");
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(SlideFixtures.WIDE);
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                SlideFixtures.text(cs, SlideFixtures.BOLD, 32, 60, 490, "Results");
                // 60pt header row (PDF y 410..470), header text baseline at 428: about 15pt of space under the glyphs.
                cs.setNonStrokingColor(0.12f, 0.22f, 0.45f);
                cs.addRect(60, 410, 480, 60);
                cs.fill();
                SlideFixtures.text(cs, SlideFixtures.BOLD, 16, 66, 428, "Region");
                SlideFixtures.text(cs, SlideFixtures.BOLD, 16, 306, 428, "Revenue");
                SlideFixtures.text(cs, SlideFixtures.SANS, 15, 66, 385, "North");
                SlideFixtures.text(cs, SlideFixtures.SANS, 15, 306, 385, "1,200");
                SlideFixtures.text(cs, SlideFixtures.SANS, 15, 66, 345, "South");
                SlideFixtures.text(cs, SlideFixtures.SANS, 15, 306, 345, "950");
                cs.setStrokingColor(0f, 0f, 0f);
                cs.setLineWidth(1f);
                for (float y : new float[] {470, 410, 370, 330}) {
                    cs.moveTo(60, y);
                    cs.lineTo(540, y);
                }
                for (float x : new float[] {60, 300, 540}) {
                    cs.moveTo(x, 330);
                    cs.lineTo(x, 470);
                }
                cs.stroke();
            }
            doc.save(pdf.toFile());
        }
        Path out = dir.resolve("tall-header.pptx");
        PdfToPptx.convert(pdf, out, PdfToPptx.Options.defaults());
        Map<String, byte[]> parts = SlideFixtures.parts(Files.readAllBytes(out));
        String slide = SlideFixtures.text(parts, "ppt/slides/slide1.xml");
        assertNotNull(slide);
        assertTrue(slide.contains("<a:tbl>"), "a native table: " + slide);
        Matcher header = Pattern.compile("<a:tc[^>]*>(?:(?!</a:tc>).)*Region(?:(?!</a:tc>).)*</a:tc>").matcher(slide);
        assertTrue(header.find(), slide);
        String cell = header.group(0);
        assertTrue(cell.contains("anchor=\"b\""), "header cell is bottom-anchored: " + cell);
        Matcher marB = Pattern.compile("marB=\"(-?\\d+)\"").matcher(cell);
        assertTrue(marB.find(), cell);
        long gap = Long.parseLong(marB.group(1));
        assertTrue(gap > 8L * 12700 && gap < 30L * 12700,
                "bottom margin keeps the source gap (~15pt), was EMU " + gap);
    }
}

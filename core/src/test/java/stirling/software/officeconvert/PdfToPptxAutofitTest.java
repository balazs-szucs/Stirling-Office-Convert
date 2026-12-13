package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.io.InputStream;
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

/**
 * PDF geometry is fixed, so PPTX text bodies must shrink text on overflow
 * (normAutofit) instead of growing the shape (spAutoFit) or spilling
 * (noAutofit). Fixture trio: synth/pptx-autofit/{input.pdf,output.pptx,README.txt}.
 */
class PdfToPptxAutofitTest {

    @TempDir static Path dir;

    @Test
    void convertedSlidesShrinkTextOnOverflowInsteadOfGrowingShapes() throws Exception {
        Path pdf = probe(dir.resolve("autofit.pdf"));
        Path out = dir.resolve("autofit.pptx");
        PdfToPptx.convert(pdf, out, PdfToPptx.Options.defaults());
        Map<String, byte[]> parts = SlideFixtures.parts(Files.readAllBytes(out));
        for (int i = 1; i <= 5; i++) {
            String slide = SlideFixtures.text(parts, "ppt/slides/slide" + i + ".xml");
            assertNotNull(slide, "slide " + i);
            assertFalse(slide.contains("spAutoFit"), "slide " + i + " must not grow shapes: " + slide);
            assertFalse(slide.contains("noAutofit"), "slide " + i + " must not spill title text: " + slide);
            assertTrue(slide.contains("<a:normAutofit"), "slide " + i + " shrinks on overflow: " + slide);
        }
        String table = SlideFixtures.text(parts, "ppt/slides/slide5.xml");
        assertTrue(table.contains("<a:tbl>"), "slide 5 is the table page");
        assertTrue(table.matches("(?s).*<a:tc[^>]*><a:txBody><a:bodyPr><a:normAutofit.*"), "table cells carry normAutofit");
        assertFalse(table.contains("<a:bodyPr/>"), "no cell keeps an empty bodyPr: " + table);
    }

    @Test
    void synthTrioMatchesACleanConversion() throws Exception {
        byte[] input;
        try (InputStream in = getClass().getResourceAsStream("/synth/pptx-autofit/input.pdf")) {
            assertNotNull(in, "synth/pptx-autofit/input.pdf fixture");
            input = in.readAllBytes();
        }
        Path pdf = dir.resolve("trio-input.pdf");
        Files.write(pdf, input);
        Path out = dir.resolve("trio-output.pptx");
        PdfToPptx.convert(pdf, out, PdfToPptx.Options.defaults());
        byte[] golden;
        try (InputStream in = getClass().getResourceAsStream("/synth/pptx-autofit/output.pptx")) {
            assertNotNull(in, "synth/pptx-autofit/output.pptx fixture");
            golden = in.readAllBytes();
        }
        Map<String, byte[]> fresh = SlideFixtures.parts(Files.readAllBytes(out));
        Map<String, byte[]> stored = SlideFixtures.parts(golden);
        int slides = 0;
        for (String name : stored.keySet()) {
            if (name.matches("ppt/slides/slide\\d+\\.xml")) {
                slides++;
                String a = SlideFixtures.text(fresh, name);
                String b = SlideFixtures.text(stored, name);
                assertNotNull(a, name + " missing in conversion");
                assertEquals(autofits(b), autofits(a), name + " autofit emission differs from the trio output");
                assertFalse(b.contains("spAutoFit") || b.contains("noAutofit"), name + " stored output grows or spills text");
            }
        }
        assertEquals(4, slides, "the trio deck has four pages");
    }

    private static String autofits(String slide) {
        Matcher m = Pattern.compile("<a:(?:normAutofit|spAutoFit|noAutofit)[^>]*/>").matcher(slide);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            sb.append(m.group()).append('\n');
        }
        return sb.toString();
    }

    private static Path probe(Path pdf) throws Exception {
        try (PDDocument doc = new PDDocument()) {
            PDPage tight = new PDPage(SlideFixtures.WIDE);
            doc.addPage(tight);
            try (PDPageContentStream cs = new PDPageContentStream(doc, tight)) {
                SlideFixtures.text(cs, SlideFixtures.SANS, 24, 60, 480, "Autofit probe single line");
                SlideFixtures.text(cs, SlideFixtures.SANS, 18, 60, 430, "Second line separate block here");
            }
            PDPage wrapped = new PDPage(SlideFixtures.WIDE);
            doc.addPage(wrapped);
            try (PDPageContentStream cs = new PDPageContentStream(doc, wrapped)) {
                String[] lines = {
                    "The quick brown fox jumps over the lazy dog",
                    "and keeps running through the forest while",
                    "the sun rises over the quiet hills beyond",
                    "the river and the autumn colours fade",
                    "slowly into the cold evening mist that",
                    "settles over the valley and the town."
                };
                float y = 470;
                for (String s : lines) {
                    SlideFixtures.text(cs, SlideFixtures.SANS, 18, 60, y, s);
                    y -= 21.6f;
                }
            }
            PDPage titled = new PDPage(SlideFixtures.WIDE);
            doc.addPage(titled);
            try (PDPageContentStream cs = new PDPageContentStream(doc, titled)) {
                SlideFixtures.text(cs, SlideFixtures.BOLD, 40, 60, 470, "Autofit Title Probe");
                SlideFixtures.text(cs, SlideFixtures.SANS, 20, 60, 410, "Body text under the title probe");
                SlideFixtures.text(cs, SlideFixtures.SANS, 20, 60, 380, "Second body line under title");
            }
            PDPage table = new PDPage(SlideFixtures.WIDE);
            doc.addPage(table);
            try (PDPageContentStream cs = new PDPageContentStream(doc, table)) {
                cs.setNonStrokingColor(0.2f, 0.4f, 0.8f);
                cs.addRect(60, 320, 400, 120);
                cs.fill();
                cs.setNonStrokingColor(Color.WHITE);
                SlideFixtures.text(cs, SlideFixtures.BOLD, 20, 80, 410, "Boxed heading fits here");
                SlideFixtures.text(cs, SlideFixtures.SANS, 16, 80, 385, "Boxed body line one is here");
                SlideFixtures.text(cs, SlideFixtures.SANS, 16, 80, 365, "Boxed body line two is here");
                SlideFixtures.text(cs, SlideFixtures.SANS, 16, 80, 345, "Boxed body line three here");
            }
            PDPage ruled = new PDPage(SlideFixtures.WIDE);
            doc.addPage(ruled);
            try (PDPageContentStream cs = new PDPageContentStream(doc, ruled)) {
                float x0 = 60;
                float y0 = 430;
                float[] cols = {x0, x0 + 300, x0 + 560};
                float rowH = 30;
                cs.setLineWidth(1f);
                for (int r = 0; r <= 3; r++) {
                    cs.moveTo(cols[0], y0 - rowH * r);
                    cs.lineTo(cols[2], y0 - rowH * r);
                }
                for (float cx : cols) {
                    cs.moveTo(cx, y0);
                    cs.lineTo(cx, y0 - rowH * 3);
                }
                cs.stroke();
                SlideFixtures.text(cs, SlideFixtures.BOLD, 16, cols[0] + 6, y0 - 21, "Region");
                SlideFixtures.text(cs, SlideFixtures.BOLD, 16, cols[1] + 6, y0 - 21, "Revenue");
                SlideFixtures.text(cs, SlideFixtures.SANS, 28, cols[0] + 6, y0 - rowH - 26, "Tall");
                SlideFixtures.text(cs, SlideFixtures.SANS, 16, cols[1] + 6, y0 - rowH - 21, "950");
                SlideFixtures.text(cs, SlideFixtures.SANS, 16, cols[0] + 6, y0 - 2 * rowH - 21, "South");
            }
            doc.save(pdf.toFile());
        }
        return pdf;
    }
}

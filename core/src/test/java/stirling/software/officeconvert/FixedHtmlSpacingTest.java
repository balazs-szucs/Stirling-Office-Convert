package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDTrueTypeFont;
import org.apache.pdfbox.pdmodel.font.encoding.WinAnsiEncoding;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.html.FixedHtml;

/**
 * With the embedded program present, fixed-layout text must meet the PDF
 * run width by spacing alone; stretching glyphs (spacingAndGlyphs) turns
 * a wide /DW or /W into smeared, faux-bold shapes.
 */
class FixedHtmlSpacingTest {

    @TempDir Path dir;

    @Test
    void embeddedFontUsesSpacingOnlyAdjustment() throws IOException {
        byte[] ttf;
        Path pdf = dir.resolve("embedded.pdf");
        try (PDDocument doc = new PDDocument();
                InputStream in = PDDocument.class.getResourceAsStream(
                        "/org/apache/pdfbox/resources/ttf/LiberationSans-Regular.ttf")) {
            ttf = in.readAllBytes();
            PDTrueTypeFont font = PDTrueTypeFont.load(doc, new java.io.ByteArrayInputStream(ttf),
                    WinAnsiEncoding.INSTANCE);
            PDPage page = new PDPage(PDRectangle.A4);
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.beginText();
                cs.setFont(font, 18);
                cs.newLineAtOffset(72, 700);
                cs.showText("embedded spacing");
                cs.endText();
            }
            doc.save(pdf.toFile());
        }
        Path out = dir.resolve("embedded.html");
        PdfToHtml.convertFixed(pdf, out, FixedHtml.Options.defaults().fonts(font -> ttf));
        String html = Files.readString(out, StandardCharsets.UTF_8);
        assertTrue(html.contains(">embedded spacing</text>"), html.substring(0, 4000));
        assertTrue(html.contains("lengthAdjust=\"spacing\""), html);
        assertFalse(html.contains("spacingAndGlyphs"), html);
    }
}

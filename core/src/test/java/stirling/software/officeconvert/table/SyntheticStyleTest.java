package stirling.software.officeconvert.table;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.graphics.state.RenderingMode;
import org.apache.pdfbox.util.Matrix;
import org.junit.jupiter.api.Test;

import stirling.software.officeconvert.PdfToDocx;
import stirling.software.officeconvert.PdfToHtml;
import stirling.software.officeconvert.html.FixedHtml;

/**
 * Synthetic (producer-emulated) bold/italic must be recognised by every
 * extractor, not only the main glyph path: fill+stroke text rendering with a
 * visible stroke is faux bold, and a sheared text matrix is faux italic.
 * The former table-words stripper was removed as dead code; table words are
 * now derived from the main glyph path (TableFinder), so the glyph-path
 * assertions below cover that route.
 */
class SyntheticStyleTest {

    private static PDDocument doc(java.util.function.Consumer<PDPageContentStream> draw) throws Exception {
        PDDocument document = new PDDocument();
        PDPage page = new PDPage();
        document.addPage(page);
        try (PDPageContentStream content = new PDPageContentStream(document, page)) {
            draw.accept(content);
        }
        return document;
    }

    private static void text(PDPageContentStream content, String value) throws Exception {
        content.beginText();
        content.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 14);
        content.newLineAtOffset(72, 700);
        content.showText(value);
        content.endText();
    }

    private static String fixedHtml(PDDocument document) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        FixedHtml.write(document, out, FixedHtml.Options.defaults());
        return out.toString(StandardCharsets.UTF_8);
    }

    private static String glyphPathHtml(PDDocument document) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        PdfToHtml.convert(document, out, PdfToDocx.Options.defaults());
        return out.toString(StandardCharsets.UTF_8);
    }

    @Test
    void fillStrokeWithVisibleStrokeIsBoldInGlyphPathAndFixedHtml() throws Exception {
        try (PDDocument document = doc(c -> {
            try {
                c.setLineWidth(0.8f);
                c.setRenderingMode(RenderingMode.FILL_STROKE);
                text(c, "Fauxbold");
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        })) {
            assertTrue(glyphPathHtml(document).contains("<b>"));
            assertTrue(fixedHtml(document).contains("font-weight:bold"));
        }
    }

    @Test
    void fillStrokeWithInvisibleStrokeIsNotBold() throws Exception {
        try (PDDocument document = doc(c -> {
            try {
                c.setLineWidth(0f);
                c.setRenderingMode(RenderingMode.FILL_STROKE);
                text(c, "Plain");
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        })) {
            assertFalse(glyphPathHtml(document).contains("<b>"));
            assertFalse(fixedHtml(document).contains("font-weight:bold"));
        }
    }

    @Test
    void shearedTextIsItalicInGlyphPathAndFixedHtml() throws Exception {
        try (PDDocument document = doc(c -> {
            try {
                c.beginText();
                c.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 14);
                c.setTextMatrix(new Matrix(1, 0, 0.25f, 1, 72, 700));
                c.showText("Slanted");
                c.endText();
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        })) {
            assertTrue(glyphPathHtml(document).contains("<i>"));
            assertTrue(fixedHtml(document).contains("font-style:italic"));
        }
    }

    @Test
    void uprightRegularTextIsNeitherBoldNorItalic() throws Exception {
        try (PDDocument document = doc(c -> {
            try {
                text(c, "Regular");
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        })) {
            String glyphHtml = glyphPathHtml(document);
            assertFalse(glyphHtml.contains("<b>") || glyphHtml.contains("<i>"));
            String html = fixedHtml(document);
            assertFalse(html.contains("font-weight:bold"));
            assertFalse(html.contains("font-style:italic"));
        }
    }
}

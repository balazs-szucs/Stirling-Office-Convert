package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;

// A keyword inside an unclosed TJ array: MuPDF throws at the keyword, clears the
// operand stack and resumes after it, so the following text survives.
class BrokenArrayResyncTest {

    @Test
    void textAfterKeywordInUnclosedArrayIsRecovered() throws IOException {
        String content = "BT /F1 24 Tf 72 700 Td (BEFORE) Tj ET "
                + "BT /F1 24 Tf 72 430 Td [(PARTIALONE) 10 (PARTIALTWO) Tj (AFTER) Tj ET";
        try (PDDocument document = document(content)) {
            String text = PdfToText.text(document, PdfToDocx.Options.defaults());
            assertTrue(text.contains("BEFORE"), text);
            assertTrue(text.contains("AFTER"), text);
            assertFalse(text.contains("PARTIALONE"), text);
            assertFalse(text.contains("PARTIALTWO"), text);
        }
    }

    @Test
    void operandsBeforeTheBrokenArrayAreDroppedWithIt() throws IOException {
        String content = "BT /F1 24 Tf 72 700 Td 99 [(PARTIALONE) Tj (AFTER) Tj ET";
        try (PDDocument document = document(content)) {
            String text = PdfToText.text(document, PdfToDocx.Options.defaults());
            assertTrue(text.contains("AFTER"), text);
            assertFalse(text.contains("PARTIALONE"), text);
        }
    }

    @Test
    void wordSpacingKeywordInsideClosedArrayKeepsItsText() throws IOException {
        String content = "BT /F1 24 Tf 72 700 Td (BEFORE) Tj ET "
                + "BT /F1 24 Tf 72 430 Td [(AF) 10 Tw (TER)] TJ ET";
        try (PDDocument document = document(content)) {
            String text = PdfToText.text(document, PdfToDocx.Options.defaults());
            assertTrue(text.contains("BEFORE"), text);
            assertTrue(text.contains("AFTER"), text);
        }
    }

    private static PDDocument document(String content) throws IOException {
        PDDocument document = new PDDocument();
        PDPage page = new PDPage(PDRectangle.LETTER);
        PDResources resources = new PDResources();
        resources.put(COSName.getPDFName("F1"), new PDType1Font(Standard14Fonts.FontName.HELVETICA));
        page.setResources(resources);
        document.addPage(page);
        PDStream stream = new PDStream(document);
        try (OutputStream out = stream.createOutputStream()) {
            out.write(content.getBytes(StandardCharsets.US_ASCII));
        }
        page.setContents(stream);
        return document;
    }
}

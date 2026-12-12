package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** MU01 s18: objects with no {@code %PDF-} header line at all; MuPDF repairs by scanning from byte 0. */
class HeaderlessPdfTest {

    @TempDir Path dir;

    /** The s18 synth shape from mu01-xrefsalvage: catalog/pages/page/font/content, no header, no xref. */
    static String headerlessFragment() {
        String content = "BT /F1 24 Tf 100 700 Td (HelloMu01) Tj ET\n";
        return "1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n"
                + "2 0 obj\n<< /Type /Pages /Kids [3 0 R] /Count 1 >>\nendobj\n"
                + "3 0 obj\n<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] /Resources 4 0 R /Contents 5 0 R >>\nendobj\n"
                + "4 0 obj\n<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>\nendobj\n"
                + "5 0 obj\n<< /Length " + content.length() + " >>\nstream\n" + content + "endstream\nendobj\n";
    }

    private Path write(String name, String text) throws IOException {
        Path file = dir.resolve(name);
        Files.write(file, text.getBytes(StandardCharsets.ISO_8859_1));
        return file;
    }

    @Test
    void aHeaderlessFragmentOpensAndYieldsItsPageText() throws IOException {
        Path input = write("s18-no-header-noxref.pdf", headerlessFragment());
        try (PDDocument doc = PdfFiles.open(input, null)) {
            assertEquals(1, doc.getNumberOfPages());
            assertEquals("HelloMu01", new PDFTextStripper().getText(doc).strip());
        }
    }

    @Test
    void garbageBeforeAValidHeaderStillOpens() throws IOException {
        // Header-offset-recovery branch shape: junk in front of a real header, xref-less body.
        Path input = write("garbage-prefixed.pdf", "junk prefix line\njunk prefix line\n%PDF-1.4\n" + headerlessFragment());
        try (PDDocument doc = PdfFiles.open(input, null)) {
            assertEquals(1, doc.getNumberOfPages());
            assertEquals("HelloMu01", new PDFTextStripper().getText(doc).strip());
        }
    }

    @Test
    void plainGarbageWithoutPdfStructureIsStillRejectedAsNotAPdf() throws IOException {
        Path input = write("garbage.pdf", "<html>not a pdf</html>\njust some text, no objects here\n");
        IOException error = assertThrows(IOException.class, () -> PdfFiles.open(input, null));
        assertTrue(error.getMessage().contains("the file is not a PDF"), error.getMessage());
    }
}

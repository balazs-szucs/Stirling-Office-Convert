package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.testing.DamagedPdf;

class SalvageStreamScanTest {

    @TempDir Path dir;

    private Path write(DamagedPdf pdf) throws IOException {
        return pdf.write(Files.createTempFile(dir, "damaged-", ".pdf"));
    }

    private static String text(PDDocument doc) throws IOException {
        return new PDFTextStripper().getText(doc).strip();
    }

    // A stream object whose data never terminates (no endstream) must not make the scan
    // jump over the real objects stored after it: they are what salvage exists to recover.
    @Test
    void truncatedStreamDoesNotSwallowFollowingObjects() throws IOException {
        String garbage = "TRUNCATED-GARBAGE-NO-ENDSTREAM";
        DamagedPdf pdf = new DamagedPdf()
                .object(1, "<< /Type /Metadata /Subtype /XML /Length " + garbage.length() + " >>\nstream\n" + garbage)
                .object(2, "<< /Kids [3 0 R] /Type /Pages /Count 1 >>")
                .object(3, "<< /Parent 2 0 R /MediaBox [0 0 612 792] /Resources 4 0 R /Type /Page /Contents [5 0 R] >>")
                .object(4, "<< /Font << /F0 << /BaseFont /Times-Italic /Subtype /Type1 /Type /Font >> >> >>")
                .object(5, "<< /Length " + DamagedPdf.HELLO.getBytes(StandardCharsets.ISO_8859_1).length
                        + " >>\nstream\n" + DamagedPdf.HELLO + "\nendstream")
                .trailer("/Root 9 0 R");
        try (PDDocument doc = PdfFiles.open(write(pdf), null)) {
            assertNotNull(PdfFiles.repairs(doc).salvaged());
            assertEquals(1, doc.getNumberOfPages());
            assertEquals("Hello PDF-world!", text(doc));
        }
    }

    // The bytes of a fake page object inside a metadata stream are data, not an object:
    // the rebuild must not invent a second, blank page from them.
    @Test
    void objectHeadersInsideStreamsAreNotObjects() throws IOException {
        String fake = "99 0 obj\n<< /Type /Page /Parent 1 0 R /MediaBox [0 0 612 792] >>\nendobj\n";
        String metadata = "<< /Type /Metadata /Subtype /XML /Length " + fake.length() + " >>\nstream\n" + fake
                + "endstream";
        try (PDDocument doc = PdfFiles.open(write(DamagedPdf.hello().object(8, metadata).without(5)), null)) {
            assertNotNull(PdfFiles.repairs(doc).salvaged());
            assertEquals(1, doc.getNumberOfPages());
            assertEquals("Hello PDF-world!", text(doc));
        }
    }
}

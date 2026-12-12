package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.testing.DamagedPdf;

class SalvageScanOrderTest {

    @TempDir Path dir;

    private Path write(DamagedPdf pdf) throws IOException {
        return pdf.write(Files.createTempFile(dir, "damaged-", ".pdf"));
    }

    private static String pageText(PDDocument doc, int page) throws IOException {
        PDFTextStripper stripper = new PDFTextStripper();
        stripper.setStartPage(page);
        stripper.setEndPage(page);
        return stripper.getText(doc).strip();
    }

    private static String stream(String data) {
        return "<< /Length " + data.getBytes(java.nio.charset.StandardCharsets.ISO_8859_1).length
                + " >>\nstream\n" + data + "\nendstream";
    }

    private static String shown(String word) {
        return "1. 0. 0. 1. 50. 700. cm\nBT\n/F0 36. Tf\n(" + word + ") Tj\nET\n";
    }

    // Page object 2 (FILEFIRST) is stored before page object 6 (KIDFIRST), but the page tree lists 6 first.
    private static DamagedPdf twoPagesOutOfFileOrder() {
        return DamagedPdf.hello()
                .object(1, "<< /Kids [6 0 R 2 0 R] /Type /Pages /Count 2 >>")
                .content(shown("FILEFIRST"))
                .object(6, "<< /Parent 1 0 R /MediaBox [0 0 612 792] /Resources 3 0 R /Type /Page /Contents [7 0 R] >>")
                .object(7, stream(shown("KIDFIRST")));
    }

    @Test
    void salvagedPagesFollowKidsOrderNotFileOrder() throws IOException {
        try (PDDocument doc = PdfFiles.open(write(twoPagesOutOfFileOrder().without(5)), null)) {
            assertNotNull(PdfFiles.repairs(doc).salvaged());
            assertEquals(2, doc.getNumberOfPages());
            assertEquals("KIDFIRST", pageText(doc, 1));
            assertEquals("FILEFIRST", pageText(doc, 2));
        }
    }

    @Test
    void aSoundTreeKeepsItsOrder() throws IOException {
        try (PDDocument doc = PdfFiles.open(write(twoPagesOutOfFileOrder()), null)) {
            assertEquals(2, doc.getNumberOfPages());
            assertEquals("KIDFIRST", pageText(doc, 1));
            assertEquals("FILEFIRST", pageText(doc, 2));
        }
    }

    // The bytes of a fake page object inside a metadata stream are data, not an object: the rebuild must not invent a second
    @Test
    void objectHeadersInsideStreamsAreNotObjects() throws IOException {
        String fake = "99 0 obj\n<< /Type /Page /Parent 1 0 R /MediaBox [0 0 612 792] >>\nendobj\n";
        String metadata = "<< /Type /Metadata /Subtype /XML /Length " + fake.length() + " >>\nstream\n" + fake
                + "endstream";
        try (PDDocument doc = PdfFiles.open(write(DamagedPdf.hello().object(8, metadata).without(5)), null)) {
            assertNotNull(PdfFiles.repairs(doc).salvaged());
            assertEquals(1, doc.getNumberOfPages());
            assertEquals("Hello PDF-world!", pageText(doc, 1));
        }
    }
}

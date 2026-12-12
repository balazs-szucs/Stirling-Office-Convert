package stirling.software.officeconvert.optimize;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.testing.DamagedPdf;

class IncompletePagesTest {

    @TempDir
    Path dir;

    private Path write(DamagedPdf pdf) throws IOException {
        return pdf.write(Files.createTempFile(dir, "incomplete-", ".pdf"));
    }

    private PdfOptimizer.Result optimize(Path in) throws IOException {
        Path out = dir.resolve("out.pdf");
        return PdfOptimizer.optimize(in, out, PdfOptimizer.Options.defaults().alwaysRewrite(true));
    }

    private static String text(Path pdf) throws IOException {
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            return new PDFTextStripper().getText(doc).strip();
        }
    }

    private static int pages(Path pdf) throws IOException {
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            return doc.getNumberOfPages();
        }
    }

    @Test
    void aSoundDocumentGetsNoMissingObjectWarning() throws IOException {
        Path in = write(DamagedPdf.hello());
        PdfOptimizer.Result r = optimize(in);
        assertFalse(r.warnings().stream().anyMatch(w -> w.contains("missing objects")), r.warnings().toString());
        assertEquals(1, pages(dir.resolve("out.pdf")));
        assertEquals("Hello PDF-world!", text(dir.resolve("out.pdf")));
    }

    @Test
    void aGenuinelyBlankPageGetsNoMissingObjectWarning() throws IOException {
        DamagedPdf pdf = DamagedPdf.hello()
                .object(2, "<< /Parent 1 0 R /MediaBox [0 0 612 792] /Resources 3 0 R /Type /Page >>");
        PdfOptimizer.Result r = optimize(write(pdf));
        assertFalse(r.warnings().stream().anyMatch(w -> w.contains("missing objects")), r.warnings().toString());
        assertEquals(1, pages(dir.resolve("out.pdf")));
    }

    @Test
    void aKidThatDoesNotExistIsDroppedInsteadOfShippingABlankPage() throws IOException {
        DamagedPdf pdf = DamagedPdf.hello()
                .object(1, "<< /Kids [2 0 R 8 0 R] /Type /Pages /Count 2 >>")
                .object(9, "<<>>");
        PdfOptimizer.Result r = optimize(write(pdf));
        assertEquals(1, pages(dir.resolve("out.pdf")));
        assertEquals("Hello PDF-world!", text(dir.resolve("out.pdf")));
        assertTrue(r.warnings().stream().anyMatch(w -> w.contains("rebuilt")), r.warnings().toString());
    }

    @Test
    void missingContentsWarnsInsteadOfShippingASilentBlankPage() throws IOException {
        PdfOptimizer.Result r = optimize(write(DamagedPdf.hello().without(4)));
        assertTrue(r.warnings().stream().anyMatch(w -> w.contains("missing objects")
                && w.contains("may be blank")), r.warnings().toString());
        assertEquals(1, pages(dir.resolve("out.pdf")));
    }

    @Test
    void aMissingFontWarnsInsteadOfShippingASilentBlankPage() throws IOException {
        DamagedPdf pdf = DamagedPdf.hello()
                .object(3, "<< /Font << /F0 9 0 R >> >>")
                .object(10, "<<>>");
        PdfOptimizer.Result r = optimize(write(pdf));
        assertTrue(r.warnings().stream().anyMatch(w -> w.contains("missing objects")
                && w.contains("may be blank")), r.warnings().toString());
        assertEquals(1, pages(dir.resolve("out.pdf")));
    }

    @Test
    void aMissingStreamLengthWarnsInsteadOfShippingASilentBlankPage() throws IOException {
        String content = "<< /Length 9 0 R >>\nstream\n" + DamagedPdf.HELLO + "\nendstream";
        DamagedPdf pdf = DamagedPdf.hello().object(4, content).object(10, "<<>>");
        PdfOptimizer.Result r = optimize(write(pdf));
        assertTrue(r.warnings().stream().anyMatch(w -> w.contains("missing objects")
                && w.contains("may be blank")), r.warnings().toString());
        assertEquals(1, pages(dir.resolve("out.pdf")));
    }
}

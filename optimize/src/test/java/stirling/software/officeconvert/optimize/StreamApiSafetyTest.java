package stirling.software.officeconvert.optimize;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class StreamApiSafetyTest {

    @TempDir
    Path dir;

    private Path signed() throws IOException {
        RawPdf r = RawPdf.page("", "0    0 1 rg 10 10 50 50 re f");
        r.set(1, "<</Type/Catalog/Pages 2 0 R/AcroForm<</Fields[5 0 R]/SigFlags 3>>>>");
        r.add("<</FT/Sig/T(Signature1)/V 6 0 R/Rect[0 0 0 0]/Subtype/Widget/Type/Annot>>");
        r.add("<</Type/Sig/Filter/Adobe.PPKLite/ByteRange[0 10 20 10]/Contents<00>>>");
        return r.write(dir, "signed");
    }

    @Test
    void theDocumentApiRefusesSignedDocumentsWithoutWriting() throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (PDDocument d = Loader.loadPDF(signed().toFile())) {
            IOException thrown = assertThrows(IOException.class,
                    () -> PdfOptimizer.optimize(d, out, PdfOptimizer.Options.defaults().alwaysRewrite(true)));
            assertTrue(thrown.getMessage().contains("signed"), thrown.getMessage());
        }
        assertEquals(0, out.size());
    }

    @Test
    void aSignatureHandlerContentsWithoutByteRangeIsStillSigned() throws Exception {
        RawPdf r = RawPdf.page("", "0 0 1 rg 10 10 50 50 re f");
        r.set(1, "<</Type/Catalog/Pages 2 0 R/AcroForm<</Fields[5 0 R]/SigFlags 3>>>>");
        r.add("<</FT/Sig/T(Signature1)/V 6 0 R/Rect[0 0 0 0]/Subtype/Widget/Type/Annot>>");
        r.add("<</Filter/Adobe.PPKLite/Contents<00>>>");
        Path in = r.write(dir, "handler-only");
        Path out = dir.resolve("handler-only-out.pdf");
        PdfOptimizer.Result result = PdfOptimizer.optimize(in, out,
                PdfOptimizer.Options.defaults().alwaysRewrite(true));
        assertFalse(result.rewritten());
        assertArrayEquals(Files.readAllBytes(in), Files.readAllBytes(out));
        assertTrue(result.warnings().stream().anyMatch(w -> w.contains("signed")), result.warnings().toString());
    }

    @Test
    void theDocumentApiNeverExceedsTheSavedBytes() throws Exception {
        try (PDDocument empty = new PDDocument()) {
            assertStreamWithinSaved(empty, "empty");
        }
        try (PDDocument d = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.A6);
            d.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(d, page)) {
                cs.setNonStrokingColor(0.25f, 0.5f, 0.75f);
                cs.addRect(10, 20, 100, 50);
                cs.fill();
            }
            assertStreamWithinSaved(d, "rect");
        }
        Path minimal = RawPdf.page("", "10 10 50 50 re f").write(dir, "minimal");
        try (PDDocument d = Loader.loadPDF(minimal.toFile())) {
            assertStreamWithinSaved(d, "minimal");
        }
    }

    private void assertStreamWithinSaved(PDDocument document, String name) throws Exception {
        Path saved = dir.resolve(name + "-saved.pdf");
        PdfOptimizer.save(document, saved, Long.MAX_VALUE);
        long savedBytes = Files.size(saved);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        PdfOptimizer.Result r = PdfOptimizer.optimize(document, out, PdfOptimizer.Options.defaults());
        assertEquals(out.size(), r.outputBytes());
        assertTrue(Math.abs(r.inputBytes() - savedBytes) <= 64,
                "saved bytes drifted implausibly: " + savedBytes + " vs " + r.inputBytes());
        assertTrue(out.size() <= r.inputBytes(),
                "stream output " + out.size() + " exceeds the saved bytes " + r.inputBytes());
    }
}

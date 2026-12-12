package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.testing.DamagedPdf;

class SalvageHugeObjectNumberTest {

    @TempDir Path dir;

    private Path damaged() throws IOException {
        return DamagedPdf.hello().noXref().object(1_000_000, "<<>>")
                .write(Files.createTempFile(dir, "damaged-", ".pdf"));
    }

    @Test
    void aHugeObjectNumberDoesNotExplodeTheRebuiltCrossReference() throws IOException {
        Path out = Files.createTempFile(dir, "rebuilt-", ".pdf");
        var rebuilt = Salvage.rebuild(damaged(), out);
        assertNotNull(rebuilt);
        assertEquals(1, rebuilt.pages());
        // One free-object subsection per present run: a few hundred bytes of table,
        // not one free entry (20 bytes) for every number up to the largest name.
        assertTrue(Files.size(out) < 100_000, "rebuilt file is " + Files.size(out) + " bytes");
        try (PDDocument doc = PdfFiles.openUnrepaired(out, null)) {
            assertEquals(1, doc.getNumberOfPages());
            assertEquals("Hello PDF-world!", new PDFTextStripper().getText(doc).strip());
        }
    }

    @Test
    void anOrdinaryRebuildStillOpens() throws IOException {
        Path in = DamagedPdf.hello().noXref().write(Files.createTempFile(dir, "damaged-", ".pdf"));
        Path out = Files.createTempFile(dir, "rebuilt-", ".pdf");
        var rebuilt = Salvage.rebuild(in, out);
        assertNotNull(rebuilt);
        assertEquals(1, rebuilt.pages());
        try (PDDocument doc = PdfFiles.openUnrepaired(out, null)) {
            assertEquals("Hello PDF-world!", new PDFTextStripper().getText(doc).strip());
        }
    }
}

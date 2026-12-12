package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdfwriter.compress.CompressParameters;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.encryption.AccessPermission;
import org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.testing.DamagedPdf;

class EncryptedObjStmSalvageTest {

    @TempDir Path dir;

    private static String text(PDDocument doc) throws IOException {
        return new PDFTextStripper().getText(doc).strip();
    }

    private byte[] encrypted(String userPassword) throws IOException {
        byte[] bytes;
        try (PDDocument doc = Loader.loadPDF(DamagedPdf.hello().bytes())) {
            StandardProtectionPolicy policy =
                    new StandardProtectionPolicy("owner123", userPassword, new AccessPermission());
            policy.setEncryptionKeyLength(256);
            policy.setPreferAES(true);
            doc.protect(policy);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            doc.save(out, new CompressParameters());
            bytes = out.toByteArray();
        }
        String stored = new String(bytes, StandardCharsets.ISO_8859_1);
        assertTrue(stored.contains("/ObjStm"), "fixture must pack objects into an object stream");
        assertTrue(stored.contains("/Encrypt"), "fixture must carry an encryption dictionary");
        return bytes;
    }

    private Path truncated(byte[] full) throws IOException {
        String stored = new String(full, StandardCharsets.ISO_8859_1);
        int cut = stored.lastIndexOf("\nxref");
        if (cut >= 0) {
            cut = cut + 1;
        } else {
            int xref = stored.lastIndexOf("/XRef");
            assertTrue(xref > 0, "fixture must end with an xref section to truncate, tail: "
                    + stored.substring(Math.max(0, stored.length() - 200)));
            int obj = stored.lastIndexOf("obj", xref);
            cut = stored.lastIndexOf('\n', obj) + 1;
        }
        assertTrue(cut > 0 && cut < full.length);
        Path in = Files.createTempFile(dir, "enc-objstm-", ".pdf");
        Files.write(in, Arrays.copyOf(full, cut));
        return in;
    }

    @Test
    void anIntactEncryptedObjectStreamNeedsNoSalvage() throws IOException {
        Path in = dir.resolve("intact.pdf");
        Files.write(in, encrypted(""));
        try (PDDocument doc = PdfFiles.open(in, null)) {
            assertEquals(1, doc.getNumberOfPages());
            assertEquals("Hello PDF-world!", text(doc));
            assertNull(PdfFiles.repairs(doc).salvaged());
        }
    }

    @Test
    void anEmptyUserPasswordSalvagesEncryptedObjectStreamsAfterATruncatedTrailer() throws IOException {
        Path in = truncated(encrypted(""));
        try (PDDocument doc = PdfFiles.open(in, null)) {
            assertEquals(1, doc.getNumberOfPages());
            assertEquals("Hello PDF-world!", text(doc));
            assertNotNull(PdfFiles.repairs(doc).salvaged());
        }
    }

    @Test
    void aKnownUserPasswordSalvagesEncryptedObjectStreams() throws IOException {
        Path in = truncated(encrypted("user123"));
        try (PDDocument doc = PdfFiles.open(in, "user123")) {
            assertEquals(1, doc.getNumberOfPages());
            assertEquals("Hello PDF-world!", text(doc));
            assertNotNull(PdfFiles.repairs(doc).salvaged());
        }
    }

    @Test
    void aMissingOrWrongPasswordFailsClosedInsteadOfReadingCiphertext() throws IOException {
        Path in = truncated(encrypted("user123"));
        assertThrows(IOException.class, () -> PdfFiles.open(in, null));
        assertThrows(IOException.class, () -> PdfFiles.open(in, "wrong123"));
        Path out = dir.resolve("rebuilt.pdf");
        assertNull(Salvage.rebuild(in, out));
        assertNull(Salvage.rebuild(in, out, "wrong123"));
        assertNotNull(Salvage.rebuild(in, out, "user123"));
    }
}

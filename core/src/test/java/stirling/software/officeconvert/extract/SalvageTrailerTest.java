package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Pattern;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSString;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.testing.DamagedPdf;

class SalvageTrailerTest {

    private static final String ID = "0102030405060708090a0b0c0d0e0f10";

    @TempDir Path dir;

    private Path write(DamagedPdf pdf) throws IOException {
        return pdf.write(Files.createTempFile(dir, "damaged-", ".pdf"));
    }

    private static String text(PDDocument doc) throws IOException {
        return new PDFTextStripper().getText(doc).strip();
    }

    @Test
    void infoAndIdSurviveSalvage() throws IOException {
        Path in = write(DamagedPdf.hello()
                .object(6, "<< /Title (Kept Title) /Author (Kept Author) >>")
                .trailer("/Root 5 0 R /Info 6 0 R /ID [<" + ID + "><" + ID + ">]")
                .without(5));
        try (PDDocument doc = PdfFiles.open(in, null)) {
            assertNotNull(PdfFiles.repairs(doc).salvaged());
            assertEquals("Hello PDF-world!", text(doc));
            assertEquals("Kept Title", doc.getDocumentInformation().getTitle());
            COSArray ids = (COSArray) doc.getDocument().getTrailer().getDictionaryObject(COSName.ID);
            assertNotNull(ids);
            assertEquals(1, ((COSString) ids.getObject(0)).getBytes()[0] & 0xFF);
            assertEquals(16, ((COSString) ids.getObject(0)).getBytes().length);
        }
    }

    @Test
    void encryptWordInPageTextDoesNotBlockSalvage() throws IOException {
        String content = "1. 0. 0. 1. 50. 700. cm\nBT\n/F0 36. Tf\n(look up /Encrypt now) Tj\nET\n";
        Path in = write(DamagedPdf.hello().content(content).without(5));
        try (PDDocument doc = PdfFiles.open(in, null)) {
            assertNotNull(PdfFiles.repairs(doc).salvaged());
            assertEquals("look up /Encrypt now", text(doc));
        }
    }

    // An encrypted file whose catalog object was overwritten (same length, xref still valid): only a rebuild that keeps
    @Test
    void encryptedCatalogDamagedSalvageDecryptsWithPassword() throws IOException {
        Path in = dir.resolve("encrypted-zeroed-catalog.pdf");
        Files.write(in, zeroCatalog(encryptedHello()));
        try (PDDocument doc = PdfFiles.open(in, "user-secret")) {
            assertNotNull(PdfFiles.repairs(doc).salvaged());
            assertTrue(doc.getDocument().isEncrypted());
            assertEquals("Hello PDF-world!", text(doc));
        }
    }

    @Test
    void encryptedStrippedTrailerNeverReturnsCiphertextAsText() throws IOException {
        byte[] encrypted = encryptedHello();
        String all = new String(encrypted, StandardCharsets.ISO_8859_1);
        int xref = all.lastIndexOf("\nxref\n");
        assertTrue(xref > 0, "expected a classic xref table in the encrypted fixture");
        Path in = dir.resolve("encrypted-no-trailer.pdf");
        Files.write(in, all.substring(0, xref).getBytes(StandardCharsets.ISO_8859_1));
        IOException failure = assertThrows(IOException.class, () -> PdfFiles.open(in, "user-secret"));
        assertTrue(failure.getMessage().contains("could not be opened"), failure.getMessage());
    }

    private static byte[] encryptedHello() throws IOException {
        try (PDDocument doc = Loader.loadPDF(DamagedPdf.hello().bytes())) {
            StandardProtectionPolicy policy = new StandardProtectionPolicy("owner-secret", "user-secret",
                    org.apache.pdfbox.pdmodel.encryption.AccessPermission.getOwnerAccessPermission());
            policy.setEncryptionKeyLength(128);
            policy.setPreferAES(false);
            doc.protect(policy);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            // Classic xref table and no object streams: the byte-scan rebuild can see every object.
            doc.save(out, org.apache.pdfbox.pdfwriter.compress.CompressParameters.NO_COMPRESSION);
            return out.toByteArray();
        }
    }

    private static byte[] zeroCatalog(byte[] pdf) {
        String all = new String(pdf, StandardCharsets.ISO_8859_1);
        var catalog = Pattern.compile("/Type\\s*/Catalog").matcher(all);
        assertTrue(catalog.find(), "expected a plain /Type /Catalog in the encrypted fixture");
        int body = catalog.start();
        int start = all.lastIndexOf("obj", body) + 3;
        int end = all.indexOf("endobj", body);
        assertTrue(start > 0 && end > start);
        byte[] damaged = pdf.clone();
        java.util.Arrays.fill(damaged, start, end, (byte) 0);
        return damaged;
    }
}

package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.encryption.AccessPermission;
import org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.testing.DamagedPdf;

class XrefGenFallbackTest {

    @TempDir Path dir;

    private static String text(PDDocument doc) throws IOException {
        return new PDFTextStripper().getText(doc).strip();
    }

    private Path write(byte[] bytes) throws IOException {
        Path file = Files.createTempFile(dir, "genlie-", ".pdf");
        Files.write(file, bytes);
        return file;
    }

    private static byte[] lieGeneration(byte[] pdf, String key) {
        Matcher m = Pattern.compile("/" + key + "\\s+(\\d+)\\s+0\\s+R").matcher(new String(pdf, StandardCharsets.ISO_8859_1));
        if (!m.find()) {
            throw new IllegalStateException("no /" + key + " reference");
        }
        String lied = m.group().replaceAll("\\s0\\sR$", " 9 R");
        return (new String(pdf, StandardCharsets.ISO_8859_1).substring(0, m.start()) + lied
                + new String(pdf, StandardCharsets.ISO_8859_1).substring(m.end()))
                .getBytes(StandardCharsets.ISO_8859_1);
    }

    private byte[] encryptedHello() throws IOException {
        try (PDDocument doc = org.apache.pdfbox.Loader.loadPDF(DamagedPdf.hello().bytes())) {
            doc.protect(new StandardProtectionPolicy("owner", "", AccessPermission.getOwnerAccessPermission()));
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            doc.save(out);
            return out.toByteArray();
        }
    }

    @Test
    void aRootGenerationLieOnAnEncryptedDocumentStillOpens() throws IOException {
        Path file = write(lieGeneration(encryptedHello(), "Root"));
        try (PDDocument doc = PdfFiles.open(file, null)) {
            assertEquals(1, doc.getNumberOfPages());
            assertEquals("Hello PDF-world!", text(doc));
        }
    }

    @Test
    void anEncryptGenerationLieOnAnEncryptedDocumentStillOpens() throws IOException {
        Path file = write(lieGeneration(encryptedHello(), "Encrypt"));
        try (PDDocument doc = PdfFiles.open(file, null)) {
            assertEquals(1, doc.getNumberOfPages());
            assertEquals("Hello PDF-world!", text(doc));
        }
    }

    @Test
    void aRootGenerationLieOnAPlainDocumentOpensWithoutSalvage() throws IOException {
        byte[] pdf = DamagedPdf.hello().bytes();
        String s = new String(pdf, StandardCharsets.ISO_8859_1).replace("/Root 5 0 R", "/Root 5 9 R");
        try (PDDocument doc = PdfFiles.openUnrepaired(write(s.getBytes(StandardCharsets.ISO_8859_1)), null)) {
            assertEquals("Hello PDF-world!", text(doc));
        }
    }
}

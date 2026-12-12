package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.encryption.AccessPermission;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;
import org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.testing.DamagedPdf;

/**
 * A trailer truncated right after the {@code /Encrypt} key loses the reference, so a lenient
 * parse reconstructs the document as if it were never encrypted (ciphertext streams then read
 * as empty content). That must refuse like a wrong password for every password state instead
 * of silently succeeding as an unencrypted document.
 */
class TruncatedEncryptTrailerTest {

    @TempDir Path dir;

    private Path protectedPdf(String name, String userPassword, String ownerPassword) throws IOException {
        Path out = dir.resolve(name);
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage();
            try (PDPageContentStream content = new PDPageContentStream(doc, page)) {
                content.beginText();
                content.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                content.newLineAtOffset(72, 700);
                content.showText("FD34 potato");
                content.endText();
            }
            doc.addPage(page);
            AccessPermission permissions = new AccessPermission();
            permissions.setCanPrint(false);
            permissions.setCanExtractContent(false);
            permissions.setCanModify(false);
            StandardProtectionPolicy policy =
                    new StandardProtectionPolicy(ownerPassword, userPassword, permissions);
            policy.setEncryptionKeyLength(256);
            policy.setPreferAES(true);
            doc.protect(policy);
            doc.save(out.toFile());
        }
        return out;
    }

    private Path truncatedAfterEncryptKey(String name, Path intact) throws IOException {
        byte[] bytes = Files.readAllBytes(intact);
        String text = new String(bytes, StandardCharsets.ISO_8859_1);
        int at = text.lastIndexOf("/Encrypt");
        assertTrue(at > 0, "saved PDF must carry an /Encrypt trailer entry");
        Path out = dir.resolve(name);
        Files.write(out, java.util.Arrays.copyOf(bytes, at + "/Encrypt".length() + 1));
        return out;
    }

    @Test
    void aTrailerTruncatedAfterTheEncryptKeyRefusesForEveryPassword() throws IOException {
        Path truncated = truncatedAfterEncryptKey("truncated.pdf", protectedPdf("intact.pdf", "userpw", "ownerpw"));
        for (String password : new String[] {null, "", "userpw", "ownerpw", "wrongpw"}) {
            IOException e = assertThrows(IOException.class, () -> PdfFiles.open(truncated, password).close(),
                    "password=" + password);
            assertTrue(e.getMessage().startsWith("The PDF could not be opened:"),
                    "password=" + password + ": " + e.getMessage());
        }
        assertThrows(IOException.class, () -> PdfFiles.openAsStored(truncated, "userpw").close());
        assertThrows(IOException.class, () -> PdfFiles.openUnrepaired(truncated, null).close());
    }

    @Test
    void aClassicTrailerTruncatedAfterTheEncryptKeyIsNotOpenedUnencrypted() throws IOException {
        // Classic-xref shape (as Acrobat/qpdf write it): the xref table and every object are
        // intact, only the trailer dictionary is cut right after /Encrypt. A lenient parse
        // reconstructs the document with no encryption dictionary and reads its streams as
        // plain content; the orphaned /Encrypt in the tail must refuse it instead.
        String key = "(" + "\\000".repeat(32) + ")";
        byte[] intact = DamagedPdf.hello()
                .object(7, "<< /Filter /Standard /V 4 /R 4 /Length 128 /P -1028 /O " + key + " /U " + key + " >>")
                .trailer("/Root 5 0 R /Encrypt 7 0 R /ID [<00112233445566778899AABBCCDDEEFF>"
                        + " <00112233445566778899AABBCCDDEEFF>]")
                .bytes();
        String text = new String(intact, StandardCharsets.ISO_8859_1);
        int at = text.lastIndexOf("/Encrypt");
        assertTrue(at > 0, "fixture must carry an /Encrypt trailer entry");
        Path truncated = dir.resolve("classic-truncated.pdf");
        Files.write(truncated, java.util.Arrays.copyOf(intact, at + "/Encrypt".length() + 1));
        for (String password : new String[] {null, "", "userpw", "ownerpw", "wrongpw"}) {
            IOException e = assertThrows(IOException.class, () -> PdfFiles.open(truncated, password).close(),
                    "password=" + password);
            assertTrue(e.getMessage().contains("encryption dictionary is missing"),
                    "password=" + password + ": " + e.getMessage());
        }
    }

    @Test
    void intactEmptyUserAndUserPasswordFilesStillOpenByTheirPasswords() throws IOException {
        Path ownerOnly = protectedPdf("owner-only.pdf", "", "ownerpw");
        try (PDDocument doc = PdfFiles.open(ownerOnly, null)) {
            assertTrue(doc.isEncrypted());
            assertEquals("FD34 potato", new PDFTextStripper().getText(doc).strip());
        }
        Path userLocked = protectedPdf("user-locked.pdf", "userpw", "ownerpw");
        assertThrows(InvalidPasswordException.class, () -> PdfFiles.open(userLocked, null).close());
        assertThrows(InvalidPasswordException.class, () -> PdfFiles.open(userLocked, "wrongpw").close());
        try (PDDocument doc = PdfFiles.open(userLocked, "userpw")) {
            assertEquals("FD34 potato", new PDFTextStripper().getText(doc).strip());
        }
        try (PDDocument doc = PdfFiles.open(userLocked, "ownerpw")) {
            assertEquals("FD34 potato", new PDFTextStripper().getText(doc).strip());
        }
    }

    @Test
    void aPlainDocumentMerelyMentioningEncryptStillOpens() throws IOException {
        String stream = "1. 0. 0. 1. 50. 700. cm\nBT\n/F0 36. Tf\n(See /Encrypt guide) Tj\nET\n";
        Path in = dir.resolve("mention.pdf");
        DamagedPdf.hello().content(stream).write(in);
        try (PDDocument doc = PdfFiles.open(in, null)) {
            assertEquals("See /Encrypt guide", new PDFTextStripper().getText(doc).strip());
        }
    }
}

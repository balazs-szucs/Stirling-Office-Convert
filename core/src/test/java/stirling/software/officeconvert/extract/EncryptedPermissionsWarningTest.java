package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.encryption.AccessPermission;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;
import org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class EncryptedPermissionsWarningTest {

    @TempDir Path dir;

    private Path write(boolean allowCopy, String userPassword) throws IOException {
        Path pdf = Files.createTempFile(dir, "permissions-", ".pdf");
        AccessPermission permissions = new AccessPermission();
        permissions.setCanExtractContent(allowCopy);
        permissions.setCanExtractForAccessibility(allowCopy);
        permissions.setCanPrint(allowCopy);
        permissions.setCanModify(allowCopy);
        try (PDDocument doc = new PDDocument()) {
            doc.addPage(new PDPage());
            doc.protect(new StandardProtectionPolicy("ownerpw", userPassword, permissions));
            doc.save(pdf.toFile());
        }
        return pdf;
    }

    private static boolean warnsAboutCopying(Warnings.Sink sink) {
        return sink.messages().stream().anyMatch(message -> message.contains("forbid copying"));
    }

    @Test
    void copyDeniedDocumentOpenedWithUserPasswordWarns() throws IOException {
        Path pdf = write(false, "userpw");
        try (Warnings.Sink sink = Warnings.open();
                PDDocument doc = PdfFiles.open(pdf, "userpw")) {
            assertEquals(1, doc.getNumberOfPages());
            assertTrue(warnsAboutCopying(sink), sink.messages().toString());
        }
    }

    @Test
    void copyDeniedDocumentOpenedWithOwnerPasswordStaysSilent() throws IOException {
        Path pdf = write(false, "userpw");
        try (Warnings.Sink sink = Warnings.open();
                PDDocument doc = PdfFiles.open(pdf, "ownerpw")) {
            assertEquals(1, doc.getNumberOfPages());
            assertFalse(warnsAboutCopying(sink), sink.messages().toString());
        }
    }

    @Test
    void copyDeniedDocumentWithEmptyUserPasswordWarnsWithoutOne() throws IOException {
        Path pdf = write(false, "");
        try (Warnings.Sink sink = Warnings.open();
                PDDocument doc = PdfFiles.open(pdf, null)) {
            assertEquals(1, doc.getNumberOfPages());
            assertTrue(warnsAboutCopying(sink), sink.messages().toString());
        }
    }

    @Test
    void copyAllowedDocumentStaysSilent() throws IOException {
        Path pdf = write(true, "userpw");
        try (Warnings.Sink sink = Warnings.open();
                PDDocument doc = PdfFiles.open(pdf, "userpw")) {
            assertEquals(1, doc.getNumberOfPages());
            assertFalse(warnsAboutCopying(sink), sink.messages().toString());
        }
    }

    @Test
    void wrongPasswordStillFails() throws IOException {
        Path pdf = write(false, "userpw");
        assertThrows(InvalidPasswordException.class, () -> PdfFiles.open(pdf, "wrongpw"));
    }
}

package stirling.software.officeconvert.optimize;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.encryption.AccessPermission;
import org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Control: optimize is a storage/metadata rewrite, not a content-extracting conversion. A PDF opened 
 * the user password while its copy permission is denied still optimizes, and the output keeps the same
 * encryption and permission bits.
 */
class PdfOptimizerCopyPermissionTest {

    @TempDir Path dir;

    @Test
    void copyDeniedDocumentStillOptimizesAndKeepsItsPermissions() throws Exception {
        Path in = dir.resolve("copy-denied.pdf");
        AccessPermission permissions = new AccessPermission();
        permissions.setCanExtractContent(false);
        permissions.setCanExtractForAccessibility(false);
        StandardProtectionPolicy policy = new StandardProtectionPolicy("ownerpw", "userpw", permissions);
        policy.setEncryptionKeyLength(128);
        policy.setPreferAES(true);
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage();
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.beginText();
                cs.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                cs.newLineAtOffset(72, 700);
                cs.showText("Optimize keeps this page");
                cs.endText();
            }
            doc.getDocumentInformation().setTitle("FD450 optimize control");
            doc.protect(policy);
            doc.save(in.toFile());
        }
        Path out = dir.resolve("optimized.pdf");
        PdfOptimizer.optimize(in, out, PdfOptimizer.Options.defaults().password("userpw").alwaysRewrite(true));
        assertTrue(Files.exists(out));
        try (PDDocument doc = Loader.loadPDF(out.toFile(), "userpw")) {
            assertTrue(doc.isEncrypted());
            assertFalse(doc.getCurrentAccessPermission().canExtractContent());
            assertTrue(doc.getCurrentAccessPermission().canPrint());
            assertEquals("FD450 optimize control", doc.getDocumentInformation().getTitle());
            assertEquals(1, doc.getNumberOfPages());
        }
    }
}

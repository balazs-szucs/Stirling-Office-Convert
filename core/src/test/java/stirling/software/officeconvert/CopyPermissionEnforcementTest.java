package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.function.Consumer;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.encryption.AccessPermission;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;
import org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.extract.PdfFiles;

/**
 * The PDF copy permission (bit 5) must be enforced when a password opens the document. Extracting
 * conversions (TXT/DOCX/EPUB/...) refuse a user-password open that denies copying, with a typed refusal naming
 * the permission; the owner password grants every permission, and storage/metadata opens keep working.
 */
class CopyPermissionEnforcementTest {

    @TempDir Path dir;

    private static Path fixture(String name) throws Exception {
        URL url = CopyPermissionEnforcementTest.class.getResource("/synth/permissions/" + name);
        assertNotNull(url, "missing synth fixture " + name);
        return Path.of(url.toURI());
    }

    private static void assertCopyRefused(IOException e) {
        assertTrue(e.getMessage().toLowerCase(Locale.ROOT).contains("copy"), e.getMessage());
        assertTrue(e.getMessage().toLowerCase(Locale.ROOT).contains("permission"), e.getMessage());
    }

    private Path write(String text, String userPassword, Consumer<AccessPermission> permissions) throws IOException {
        Path pdf = Files.createTempFile(dir, "copy-permission-", ".pdf");
        AccessPermission granted = new AccessPermission();
        permissions.accept(granted);
        StandardProtectionPolicy policy = new StandardProtectionPolicy("ownerpw", userPassword, granted);
        policy.setEncryptionKeyLength(128);
        policy.setPreferAES(true);
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage();
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.beginText();
                cs.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                cs.newLineAtOffset(72, 700);
                cs.showText(text);
                cs.endText();
            }
            doc.protect(policy);
            doc.save(pdf.toFile());
        }
        return pdf;
    }

    private static void denyCopy(AccessPermission granted) {
        granted.setCanExtractContent(false);
        granted.setCanExtractForAccessibility(false);
    }

    @Test
    void userPasswordCopyDeniedRefusesTxtDocxAndEpubWithoutWritingOutput() throws Exception {
        Path pdf = fixture("input.pdf");
        for (String name : new String[] {"out.txt", "out.docx", "out.epub"}) {
            Path out = dir.resolve(name);
            CopyPermissionDeniedException e = assertThrows(CopyPermissionDeniedException.class,
                    () -> OfficeConvert.convert(pdf, out, OfficeConvert.Settings.defaults().password("userpw")), name);
            assertCopyRefused(e);
            assertFalse(Files.exists(out), name);
        }
        Path kept = dir.resolve("kept.txt");
        Files.writeString(kept, "keep me", StandardCharsets.UTF_8);
        assertThrows(CopyPermissionDeniedException.class,
                () -> OfficeConvert.convert(pdf, kept, OfficeConvert.Settings.defaults().password("userpw")));
        assertEquals("keep me", Files.readString(kept, StandardCharsets.UTF_8));
        assertThrows(CopyPermissionDeniedException.class, () -> PdfFiles.open(pdf, "userpw"));
        assertThrows(InvalidPasswordException.class, () -> PdfFiles.open(pdf, "wrongpw"));
    }

    @Test
    void ownerPasswordConvertsTheFixtureToTheSynthText() throws Exception {
        Path pdf = fixture("input.pdf");
        Path out = dir.resolve("owner.txt");
        PdfToText.convert(pdf, out, new PdfToDocx.Options(0, 0, true, 150f, "ownerpw"));
        String expected = Files.readString(fixture("output.txt"), StandardCharsets.UTF_8);
        assertEquals(expected, Files.readString(out, StandardCharsets.UTF_8));
    }

    @Test
    void emptyUserPasswordCopyDeniedRefusesWithoutAPassword() throws Exception {
        Path pdf = write("Empty user sample", "", CopyPermissionEnforcementTest::denyCopy);
        Path out = dir.resolve("empty.txt");
        CopyPermissionDeniedException e = assertThrows(CopyPermissionDeniedException.class,
                () -> OfficeConvert.convert(pdf, out, OfficeConvert.Settings.defaults()));
        assertCopyRefused(e);
        assertFalse(Files.exists(out));
    }

    @Test
    void accessibilityBitAloneDoesNotAllowGeneralExtraction() throws Exception {
        Path pdf = write("Accessibility only sample", "userpw", granted -> {
            granted.setCanExtractContent(false);
            granted.setCanExtractForAccessibility(true);
        });
        Path out = dir.resolve("accessibility.txt");
        assertThrows(CopyPermissionDeniedException.class,
                () -> OfficeConvert.convert(pdf, out, OfficeConvert.Settings.defaults().password("userpw")));
        assertFalse(Files.exists(out));
    }

    @Test
    void copyAllowedPrintAndModifyDeniedStillConverts() throws Exception {
        Path pdf = write("Print denied sample", "userpw", granted -> {
            granted.setCanPrint(false);
            granted.setCanModify(false);
            granted.setCanExtractContent(true);
        });
        Path out = dir.resolve("print-denied.txt");
        OfficeConvert.convert(pdf, out, OfficeConvert.Settings.defaults().password("userpw"));
        assertTrue(Files.readString(out, StandardCharsets.UTF_8).contains("Print denied sample"));
    }

    @Test
    void alreadyLoadedDocumentConversionIsRefusedToo() throws Exception {
        Path pdf = fixture("input.pdf");
        try (PDDocument doc = Loader.loadPDF(pdf.toFile(), "userpw")) {
            assertThrows(CopyPermissionDeniedException.class,
                    () -> PdfToDocx.convert(doc, new ByteArrayOutputStream(),
                            new PdfToDocx.Options(0, 0, true, 150f, "userpw")));
            assertThrows(CopyPermissionDeniedException.class,
                    () -> OfficeConvert.convert(doc, new ByteArrayOutputStream(), OfficeConvert.Format.TXT,
                            OfficeConvert.Settings.defaults().password("userpw")));
            assertThrows(CopyPermissionDeniedException.class,
                    () -> PdfToText.text(doc, new PdfToDocx.Options(0, 0, true, 150f, "userpw")));
        }
    }

    @Test
    void storageAndMetadataOpensKeepWorking() throws Exception {
        Path pdf = fixture("input.pdf");
        assertEquals(1, PdfFiles.pageCount(pdf, "userpw"));
        try (PDDocument doc = PdfFiles.openAsStored(pdf, "userpw")) {
            assertTrue(doc.isEncrypted());
            assertFalse(doc.getCurrentAccessPermission().canExtractContent());
            assertTrue(doc.getCurrentAccessPermission().canPrint());
            assertEquals("FD450 copy-denied sample", doc.getDocumentInformation().getTitle());
            assertEquals(1, doc.getNumberOfPages());
        }
    }
}

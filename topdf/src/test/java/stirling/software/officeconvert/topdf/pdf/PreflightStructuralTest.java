package stirling.software.officeconvert.topdf.pdf;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.topdf.font.FontFace;
import stirling.software.officeconvert.topdf.font.FontLibrary;

// Structural preflight basics of a drawn page: the page boxes print preflight checks by name.
// (XMP metadata and an embedded form font are separate changes, not part of this test.)
class PreflightStructuralTest {

    static FontLibrary fonts;

    @TempDir
    static Path dir;

    @BeforeAll
    static void bundledFontsOnly() throws IOException {
        fonts = FontLibrary.of(List.of(Files.createDirectories(dir.resolve("no-fonts"))));
    }

    private static byte[] save(PdfOutput out) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        out.save(bytes);
        return bytes.toByteArray();
    }

    private static void assertBox(PDPage page, COSName box, PDRectangle media) {
        assertTrue(page.getCOSObject().containsKey(box), box.getName() + " is present");
        PDRectangle actual = switch (box.getName()) {
            case "CropBox" -> page.getCropBox();
            case "TrimBox" -> page.getTrimBox();
            case "BleedBox" -> page.getBleedBox();
            default -> page.getMediaBox();
        };
        assertEquals(media.getLowerLeftX(), actual.getLowerLeftX(), 0.001, box.getName());
        assertEquals(media.getLowerLeftY(), actual.getLowerLeftY(), 0.001, box.getName());
        assertEquals(media.getWidth(), actual.getWidth(), 0.001, box.getName());
        assertEquals(media.getHeight(), actual.getHeight(), 0.001, box.getName());
    }

    @Test
    void everyPageCarriesCropTrimAndBleedBoxesEqualToItsMediaBox() throws Exception {
        byte[] pdf;
        try (PdfOutput out = new PdfOutput(fonts)) {
            try (PdfCanvas c = out.newPage(PageSize.A4)) {
                c.text("Boxes", 72, 100, TextStyle.of(fonts.find("Arial", false, false), 12));
            }
            try (PdfCanvas c = out.newPage(PageSize.LETTER)) {
                c.text("Second page", 72, 100, TextStyle.of(fonts.find("Arial", false, false), 12));
            }
            pdf = save(out);
        }
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            assertEquals(2, doc.getNumberOfPages());
            for (PDPage page : doc.getPages()) {
                PDRectangle media = page.getMediaBox();
                assertBox(page, COSName.CROP_BOX, media);
                assertBox(page, COSName.TRIM_BOX, media);
                assertBox(page, COSName.BLEED_BOX, media);
            }
        }
    }

    @Test
    void drawnTextStillRoundTripsWithTheNewPageBoxes() throws Exception {
        FontFace face = fonts.find("Arial", false, false);
        byte[] pdf;
        try (PdfOutput out = new PdfOutput(fonts)) {
            try (PdfCanvas c = out.newPage(PageSize.A4)) {
                c.text("Hello preflight", 72, 100, TextStyle.of(face, 12));
            }
            pdf = save(out);
        }
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            String text = new org.apache.pdfbox.text.PDFTextStripper().getText(doc);
            assertTrue(text.contains("Hello preflight"), text);
        }
    }
}

package stirling.software.officeconvert.pdfa;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class EmptyWidgetAppearanceTest {

    @TempDir
    Path dir;

    private static RawPdf textFieldWithAppearance(String appearanceContent) {
        return textFieldWithAppearance(appearanceContent, "");
    }

    private static RawPdf textFieldWithAppearance(String appearanceContent, String fieldExtra) {
        RawPdf pdf = RawPdf.page("", "");
        pdf.add("<</Type/Annot/Subtype/Widget/FT/Tx/T(name)/V(Jane Doe)" + fieldExtra + "/Rect[20 20 180 50]/F 4"
                + "/AP<</N 6 0 R>>>>");
        pdf.add(RawPdf.stream(
                "/Type/XObject/Subtype/Form/BBox[0 0 160 30]/Resources<</Font<</Helv<</Type/Font/Subtype/Type1"
                        + "/BaseFont/Helvetica>>>>>>",
                appearanceContent));
        pdf.set(1, "<</Type/Catalog/Pages 2 0 R/AcroForm<</Fields[5 0 R]>>>>");
        pdf.set(3, "<</Type/Page/Parent 2 0 R/MediaBox[0 0 200 100]/Resources<<>>/Contents 4 0 R/Annots[5 0 R]>>");
        return pdf;
    }

    private static String appearanceText(PDDocument doc) throws Exception {
        var field = doc.getDocumentCatalog().getAcroForm().getField("name");
        var stream = field.getWidgets().getFirst().getNormalAppearanceStream();
        return new String(Decoded.bytes(stream.getCOSObject(), 1L << 20, "appearance"), StandardCharsets.ISO_8859_1);
    }

    @Test
    void emptyAppearanceIsRegeneratedFromTheStoredValue() throws Exception {
        RawPdf pdf = textFieldWithAppearance("/Tx BMC EMC");
        Path output = dir.resolve("empty-ap.pdf");
        PdfToPdfA.convert(Hostile.write(dir, "empty-ap", pdf), output, PdfToPdfA.Options.defaults());
        VeraPdf.assertCompliant(output, PdfALevel.A2B);
        try (PDDocument doc = Loader.loadPDF(output.toFile())) {
            assertTrue(appearanceText(doc).contains("(Jane Doe)"),
                    "the regenerated appearance must draw the stored value");
            var image = new PDFRenderer(doc).renderImage(0);
            int ink = 0;
            for (int y = 51; y < 79; y++) {
                for (int x = 21; x < 179; x++) {
                    if ((image.getRGB(x, y) & 0xFFFFFF) != 0xFFFFFF) {
                        ink++;
                    }
                }
            }
            assertTrue(ink > 50, "the stored field value must be visible, ink=" + ink);
        }
    }

    @Test
    void passwordFieldEmptyAppearanceIsNotRegeneratedFromItsValue() throws Exception {
        // /Ff 8192 is the password flag (bit 14): regenerating the empty appearance from /V would
        // draw the secret as plain text, so the stored empty appearance must be left alone.
        RawPdf pdf = textFieldWithAppearance("/Tx BMC EMC", "/Ff 8192");
        Path output = dir.resolve("password-ap.pdf");
        PdfToPdfA.convert(Hostile.write(dir, "password-ap", pdf), output, PdfToPdfA.Options.defaults());
        try (PDDocument doc = Loader.loadPDF(output.toFile())) {
            String shown = appearanceText(doc);
            assertFalse(shown.contains("(Jane Doe)"),
                    "a password field's value must never be drawn into its appearance: " + shown);
            assertTrue(shown.contains("/Tx BMC") && shown.contains("EMC"),
                    "the empty appearance is kept as stored: " + shown);
        }
    }

    @Test
    void rectangleOnlyAppearanceIsRegeneratedFromTheStoredValue() throws Exception {
        RawPdf pdf = textFieldWithAppearance("0 g 10 10 100 10 re f");
        Path output = dir.resolve("rect-ap.pdf");
        PdfToPdfA.convert(Hostile.write(dir, "rect-ap", pdf), output, PdfToPdfA.Options.defaults());
        try (PDDocument doc = Loader.loadPDF(output.toFile())) {
            assertTrue(appearanceText(doc).contains("(Jane Doe)"),
                    "a filled rectangle is not the field value; the appearance must be regenerated");
        }
    }

    @Test
    void drawnAppearanceWinsOverAStaleValue() throws Exception {
        RawPdf pdf = textFieldWithAppearance("BT /Helv 12 Tf 2 10 Td (Shown) Tj ET");
        Path output = dir.resolve("drawn-ap.pdf");
        PdfToPdfA.convert(Hostile.write(dir, "drawn-ap", pdf), output, PdfToPdfA.Options.defaults());
        try (PDDocument doc = Loader.loadPDF(output.toFile())) {
            String shown = appearanceText(doc);
            assertTrue(shown.contains("(Shown)"), "the drawn appearance must be kept");
            assertTrue(!shown.contains("(Jane Doe)"),
                    "a drawn appearance is authoritative without /NeedAppearances");
        }
    }
}

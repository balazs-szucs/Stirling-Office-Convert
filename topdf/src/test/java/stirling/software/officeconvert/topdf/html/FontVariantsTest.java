package stirling.software.officeconvert.topdf.html;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.topdf.OfficeToPdf;

class FontVariantsTest {

    @TempDir
    Path dir;

    private static boolean smallCaps(String property, String value) {
        return new Look().child(Map.of(property, value), 100, true).run().smallCaps();
    }

    @Test
    void variantCapsLonghandSetsSmallCaps() {
        assertTrue(smallCaps("font-variant-caps", "small-caps"));
        assertTrue(smallCaps("font-variant-caps", "all-small-caps"));
        assertTrue(smallCaps("font-variant", "small-caps"));
        assertFalse(smallCaps("font-variant-caps", "normal"));
        assertFalse(smallCaps("font-variant-caps", "petite-caps"));
        assertFalse(smallCaps("font-variant-caps", "titling-caps"));
    }

    @Test
    void variantCapsInheritsAndNormalResetsIt() {
        Look capped = new Look().child(Map.of("font-variant-caps", "small-caps"), 100, true);
        assertTrue(capped.child(Map.of(), 100, true).run().smallCaps());
        assertTrue(capped.child(Map.of("font-variant-caps", "inherit"), 100, true).run().smallCaps());
        assertFalse(capped.child(Map.of("font-variant-caps", "normal"), 100, true).run().smallCaps());
        assertFalse(capped.child(Map.of("font-variant", "normal"), 100, true).run().smallCaps());
    }

    @Test
    void variantCapsLonghandDrawsSmallCapsLikeTheShorthand() throws IOException {
        String html = "<!DOCTYPE html><html><head><style>body{font-family:sans-serif}"
                + ".caps{font-variant-caps:small-caps}.short{font-variant:small-caps}</style></head><body>"
                + "<p>Office flowers</p><p class=caps>Office flowers</p><p class=short>Office flowers</p>"
                + "</body></html>";
        Path in = dir.resolve("caps.html");
        Files.writeString(in, html, StandardCharsets.UTF_8);
        Path out = dir.resolve("caps.pdf");
        OfficeToPdf.convert(in, out, OfficeToPdf.Options.defaults());
        String text;
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            text = new PDFTextStripper().getText(doc);
        }
        assertTrue(text.contains("Office flowers"), text);
        assertTrue(text.contains("OFFICE FLOWERS"), text);
    }
}

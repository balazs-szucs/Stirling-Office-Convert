package stirling.software.officeconvert.topdf.html;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.topdf.OfficeToPdf;
import stirling.software.officeconvert.topdf.font.FontFace;
import stirling.software.officeconvert.topdf.font.FontLibrary;

class HtmlComplexScriptTest {

    @TempDir
    Path dir;

    // bdo/unicode-bidi runs draw in override order.
    @Test
    void bdoAndUnicodeBidiRunsAreDrawnInOverrideOrder() throws IOException {
        Path in = Path.of("src/test/resources/synth/complexscripts/bidi-override.html");
        if (!Files.exists(in)) {
            in = Path.of("topdf/src/test/resources/synth/complexscripts/bidi-override.html");
        }
        Path out = dir.resolve("bidi.pdf");
        OfficeToPdf.convert(in, out, OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        String text;
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            text = new PDFTextStripper().getText(doc);
        }
        String flat = text.replaceAll("\\s+", "");
        assertTrue(flat.contains("X123ABCY"), text);
        assertFalse(flat.contains("XABC123Y"), text);
        assertTrue(flat.contains("XABCגבאY"), text);
        assertTrue(flat.contains("AB12גבאC"), text);
        assertTrue(flat.contains("AB123גבאC"), text);
        assertTrue(flat.contains("ABCגבאDEF123"), text);
    }

    @Test
    void bidiControlsHaveNoAdvance() throws IOException {
        FontLibrary lib = FontLibrary.of(List.of(Files.createDirectories(dir.resolve("fonts"))));
        FontFace face = lib.find("Arial", false, false);
        for (int cp : new int[] {0x202A, 0x202B, 0x202C, 0x202D, 0x202E, 0x2066, 0x2067, 0x2068, 0x2069}) {
            assertTrue(FontFace.bidiControl(cp), Integer.toHexString(cp));
            assertEquals(0, face.advance(cp), Integer.toHexString(cp));
        }
        assertFalse(FontFace.bidiControl('A'));
        assertFalse(FontFace.bidiControl(0x200D));
    }
}

package stirling.software.officeconvert.topdf.font;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.topdf.pdf.PageSize;
import stirling.software.officeconvert.topdf.pdf.PdfCanvas;
import stirling.software.officeconvert.topdf.pdf.PdfOutput;
import stirling.software.officeconvert.topdf.pdf.TextStyle;
import stirling.software.officeconvert.topdf.testing.PostScriptFonts;
import stirling.software.officeconvert.topdf.testing.TestFonts;

// Apple's AAT fonts on macOS (morx shaping, no GSUB/GPOS on many faces) carry a Unicode cmap and TrueType
// outlines even where they have no OS/2 table: Courier.ttc is the standing example. Such a face must scan as
// usable, load its metrics through FontBox, and subset-embed without a substitution note.
class AatFontTest {

    @TempDir
    Path dir;

    @Test
    void aTrueTypeFontWithoutOs2ScansLoadsAndEmbeds() throws Exception {
        byte[] font = withoutOs2(TestFonts.renamed("Aat Courier"));
        List<FontEntry> entries = FontScanner.scan(font);
        assertEquals(1, entries.size());
        FontEntry entry = entries.get(0);
        assertNull(entry.unusable(), entry.unusable());
        assertTrue(entry.mayCover('A'));

        Path fonts = Files.createDirectories(dir.resolve("fonts"));
        Files.write(fonts.resolve("AatCourier.ttf"), font);
        FontLibrary lib = FontLibrary.of(List.of(fonts));
        FontFace face = lib.exact("Aat Courier", false, false);
        assertNotNull(face);
        assertEquals("Aat Courier", face.family());
        assertTrue(face.glyph('A') > 0);
        assertTrue(face.advance('A') > 0);

        String text = "AV fi Courier";
        byte[] pdf;
        try (PdfOutput output = new PdfOutput(lib)) {
            try (PdfCanvas canvas = output.newPage(PageSize.A4)) {
                canvas.text(text, 72, 100, TextStyle.of(face, 40));
            }
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            output.save(bytes);
            pdf = bytes.toByteArray();
            assertTrue(output.fonts().substitutions().isEmpty(), output.fonts().substitutions().toString());
        }
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            assertEquals(text, new PDFTextStripper().getText(doc).strip());
        }
    }

    @Test
    void aPostScriptFontWithoutOs2StaysUnusable() throws Exception {
        // PostScript-outline faces keep requiring OS/2, so Apple's .LastResort (a cmap over every code point)
        // cannot enter the fallback pool and claim characters no installed font has
        byte[] font = PostScriptFonts.font("Aat Ps", 400, false, new int[] {'A', 'V'});
        List<FontEntry> entries = FontScanner.scan(withoutOs2(font));
        assertEquals(1, entries.size());
        assertNotNull(entries.get(0).unusable());
        assertTrue(entries.get(0).unusable().contains("OS/2"), entries.get(0).unusable());
    }

    @Test
    void macOsCourierFacesAreUsableWhenPresent() throws Exception {
        Path courier = Path.of("/System/Library/Fonts/Courier.ttc");
        assumeTrue(Files.exists(courier), "macOS Courier is not installed here");
        List<FontEntry> entries = FontScanner.scan(courier);
        assertTrue(entries.size() >= 4, entries.toString());
        for (FontEntry entry : entries) {
            assertNull(entry.unusable(), entry.describe() + ": " + entry.unusable());
            assertTrue(entry.mayCover('A'), entry.describe());
            FontProgram program = entry.program();
            assertTrue(program.glyph('A') > 0, entry.describe());
        }
    }

    // The same font with its OS/2 directory record retagged, as macOS Courier.ttc ships: glyf outlines and a
    // Unicode cmap, but no OS/2 table for FontBox or the scanner to find
    private static byte[] withoutOs2(byte[] ttf) {
        byte[] out = ttf.clone();
        int tables = ((out[4] & 0xFF) << 8 | out[5] & 0xFF);
        for (int i = 0; i < tables; i++) {
            int at = 12 + 16 * i;
            if (new String(out, at, 4, StandardCharsets.ISO_8859_1).equals("OS/2")) {
                out[at + 3] = '3';
                return out;
            }
        }
        throw new IllegalArgumentException("The font has no OS/2 table");
    }
}

package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.ImageType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.OfficeConvert;

class ColrEmojiTest {

    private static byte[] input() throws Exception {
        try (InputStream in = ColrEmojiTest.class.getResourceAsStream("/synth/colr-emoji/input.pdf")) {
            return in.readAllBytes();
        }
    }

    @Test
    void colourEmojiExtractAsScalarsNotSpacesOrPrivateUse(@TempDir Path dir) throws Exception {
        Path in = dir.resolve("colr.pdf");
        java.nio.file.Files.write(in, input());
        String text = OfficeConvert.text(in);
        assertTrue(text.contains("\uD83D\uDE00"), text.replace("\n", "\\n"));
        assertTrue(text.contains("\uD83D\uDE01"), text.replace("\n", "\\n"));
        assertFalse(text.contains("\uE001"), text.replace("\n", "\\n"));

        String expected;
        try (InputStream txt = getClass().getResourceAsStream("/synth/colr-emoji/output.txt")) {
            expected = new String(txt.readAllBytes(), StandardCharsets.UTF_8).strip();
        }
        try (PDDocument doc = Loader.loadPDF(input())) {
            List<PageData> pages = new ArrayList<>();
            new PageReader(doc).read(0, 0, false, pages::add);
            StringBuilder glyphs = new StringBuilder();
            for (Glyph glyph : pages.getFirst().glyphs()) {
                glyphs.append(glyph.text);
            }
            assertEquals(expected, glyphs.toString());
        }
    }

    // Line 1 glyph: red square (100..900 of the em) with a blue square
    // (350..650) painted over its centre; line 2: one blue square; line 3: 'A'.
    @Test
    void colourGlyphsRenderInTheirPaletteColours() throws Exception {
        try (PDDocument doc = Loader.loadPDF(input())) {
            BufferedImage image = new GuardedRenderer(doc, "colr test").draw(0, 2f, ImageType.RGB);
            assertEquals(0x0000FF, pixel(image, 120f, 688f), "line 1 centre is the blue layer");
            assertEquals(0xFF0000, pixel(image, 91.2f, 659.2f), "line 1 ring is the red layer");
            assertEquals(0x0000FF, pixel(image, 120f, 528f), "line 2 centre is its blue layer");
            assertEquals(0x000000, pixel(image, 110.4f, 353.6f), "line 3 'A' still renders black");
        }
    }

    private static int pixel(BufferedImage image, float pdfX, float pdfYFromBottom) {
        int x = Math.round(pdfX * 2);
        int y = Math.round((792 - pdfYFromBottom) * 2);
        return image.getRGB(x, y) & 0xFFFFFF;
    }
}

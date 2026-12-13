package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

import javax.imageio.ImageIO;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.graphics.form.PDTransparencyGroup;
import org.apache.pdfbox.rendering.ImageType;
import org.junit.jupiter.api.Test;

import stirling.software.officeconvert.svg.SvgPages;

/**
 * Blend-mode fidelity against a MuPDF oracle. The synth PDF in
 * {@code synth/blendmodes/input.pdf} paints the same backdrop/source swatch in every
 * blend mode twice: directly, and inside a regular form nested in a non-isolated
 * transparency group. {@code output.png} is the MuPDF render at 72 dpi.
 */
class BlendModesTest {

    private static final String[] MODES = {
        "Normal", "Multiply", "Screen", "Overlay", "Darken", "Lighten", "ColorDodge",
        "ColorBurn", "HardLight", "SoftLight", "Difference", "Exclusion", "Hue",
        "Saturation", "Color", "Luminosity"
    };

    private static final String[] CSS = {
        null, "multiply", "screen", "overlay", "darken", "lighten", "color-dodge",
        "color-burn", "hard-light", "soft-light", "difference", "exclusion", "hue",
        "saturation", "color", "luminosity"
    };

    // MuPDF centre pixels; backdrop (114,51,165), source (242,63,63).
    private static final int[][] EXPECTED = {
        {242, 63, 63}, {108, 13, 41}, {248, 101, 187}, {216, 25, 119}, {114, 51, 63},
        {242, 63, 165}, {255, 68, 219}, {106, 0, 0}, {241, 25, 82}, {164, 30, 136},
        {128, 12, 102}, {140, 88, 146}, {163, 49, 49}, {132, 33, 212}, {208, 29, 29},
        {148, 85, 199}
    };

    private static final int[] BACKDROP = {114, 51, 165};
    private static final int TOLERANCE = 6;

    private static byte[] resource(String name) throws IOException {
        try (var in = BlendModesTest.class.getResourceAsStream("/synth/blendmodes/" + name)) {
            assertTrue(in != null, name);
            return in.readAllBytes();
        }
    }

    @Test
    void everyModeBlendsDirectlyAndInsideANestedForm() throws IOException {
        byte[] pdf = resource("input.pdf");
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            BufferedImage image = new GuardedRenderer(doc, "a test").draw(0, 1f, ImageType.RGB);
            assertEquals(640, image.getWidth());
            assertEquals(1280, image.getHeight());
            assertSamples(image, "rendered");
        }
    }

    @Test
    void theStoredOracleShowsTheSameSwatches() throws IOException {
        BufferedImage oracle = ImageIO.read(new java.io.ByteArrayInputStream(resource("output.png")));
        assertSamples(oracle, "oracle");
    }

    @Test
    void theSvgEmitsBothSwatchRowsForEveryMode() throws IOException {
        try (PDDocument doc = Loader.loadPDF(resource("input.pdf"))) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            SvgPages pages = new SvgPages(doc, font -> null);
            pages.write(0, out);
            pages.close();
            String svg = out.toString(StandardCharsets.UTF_8);
            for (int i = 1; i < MODES.length; i++) {
                String needle = "mix-blend-mode:" + CSS[i] + "\"";
                assertEquals(2, count(svg, needle), MODES[i] + " in " + svg);
            }
            assertEquals(30, count(svg, "mix-blend-mode:"), svg);
            assertTrue(svg.contains("fill=\"#f24040\""), svg);
        }
    }

    private static int count(String text, String needle) {
        int found = 0;
        for (int at = text.indexOf(needle); at >= 0; at = text.indexOf(needle, at + needle.length())) {
            found++;
        }
        return found;
    }

    private static void assertSamples(BufferedImage image, String source) {
        assertClose(image, 5, 5, BACKDROP, source + " backdrop");
        assertClose(image, 5, 645, BACKDROP, source + " nested backdrop");
        for (int i = 0; i < MODES.length; i++) {
            int x = (i % 4) * 160 + 80;
            int row = i / 4;
            assertClose(image, x, row * 160 + 80, EXPECTED[i], source + " direct " + MODES[i]);
            assertClose(image, x, 640 + row * 160 + 80, EXPECTED[i],
                    source + " nested " + MODES[i]);
        }
    }

    private static void assertClose(BufferedImage image, int x, int y, int[] expected, String where) {
        int pixel = image.getRGB(x, y);
        int[] actual = {(pixel >> 16) & 0xFF, (pixel >> 8) & 0xFF, pixel & 0xFF};
        for (int c = 0; c < 3; c++) {
            assertTrue(Math.abs(actual[c] - expected[c]) <= TOLERANCE,
                    where + " channel " + c + ": expected " + expected[c] + " got " + actual[c]
                            + " at " + x + "," + y);
        }
    }

    @Test
    void anIsolatedGroupIsLeftUnwrapped() throws Exception {
        try (PDDocument doc = GreyGroupPages.darkGreyInAnIsolatedGroup(COSName.DEVICERGB)) {
            var group = (PDTransparencyGroup)
                    doc.getPage(0).getResources().getXObject(COSName.getPDFName("F0"));
            assertEquals(group, BlendBackdrop.of(group));
        }
    }
}

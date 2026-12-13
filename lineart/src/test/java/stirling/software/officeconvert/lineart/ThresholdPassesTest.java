package stirling.software.officeconvert.lineart;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Random;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Otsu used to decode a banded source twice: once for the histogram and once for the
 * threshold pass. Keeping the eight-bit values from the first pass (when the caller
 * budgets for them, as for kept edge bins) makes the second pass run from memory.
 * These tests pin the kept-bytes result pixel-for-pixel against the two-pass result
 * and count source traversals; no wall-clock assertions.
 */
class ThresholdPassesTest {

    @TempDir
    Path dir;

    /** A source that counts full traversals and delivers slices like the banded sources do. */
    private static final class Counting extends Source {
        private final BufferedImage picture;
        private int traversals;

        Counting(BufferedImage picture) {
            super(picture.getWidth(), picture.getHeight());
            this.picture = picture;
        }

        @Override
        void bands(int rows, boolean keyed, Band band) throws IOException {
            traversals++;
            for (int y = 0; y < height; y += rows) {
                band.accept(y, picture.getSubimage(0, y, width, Math.min(rows, height - y)));
            }
        }
    }

    @Test
    void keptOtsuBytesMatchTheSecondPassAndDecodeTheSourceOnce() throws IOException {
        for (BufferedImage picture : new BufferedImage[] {Pictures.scan(211, 157, 3, 0.5), gradient(203, 147),
                panels(333, 251, 6), flat(70, 50, 0), flat(70, 50, 255), flat(70, 50, 128)}) {
            LineArt.Options options = LineArt.Options.defaults().method(LineArt.Method.OTSU);
            for (int rows : new int[] {2, 7, 64, picture.getHeight()}) {
                Counting keptSource = new Counting(picture);
                Bitmap kept = Binarizer.binarize(keptSource, options, rows, true);
                Counting twiceSource = new Counting(picture);
                Bitmap twice = Binarizer.binarize(twiceSource, options, rows, false);
                String where = picture.getWidth() + "x" + picture.getHeight() + " rows " + rows;
                assertEquals(twice, kept, where);
                assertEquals(1, keptSource.traversals, "kept traversals " + where);
                assertEquals(rows < picture.getHeight() ? 2 : 1, twiceSource.traversals,
                        "two-pass traversals " + where);
            }
        }
    }

    @Test
    void keptOtsuKeepsInkColourIdenticalToo() throws IOException {
        BufferedImage picture = panels(211, 157, 11);
        LineArt.Options options = LineArt.Options.defaults().method(LineArt.Method.OTSU).inkColour(true);
        Bitmap kept = Binarizer.binarize(new Counting(picture), options, 5, true);
        Bitmap twice = Binarizer.binarize(new Counting(picture), options, 5, false);
        assertEquals(twice, kept);
        assertEquals(twice.inkRgb(), kept.inkRgb());
    }

    @Test
    void otsuAdaptiveControlSplitsTwoTonesThroughTheKeptPass() throws IOException {
        BufferedImage picture = Pictures.drawing(200, 100, new Color(90, 90, 90), new Color(170, 170, 170), 9);
        LineArt.Options options = LineArt.Options.defaults().method(LineArt.Method.OTSU);
        Bitmap bitmap = Binarizer.binarize(new Counting(picture), options, 7, true);
        for (int y = 0; y < 100; y++) {
            for (int x = 0; x < 200; x++) {
                int v = picture.getRGB(x, y) & 0xFF;
                if (v <= 95 || v >= 165) {
                    assertEquals(v <= 95, bitmap.ink(x, y), x + "," + y);
                }
            }
        }
    }

    @Test
    void sauvolaGradientAndPhotoPagesAreIdenticalInBandsAndWhole() throws IOException {
        for (BufferedImage picture : new BufferedImage[] {gradient(203, 147), Pictures.scan(211, 157, 3, 0.5),
                panels(301, 211, 7)}) {
            int w = picture.getWidth();
            int h = picture.getHeight();
            Tint tint = new Tint(w, h);
            float[] grey = Binarizer.grey(picture, null, tint, 0);
            for (int window : new int[] {0, 15, 51}) {
                LineArt.Options options = LineArt.Options.defaults().window(window);
                Bitmap expected = SauvolaReference.binarize(grey, tint, w, h, Binarizer.window(window, w, h),
                        options.k());
                assertEquals(expected, Binarizer.binarize(new Counting(picture), options, h, true),
                        "whole " + w + "x" + h + " window " + window);
                assertEquals(expected, Binarizer.binarize(new Counting(picture), options, 4, true),
                        "banded " + w + "x" + h + " window " + window);
            }
        }
    }

    @Test
    void fixturePdfConvertsToTheFixtureOutputPixelForPixel() throws IOException {
        Path in = dir.resolve("threshold-passes-in.pdf");
        Path out = dir.resolve("threshold-passes-out.pdf");
        try (InputStream stream = getClass().getResourceAsStream("/synth/threshold-passes/input.pdf")) {
            Files.copy(stream, in);
        }
        LineArt.Result result = LineArt.convert(in, out,
                LineArt.Options.defaults().method(LineArt.Method.OTSU).codec(LineArt.Codec.FLATE));
        assertEquals(1, result.converted(), result.toString());
        assertTrue(inkOf(out).length > 0);
        assertArrayEquals(inkOf(fixture("output.pdf")), inkOf(out));
    }

    private Path fixture(String name) throws IOException {
        Path copy = dir.resolve(name);
        try (InputStream stream = getClass().getResourceAsStream("/synth/threshold-passes/" + name)) {
            Files.copy(stream, copy);
        }
        return copy;
    }

    private static boolean[] inkOf(Path pdf) throws IOException {
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            PDImageXObject image = Pictures.firstImage(doc);
            assertEquals(1, image.getBitsPerComponent());
            BufferedImage decoded = image.getImage();
            boolean[] ink = new boolean[decoded.getWidth() * decoded.getHeight()];
            for (int y = 0; y < decoded.getHeight(); y++) {
                for (int x = 0; x < decoded.getWidth(); x++) {
                    ink[y * decoded.getWidth() + x] = Pictures.dark(decoded.getRGB(x, y));
                }
            }
            return ink;
        }
    }

    private static BufferedImage gradient(int w, int h) {
        BufferedImage image = new BufferedImage(w, h, BufferedImage.TYPE_BYTE_GRAY);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                image.getRaster().setSample(x, y, 0, 30 + 225 * (x + y) / (w + h));
            }
        }
        return image;
    }

    private static BufferedImage flat(int w, int h, int v) {
        BufferedImage image = new BufferedImage(w, h, BufferedImage.TYPE_BYTE_GRAY);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                image.getRaster().setSample(x, y, 0, v);
            }
        }
        return image;
    }

    private static BufferedImage panels(int w, int h, long seed) {
        BufferedImage image = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, w, h);
        Random random = new Random(seed);
        for (int i = 0; i < 12; i++) {
            g.setColor(new Color(random.nextInt(256), random.nextInt(256), random.nextInt(256)));
            g.fillRect(random.nextInt(w), random.nextInt(h), 10 + random.nextInt(w / 2), 10 + random.nextInt(h / 2));
        }
        g.setColor(Color.BLACK);
        for (int i = 0; i < 30; i++) {
            g.drawLine(random.nextInt(w), random.nextInt(h), random.nextInt(w), random.nextInt(h));
        }
        g.dispose();
        return image;
    }
}

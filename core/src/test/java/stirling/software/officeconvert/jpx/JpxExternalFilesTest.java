package stirling.software.officeconvert.jpx;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;

import javax.imageio.ImageIO;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class JpxExternalFilesTest {

    @BeforeAll
    static void install() {
        JpxImageIO.install();
    }

    @Test
    void losslessRgbFileIsPixelExact() throws IOException {
        BufferedImage image = read("/jpx/gradient-lossless-rgb.jp2");
        assertEquals(96, image.getWidth());
        assertEquals(72, image.getHeight());
        // R = x*255/95, G = y*255/71, B = (x+y)*255/166
        assertPixel(image, 10, 10, 26, 35, 30, 0);
        assertPixel(image, 95, 71, 255, 255, 255, 0);
        assertPixel(image, 0, 71, 0, 255, 109, 0);
    }

    @Test
    void losslessGrayFileIsPixelExact() throws IOException {
        BufferedImage image = read("/jpx/gradient-gray.jp2");
        assertEquals(96, image.getWidth());
        assertEquals(72, image.getHeight());
        // gray = (x*3 + y*7) % 256
        assertPixel(image, 10, 10, 100, 100, 100, 0);
        assertPixel(image, 95, 71, 14, 14, 14, 0);
    }

    @Test
    void irreversibleMctFileDecodesWithinRounding() throws IOException {
        BufferedImage image = read("/jpx/gradient-irreversible.jp2");
        assertEquals(96, image.getWidth());
        assertPixel(image, 10, 10, 26, 35, 30, 3);
        assertPixel(image, 48, 36, 128, 129, 129, 4);
    }

    @Test
    void truncatedCodestreamStillYieldsLeadingContent() throws IOException {
        BufferedImage image = read("/jpx/gradient-truncated.j2k");
        assertNotNull(image);
        assertEquals(96, image.getWidth());
        assertPixel(image, 10, 10, 26, 35, 30, 3);
    }

    private static BufferedImage read(String resource) throws IOException {
        try (InputStream in = JpxExternalFilesTest.class.getResourceAsStream(resource)) {
            assertNotNull(in, () -> "missing test resource " + resource);
            BufferedImage image = ImageIO.read(in);
            assertNotNull(image, () -> "no JPEG 2000 reader accepted " + resource);
            return image;
        }
    }

    private static void assertPixel(BufferedImage image, int x, int y, int r, int g, int b, int tolerance) {
        int rgb = image.getRGB(x, y);
        int dr = Math.abs((rgb >> 16 & 0xFF) - r);
        int dg = Math.abs((rgb >> 8 & 0xFF) - g);
        int db = Math.abs((rgb & 0xFF) - b);
        assertTrue(Math.max(dr, Math.max(dg, db)) <= tolerance,
                () -> "pixel (" + x + "," + y + ") = " + Integer.toHexString(rgb)
                        + ", expected ~(" + r + "," + g + "," + b + ")±" + tolerance);
    }
}

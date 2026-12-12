package stirling.software.officeconvert.slides;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;

import javax.imageio.ImageIO;

import org.junit.jupiter.api.Test;

class ArtJpegQualityTest {

    // A per-pixel chroma gradient: every pixel differs from its neighbour, so a low
    // JPEG quality shows up as a clear PSNR drop. Encoding through the ImageIO
    // default (quality 0.75) measures about 48.0 dB on this image; the explicit
    // 0.9 used for other slide photographs measures about 50.8 dB.
    @Test
    void largeOpaqueArtIsEncodedAsHighQualityJpeg() throws Exception {
        BufferedImage gradient = gradient(512, 512);
        byte[] jpeg = Art.encode(gradient, true);
        BufferedImage decoded = ImageIO.read(new ByteArrayInputStream(jpeg));
        assertNotNull(decoded);
        double psnr = psnr(gradient, decoded);
        assertTrue(psnr > 49.5, () -> "PSNR " + psnr + " against " + jpeg.length + " bytes");
    }

    private static BufferedImage gradient(int w, int h) {
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int r = (int) Math.round(255.0 * x / (w - 1));
                int g = (int) Math.round(255.0 * y / (h - 1));
                img.setRGB(x, y, (r << 16) | (g << 8) | (255 - r));
            }
        }
        return img;
    }

    private static double psnr(BufferedImage a, BufferedImage b) {
        double squared = 0;
        long n = 0;
        for (int y = 0; y < a.getHeight(); y++) {
            for (int x = 0; x < a.getWidth(); x++) {
                int p = a.getRGB(x, y);
                int q = b.getRGB(x, y);
                for (int shift = 16; shift >= 0; shift -= 8) {
                    int d = ((p >> shift) & 0xFF) - ((q >> shift) & 0xFF);
                    squared += (double) d * d;
                    n++;
                }
            }
        }
        double mse = squared / n;
        return mse == 0 ? Double.POSITIVE_INFINITY : 10 * Math.log10(255.0 * 255.0 / mse);
    }
}

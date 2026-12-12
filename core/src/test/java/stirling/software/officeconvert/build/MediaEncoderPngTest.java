package stirling.software.officeconvert.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.awt.image.IndexColorModel;
import java.io.ByteArrayInputStream;
import java.util.HashSet;
import java.util.Set;
import javax.imageio.ImageIO;

import org.junit.jupiter.api.Test;

/** PNGs written for office packages must stay truecolour for colour sources: an indexed source is expanded,
 * never the other way round, so gradients cannot band to a 256-colour palette here. */
class MediaEncoderPngTest {

    private static final int W = 256;
    private static final int H = 64;

    private static BufferedImage gradient(int type) {
        BufferedImage img = new BufferedImage(W, H, type);
        for (int y = 0; y < H; y++) {
            for (int x = 0; x < W; x++) {
                img.setRGB(x, y, 0xFF000000 | x << 16 | y << 8 | (x + y) / 2 & 0xFF);
            }
        }
        return img;
    }

    private static BufferedImage indexedGradient() {
        byte[] r = new byte[256], g = new byte[256], b = new byte[256];
        for (int i = 0; i < 256; i++) {
            r[i] = (byte) i;
            g[i] = (byte) (255 - i);
            b[i] = (byte) (i * 37 % 256);
        }
        BufferedImage img = new BufferedImage(W, H, BufferedImage.TYPE_BYTE_INDEXED,
                new IndexColorModel(8, 256, r, g, b));
        for (int y = 0; y < H; y++) {
            for (int x = 0; x < W; x++) {
                img.getRaster().setSample(x, y, 0, x);
            }
        }
        return img;
    }

    private static Set<Integer> colours(BufferedImage img) {
        Set<Integer> colours = new HashSet<>();
        for (int y = 0; y < img.getHeight(); y++) {
            for (int x = 0; x < img.getWidth(); x++) {
                colours.add(img.getRGB(x, y));
            }
        }
        return colours;
    }

    private static int colorType(byte[] png) {
        return png[25] & 0xFF;
    }

    @Test
    void truecolourGradientStaysTruecolour() throws Exception {
        BufferedImage source = gradient(BufferedImage.TYPE_INT_RGB);
        byte[] png = MediaEncoder.png(source).bytes();
        assertEquals(2, colorType(png), "truecolour PNG colour type");
        assertEquals(colours(source), colours(ImageIO.read(new ByteArrayInputStream(png))));
    }

    @Test
    void indexedSourceIsExpandedNotKeptAsPalette() throws Exception {
        BufferedImage source = indexedGradient();
        byte[] png = MediaEncoder.png(source).bytes();
        assertEquals(2, colorType(png), "palette source must be written as truecolour");
        assertEquals(colours(source), colours(ImageIO.read(new ByteArrayInputStream(png))));
    }

    @Test
    void greySourceStaysGrey() throws Exception {
        BufferedImage source = new BufferedImage(W, H, BufferedImage.TYPE_BYTE_GRAY);
        for (int y = 0; y < H; y++) {
            for (int x = 0; x < W; x++) {
                source.getRaster().setSample(x, y, 0, x);
            }
        }
        byte[] png = MediaEncoder.png(source).bytes();
        assertEquals(0, colorType(png), "grey PNG colour type");
        assertTrue(colours(source).size() > 128, "grey ramp must not collapse");
    }
}

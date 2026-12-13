package stirling.software.officeconvert.build;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.util.Random;

import javax.imageio.ImageIO;

import org.junit.jupiter.api.Test;

class RgbPixelsTest {

    private static BufferedImage noise(int type, int w, int h, boolean translucent) {
        BufferedImage img = new BufferedImage(w, h, type);
        Random r = new Random(w * 31L + h + type);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int a = translucent ? r.nextInt(256) : 255;
                img.setRGB(x, y, a << 24 | r.nextInt(1 << 24));
            }
        }
        return img;
    }

    private static BufferedImage drawnOnWhite(BufferedImage img) {
        BufferedImage out = new BufferedImage(img.getWidth(), img.getHeight(), BufferedImage.TYPE_INT_RGB);
        Graphics2D g = out.createGraphics();
        g.drawImage(img, 0, 0, Color.WHITE, null);
        g.dispose();
        return out;
    }

    private static byte[] jpeg(BufferedImage img) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, "jpeg", out);
        return out.toByteArray();
    }

    private static void assertSamePixels(BufferedImage want, BufferedImage got, int tolerance) {
        assertEquals(want.getWidth(), got.getWidth());
        assertEquals(want.getHeight(), got.getHeight());
        for (int y = 0; y < want.getHeight(); y++) {
            for (int x = 0; x < want.getWidth(); x++) {
                int a = want.getRGB(x, y);
                int b = got.getRGB(x, y);
                for (int shift = 0; shift <= 16; shift += 8) {
                    assertEquals((a >> shift) & 0xFF, (b >> shift) & 0xFF, tolerance, "pixel " + x + "," + y);
                }
            }
        }
    }

    @Test
    void opaqueIntAndBgrImagesEncodeToTheSameJpegBytes() throws Exception {
        for (int type : new int[] {BufferedImage.TYPE_INT_RGB, BufferedImage.TYPE_3BYTE_BGR,
                BufferedImage.TYPE_INT_ARGB}) {
            BufferedImage img = noise(type, 173, 61, false);
            assertArrayEquals(jpeg(drawnOnWhite(img)), jpeg(RgbPixels.onWhite(img)), "type " + type);
        }
    }

    @Test
    void translucentPixelsAreCompositedOnWhiteLikeJava2d() {
        for (int type : new int[] {BufferedImage.TYPE_INT_ARGB, BufferedImage.TYPE_INT_ARGB_PRE,
                BufferedImage.TYPE_4BYTE_ABGR}) {
            BufferedImage img = noise(type, 97, 43, true);
            assertSamePixels(drawnOnWhite(img), RgbPixels.onWhite(img), 1);
        }
    }

    @Test
    void subImagesReadOnlyTheirOwnPixels() {
        BufferedImage img = noise(BufferedImage.TYPE_INT_ARGB, 120, 80, true);
        BufferedImage part = img.getSubimage(17, 9, 50, 31);
        assertSamePixels(drawnOnWhite(part), RgbPixels.onWhite(part), 1);
    }

    @Test
    void greyImagesStayGreyForJpeg() {
        BufferedImage grey = new BufferedImage(10, 10, BufferedImage.TYPE_BYTE_GRAY);
        assertSame(grey, RgbPixels.forJpeg(grey));
        BufferedImage rgb = noise(BufferedImage.TYPE_INT_RGB, 10, 10, false);
        assertSamePixels(rgb, RgbPixels.forJpeg(rgb), 0);
    }

    @Test
    void allGreyRgbImagesBecomeSingleComponentGreyForJpeg() throws Exception {
        BufferedImage img = new BufferedImage(173, 61, BufferedImage.TYPE_INT_RGB);
        Random r = new Random(367);
        for (int y = 0; y < img.getHeight(); y++) {
            for (int x = 0; x < img.getWidth(); x++) {
                int v = r.nextInt(256);
                img.setRGB(x, y, v << 16 | v << 8 | v);
            }
        }
        BufferedImage grey = RgbPixels.forJpeg(img);
        assertEquals(BufferedImage.TYPE_BYTE_GRAY, grey.getType());
        assertEquals(1, jpegComponents(jpeg(grey)));
        java.awt.image.DataBufferByte samples =
                (java.awt.image.DataBufferByte) grey.getRaster().getDataBuffer();
        for (int i = 0; i < samples.getData().length; i++) {
            assertEquals(img.getRGB(i % img.getWidth(), i / img.getWidth()) & 0xFF,
                    samples.getData()[i] & 0xFF, "sample " + i);
        }
    }

    @Test
    void translucentGreyImagesStayColourForJpeg() throws Exception {
        BufferedImage img = new BufferedImage(97, 43, BufferedImage.TYPE_INT_ARGB);
        Random r = new Random(367);
        for (int y = 0; y < img.getHeight(); y++) {
            for (int x = 0; x < img.getWidth(); x++) {
                int v = r.nextInt(256);
                img.setRGB(x, y, r.nextInt(255) << 24 | v << 16 | v << 8 | v);
            }
        }
        assertEquals(3, jpegComponents(jpeg(RgbPixels.forJpeg(img))));
    }

    static int jpegComponents(byte[] jpeg) {
        for (int i = 2; i + 9 < jpeg.length;) {
            if ((jpeg[i] & 0xFF) != 0xFF) {
                i++;
                continue;
            }
            int marker = jpeg[i + 1] & 0xFF;
            if (marker == 0xC0 || marker == 0xC1 || marker == 0xC2) {
                return jpeg[i + 9] & 0xFF;
            }
            if (marker == 0xD9 || marker == 0xDA) {
                break;
            }
            int length = (jpeg[i + 2] & 0xFF) << 8 | jpeg[i + 3] & 0xFF;
            i += 2 + length;
        }
        return -1;
    }
}

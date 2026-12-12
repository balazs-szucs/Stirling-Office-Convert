package stirling.software.officeconvert.json;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;

import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;

import org.junit.jupiter.api.Test;

import stirling.software.officeconvert.NoImageCache;

/** EXIF orientation: browsers display a JPEG turned by its tag, so a stored 40x20 picture whose tag
 * says "rotate" must come back with turned pixels (and, for 5-8, turned dimensions). */
class MediaBytesOrientationTest {

    // Stored quadrants: TL red, TR green, BL blue, BR yellow
    private static byte[] jpeg(int orientation) throws Exception {
        BufferedImage img = new BufferedImage(40, 20, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(Color.RED);
        g.fillRect(0, 0, 20, 10);
        g.setColor(Color.GREEN);
        g.fillRect(20, 0, 20, 10);
        g.setColor(Color.BLUE);
        g.fillRect(0, 10, 20, 10);
        g.setColor(Color.YELLOW);
        g.fillRect(20, 10, 20, 10);
        g.dispose();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        if (!ImageIO.write(img, "jpeg", out)) {
            throw new IllegalStateException("no jpeg writer");
        }
        byte[] plain = out.toByteArray();
        if (orientation == 0) {
            return plain;
        }
        byte[] segment = exifSegment(orientation);
        byte[] withExif = new byte[2 + segment.length + plain.length - 2];
        System.arraycopy(plain, 0, withExif, 0, 2);
        System.arraycopy(segment, 0, withExif, 2, segment.length);
        System.arraycopy(plain, 2, withExif, 2 + segment.length, plain.length - 2);
        return withExif;
    }

    private static byte[] exifSegment(int orientation) {
        byte[] payload = new byte[32];
        byte[] head = {'E', 'x', 'i', 'f', 0, 0, 'I', 'I', 42, 0, 8, 0, 0, 0, 1, 0, 0x12, 0x01, 3, 0, 1, 0, 0, 0};
        System.arraycopy(head, 0, payload, 0, head.length);
        payload[24] = (byte) orientation;
        byte[] segment = new byte[4 + payload.length];
        segment[0] = (byte) 0xFF;
        segment[1] = (byte) 0xE1;
        int len = payload.length + 2;
        segment[2] = (byte) (len >> 8);
        segment[3] = (byte) len;
        System.arraycopy(payload, 0, segment, 4, payload.length);
        return segment;
    }

    private static MediaBytes of(byte[] b) throws Exception {
        return NoImageCache.run(() -> MediaBytes.of(b));
    }

    private static BufferedImage decoded(MediaBytes m) throws Exception {
        return ImageIO.read(new MemoryCacheImageInputStream(new ByteArrayInputStream(m.bytes())));
    }

    private static void assertQuadrants(MediaBytes m, Color tl, Color tr, Color bl, Color br) throws Exception {
        BufferedImage img = decoded(m);
        assertNotNull(img);
        assertEquals(m.pixelWidth(), img.getWidth());
        assertEquals(m.pixelHeight(), img.getHeight());
        assertClose(img, img.getWidth() / 4, img.getHeight() / 4, tl);
        assertClose(img, 3 * img.getWidth() / 4, img.getHeight() / 4, tr);
        assertClose(img, img.getWidth() / 4, 3 * img.getHeight() / 4, bl);
        assertClose(img, 3 * img.getWidth() / 4, 3 * img.getHeight() / 4, br);
    }

    private static void assertClose(BufferedImage img, int x, int y, Color c) {
        int rgb = img.getRGB(x, y);
        int r = rgb >> 16 & 0xFF;
        int g = rgb >> 8 & 0xFF;
        int b = rgb & 0xFF;
        org.junit.jupiter.api.Assertions.assertTrue(Math.abs(r - c.getRed()) < 40 && Math.abs(g - c.getGreen()) < 40
                        && Math.abs(b - c.getBlue()) < 40,
                "at " + x + "," + y + " expected " + c + " got r=" + r + " g=" + g + " b=" + b);
    }

    @Test
    void orientation6Rotates90ClockwiseAndSwapsDimensions() throws Exception {
        MediaBytes m = of(jpeg(6));
        assertNotNull(m);
        assertEquals(20, m.pixelWidth());
        assertEquals(40, m.pixelHeight());
        // Displayed = stored rotated 90 CW: TL<-BL blue, TR<-TL red, BL<-BR yellow, BR<-TR green
        assertQuadrants(m, Color.BLUE, Color.RED, Color.YELLOW, Color.GREEN);
    }

    @Test
    void orientation3Rotates180() throws Exception {
        MediaBytes m = of(jpeg(3));
        assertNotNull(m);
        assertEquals(40, m.pixelWidth());
        assertEquals(20, m.pixelHeight());
        assertQuadrants(m, Color.YELLOW, Color.BLUE, Color.GREEN, Color.RED);
    }

    @Test
    void orientation2FlipsHorizontal() throws Exception {
        MediaBytes m = of(jpeg(2));
        assertNotNull(m);
        assertEquals(40, m.pixelWidth());
        assertEquals(20, m.pixelHeight());
        assertQuadrants(m, Color.GREEN, Color.RED, Color.YELLOW, Color.BLUE);
    }

    @Test
    void orientation1AndMissingKeepStoredBytes() throws Exception {
        byte[] one = jpeg(1);
        assertArrayEquals(one, of(one).bytes());
        byte[] plain = jpeg(0);
        MediaBytes m = of(plain);
        assertNotNull(m);
        assertEquals(40, m.pixelWidth());
        assertEquals(20, m.pixelHeight());
        assertArrayEquals(plain, m.bytes());
    }
}

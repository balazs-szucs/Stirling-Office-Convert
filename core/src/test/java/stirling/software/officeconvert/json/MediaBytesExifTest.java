package stirling.software.officeconvert.json;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

import javax.imageio.ImageIO;

import org.junit.jupiter.api.Test;

class MediaBytesExifTest {

    private static final int[] COLOURS = {0xFF0000, 0x00FF00, 0x0000FF, 0xFFFF00, 0xFF00FF, 0x00FFFF, 0x808080,
            0x404040};

    private static byte[] jpeg(int orientation) throws Exception {
        BufferedImage img = new BufferedImage(40, 20, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < 20; y++) {
            for (int x = 0; x < 40; x++) {
                img.setRGB(x, y, COLOURS[(y / 10) * 4 + x / 10]);
            }
        }
        ByteArrayOutputStream jpg = new ByteArrayOutputStream();
        ImageIO.write(img, "jpeg", jpg);
        byte[] j = jpg.toByteArray();
        if (orientation < 0) {
            return j;
        }
        ByteArrayOutputStream tiff = new ByteArrayOutputStream();
        tiff.write(new byte[] {'I', 'I', 42, 0, 8, 0, 0, 0, 1, 0});
        tiff.write(new byte[] {0x12, 0x01, 3, 0, 1, 0, 0, 0, (byte) orientation, 0, 0, 0});
        tiff.write(new byte[] {0, 0, 0, 0});
        byte[] head = "Exif\0\0".getBytes(StandardCharsets.US_ASCII);
        int segLen = head.length + tiff.size() + 2;
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(j, 0, 2);
        out.write(new byte[] {(byte) 0xFF, (byte) 0xE1, (byte) (segLen >>> 8), (byte) segLen});
        out.write(head);
        out.write(tiff.toByteArray());
        out.write(j, 2, j.length - 2);
        return out.toByteArray();
    }

    private static int[] dest(int orientation, int x, int y, int w, int h) {
        return switch (orientation) {
            case 2 -> new int[] {w - 1 - x, y};
            case 3 -> new int[] {w - 1 - x, h - 1 - y};
            case 4 -> new int[] {x, h - 1 - y};
            case 5 -> new int[] {y, x};
            case 6 -> new int[] {h - 1 - y, x};
            case 7 -> new int[] {h - 1 - y, w - 1 - x};
            case 8 -> new int[] {y, w - 1 - x};
            default -> new int[] {x, y};
        };
    }

    private static int nearest(int rgb) {
        int best = -1;
        int bestDist = Integer.MAX_VALUE;
        for (int c : COLOURS) {
            int dist = Math.abs((c & 0xFF) - (rgb & 0xFF)) + Math.abs(((c >> 8) & 0xFF) - ((rgb >> 8) & 0xFF))
                    + Math.abs(((c >> 16) & 0xFF) - ((rgb >> 16) & 0xFF));
            if (dist < bestDist) {
                bestDist = dist;
                best = c;
            }
        }
        return best;
    }

    @Test
    void orientationsTwoToEightAreBakedIn() throws Exception {
        for (int o = 2; o <= 8; o++) {
            MediaBytes media = MediaBytes.of(jpeg(o));
            assertNotNull(media, "orientation " + o);
            assertEquals("png", media.ext(), "orientation " + o);
            boolean swapped = o >= 5;
            assertEquals(swapped ? 20 : 40, media.pixelWidth(), "width, orientation " + o);
            assertEquals(swapped ? 40 : 20, media.pixelHeight(), "height, orientation " + o);
            BufferedImage out = ImageIO.read(new ByteArrayInputStream(media.bytes()));
            assertNotNull(out, "orientation " + o);
            for (int by = 0; by < 2; by++) {
                for (int bx = 0; bx < 4; bx++) {
                    int[] d = dest(o, bx * 10 + 5, by * 10 + 5, 40, 20);
                    int got = out.getRGB(d[0], d[1]) & 0xFFFFFF;
                    int want = COLOURS[by * 4 + bx];
                    assertEquals(want, nearest(got),
                            "orientation " + o + " block (" + bx + "," + by + ") got #" + Integer.toHexString(got));
                }
            }
        }
    }

    @Test
    void orientationOneAndMissingExifKeepTheJpegUntouched() throws Exception {
        byte[] plain = jpeg(-1);
        MediaBytes noExif = MediaBytes.of(plain);
        assertNotNull(noExif);
        assertEquals("jpeg", noExif.ext());
        assertArrayEquals(plain, noExif.bytes());
        byte[] one = jpeg(1);
        MediaBytes upright = MediaBytes.of(one);
        assertNotNull(upright);
        assertEquals("jpeg", upright.ext());
        assertArrayEquals(one, upright.bytes());
        assertEquals(40, upright.pixelWidth());
        assertEquals(20, upright.pixelHeight());
    }

    @Test
    void malformedExifHeaderDoesNotRejectThePicture() throws Exception {
        byte[] broken = jpeg(6);
        broken[14] = 0;
        broken[15] = 0;
        MediaBytes media = MediaBytes.of(broken);
        assertNotNull(media);
        assertEquals("jpeg", media.ext());
        assertEquals(40, media.pixelWidth());
        assertTrue(media.pixelHeight() == 20);
    }
}

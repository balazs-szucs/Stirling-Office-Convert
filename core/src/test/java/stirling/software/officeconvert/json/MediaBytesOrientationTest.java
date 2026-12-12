package stirling.software.officeconvert.json;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.zip.CRC32;

import javax.imageio.ImageIO;

import org.junit.jupiter.api.Test;

import stirling.software.officeconvert.NoImageCache;

/** EXIF orientation is baked in at {@code MediaBytes.of}, as browsers show it by default
 * ({@code image-orientation: from-image}): JPEG APP1 and PNG eXIf orientations 2-8 are redrawn upright,
 * upright/absent/malformed EXIF keeps the bytes untouched, and an oriented picture that cannot be redrawn
 * keeps its stored bytes instead of vanishing. */
class MediaBytesOrientationTest {

    // 40x20 source in 10x10 blocks, each a distinct colour: index = blockY * 4 + blockX
    private static final int[] COLOURS = {0xFF0000, 0x00FF00, 0x0000FF, 0xFFFF00, 0xFF00FF, 0x00FFFF, 0x808080,
            0x404040};

    private static BufferedImage blocks() {
        BufferedImage img = new BufferedImage(40, 20, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < 20; y++) {
            for (int x = 0; x < 40; x++) {
                img.setRGB(x, y, COLOURS[(y / 10) * 4 + x / 10]);
            }
        }
        return img;
    }

    // Little-endian TIFF with a single orientation entry (header 8 + count 2 + entry 12 + next-IFD 4)
    private static byte[] tiff(int orientation) throws Exception {
        ByteArrayOutputStream tiff = new ByteArrayOutputStream();
        tiff.write(new byte[] {'I', 'I', 42, 0, 8, 0, 0, 0, 1, 0});
        tiff.write(new byte[] {0x12, 0x01, 3, 0, 1, 0, 0, 0, (byte) orientation, 0, 0, 0});
        tiff.write(new byte[] {0, 0, 0, 0});
        return tiff.toByteArray();
    }

    private static byte[] jpeg(int orientation) throws Exception {
        ByteArrayOutputStream jpg = new ByteArrayOutputStream();
        ImageIO.write(blocks(), "jpeg", jpg);
        byte[] j = jpg.toByteArray();
        if (orientation < 0) {
            return j;
        }
        byte[] head = "Exif\0\0".getBytes(StandardCharsets.US_ASCII);
        byte[] tiff = tiff(orientation);
        int segLen = head.length + tiff.length + 2;
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(j, 0, 2);
        out.write(new byte[] {(byte) 0xFF, (byte) 0xE1, (byte) (segLen >>> 8), (byte) segLen});
        out.write(head);
        out.write(tiff);
        out.write(j, 2, j.length - 2);
        return out.toByteArray();
    }

    private static byte[] chunk(String type, byte[] data) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(new byte[] {(byte) (data.length >>> 24), (byte) (data.length >>> 16), (byte) (data.length >>> 8),
                (byte) data.length});
        byte[] t = type.getBytes(StandardCharsets.US_ASCII);
        out.write(t);
        out.write(data);
        CRC32 crc = new CRC32();
        crc.update(t);
        crc.update(data);
        long v = crc.getValue();
        out.write(new byte[] {(byte) (v >>> 24), (byte) (v >>> 16), (byte) (v >>> 8), (byte) v});
        return out.toByteArray();
    }

    // The PNG with chunk inserted after IHDR (8 signature + 25 IHDR chunk bytes)
    private static byte[] withChunk(byte[] png, byte[] chunk) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(png, 0, 33);
        out.write(chunk);
        out.write(png, 33, png.length - 33);
        return out.toByteArray();
    }

    private static byte[] png(int orientation, boolean iccp) throws Exception {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        ImageIO.write(blocks(), "png", buf);
        byte[] png = buf.toByteArray();
        if (iccp) {
            byte[] name = "test\0".getBytes(StandardCharsets.US_ASCII);
            byte[] data = new byte[name.length + 2];
            System.arraycopy(name, 0, data, 0, name.length);
            png = withChunk(png, chunk("iCCP", data));
        }
        return orientation < 0 ? png : withChunk(png, chunk("eXIf", tiff(orientation)));
    }

    // Destination (dx, dy) for source pixel (x, y) of a w x h image, per EXIF orientation 1-8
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

    private static void turned(int orientation, byte[] stored) throws Exception {
        MediaBytes media = NoImageCache.run(() -> MediaBytes.of(stored));
        assertNotNull(media, "oriented picture kept");
        assertEquals("png", media.ext());
        boolean swapped = orientation >= 5;
        assertEquals(swapped ? 20 : 40, media.pixelWidth(), "width for orientation " + orientation);
        assertEquals(swapped ? 40 : 20, media.pixelHeight(), "height for orientation " + orientation);
        BufferedImage img = ImageIO.read(new ByteArrayInputStream(media.bytes()));
        assertNotNull(img);
        // sample the centre of every 10x10 source block, wherever the turn put it
        for (int by = 0; by < 2; by++) {
            for (int bx = 0; bx < 4; bx++) {
                int[] d = dest(orientation, bx * 10 + 5, by * 10 + 5, 40, 20);
                assertEquals(COLOURS[by * 4 + bx], nearest(img.getRGB(d[0], d[1]) & 0xFFFFFF),
                        "block " + bx + "," + by + " at orientation " + orientation);
            }
        }
    }

    @Test
    void jpegOrientationsAreBakedUpright() throws Exception {
        turned(6, jpeg(6));
        turned(3, jpeg(3));
        turned(2, jpeg(2));
        turned(8, jpeg(8));
    }

    @Test
    void pngExifOrientationsAreBakedUpright() throws Exception {
        turned(6, png(6, false));
        turned(5, png(5, false));
    }

    @Test
    void bakedPngKeepsItsIccpChunk() throws Exception {
        byte[] stored = png(6, true);
        MediaBytes media = NoImageCache.run(() -> MediaBytes.of(stored));
        assertNotNull(media);
        assertEquals("png", media.ext());
        assertTrue(contains(media.bytes(), "iCCP".getBytes(StandardCharsets.US_ASCII)),
                "iCCP survives the orientation bake");
    }

    @Test
    void uprightAndExiflessPicturesPassThroughUntouched() throws Exception {
        byte[] j1 = jpeg(1);
        byte[] j0 = jpeg(-1);
        byte[] p1 = png(1, false);
        byte[] p0 = png(-1, false);
        assertArrayEquals(j1, NoImageCache.run(() -> MediaBytes.of(j1)).bytes());
        assertArrayEquals(j0, NoImageCache.run(() -> MediaBytes.of(j0)).bytes());
        assertArrayEquals(p1, NoImageCache.run(() -> MediaBytes.of(p1)).bytes());
        assertArrayEquals(p0, NoImageCache.run(() -> MediaBytes.of(p0)).bytes());
    }

    @Test
    void malformedExifPassesThroughInsteadOfDroppingThePicture() throws Exception {
        byte[] broken = jpeg(6);
        broken[12] = 0x7F; // corrupt the TIFF byte-order mark inside the APP1 segment
        MediaBytes media = NoImageCache.run(() -> MediaBytes.of(broken));
        assertNotNull(media);
        assertEquals("jpeg", media.ext());
        assertEquals(40, media.pixelWidth());
    }

    private static boolean contains(byte[] haystack, byte[] needle) {
        outer: for (int i = 0; i + needle.length <= haystack.length; i++) {
            for (int k = 0; k < needle.length; k++) {
                if (haystack[i + k] != needle[k]) {
                    continue outer;
                }
            }
            return true;
        }
        return false;
    }
}

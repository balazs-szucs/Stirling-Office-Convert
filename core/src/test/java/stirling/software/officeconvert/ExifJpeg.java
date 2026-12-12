package stirling.software.officeconvert;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

import javax.imageio.ImageIO;

/** Test pictures: a 40x20 JPEG, red on the left half and blue on the right, with an EXIF orientation spliced in. */
public final class ExifJpeg {

    public static final int WIDTH = 40;
    public static final int HEIGHT = 20;

    private ExifJpeg() {}

    public static byte[] redBlue(int orientation) throws IOException {
        return redBlue(orientation, true);
    }

    public static byte[] redBlue(int orientation, boolean littleEndian) throws IOException {
        BufferedImage img = new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(Color.RED);
        g.fillRect(0, 0, WIDTH / 2, HEIGHT);
        g.setColor(Color.BLUE);
        g.fillRect(WIDTH / 2, 0, WIDTH / 2, HEIGHT);
        g.dispose();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        if (!ImageIO.write(img, "jpeg", out)) {
            throw new IOException("No JPEG writer");
        }
        byte[] jpeg = out.toByteArray();
        return orientation <= 0 ? jpeg : splice(jpeg, orientation, littleEndian);
    }

    /** Inserts an Exif APP1 segment carrying the orientation right after the SOI marker. */
    public static byte[] splice(byte[] jpeg, int orientation, boolean little) {
        byte[] tiff = new byte[26];
        byte[] app1 = ("Exif\0\0").getBytes(StandardCharsets.ISO_8859_1);
        int len = app1.length + tiff.length + 2;
        byte[] segment = new byte[len + 2];
        segment[0] = (byte) 0xFF;
        segment[1] = (byte) 0xE1;
        segment[2] = (byte) (len >> 8);
        segment[3] = (byte) len;
        System.arraycopy(app1, 0, segment, 4, app1.length);
        int t = 4 + app1.length;
        if (little) {
            tiff[0] = 'I';
            tiff[1] = 'I';
            put16(tiff, 2, 42, true);
            put32(tiff, 4, 8, true);
            put16(tiff, 8, 1, true);
            put16(tiff, 10, 0x0112, true);
            put16(tiff, 12, 3, true);
            put32(tiff, 14, 1, true);
            put16(tiff, 18, orientation, true);
        } else {
            tiff[0] = 'M';
            tiff[1] = 'M';
            put16(tiff, 2, 42, false);
            put32(tiff, 4, 8, false);
            put16(tiff, 8, 1, false);
            put16(tiff, 10, 0x0112, false);
            put16(tiff, 12, 3, false);
            put32(tiff, 14, 1, false);
            put16(tiff, 18, orientation, false);
        }
        System.arraycopy(tiff, 0, segment, t, tiff.length);
        byte[] out = new byte[jpeg.length + segment.length];
        System.arraycopy(jpeg, 0, out, 0, 2);
        System.arraycopy(segment, 0, out, 2, segment.length);
        System.arraycopy(jpeg, 2, out, 2 + segment.length, jpeg.length - 2);
        return out;
    }

    private static void put16(byte[] b, int at, int v, boolean little) {
        if (little) {
            b[at] = (byte) v;
            b[at + 1] = (byte) (v >> 8);
        } else {
            b[at] = (byte) (v >> 8);
            b[at + 1] = (byte) v;
        }
    }

    private static void put32(byte[] b, int at, int v, boolean little) {
        if (little) {
            b[at] = (byte) v;
            b[at + 1] = (byte) (v >> 8);
            b[at + 2] = (byte) (v >> 16);
            b[at + 3] = (byte) (v >> 24);
        } else {
            b[at] = (byte) (v >> 24);
            b[at + 1] = (byte) (v >> 16);
            b[at + 2] = (byte) (v >> 8);
            b[at + 3] = (byte) v;
        }
    }
}

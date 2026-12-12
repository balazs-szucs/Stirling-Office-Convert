package stirling.software.officeconvert.sink;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

import javax.imageio.ImageIO;

import org.junit.jupiter.api.Test;

class MediaDecodeTest {

    @Test
    void plainJpegDecodes() throws IOException {
        BufferedImage img = MediaDecode.read(jpeg(8, 6));
        assertNotNull(img);
        assertEquals(8, img.getWidth());
        assertEquals(6, img.getHeight());
    }

    @Test
    void jpegWithCmykIccProfileDecodes() throws IOException {
        // Real-world files embed a CMYK printer profile in an RGB JPEG; the JDK JPEG reader then fails
        // with "Numbers of source Raster bands and source color space components do not match".
        // Decoding must still succeed (the embedded profile is dropped on the retry).
        BufferedImage img = MediaDecode.read(withIccProfile(jpeg(8, 6), cmykIccHeader()));
        assertNotNull(img);
        assertEquals(8, img.getWidth());
        assertEquals(6, img.getHeight());
    }

    @Test
    void undecodableBytesReturnNullInsteadOfThrowing() {
        assertNull(MediaDecode.read(new byte[] {1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20}));
        assertNull(MediaDecode.read(new byte[0]));
        assertNull(MediaDecode.read(null));
    }

    private static byte[] jpeg(int w, int h) throws IOException {
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                img.setRGB(x, y, (x * 30) << 16 | (y * 40) << 8 | 128);
            }
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        if (!ImageIO.write(img, "jpeg", out)) {
            throw new IOException("no jpeg writer");
        }
        return out.toByteArray();
    }

    private static byte[] withIccProfile(byte[] jpeg, byte[] icc) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(jpeg, 0, 2);
        byte[] head = "ICC_PROFILE\0".getBytes(StandardCharsets.US_ASCII);
        int chunk = 65519 - 14;
        int count = (icc.length + chunk - 1) / chunk;
        for (int s = 0; s < count; s++) {
            int off = s * chunk;
            int len = Math.min(chunk, icc.length - off);
            int segLen = 2 + head.length + 2 + len;
            out.write(0xFF);
            out.write(0xE2);
            out.write(segLen >> 8);
            out.write(segLen & 0xFF);
            out.write(head);
            out.write(s + 1);
            out.write(count);
            out.write(icc, off, len);
        }
        out.write(jpeg, 2, jpeg.length - 2);
        return out.toByteArray();
    }

    // Minimal ICC header declaring a CMYK (4-component) output profile.
    private static byte[] cmykIccHeader() {
        byte[] icc = new byte[132];
        put32(icc, 0, icc.length);
        System.arraycopy("lcms".getBytes(StandardCharsets.US_ASCII), 0, icc, 4, 4);
        icc[8] = 0x02;
        System.arraycopy("prtr".getBytes(StandardCharsets.US_ASCII), 0, icc, 12, 4);
        System.arraycopy("CMYK".getBytes(StandardCharsets.US_ASCII), 0, icc, 16, 4);
        System.arraycopy("Lab ".getBytes(StandardCharsets.US_ASCII), 0, icc, 20, 4);
        System.arraycopy("acsp".getBytes(StandardCharsets.US_ASCII), 0, icc, 36, 4);
        put32(icc, 68, 0x0000F6D6);
        put32(icc, 72, 0x00010000);
        put32(icc, 76, 0x0000D32D);
        return icc;
    }

    private static void put32(byte[] b, int at, int v) {
        b[at] = (byte) (v >>> 24);
        b[at + 1] = (byte) (v >>> 16);
        b[at + 2] = (byte) (v >>> 8);
        b[at + 3] = (byte) v;
    }
}

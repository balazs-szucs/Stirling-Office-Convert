package stirling.software.officeconvert.jpx;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

import org.junit.jupiter.api.Test;

class JpxPremultipliedAlphaTest {

    @Test
    void premultipliedOpacityIsUnpremultiplied() throws IOException {
        int n = 8 * 8;
        int[][] samples = new int[4][n];
        Arrays.fill(samples[0], 128);
        Arrays.fill(samples[3], 128);
        JpxEncoder.Planes planes = new JpxEncoder.Planes(
                8, 8, samples, new int[] {8, 8, 8, 8}, null, JpxEncoder.Colour.SRGB, 3);
        byte[] jp2 = JpxEncoder.encode(planes, JpxEncoder.Options.exact());

        JpxRaster stored = JpxDecoder.decode(jp2).raster();
        assertEquals(128, stored.sample(0, 4, 4), "encoded red sample round-trips");

        BufferedImage straight = JpxDecoder.decode(jp2).toBufferedImage();
        assertEquals(128, straight.getRGB(4, 4) >> 16 & 0xFF, "type 1 control keeps stored samples");

        BufferedImage premultiplied = JpxDecoder.decode(asPremultiplied(jp2)).toBufferedImage();
        assertEquals(255, premultiplied.getRGB(4, 4) >> 16 & 0xFF, "red un-premultiplied");
        assertEquals(128, premultiplied.getRGB(4, 4) >> 24 & 0xFF, "alpha unchanged");
    }

    private static byte[] asPremultiplied(byte[] jp2) {
        byte[] copy = jp2.clone();
        String text = new String(copy, StandardCharsets.ISO_8859_1);
        int at = text.indexOf("cdef");
        int count = ((copy[at + 4] & 0xFF) << 8) | (copy[at + 5] & 0xFF);
        for (int i = 0; i < count; i++) {
            int entry = at + 6 + i * 6;
            int component = ((copy[entry] & 0xFF) << 8) | (copy[entry + 1] & 0xFF);
            int type = ((copy[entry + 2] & 0xFF) << 8) | (copy[entry + 3] & 0xFF);
            if (component == 3 && type == 1) {
                copy[entry + 3] = 2;
                return copy;
            }
        }
        throw new AssertionError("no straight-alpha cdef entry found");
    }
}

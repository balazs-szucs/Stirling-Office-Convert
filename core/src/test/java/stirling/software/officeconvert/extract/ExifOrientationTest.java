package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.awt.image.BufferedImage;
import java.io.IOException;

import org.junit.jupiter.api.Test;

import stirling.software.officeconvert.ExifJpeg;

class ExifOrientationTest {

    @Test
    void orientationsParseInBothByteOrders() throws IOException {
        for (int orientation = 1; orientation <= 8; orientation++) {
            assertEquals(orientation, ExifOrientation.orientation(ExifJpeg.redBlue(orientation, true)),
                    "little-endian " + orientation);
            assertEquals(orientation, ExifOrientation.orientation(ExifJpeg.redBlue(orientation, false)),
                    "big-endian " + orientation);
        }
    }

    @Test
    void missingOrBrokenExifIsUpright() throws IOException {
        assertEquals(1, ExifOrientation.orientation(ExifJpeg.redBlue(0)));
        assertEquals(1, ExifOrientation.orientation(ExifJpeg.redBlue(9)));
        assertEquals(1, ExifOrientation.orientation(new byte[] {(byte) 0xFF, (byte) 0xD8, 0, 0}));
        byte[] broken = ExifJpeg.redBlue(6);
        broken[12] = 'X';
        broken[13] = 'X';
        assertEquals(1, ExifOrientation.orientation(broken));
        byte[] truncated = new byte[12];
        System.arraycopy(ExifJpeg.redBlue(6), 0, truncated, 0, truncated.length);
        assertEquals(1, ExifOrientation.orientation(truncated));
    }

    // Eight distinct pixels a b c d / e f g h turned by every orientation.
    private static final String[][] EXPECTED = {
        {"abcd", "efgh"},
        {"dcba", "hgfe"},
        {"hgfe", "dcba"},
        {"efgh", "abcd"},
        {"ae", "bf", "cg", "dh"},
        {"ea", "fb", "gc", "hd"},
        {"hd", "gc", "fb", "ea"},
        {"dh", "cg", "bf", "ae"},
    };

    @Test
    void everyOrientationTurnsThePixels() {
        int[] colors = {0xFF0000, 0x00FF00, 0x0000FF, 0xFFFF00, 0xFF00FF, 0x00FFFF, 0x808080, 0x800000};
        BufferedImage img = new BufferedImage(4, 2, BufferedImage.TYPE_INT_RGB);
        for (int i = 0; i < colors.length; i++) {
            img.setRGB(i % 4, i / 4, colors[i]);
        }
        for (int orientation = 1; orientation <= 8; orientation++) {
            BufferedImage out = ExifOrientation.turn(img, orientation);
            String[] rows = EXPECTED[orientation - 1];
            assertEquals(rows[0].length(), out.getWidth(), "orientation " + orientation + " width");
            assertEquals(rows.length, out.getHeight(), "orientation " + orientation + " height");
            for (int y = 0; y < rows.length; y++) {
                for (int x = 0; x < rows[y].length(); x++) {
                    int expected = colors[rows[y].charAt(x) - 'a'];
                    assertEquals(expected, out.getRGB(x, y) & 0xFFFFFF,
                            "orientation " + orientation + " at " + x + "," + y);
                }
            }
        }
    }
}

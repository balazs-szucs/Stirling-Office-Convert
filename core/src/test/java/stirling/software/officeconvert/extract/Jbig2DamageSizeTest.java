package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;

import org.junit.jupiter.api.Test;

class Jbig2DamageSizeTest {

    @Test
    void aHalftoneGridFarPastItsRegionIsMeasured() throws IOException {
        byte[] stream = concat(pageInfo(399, 400), patternDictionary(16, 16, 87),
                halftone(399, 400, 100000, 100000, 38));
        long largest = Jbig2Size.largestBitmap(new ByteArrayInputStream(stream));
        // 33 packed planes of 100000x100000 plus one int per grid sample.
        assertEquals(33L * 1_250_000_000 + 4L * 100_000 * 100_000, largest);
        assertTrue(largest > ImageBudget.MAX_DECODED_BYTES);
    }

    @Test
    void aLegitimateHalftoneGridStaysRegionSized() throws IOException {
        byte[] stream = concat(pageInfo(399, 400), patternDictionary(16, 16, 87),
                halftone(399, 400, 25, 25, 38));
        assertEquals(20_000, Jbig2Size.largestBitmap(new ByteArrayInputStream(stream)));
    }

    @Test
    void aPatternDictionaryGrayMaxLieIsMeasured() throws IOException {
        byte[] stream = patternDictionary(16, 16, 0x3FFFFFFF);
        long largest = Jbig2Size.largestBitmap(new ByteArrayInputStream(stream));
        assertEquals(34_359_738_368L, largest);
        assertTrue(largest > ImageBudget.MAX_DECODED_BYTES);
    }

    @Test
    void aSmallPatternDictionaryIsMeasuredExactly() throws IOException {
        assertEquals(192, Jbig2Size.largestBitmap(new ByteArrayInputStream(patternDictionary(16, 16, 5))));
    }

    @Test
    void aHalftoneSegmentShorterThanItsGridHeaderIsNotReadPastItsLength() throws IOException {
        byte[] shortHalftone = halftone(100, 100, 0xFFFF, 0xFFFF, 20);
        byte[] stream = concat(shortHalftone, pageInfo(10, 10));
        assertEquals(1_300, Jbig2Size.largestBitmap(new ByteArrayInputStream(stream)));
    }

    private static byte[] pageInfo(int width, int height) {
        ByteBuffer data = ByteBuffer.allocate(19);
        data.putInt(width).putInt(height).put((byte) 0).putInt(0).put((byte) 0).put((byte) 0).putInt(0);
        return segment(0, 48, new int[0], data.array());
    }

    private static byte[] patternDictionary(int width, int height, int grayMax) {
        ByteBuffer data = ByteBuffer.allocate(7);
        data.put((byte) 0).put((byte) width).put((byte) height).putInt(grayMax);
        return segment(1, 16, new int[0], data.array());
    }

    private static byte[] halftone(int width, int height, int gridWidth, int gridHeight, int length) {
        ByteBuffer data = ByteBuffer.allocate(Math.max(length, 38));
        data.putInt(width).putInt(height).putInt(0).putInt(0).put((byte) 0);
        data.put((byte) 0).putInt(gridWidth).putInt(gridHeight);
        byte[] payload = new byte[length];
        System.arraycopy(data.array(), 0, payload, 0, Math.min(length, data.array().length));
        return segment(2, 23, new int[] {1}, payload);
    }

    private static byte[] segment(int number, int type, int[] refs, byte[] payload) {
        ByteBuffer out = ByteBuffer.allocate(11 + refs.length + payload.length);
        out.putInt(number).put((byte) type);
        out.put((byte) (refs.length << 5));
        for (int ref : refs) {
            out.put((byte) ref);
        }
        out.put((byte) 1).putInt(payload.length).put(payload);
        return out.array();
    }

    private static byte[] concat(byte[]... parts) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte[] part : parts) {
            out.write(part);
        }
        return out.toByteArray();
    }
}

package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.List;

import org.junit.jupiter.api.Test;

class Jbig2SizeTest {

    private static final int PAGE_INFORMATION = 48;
    private static final int GENERIC_REGION = 38;

    @Test
    void shortReferenceCountsAreMeasured() throws IOException {
        byte[] stream = concat(pageInformation(400, 300), region(1, 400, 300, 2, List.of(0, 0), 7));
        assertEquals(bytes(400, 300), Jbig2Size.largestBitmap(new ByteArrayInputStream(stream)));
    }

    @Test
    void longReferenceCountsUseTheTwentyNineBitForm() throws IOException {
        byte[] stream = concat(pageInformation(800, 600), region(1, 800, 600, 5, List.of(1, 2, 3, 4, 5, 6), 7));
        assertEquals(bytes(800, 600), Jbig2Size.largestBitmap(new ByteArrayInputStream(stream)));
    }

    @Test
    void theSevenCodeFollowsTheSameLongForm() throws IOException {
        byte[] stream = concat(pageInformation(800, 600), region(1, 800, 600, 7, List.of(1, 2, 3, 4, 5), 7));
        assertEquals(bytes(800, 600), Jbig2Size.largestBitmap(new ByteArrayInputStream(stream)));
    }

    @Test
    void aFileHeaderWithAPageCountIsSkipped() throws IOException {
        byte[] stream = concat(fileHeader(false), pageInformation(400, 300), region(1, 400, 300, 2, List.of(0, 0), 7));
        assertEquals(bytes(400, 300), Jbig2Size.largestBitmap(new ByteArrayInputStream(stream)));
    }

    @Test
    void aFileHeaderWithoutAPageCountIsSkipped() throws IOException {
        byte[] stream = concat(fileHeader(true), pageInformation(640, 480), region(1, 640, 480, 2, List.of(0, 0), 7));
        assertEquals(bytes(640, 480), Jbig2Size.largestBitmap(new ByteArrayInputStream(stream)));
    }

    private static long bytes(long width, long height) {
        return (width + 7) / 8 * height;
    }

    private static byte[] pageInformation(int width, int height) throws IOException {
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        data.write(ByteBuffer.allocate(8).putInt(width).putInt(height).array());
        data.write(new byte[11]);
        return segment(0, PAGE_INFORMATION, 0, 0, List.of(), data.toByteArray());
    }

    private static byte[] region(int number, int width, int height, int refCode, List<Integer> refs, int payload)
            throws IOException {
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        data.write(ByteBuffer.allocate(8).putInt(width).putInt(height).array());
        data.write(new byte[payload]);
        return segment(number, GENERIC_REGION, refCode, refs.size(), refs, data.toByteArray());
    }

    private static byte[] segment(int number, int type, int refCode, int refCount, List<Integer> refs, byte[] data)
            throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(ByteBuffer.allocate(4).putInt(number).array());
        out.write(type);
        if (refCode <= 4) {
            out.write((refCode << 5));
        } else {
            out.write((refCode << 5) | ((refCount >>> 24) & 0x1F));
            out.write((refCount >>> 16) & 0xFF);
            out.write((refCount >>> 8) & 0xFF);
            out.write(refCount & 0xFF);
            out.write(new byte[(refCount + 8) / 8]);
        }
        for (int ref : refs) {
            out.write(ref);
        }
        out.write(0);
        out.write(ByteBuffer.allocate(4).putInt(data.length).array());
        out.write(data);
        return out.toByteArray();
    }

    private static byte[] fileHeader(boolean unknownPages) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(new byte[] {(byte) 0x97, 0x4A, 0x42, 0x32, 0x0D, 0x0A, 0x1A, 0x0A});
        out.write(unknownPages ? 0x03 : 0x01);
        if (!unknownPages) {
            out.writeBytes(ByteBuffer.allocate(4).putInt(1).array());
        }
        return out.toByteArray();
    }

    private static byte[] concat(byte[]... parts) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte[] part : parts) {
            out.write(part);
        }
        return out.toByteArray();
    }
}

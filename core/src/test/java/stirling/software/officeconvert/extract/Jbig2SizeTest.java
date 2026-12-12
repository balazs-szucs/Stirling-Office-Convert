package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;

import org.junit.jupiter.api.Test;

/**
 * {@link Jbig2Size} is the pre-decode scan behind {@code ImageBudget}'s JBIG2 coded-bytes gate.
 * These tests pin the fail-closed behaviour: a scan that stops before the end of the stream, or
 * one that sees more regions than the downstream decoder can compose in bounded time, must
 * report {@link Long#MAX_VALUE} (refuse) rather than a partial maximum.
 */
class Jbig2SizeTest {

    private static final int PAGE_INFORMATION = 48;
    private static final int END_OF_PAGE = 49;
    private static final int END_OF_STRIPE = 50;
    private static final int EXTENSION = 63;
    private static final int GENERIC_REGION = 39;

    private static void segment(OutputStream out, int number, int type, byte[] data) throws IOException {
        out.write(new byte[] {(byte) (number >>> 24), (byte) (number >>> 16), (byte) (number >>> 8), (byte) number});
        out.write((byte) type);
        out.write(0); // no referred-to segments
        out.write(1); // page association
        out.write(new byte[] {(byte) (data.length >>> 24), (byte) (data.length >>> 16),
                (byte) (data.length >>> 8), (byte) data.length});
        out.write(data);
    }

    private static void pageInfo(OutputStream out, int number, long width, long height) throws IOException {
        byte[] data = new byte[19];
        for (int i = 0; i < 4; i++) {
            data[i] = (byte) (width >>> (24 - 8 * i));
            data[4 + i] = (byte) (height >>> (24 - 8 * i));
        }
        segment(out, number, PAGE_INFORMATION, data);
    }

    private static void region(OutputStream out, int number, long width, long height) throws IOException {
        byte[] data = new byte[12];
        for (int i = 0; i < 4; i++) {
            data[i] = (byte) (width >>> (24 - 8 * i));
            data[4 + i] = (byte) (height >>> (24 - 8 * i));
        }
        segment(out, number, GENERIC_REGION, data);
    }

    private static long largest(byte[] stream) throws IOException {
        return Jbig2Size.largestBitmap(new ByteArrayInputStream(stream));
    }

    @Test
    void ordinaryPageReportsBitmapBytes() throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        pageInfo(out, 1, 512, 512);
        region(out, 2, 512, 512);
        segment(out, 3, END_OF_PAGE, new byte[0]);
        assertEquals(512L * 512 / 8, largest(out.toByteArray()));
    }

    @Test
    void segmentsPastScanCapRefuseInsteadOfReportingPartialMaximum() throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        pageInfo(out, 1, 40000, 0xFFFFFFFFL);
        int number = 2;
        for (; number <= 100_001; number++) {
            segment(out, number, EXTENSION, new byte[8]);
        }
        byte[] stripe = new byte[4];
        stripe[2] = (byte) (55000 >>> 8);
        stripe[3] = (byte) 55000;
        segment(out, number, END_OF_STRIPE, stripe);
        segment(out, number + 1, END_OF_PAGE, new byte[0]);
        // The 40000-wide page bottoms out 55,000 rows down (about 275 MB), but the scan cap is
        // exhausted by extension segments first; the partial maximum would be 0.
        assertEquals(Long.MAX_VALUE, largest(out.toByteArray()));
    }

    @Test
    void regionCountPastCapRefuses() throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        pageInfo(out, 1, 8192, 8192);
        for (int i = 0; i < 2_049; i++) {
            region(out, 2 + i, 64, 64);
        }
        segment(out, 2_051, END_OF_PAGE, new byte[0]);
        assertEquals(Long.MAX_VALUE, largest(out.toByteArray()));
    }

    @Test
    void regionCountAtCapStillReports() throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        pageInfo(out, 1, 8192, 8192);
        for (int i = 0; i < 2_048; i++) {
            region(out, 2 + i, 64, 64);
        }
        segment(out, 2_050, END_OF_PAGE, new byte[0]);
        assertTrue(largest(out.toByteArray()) < Long.MAX_VALUE);
    }
}

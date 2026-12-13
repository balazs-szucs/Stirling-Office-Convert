package stirling.software.officeconvert.lineart;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.util.Arrays;

import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.junit.jupiter.api.Test;

/**
 * The lineart pre-scans must charge the same header-declared
 * allocations the decoders will make (CCITT change arrays, predictor rows,
 * JBIG2 pattern/striped pages), with {@link TooLarge} refusals before any
 * decoder thread starts.
 */
class DecodedCapsTest {

    private static PDImageXObject image(PDDocument doc, int width, int height, int bits, COSName filter,
            COSDictionary parms, byte[] data) throws IOException {
        COSStream stream = doc.getDocument().createCOSStream();
        stream.setItem(COSName.TYPE, COSName.XOBJECT);
        stream.setItem(COSName.SUBTYPE, COSName.IMAGE);
        stream.setInt(COSName.WIDTH, width);
        stream.setInt(COSName.HEIGHT, height);
        stream.setInt(COSName.BITS_PER_COMPONENT, bits);
        stream.setItem(COSName.COLORSPACE, COSName.DEVICEGRAY);
        stream.setItem(COSName.FILTER, filter);
        if (parms != null) {
            stream.setItem(COSName.DECODE_PARMS, parms);
        }
        try (OutputStream out = stream.createRawOutputStream()) {
            out.write(data);
        }
        return new PDImageXObject(new PDStream(stream), null);
    }

    private static COSDictionary parms(Object... entries) {
        COSDictionary d = new COSDictionary();
        for (int i = 0; i < entries.length; i += 2) {
            d.setInt((COSName) entries[i], (Integer) entries[i + 1]);
        }
        return d;
    }

    private static byte[] segment(int number, int type, byte[] data, int... refs) {
        ByteBuffer out = ByteBuffer.allocate(4 + 1 + 1 + refs.length + 1 + 4 + data.length);
        out.putInt(number);
        out.put((byte) type);
        out.put((byte) (refs.length << 5));
        for (int ref : refs) {
            out.put((byte) ref);
        }
        out.put((byte) 0);
        out.putInt(data.length);
        out.put(data);
        return out.array();
    }

    private static byte[] segmentLongRefs(int number, int type, byte[] data) {
        // The decoder library treats any referred-to count above four as the
        // 29-bit long form: count five in the top three bits here, the low
        // five bits plus the next three bytes carry the value (zero), then
        // one retain byte. A reader that treats five as the short form
        // lands inside this header and never sees the next segment.
        ByteBuffer out = ByteBuffer.allocate(4 + 1 + 1 + 3 + 1 + 1 + 4 + data.length);
        out.putInt(number);
        out.put((byte) type);
        out.put((byte) 0xA0);
        out.put(new byte[3]);
        out.put((byte) 0);
        out.put((byte) 0);
        out.putInt(data.length);
        out.put(data);
        return out.array();
    }

    private static byte[] pageInfo(int width, int height) {
        ByteBuffer data = ByteBuffer.allocate(19);
        data.putInt(width);
        data.putInt(height);
        return data.array();
    }

    private static byte[] concat(byte[]... parts) {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        for (byte[] part : parts) {
            out.writeBytes(part);
        }
        return out.toByteArray();
    }

    @Test
    void aJbig2PatternDictionaryPastTheBitmapCapIsRefused() throws IOException {
        ByteBuffer data = ByteBuffer.allocate(3 + 4 + 16);
        data.put((byte) 0).put((byte) 255).put((byte) 255).putInt(99_999);
        byte[] stream = concat(segment(1, 16, data.array()), segment(2, 51, new byte[0]));
        try (PDDocument doc = new PDDocument()) {
            PDImageXObject image = image(doc, 100, 100, 1, COSName.JBIG2_DECODE, null, stream);
            assertThrows(TooLarge.class, () -> Decoded.check(image));
        }
    }

    @Test
    void aJbig2StripedPagePastTheBitmapCapIsRefused() throws IOException {
        byte[] stream = concat(segment(1, 48, pageInfo(40_000, 0xFFFFFFFF)),
                segment(2, 50, ByteBuffer.allocate(4).putInt(5_000_000).array()),
                segment(3, 51, new byte[0]));
        try (PDDocument doc = new PDDocument()) {
            // Dictionary lies small: the striped page bitmap is charged from
            // the end-of-stripe line, not from the lying dictionary height.
            PDImageXObject image = image(doc, 40_000, 100, 1, COSName.JBIG2_DECODE, null, stream);
            assertThrows(TooLarge.class, () -> Decoded.check(image));
        }
    }

    @Test
    void aJbig2PageAfterALongFormSegmentHeaderIsRefused() throws IOException {
        byte[] region = new byte[20];
        byte[] stream = concat(segmentLongRefs(1, 38, region), segment(2, 48, pageInfo(20_000, 20_000)),
                segment(3, 51, new byte[0]));
        try (PDDocument doc = new PDDocument()) {
            PDImageXObject image = image(doc, 10, 10, 1, COSName.JBIG2_DECODE, null, stream);
            assertThrows(TooLarge.class, () -> Decoded.check(image));
        }
    }

    @Test
    void ccittColumnsPastTheChangeArrayBudgetAreRefused() throws IOException {
        byte[] data = new byte[20];
        try (PDDocument doc = new PDDocument()) {
            PDImageXObject image = image(doc, 500_000_000, 1, 1, COSName.CCITTFAX_DECODE,
                    parms(COSName.COLUMNS, 500_000_000, COSName.ROWS, 1, COSName.K, -1), data);
            assertThrows(TooLarge.class, () -> Decoded.check(image));
        }
    }

    @Test
    void ccittInvalidColumnsAreRefused() throws IOException {
        try (PDDocument doc = new PDDocument()) {
            PDImageXObject image = image(doc, 1728, 10, 1, COSName.CCITTFAX_DECODE,
                    parms(COSName.COLUMNS, -8, COSName.ROWS, 10, COSName.K, -1), new byte[20]);
            assertThrows(TooLarge.class, () -> Decoded.check(image));
        }
    }

    @Test
    void predictorRowsPastTheStageBudgetAreRefused() throws IOException {
        byte[] data = new byte[] {1, 2, 3, 4};
        try (PDDocument doc = new PDDocument()) {
            PDImageXObject image = image(doc, 10, 10, 8, COSName.FLATE_DECODE,
                    parms(COSName.PREDICTOR, 12, COSName.COLUMNS, 200_000_000, COSName.COLORS, 1,
                            COSName.BITS_PER_COMPONENT, 8), data);
            assertThrows(TooLarge.class, () -> Decoded.check(image));
        }
    }

    @Test
    void aSmallMatchingPredictorImageIsNotRefusedForItsRows() throws IOException {
        // A 10x10 grey image whose predictor columns match its width: the
        // two 10-byte predictor rows are far below the stage budget. The
        // check drains the stream, so give it real one-row data.
        byte[] row = new byte[11];
        Arrays.fill(row, (byte) 0xFF);
        byte[] data = new byte[10 * 11];
        for (int y = 0; y < 10; y++) {
            System.arraycopy(row, 0, data, y * 11, 11);
        }
        java.io.ByteArrayOutputStream packed = new java.io.ByteArrayOutputStream();
        try (java.util.zip.DeflaterOutputStream deflate = new java.util.zip.DeflaterOutputStream(packed)) {
            deflate.write(data);
        }
        try (PDDocument doc = new PDDocument()) {
            PDImageXObject image = image(doc, 10, 10, 8, COSName.FLATE_DECODE,
                    parms(COSName.PREDICTOR, 12, COSName.COLUMNS, 10, COSName.COLORS, 1,
                            COSName.BITS_PER_COMPONENT, 8), packed.toByteArray());
            assertDoesNotThrow(() -> Decoded.check(image));
        }
    }
}

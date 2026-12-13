package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.util.zip.DeflaterOutputStream;

import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.graphics.color.PDColorSpace;
import org.apache.pdfbox.pdmodel.graphics.color.PDDeviceGray;
import org.apache.pdfbox.pdmodel.graphics.color.PDDeviceRGB;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.junit.jupiter.api.Test;

/**
 * Header-only hostile-dimension probes for the codestream charges in
 * {@link ImageBudget#codedBytes}. None of these streams is ever decoded: the
 * charge must refuse (or subsample) before any decoder allocates from the
 * header values.
 */
class ImageBudgetCapsTest {

    private static PDImageXObject image(PDDocument doc, int width, int height, int bits, PDColorSpace space)
            throws IOException {
        PDImageXObject image = new PDImageXObject(doc);
        image.setWidth(width);
        image.setHeight(height);
        image.setBitsPerComponent(bits);
        image.setColorSpace(space);
        return image;
    }

    private static void stream(PDImageXObject image, byte[] data) throws IOException {
        try (OutputStream out = image.getCOSObject().createRawOutputStream()) {
            out.write(data);
        }
    }

    private static COSDictionary parms(PDDocument doc, Object... entries) {
        COSDictionary d = new COSDictionary();
        for (int i = 0; i < entries.length; i += 2) {
            d.setInt((COSName) entries[i], (Integer) entries[i + 1]);
        }
        return d;
    }

    private static byte[] jpegSof(int width, int height, int components) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(new byte[] {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xC0, 0, 17, 8,
                (byte) (height >> 8), (byte) height, (byte) (width >> 8), (byte) width, (byte) components});
        for (int i = 0; i < components; i++) {
            out.write(new byte[] {(byte) (i + 1), 0x11, 0});
        }
        out.write(new byte[] {(byte) 0xFF, (byte) 0xD9});
        return out.toByteArray();
    }

    private static PDImageXObject ccitt(PDDocument doc, int width, int height, int columns, int rows,
            COSName filter) throws IOException {
        PDImageXObject image = image(doc, width, height, 1, PDDeviceGray.INSTANCE);
        image.getCOSObject().setItem(COSName.FILTER, filter);
        image.getCOSObject().setItem(COSName.DECODE_PARMS,
                parms(doc, COSName.COLUMNS, columns, COSName.ROWS, rows, COSName.K, -1));
        stream(image, new byte[20]);
        return image;
    }

    @Test
    void ccittColumnsAreChargedForTheDecoderChangeArrays() throws IOException {
        try (PDDocument doc = new PDDocument()) {
            // Packed output is 62.5 MB, but the decoder allocates two int[Columns+2]
            // change arrays (about 4 GB) before reading the single row.
            PDImageXObject image = ccitt(doc, 1728, 1, 500_000_000, 1, COSName.CCITTFAX_DECODE);
            assertTrue(ImageBudget.codedBytes(image) > ImageBudget.MAX_DECODED_BYTES,
                    "coded=" + ImageBudget.codedBytes(image));
            assertFalse(ImageBudget.affordable(image));
        }
    }

    @Test
    void ccittInvalidColumnsAreRefusedNotChargedNegative() throws IOException {
        try (PDDocument doc = new PDDocument()) {
            for (int columns : new int[] {-8, 0}) {
                PDImageXObject image = ccitt(doc, 1728, 10, columns, 10, COSName.CCITTFAX_DECODE);
                assertEquals(Long.MAX_VALUE, ImageBudget.codedBytes(image), "columns=" + columns);
                assertFalse(ImageBudget.affordable(image));
            }
        }
    }

    @Test
    void ccittRowsChargeFollowsTheHeightTheDecoderReads() throws IOException {
        try (PDDocument doc = new PDDocument()) {
            // The filter uses Height (not min(Rows, Height)) when both are positive:
            // 1728 columns over 2,000,000 rows is 432 MB packed.
            PDImageXObject image = ccitt(doc, 1728, 2_000_000, 1728, 10, COSName.CCITTFAX_DECODE);
            assertTrue(ImageBudget.codedBytes(image) > ImageBudget.MAX_DECODED_BYTES,
                    "coded=" + ImageBudget.codedBytes(image));
        }
    }

    @Test
    void abbreviatedCcittFilterIsChargedFromItsParms() throws IOException {
        try (PDDocument doc = new PDDocument()) {
            PDImageXObject image = ccitt(doc, 1728, 1, 500_000_000, 1, COSName.CCITTFAX_DECODE_ABBREVIATION);
            assertTrue(ImageBudget.codedBytes(image) > ImageBudget.MAX_DECODED_BYTES,
                    "coded=" + ImageBudget.codedBytes(image));
            assertFalse(ImageBudget.affordable(image));
        }
    }

    private static PDImageXObject predictor(PDDocument doc, int columns) throws IOException {
        PDImageXObject image = image(doc, 10, 10, 8, PDDeviceRGB.INSTANCE);
        image.getCOSObject().setItem(COSName.FILTER, COSName.FLATE_DECODE);
        image.getCOSObject().setItem(COSName.DECODE_PARMS, parms(doc, COSName.PREDICTOR, 12,
                COSName.COLUMNS, columns, COSName.COLORS, 1, COSName.BITS_PER_COMPONENT, 8));
        ByteArrayOutputStream packed = new ByteArrayOutputStream();
        try (DeflaterOutputStream deflate = new DeflaterOutputStream(packed)) {
            deflate.write(new byte[100]);
        }
        stream(image, packed.toByteArray());
        return image;
    }

    @Test
    void predictorRowsAreChargedBeforeTheFlateDecoderAllocatesThem() throws IOException {
        try (PDDocument doc = new PDDocument()) {
            PDImageXObject image = predictor(doc, 200_000_000);
            assertTrue(ImageBudget.codedBytes(image) > ImageBudget.MAX_DECODED_BYTES,
                    "coded=" + ImageBudget.codedBytes(image));
            assertFalse(ImageBudget.affordable(image));
            assertFalse(StreamGuard.fits(image.getCOSObject()));
        }
    }

    @Test
    void aMatchingPredictorRowIsChargedAtItsRealSize() throws IOException {
        try (PDDocument doc = new PDDocument()) {
            PDImageXObject image = predictor(doc, 10);
            assertEquals(20, ImageBudget.codedBytes(image));
            assertTrue(ImageBudget.affordable(image));
        }
    }

    @Test
    void aPredictorWithInvalidColumnsIsRefused() throws IOException {
        try (PDDocument doc = new PDDocument()) {
            assertEquals(Long.MAX_VALUE, ImageBudget.codedBytes(predictor(doc, -5)));
        }
    }

    @Test
    void abbreviatedDctFilterIsChargedFromItsFrameHeader() throws IOException {
        try (PDDocument doc = new PDDocument()) {
            PDImageXObject image = image(doc, 10, 10, 8, PDDeviceRGB.INSTANCE);
            image.getCOSObject().setItem(COSName.FILTER, COSName.DCT_DECODE_ABBREVIATION);
            stream(image, jpegSof(60_000, 60_000, 3));
            assertEquals(60_000L * 60_000 * 3, ImageBudget.codedBytes(image));
            assertFalse(ImageBudget.affordable(image));
        }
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

    private static byte[] pageInfo(int width, int height) {
        ByteBuffer data = ByteBuffer.allocate(19);
        data.putInt(width);
        data.putInt(height);
        return data.array();
    }

    @Test
    void aJbig2PatternDictionaryCollectiveBitmapIsCharged() throws IOException {
        // flags, pattern width 255, height 255, grayMax 99999: the collective
        // bitmap is (100000*255) x 255 pixels, about 813 MB of 1-bit rows.
        ByteBuffer data = ByteBuffer.allocate(3 + 4 + 16);
        data.put((byte) 0).put((byte) 255).put((byte) 255).putInt(99_999);
        byte[] stream = concat(segment(1, 16, data.array()), segment(2, 51, new byte[0]));
        long largest = Jbig2Size.largestBitmap(new ByteArrayInputStream(stream));
        assertEquals(812_812_500L, largest);
        assertTrue(largest > ImageBudget.MAX_DECODED_BYTES);
    }

    @Test
    void aJbig2StripedPageIsChargedToItsLastStripe() throws IOException {
        byte[] stream = concat(segment(1, 48, pageInfo(40_000, 0xFFFFFFFF)),
                segment(2, 50, ByteBuffer.allocate(4).putInt(100_000_000).array()),
                segment(3, 51, new byte[0]));
        long largest = Jbig2Size.largestBitmap(new ByteArrayInputStream(stream));
        assertTrue(largest > ImageBudget.MAX_DECODED_BYTES, "largest=" + largest);
    }

    @Test
    void aJbig2SegmentNumberIsReadAsTheDecoderReadsIt() throws IOException {
        // The decoder casts the segment number to a signed int, so a number
        // above 2^31 takes one-byte referred-to entries. Reading it unsigned
        // skips into the next segment and misses the huge page after it.
        byte[] region = new byte[20];
        ByteBuffer.wrap(region).putInt(10).putInt(10);
        byte[] stream = concat(segment(0x80000001, 38, region, 42), segment(2, 48, pageInfo(40_000, 40_000)),
                segment(3, 51, new byte[0]));
        long largest = Jbig2Size.largestBitmap(new ByteArrayInputStream(stream));
        assertEquals(200_000_000L, largest);
    }

    private static byte[] concat(byte[]... parts) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte[] part : parts) {
            out.writeBytes(part);
        }
        return out.toByteArray();
    }

    @Test
    void aStreamWhosePredictorRowsOverflowIsGuardedWithoutDecoding() throws IOException {
        try (PDDocument doc = new PDDocument()) {
            COSStream stream = doc.getDocument().createCOSStream();
            stream.setItem(COSName.FILTER, COSName.FLATE_DECODE);
            stream.setItem(COSName.DECODE_PARMS, parms(doc, COSName.PREDICTOR, 12, COSName.COLUMNS, 200_000_000,
                    COSName.COLORS, 1, COSName.BITS_PER_COMPONENT, 8));
            try (OutputStream out = stream.createRawOutputStream()) {
                out.write(new byte[] {1, 2, 3, 4});
            }
            assertFalse(StreamGuard.fits(stream));
        }
    }
}

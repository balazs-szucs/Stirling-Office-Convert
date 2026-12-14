package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.util.concurrent.TimeUnit;

import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * A JBIG2Decode stream may carry a JBIG2 file header (ITU-T T.88 Annex D.4); PDFBox's decoder
 * parses and skips it, so the size gate must skip it too. Without the skip the header bytes are
 * read as a segment header, the scan lands at EOF with a near-zero largest bitmap, and an image
 * declaring a 100000 x 100000 page passes ImageBudget as affordable (pdf.js strips the header
 * the same way, PR 21388).
 */
class Jbig2HeaderSizeTest {

    private static final long BOMB_BYTES = (100_000L + 7) / 8 * 100_000L;

    @Test
    @Timeout(value = 30, unit = TimeUnit.SECONDS)
    void headerBombIsSizedAsThePageItDeclares() throws IOException {
        assertEquals(BOMB_BYTES, Jbig2Size.largestBitmap(new ByteArrayInputStream(jbig2(100_000, 100_000, true))));
        assertEquals(BOMB_BYTES, Jbig2Size.largestBitmap(new ByteArrayInputStream(jbig2(100_000, 100_000, false))));
    }

    @Test
    @Timeout(value = 30, unit = TimeUnit.SECONDS)
    void headerBombImageIsNotAffordable() throws IOException {
        try (PDDocument doc = new PDDocument()) {
            assertEquals(0, ImageBudget.step(image(doc, jbig2(100_000, 100_000, true))));
            assertEquals(0, ImageBudget.step(image(doc, jbig2(100_000, 100_000, false))));
        }
    }

    @Test
    @Timeout(value = 30, unit = TimeUnit.SECONDS)
    void headerSmallPageIsSizedExactlyAndAffordable() throws IOException {
        assertEquals((100L + 7) / 8 * 100, Jbig2Size.largestBitmap(new ByteArrayInputStream(jbig2(100, 100, true))));
        try (PDDocument doc = new PDDocument()) {
            assertEquals(1, ImageBudget.step(image(doc, jbig2(100, 100, true))));
        }
    }

    private static PDImageXObject image(PDDocument doc, byte[] coded) throws IOException {
        COSStream stream = doc.getDocument().createCOSStream();
        stream.setItem(COSName.TYPE, COSName.XOBJECT);
        stream.setItem(COSName.SUBTYPE, COSName.IMAGE);
        stream.setInt(COSName.WIDTH, 100);
        stream.setInt(COSName.HEIGHT, 100);
        stream.setInt(COSName.BITS_PER_COMPONENT, 1);
        stream.setItem(COSName.COLORSPACE, COSName.DEVICEGRAY);
        stream.setItem(COSName.FILTER, COSName.JBIG2_DECODE);
        try (OutputStream out = stream.createRawOutputStream()) {
            out.write(coded);
        }
        return new PDImageXObject(new org.apache.pdfbox.pdmodel.common.PDStream(stream), null);
    }

    /** PageInformation plus a generic region of the declared size, optionally behind a file header. */
    private static byte[] jbig2(int width, int height, boolean header) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        if (header) {
            // ID string, flags (sequential, page count present), number of pages = 1.
            out.writeBytes(new byte[] {(byte) 0x97, 0x4A, 0x42, 0x32, 0x0D, 0x0A, 0x1A, 0x0A, 0x01, 0, 0, 0, 1});
        }
        ByteBuffer pageInfo = ByteBuffer.allocate(19);
        pageInfo.putInt(width).putInt(height).putInt(0).putInt(0).put((byte) 1).putShort((short) 0);
        segment(out, 0, 48, pageInfo.array());
        ByteBuffer region = ByteBuffer.allocate(17);
        region.putInt(width).putInt(height).putInt(0).putInt(0).put((byte) 0);
        segment(out, 1, 38, region.array());
        return out.toByteArray();
    }

    private static void segment(ByteArrayOutputStream out, int number, int type, byte[] data) {
        ByteBuffer header = ByteBuffer.allocate(11);
        header.putInt(number);
        header.put((byte) type);
        header.put((byte) 0);
        header.put((byte) 1);
        header.putInt(data.length);
        out.writeBytes(header.array());
        out.writeBytes(data);
    }
}

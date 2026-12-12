package stirling.software.officeconvert.lineart;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;

import java.nio.charset.StandardCharsets;

import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.junit.jupiter.api.Test;

class Jbig2DamageSizeTest {

    @Test
    void aHalftoneGridFarPastItsRegionIsLeftWithoutAllocatingIt() throws IOException {
        byte[] stream = concat(pageInfo(64, 64), patternDictionary(16, 16, 87),
                halftone(64, 64, 100000, 100000));
        assertLeftAsTooLarge(stream);
    }

    @Test
    void aPatternDictionaryGrayMaxLieIsLeftWithoutAllocatingIt() throws IOException {
        byte[] stream = concat(pageInfo(64, 64), patternDictionary(16, 16, 0x3FFFFFFF),
                halftone(64, 64, 25, 25));
        assertLeftAsTooLarge(stream);
    }

    @Test
    void aHugePageInfoAfterALongFormSegmentIsLeftWithoutAllocatingIt() throws IOException {
        byte[] stream = concat(longFormGeneric(64, 64), pageInfo(100000, 100000));
        assertLeftAsTooLarge(stream);
    }

    private static void assertLeftAsTooLarge(byte[] jbig2) throws IOException {
        try (PDDocument doc = new PDDocument()) {
            COSStream stream = greyImage(doc, 64, 64);
            stream.setInt(COSName.BITS_PER_COMPONENT, 1);
            try (OutputStream os = stream.createRawOutputStream()) {
                os.write(jbig2);
            }
            stream.setItem(COSName.FILTER, COSName.JBIG2_DECODE);
            LineArt.Result result = LineArt.convert(doc, LineArt.Options.defaults().method(LineArt.Method.FIXED));
            assertEquals(0, result.converted(), result.toString());
            assertEquals(1, result.warnings().size(), result.toString());
            assertTrue(result.warnings().get(0).contains("decodes to far more data"), result.toString());
        }
    }

    private static COSStream greyImage(PDDocument doc, int w, int h) throws IOException {
        COSStream stream = doc.getDocument().createCOSStream();
        stream.setItem(COSName.TYPE, COSName.XOBJECT);
        stream.setItem(COSName.SUBTYPE, COSName.IMAGE);
        stream.setInt(COSName.WIDTH, w);
        stream.setInt(COSName.HEIGHT, h);
        stream.setInt(COSName.BITS_PER_COMPONENT, 8);
        stream.setItem(COSName.COLORSPACE, COSName.DEVICEGRAY);
        byte[] row = new byte[w];
        try (OutputStream os = stream.createOutputStream(COSName.FLATE_DECODE)) {
            for (int y = 0; y < h; y++) {
                os.write(row);
            }
        }
        PDPage page = new PDPage(new PDRectangle(200, 200));
        doc.addPage(page);
        PDResources resources = new PDResources();
        COSDictionary xobjects = new COSDictionary();
        xobjects.setItem(COSName.getPDFName("Im0"), stream);
        resources.getCOSObject().setItem(COSName.XOBJECT, xobjects);
        page.setResources(resources);
        COSStream content = new COSStream();
        try (OutputStream os = content.createOutputStream()) {
            os.write("q 200 0 0 200 0 0 cm /Im0 Do Q".getBytes(StandardCharsets.ISO_8859_1));
        }
        page.getCOSObject().setItem(COSName.CONTENTS, content);
        return stream;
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

    private static byte[] halftone(int width, int height, int gridWidth, int gridHeight) {
        ByteBuffer data = ByteBuffer.allocate(38);
        data.putInt(width).putInt(height).putInt(0).putInt(0).put((byte) 0);
        data.put((byte) 0).putInt(gridWidth).putInt(gridHeight);
        return segment(2, 23, new int[] {1}, data.array());
    }

    private static byte[] longFormGeneric(int width, int height) {
        // Leading pad byte: a scanner that misses the long form reads the
        // region size shifted by one byte, landing on these same small
        // dimensions instead of failing on garbage values.
        ByteBuffer payload = ByteBuffer.allocate(26);
        payload.put((byte) 0).putInt(width).putInt(height).putInt(0).putInt(0).put((byte) 0);
        ByteBuffer out = ByteBuffer.allocate(11 + 4 + payload.array().length);
        out.putInt(3).put((byte) 38).put((byte) 0xA0).put((byte) 0).put((byte) 0).put((byte) 0).put((byte) 0);
        out.put((byte) 1).putInt(payload.array().length).put(payload.array());
        return out.array();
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

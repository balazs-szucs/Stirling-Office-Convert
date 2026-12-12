package stirling.software.officeconvert.svg;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;

import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.junit.jupiter.api.Test;

class PicturesJpegPassthroughTest {

    @Test
    void plainRgbJpegPassesThroughVerbatim() throws IOException {
        byte[] jpeg = jpeg(3, null, null);
        Pictures.Encoded enc = Pictures.jpeg(image(jpeg));
        assertNotNull(enc);
        assertEquals("image/jpeg", enc.mime());
        assertArrayEquals(jpeg, enc.bytes());
    }

    @Test
    void plainGrayJpegPassesThroughVerbatim() throws IOException {
        byte[] jpeg = jpeg(1, null, null);
        assertNotNull(Pictures.jpeg(image(jpeg)));
    }

    @Test
    void fourComponentJpegIsRejected() throws IOException {
        assertNull(Pictures.jpeg(image(jpeg(4, null, null))));
    }

    @Test
    void fourComponentAfterTemMarkerIsRejected() throws IOException {
        assertNull(Pictures.jpeg(image(jpeg(4, new byte[] {(byte) 0xFF, 0x01}, null))));
    }

    @Test
    void fourComponentAfterFillBytesIsRejected() throws IOException {
        assertNull(Pictures.jpeg(image(jpeg(4, null, new byte[] {(byte) 0xFF, (byte) 0xFF, (byte) 0xFF}))));
    }

    @Test
    void adobeMarkedJpegIsRejected() throws IOException {
        byte[] adobe = segment(0xEE, new byte[] {'A', 'd', 'o', 'b', 'e', 100, 0, 0, 0, 0, 0, 0});
        assertNull(Pictures.jpeg(image(jpeg(3, adobe, null))),
                "an Adobe APP14 stream is CMYK/YCCK even under a DeviceRGB declaration");
        assertNull(Pictures.jpeg(image(jpeg(4, adobe, null))));
    }

    @Test
    void rgbAfterTemMarkerStillPassesThrough() throws IOException {
        byte[] jpeg = jpeg(3, new byte[] {(byte) 0xFF, 0x01}, null);
        Pictures.Encoded enc = Pictures.jpeg(image(jpeg));
        assertNotNull(enc);
        assertArrayEquals(jpeg, enc.bytes());
    }

    @Test
    void truncatedHeaderIsRejected() throws IOException {
        // SOI + JFIF only: no frame header resolves, so no passthrough.
        byte[] jpeg = concat(new byte[] {(byte) 0xFF, (byte) 0xD8},
                segment(0xE0, new byte[] {'J', 'F', 'I', 'F', 0, 1, 1, 0, 0, 1, 0, 1, 0, 0}));
        assertNull(Pictures.jpeg(image(jpeg)));
    }

    private static void assertEquals(String expected, String actual) {
        org.junit.jupiter.api.Assertions.assertEquals(expected, actual);
    }

    // ---- fixture helpers ----

    private static PDImageXObject image(byte[] jpegBytes) throws IOException {
        PDDocument doc = new PDDocument();
        COSStream data = doc.getDocument().createCOSStream();
        data.setItem(COSName.TYPE, COSName.XOBJECT);
        data.setItem(COSName.SUBTYPE, COSName.IMAGE);
        data.setInt(COSName.WIDTH, 16);
        data.setInt(COSName.HEIGHT, 12);
        data.setItem(COSName.COLORSPACE, COSName.DEVICERGB);
        data.setInt(COSName.BITS_PER_COMPONENT, 8);
        data.setItem(COSName.FILTER, COSName.DCT_DECODE);
        try (OutputStream raw = data.createRawOutputStream()) {
            raw.write(jpegBytes);
        }
        return new PDImageXObject(new PDStream(data), null);
    }

    /** SOI + APP0(JFIF) + {@code beforeSof} dressing + SOF0 + SOS header. */
    private static byte[] jpeg(int components, byte[] beforeSofExtra, byte[] fillBeforeSof) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(new byte[] {(byte) 0xFF, (byte) 0xD8});
        out.write(segment(0xE0, new byte[] {'J', 'F', 'I', 'F', 0, 1, 1, 0, 0, 1, 0, 1, 0, 0}));
        if (beforeSofExtra != null) {
            out.write(beforeSofExtra);
        }
        if (fillBeforeSof != null) {
            out.write(fillBeforeSof);
        }
        out.write(segment(0xC0, sofPayload(components)));
        out.write(segment(0xDA, new byte[] {(byte) components, 1, 0x11, 0, 63, 0}));
        out.write(new byte[] {0x12, 0x34, (byte) 0xFF, (byte) 0xD9});
        return out.toByteArray();
    }

    private static byte[] sofPayload(int components) {
        byte[] payload = new byte[6 + components * 3];
        payload[0] = 8; // precision
        payload[1] = 0; payload[2] = 12; // height
        payload[3] = 0; payload[4] = 16; // width
        payload[5] = (byte) components;
        for (int c = 0; c < components; c++) {
            payload[6 + c * 3] = (byte) (c + 1);
            payload[7 + c * 3] = 0x11;
            payload[8 + c * 3] = 0;
        }
        return payload;
    }

    private static byte[] segment(int marker, byte[] payload) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int len = payload.length + 2;
        out.write(0xFF);
        out.write(marker);
        out.write(len >>> 8);
        out.write(len);
        out.write(payload, 0, payload.length);
        return out.toByteArray();
    }

    private static byte[] concat(byte[] a, byte[] b) {
        byte[] both = new byte[a.length + b.length];
        System.arraycopy(a, 0, both, 0, a.length);
        System.arraycopy(b, 0, both, a.length, b.length);
        return both;
    }
}

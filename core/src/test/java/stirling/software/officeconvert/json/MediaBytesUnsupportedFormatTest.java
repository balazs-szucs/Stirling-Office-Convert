package stirling.software.officeconvert.json;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;

/** The signatures of the two formats this library cannot decode, recognised from their headers alone. */
class MediaBytesUnsupportedFormatTest {

    private static byte[] ftyp(String major, String... compatible) {
        byte[] out = new byte[16 + 4 * compatible.length];
        int size = out.length;
        out[0] = (byte) (size >>> 24);
        out[1] = (byte) (size >>> 16);
        out[2] = (byte) (size >>> 8);
        out[3] = (byte) size;
        put(out, 4, "ftyp");
        put(out, 8, major);
        put(out, 12, "\0\0\0\0");
        for (int i = 0; i < compatible.length; i++) {
            put(out, 16 + 4 * i, compatible[i]);
        }
        return out;
    }

    private static void put(byte[] out, int at, String s) {
        for (int i = 0; i < 4 && i < s.length(); i++) {
            out[at + i] = (byte) s.charAt(i);
        }
    }

    private static byte[] jxlContainer() {
        byte[] sig = {0, 0, 0, 12, 'J', 'X', 'L', ' ', 0x0D, 0x0A, (byte) 0x87, 0x0A};
        byte[] ftyp = ftyp("jxl ", "jxl ");
        byte[] out = new byte[sig.length + ftyp.length + 16];
        System.arraycopy(sig, 0, out, 0, sig.length);
        System.arraycopy(ftyp, 0, out, sig.length, ftyp.length);
        return out;
    }

    @Test
    void avifSignaturesAreNamed() {
        assertEquals("AVIF", MediaBytes.unsupportedFormat(ftyp("avif", "mif1", "miaf")));
        assertEquals("AVIF", MediaBytes.unsupportedFormat(ftyp("avis", "avif")));
        // a still image whose compatible brands, not its major brand, name AVIF
        assertEquals("AVIF", MediaBytes.unsupportedFormat(ftyp("mif1", "avif", "miaf")));
        // oversized declared boxes and trailing data do not hide the brands
        byte[] big = new byte[64];
        System.arraycopy(ftyp("avif", "mif1"), 0, big, 0, 20);
        assertEquals("AVIF", MediaBytes.unsupportedFormat(big));
    }

    @Test
    void jpegXlSignaturesAreNamed() {
        // codestream: FF 0A then the bitstream, as cjxl writes it
        byte[] codestream = {(byte) 0xFF, 0x0A, 0x58, (byte) 0xF0, 1, 0, 0x13, (byte) 0x88, 2, 0, 0x28, 2, 0, 0, 0, 0};
        assertEquals("JPEG XL", MediaBytes.unsupportedFormat(codestream));
        // container: the 12-byte signature box, whose payload is 0D 0A 87 0A, then the ftyp box
        assertEquals("JPEG XL", MediaBytes.unsupportedFormat(jxlContainer()));
        assertEquals("JPEG XL", MediaBytes.unsupportedFormat(ftyp("jxl ", "jxll")));
    }

    @Test
    void otherFormatsAreNotNamed() {
        assertNull(MediaBytes.unsupportedFormat(ftyp("heic", "mif1")));
        assertNull(MediaBytes.unsupportedFormat(ftyp("isom", "iso2")));
        assertNull(MediaBytes.unsupportedFormat(ftyp("mp42", "isom")));
        assertNull(MediaBytes.unsupportedFormat(new byte[] {(byte) 0xFF, 0x0A}));
        assertNull(MediaBytes.unsupportedFormat("just text, not a picture".getBytes(StandardCharsets.UTF_8)));
        assertNull(MediaBytes.unsupportedFormat(new byte[0]));
        assertNull(MediaBytes.unsupportedFormat(null));
    }

    @Test
    void unsupportedFormatsAreNotAcceptedAsMedia() {
        // the same bytes refuse extraction, so a dropped AVIF/JPEG XL is never counted as drawn
        byte[] avif = new byte[64];
        System.arraycopy(ftyp("avif", "mif1"), 0, avif, 0, 20);
        assertNull(MediaBytes.of(avif));
        byte[] jxl = new byte[] {(byte) 0xFF, 0x0A, 0x58, (byte) 0xF0, 1, 0, 0x13, (byte) 0x88, 2, 0, 0x28, 2, 0,
                0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0};
        assertNull(MediaBytes.of(jxl));
    }
}

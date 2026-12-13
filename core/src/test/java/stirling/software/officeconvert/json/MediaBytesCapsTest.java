package stirling.software.officeconvert.json;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;

import org.junit.jupiter.api.Test;

/**
 * PNG/JPEG passthrough sizes must come from the header a decoder
 * actually reads (the first PNG chunk, the JPEG frame segment), charged
 * before the bytes are handed on as-is.
 */
class MediaBytesCapsTest {

    private static byte[] chunk(String type, byte[] data) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(ByteBuffer.allocate(4).putInt(data.length).array());
        out.writeBytes(type.getBytes(java.nio.charset.StandardCharsets.ISO_8859_1));
        out.writeBytes(data);
        out.writeBytes(new byte[4]);
        return out.toByteArray();
    }

    private static byte[] png(int width, int height) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(new byte[] {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'});
        ByteBuffer ihdr = ByteBuffer.allocate(13);
        ihdr.putInt(width).putInt(height).put((byte) 8).put((byte) 2).put((byte) 0).put((byte) 0).put((byte) 0);
        out.writeBytes(chunk("IHDR", ihdr.array()));
        out.writeBytes(chunk("IEND", new byte[0]));
        return out.toByteArray();
    }

    private static byte[] jpeg(int width, int height, boolean standaloneTem) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(new byte[] {(byte) 0xFF, (byte) 0xD8});
        if (standaloneTem) {
            out.writeBytes(new byte[] {(byte) 0xFF, 0x01});
        }
        ByteBuffer sof = ByteBuffer.allocate(2 + 1 + 2 + 2 + 1 + 9);
        sof.putShort((short) 17).put((byte) 8).putShort((short) height).putShort((short) width).put((byte) 3);
        for (int i = 0; i < 3; i++) {
            sof.put((byte) (i + 1)).put((byte) 0x11).put((byte) 0);
        }
        out.writeBytes(new byte[] {(byte) 0xFF, (byte) 0xC0});
        out.writeBytes(sof.array());
        out.writeBytes(new byte[] {0, 0, 0, 0});
        out.writeBytes(new byte[] {(byte) 0xFF, (byte) 0xD9});
        return out.toByteArray();
    }

    @Test
    void aPngWhoseFirstChunkIsNotIhdrIsNotSizedFromDecoyBytes() throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(new byte[] {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'});
        // Decoy width/height land exactly where a header-offset reader looks.
        out.writeBytes(chunk("abcd", ByteBuffer.allocate(8).putInt(10).putInt(10).array()));
        ByteBuffer ihdr = ByteBuffer.allocate(13);
        ihdr.putInt(60_000).putInt(60_000).put((byte) 8).put((byte) 2).put((byte) 0).put((byte) 0).put((byte) 0);
        out.writeBytes(chunk("IHDR", ihdr.array()));
        assertNull(MediaBytes.of(out.toByteArray()));
    }

    @Test
    void aPngPastThePixelCapIsRefusedFromItsIhdr() throws Exception {
        assertNull(MediaBytes.of(png(60_000, 60_000)));
        MediaBytes small = MediaBytes.of(png(10, 12));
        assertNotNull(small);
        assertEquals("png", small.ext());
        assertEquals(10, small.pixelWidth());
        assertEquals(12, small.pixelHeight());
    }

    @Test
    void aJpegFrameAfterAStandaloneMarkerIsReadAtItsTrueSize() throws Exception {
        MediaBytes small = MediaBytes.of(jpeg(12, 10, true));
        assertNotNull(small);
        assertEquals("jpeg", small.ext());
        assertEquals(12, small.pixelWidth());
        assertEquals(10, small.pixelHeight());
    }

    @Test
    void aJpegPastThePixelCapIsRefusedFromItsFrame() throws Exception {
        assertNull(MediaBytes.of(jpeg(65535, 65535, false)));
        assertNull(MediaBytes.of(jpeg(65535, 65535, true)));
    }
}

package stirling.software.officeconvert.jpx;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.ByteArrayOutputStream;

import org.junit.jupiter.api.Test;

class JpxPaletteDepthTest {

    @Test
    void paletteColumnsDeeperThan16BitsKeepEntryAlignment() throws Exception {
        Palette palette = Palette.read(new Bytes(paletteBytes(19), 0, paletteBytes(19).length));
        assertEquals(16, palette.depth()[0]);
        assertEquals(16, palette.depth()[1]);
        assertEquals(0xABCD, palette.values()[0][0]);
        assertEquals(0x1234, palette.values()[1][0]);
        assertEquals(0x0000, palette.values()[0][1]);
        assertEquals(0xFFFF, palette.values()[1][1]);
    }

    @Test
    void paletteColumnsDeeperThan32BitsAreRejected() throws Exception {
        byte[] data = paletteBytes(32);
        assertThrows(JpxException.class, () -> Palette.read(new Bytes(data, 0, data.length)));
    }

    private static byte[] paletteBytes(int depthMinusOne) throws java.io.IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(new byte[] {0, 2, 2, (byte) depthMinusOne, (byte) depthMinusOne});
        if (depthMinusOne == 19) {
            out.write(new byte[] {0x0A, (byte) 0xBC, (byte) 0xDE, 0x01, 0x23, 0x45});
            out.write(new byte[] {0, 0, 1, 0x0F, (byte) 0xFF, (byte) 0xFF});
        } else {
            out.write(new byte[10]);
        }
        return out.toByteArray();
    }
}

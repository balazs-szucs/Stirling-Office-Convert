package stirling.software.officeconvert.optimize;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;

import java.io.ByteArrayOutputStream;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;

import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.junit.jupiter.api.Test;

class PredictorsTest {

    private static COSDictionary parms(int colors, int bpc, int columns) {
        COSDictionary parms = new COSDictionary();
        parms.setInt(COSName.PREDICTOR, 2);
        parms.setInt(COSName.COLORS, colors);
        parms.setInt(COSName.BITS_PER_COMPONENT, bpc);
        parms.setInt(COSName.COLUMNS, columns);
        return parms;
    }

    private static byte[] bytes(int... values) {
        byte[] out = new byte[values.length];
        for (int i = 0; i < values.length; i++) {
            out[i] = (byte) values[i];
        }
        return out;
    }

    @Test
    void packedTiffRowsKeepTheirByteBoundaries() throws Exception {
        assertArrayEquals(bytes(0x80, 0x40), Predictors.decode(bytes(0x80, 0x40), parms(3, 1, 1), 1 << 16));
        assertArrayEquals(bytes(0xC0, 0x30), Predictors.decode(bytes(0xC0, 0x30), parms(3, 2, 1), 1 << 16));
        assertArrayEquals(bytes(0xF0, 0x00, 0x0F, 0x00),
                Predictors.decode(bytes(0xF0, 0x00, 0x0F, 0x00), parms(3, 4, 1), 1 << 16));
        assertArrayEquals(bytes(0x88, 0x80, 0x50, 0x80),
                Predictors.decode(bytes(0x99, 0x80, 0x5A, 0x80), parms(3, 1, 3), 1 << 16));
        assertArrayEquals(bytes(0xD0, 0x50), Predictors.decode(bytes(0xB0, 0x70), parms(1, 1, 4), 1 << 16));
    }

    @Test
    void packedTiffThroughFlate() throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Deflater deflater = new Deflater();
        try (DeflaterOutputStream z = new DeflaterOutputStream(out, deflater)) {
            z.write(bytes(0x99, 0x80, 0x5A, 0x80));
        } finally {
            deflater.end();
        }
        byte[] decoded = Filters.decode(COSName.FLATE_DECODE, parms(3, 1, 3), out.toByteArray(), 1 << 16, null);
        assertArrayEquals(bytes(0x88, 0x80, 0x50, 0x80), decoded);
    }
}

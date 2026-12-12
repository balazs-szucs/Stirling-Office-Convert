package stirling.software.officeconvert.lineart;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;

import java.io.InputStream;
import java.io.OutputStream;
import java.util.List;

import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.junit.jupiter.api.Test;

// Same known 64x16 pattern and encodings as the optimizer's fax repair tests: Group 4
// data declared as Group 3, and Group 3 data with end-of-line markers declared as Group 4.
// Decoded.open must decode both to the pattern's samples (the PDFBox fax decoder's output
// convention here is bit 1 = white).
class DecodedFaxTest {

    private static final String[] ROWS = {
            "########................########................########........",
            "...#............########................########................",
            "......#.########................########................########",
            "########.#..............########................########........",
            "............#...########................########................",
            "........########................########................########",
            "########..........#.....########................########........",
            "................########................########................",
            "........##########################################......########",
            "########................########................########........",
            "................########................########................",
            "........########................########................########",
            "########................########................########........",
            "................########................########................",
            "........########................########................########",
            "########................########................########........"};

    private static final byte[] G4 = {51, 5, -52, -63, 115, 49, 73, -84, 71, 14, 102, 11, -103, -126, -15, 56,
            -27, 76, -126, -13, 32, -68, -59, -108, 57, 7, -103, 5, -25, 38, -95, -56, -15, -104, 46, 102, 11,
            -56, -77, 32, -68, -56, 47, 51, 48, -124, 115, 51, 5, -52, -59, 38, -96, -71, -104, 46, 102, 11,
            -56, -91, 100, -90, 102, 11, -103, -126, -26, 98, -109, 80, 92, -52, 23, 51, 5, -28, 89, -112, 94,
            100, 23, -103, -104, 46, 102, 11, -103, -118, 77, 65, 115, 48, 92, -52, 23, -111, 102, 65, 121,
            -112, 94, 102, 96, -71, -104, 46, 102, 40, 0, -128, 8};

    private static final byte[] G3_EOL = {0, 25, -126, -13, 5, -26, 40, 0, -102, -61, -121, -104, 47, 48, 92, 0,
            77, 72, 117, 48, 94, 96, -68, -64, 6, 104, 112, 121, -126, -13, 20, 0, 77, 67, -113, 76, 23, -104,
            46, 0, 38, -94, -52, 23, -104, 47, 48, 1, -104, 65, -50, 96, -68, -59, 0, 19, 80, 94, 96, -68, -63,
            112, 1, 53, 20, -84, -90, 0, 51, 5, -26, 11, -52, 80, 1, 53, 5, -26, 11, -52, 23, 0, 19, 81, 102,
            11, -52, 23, -104, 0, -52, 23, -104, 47, 49, 64, 4, -44, 23, -104, 47, 48, 92, 0, 77, 69, -104, 47,
            48, 94, 96, 3, 48, 94, 96, -68, -59};

    private static byte[] expectedSamples() {
        byte[] out = new byte[16 * 8];
        for (int y = 0; y < 16; y++) {
            for (int x = 0; x < 64; x++) {
                if (ROWS[y].charAt(x) == '.') {
                    out[y * 8 + x / 8] = (byte) (out[y * 8 + x / 8] | 1 << (7 - (x & 7)));
                }
            }
        }
        return out;
    }

    private static byte[] decode(byte[] data, COSDictionary parms) throws Exception {
        try (COSStream stream = new COSStream()) {
            stream.setInt(COSName.WIDTH, 64);
            stream.setInt(COSName.HEIGHT, 16);
            stream.setItem(COSName.FILTER, COSName.CCITTFAX_DECODE);
            stream.setItem(COSName.DECODE_PARMS, parms);
            try (OutputStream out = stream.createRawOutputStream()) {
                out.write(data);
            }
            try (InputStream in = Decoded.open(stream, List.of(COSName.CCITTFAX_DECODE), 128)) {
                return in.readAllBytes();
            }
        }
    }

    private static COSDictionary parms(int k, int columns) {
        COSDictionary d = new COSDictionary();
        d.setInt(COSName.K, k);
        d.setInt(COSName.COLUMNS, columns);
        d.setInt(COSName.ROWS, 16);
        d.setBoolean(COSName.BLACK_IS_1, true);
        return d;
    }

    @Test
    void group4DataDeclaredAsGroup3DecodesToThePattern() throws Exception {
        assertArrayEquals(expectedSamples(), decode(G4, parms(0, 64)));
    }

    @Test
    void group4DataWithDefaultColumnsDecodesToThePattern() throws Exception {
        assertArrayEquals(expectedSamples(), decode(G4, parms(-1, 1728)));
    }

    @Test
    void group3DataDeclaredAsGroup4DecodesToThePattern() throws Exception {
        assertArrayEquals(expectedSamples(), decode(G3_EOL, parms(-1, 64)));
    }

    @Test
    void group3DataDeclaredAsTwoDimensionalGroup3DecodesToThePattern() throws Exception {
        assertArrayEquals(expectedSamples(), decode(G3_EOL, parms(1, 64)));
    }

    @Test
    void correctParametersDecodeAsBefore() throws Exception {
        assertArrayEquals(expectedSamples(), decode(G4, parms(-1, 64)));
    }
}

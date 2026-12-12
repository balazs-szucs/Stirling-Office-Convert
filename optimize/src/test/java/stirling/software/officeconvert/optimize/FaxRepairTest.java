package stirling.software.officeconvert.optimize;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.InputStream;
import java.nio.file.Path;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// The known 64x16 pattern below (rows of '#' black / '.' white), encoded once with libtiff
// (Group 4 and Group 3) and once with a hand-written Modified Huffman encoder (Group 3
// without end-of-line markers). Each test declares DecodeParms that lie about that data.
class FaxRepairTest {

    @TempDir
    Path dir;

    private static final PdfOptimizer.Options REWRITE = PdfOptimizer.Options.defaults().alwaysRewrite(true);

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

    // Group 4 (MMR) encoding of ROWS.
    private static final byte[] G4 = {51, 5, -52, -63, 115, 49, 73, -84, 71, 14, 102, 11, -103, -126, -15, 56,
            -27, 76, -126, -13, 32, -68, -59, -108, 57, 7, -103, 5, -25, 38, -95, -56, -15, -104, 46, 102, 11,
            -56, -77, 32, -68, -56, 47, 51, 48, -124, 115, 51, 5, -52, -59, 38, -96, -71, -104, 46, 102, 11,
            -56, -91, 100, -90, 102, 11, -103, -126, -26, 98, -109, 80, 92, -52, 23, 51, 5, -28, 89, -112, 94,
            100, 23, -103, -104, 46, 102, 11, -103, -118, 77, 65, 115, 48, 92, -52, 23, -111, 102, 65, 121,
            -112, 94, 102, 96, -71, -104, 46, 102, 40, 0, -128, 8};

    // Group 3 (T.4, end-of-line markers present) encoding of ROWS.
    private static final byte[] G3_EOL = {0, 25, -126, -13, 5, -26, 40, 0, -102, -61, -121, -104, 47, 48, 92, 0,
            77, 72, 117, 48, 94, 96, -68, -64, 6, 104, 112, 121, -126, -13, 20, 0, 77, 67, -113, 76, 23, -104,
            46, 0, 38, -94, -52, 23, -104, 47, 48, 1, -104, 65, -50, 96, -68, -59, 0, 19, 80, 94, 96, -68, -63,
            112, 1, 53, 20, -84, -90, 0, 51, 5, -26, 11, -52, 80, 1, 53, 5, -26, 11, -52, 23, 0, 19, 81, 102,
            11, -52, 23, -104, 0, -52, 23, -104, 47, 49, 64, 4, -44, 23, -104, 47, 48, 92, 0, 77, 69, -104, 47,
            48, 94, 96, 3, 48, 94, 96, -68, -59};

    // Modified Huffman (Group 3 one-dimensional) encoding of ROWS with no end-of-line markers.
    private static final byte[] G3_NO_EOL = {53, 22, -95, 106, 22, 112, -120, 22, -95, 106, -28, 56, -75, 11,
            80, -90, -94, -114, -76, 22, -95, 102, 66, -127, 106, 22, -87, -117, 80, -75, 10, 106, 41, -42, 11,
            80, -77, -88, 90, -123, -86, 97, -75, -62, -102, -117, 80, -75, 11, 58, -123, -88, 90, -90, 45,
            66, -44, 41, -88, -75, 11, 80, -77, -88, 90, -123, -86, 98, -44, 45, 66, -102, -117, 80, -75, 11,
            48, 1, 0, 16};

    private Path input(String name, byte[] data, String parms) throws Exception {
        RawPdf r = RawPdf.page("/XObject<</Im1 5 0 R>>", "q 64 0 0 16 0 0 cm /Im1 Do Q");
        r.add(RawPdf.stream("/Type/XObject/Subtype/Image/Width 64/Height 16/ColorSpace/DeviceGray"
                + "/BitsPerComponent 1/Filter/CCITTFaxDecode/DecodeParms<<" + parms + ">>", data));
        return r.write(dir, name);
    }

    private record Done(PdfOptimizer.Result result, COSDictionary parms, byte[] raw, BufferedImage image) {}

    private Done optimize(Path in, String name) throws Exception {
        Path out = dir.resolve(name + "-out.pdf");
        PdfOptimizer.Result result = PdfOptimizer.optimize(in, out, REWRITE);
        try (PDDocument d = Loader.loadPDF(out.toFile())) {
            PDImageXObject image = (PDImageXObject) d.getPage(0).getResources().getXObject(COSName.getPDFName("Im1"));
            COSDictionary parms = (COSDictionary) image.getCOSObject()
                    .getDictionaryObject(COSName.DECODE_PARMS, COSName.DP);
            byte[] raw;
            try (InputStream rawIn = image.getCOSObject().createRawInputStream()) {
                raw = rawIn.readAllBytes();
            }
            return new Done(result, parms, raw, image.getImage());
        }
    }

    private static void assertPattern(BufferedImage image) {
        assertEquals(64, image.getWidth());
        assertEquals(16, image.getHeight());
        for (int y = 0; y < 16; y++) {
            for (int x = 0; x < 64; x++) {
                int gray = (image.getRGB(x, y) >> 16) & 0xFF;
                assertEquals(ROWS[y].charAt(x) == '#', gray < 128, "pixel " + x + "," + y + " gray=" + gray);
            }
        }
    }

    private static void assertRepaired(Done done) {
        assertTrue(done.result().warnings().stream().anyMatch(w -> w.contains("CCITTFaxDecode")),
                done.result().warnings().toString());
        assertPattern(done.image());
    }

    @Test
    void group4DataDeclaredAsGroup3IsRepaired() throws Exception {
        Done done = optimize(input("k0lie", G4, "/K 0/Columns 64/Rows 16/BlackIs1 true"), "k0lie");
        assertRepaired(done);
        assertEquals(-1, done.parms().getInt(COSName.K, 0));
        assertEquals(64, done.parms().getInt(COSName.COLUMNS, -1));
        assertArrayEquals(G4, done.raw());
    }

    @Test
    void group4DataWithDefaultColumnsLieIsRepaired() throws Exception {
        Done done = optimize(input("col1728", G4, "/K -1/Columns 1728/Rows 16/BlackIs1 true"), "col1728");
        assertRepaired(done);
        assertEquals(-1, done.parms().getInt(COSName.K, 0));
        assertEquals(64, done.parms().getInt(COSName.COLUMNS, -1));
        assertArrayEquals(G4, done.raw());
    }

    @Test
    void group4DataWithShortColumnsLieIsRepaired() throws Exception {
        Done done = optimize(input("col60", G4, "/K -1/Columns 60/Rows 16/BlackIs1 true"), "col60");
        assertRepaired(done);
        assertEquals(64, done.parms().getInt(COSName.COLUMNS, -1));
        assertArrayEquals(G4, done.raw());
    }

    @Test
    void group3DataDeclaredAsGroup4IsRepaired() throws Exception {
        Done done = optimize(input("g3ask4", G3_EOL, "/K -1/Columns 64/Rows 16/BlackIs1 true"), "g3ask4");
        assertRepaired(done);
        assertEquals(0, done.parms().getInt(COSName.K, 99));
        assertTrue(done.parms().getBoolean(COSName.END_OF_LINE, false));
        assertArrayEquals(G3_EOL, done.raw());
    }

    @Test
    void group3WithoutEndOfLineMarkersDeclaredWithThemIsRepaired() throws Exception {
        Done done = optimize(input("eoltrue", G3_NO_EOL,
                "/K 0/Columns 64/Rows 16/EndOfLine true/BlackIs1 false"), "eoltrue");
        assertRepaired(done);
        assertEquals(0, done.parms().getInt(COSName.K, 99));
        assertFalse(done.parms().getBoolean(COSName.END_OF_LINE, true));
        assertArrayEquals(G3_NO_EOL, done.raw());
    }

    @Test
    void group3DataDeclaredAsTwoDimensionalGroup3IsRepaired() throws Exception {
        Done done = optimize(input("g3ask2d", G3_EOL, "/K 1/Columns 64/Rows 16/BlackIs1 true"), "g3ask2d");
        assertRepaired(done);
        assertEquals(0, done.parms().getInt(COSName.K, 99));
        assertTrue(done.parms().getBoolean(COSName.END_OF_LINE, false));
        assertArrayEquals(G3_EOL, done.raw());
    }

    @Test
    void group4DataDeclaringEndOfLineMarkersIsRepaired() throws Exception {
        Done done = optimize(input("g4eol", G4, "/K -1/Columns 64/Rows 16/EndOfLine true/BlackIs1 true"), "g4eol");
        assertRepaired(done);
        assertEquals(-1, done.parms().getInt(COSName.K, 0));
        assertFalse(done.parms().containsKey(COSName.END_OF_LINE));
        assertArrayEquals(G4, done.raw());
    }

    @Test
    void correctParametersAreLeftAlone() throws Exception {
        Done done = optimize(input("correct", G4, "/K -1/Columns 64/Rows 16/BlackIs1 true"), "correct");
        assertFalse(done.result().warnings().stream().anyMatch(w -> w.contains("CCITTFaxDecode")),
                done.result().warnings().toString());
        assertEquals(-1, done.parms().getInt(COSName.K, 0));
        assertEquals(64, done.parms().getInt(COSName.COLUMNS, -1));
        assertPattern(done.image());
    }
}

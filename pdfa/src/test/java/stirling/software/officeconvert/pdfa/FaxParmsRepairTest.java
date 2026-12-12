package stirling.software.officeconvert.pdfa;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.OutputStream;
import java.nio.file.Path;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// The known 64x16 pattern (rows of '#' black / '.' white) encoded as Group 4, once with
// correct parameters and once declared as Group 3 (K=0). The PDF/A copy must carry the
// parameters the data actually decodes with, and draw the same pattern.
class FaxParmsRepairTest {

    @TempDir
    Path dir;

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

    private Path input(String name, int k) throws Exception {
        Path in = dir.resolve(name + ".pdf");
        try (PDDocument d = new PDDocument()) {
            PDPage page = new PDPage();
            page.setResources(new PDResources());
            d.addPage(page);
            COSStream stream = d.getDocument().createCOSStream();
            stream.setInt(COSName.WIDTH, 64);
            stream.setInt(COSName.HEIGHT, 16);
            stream.setInt(COSName.BITS_PER_COMPONENT, 1);
            stream.setItem(COSName.COLORSPACE, COSName.getPDFName("DeviceGray"));
            stream.setItem(COSName.FILTER, COSName.CCITTFAX_DECODE);
            COSDictionary parms = new COSDictionary();
            parms.setInt(COSName.K, k);
            parms.setInt(COSName.COLUMNS, 64);
            parms.setInt(COSName.ROWS, 16);
            parms.setBoolean(COSName.BLACK_IS_1, true);
            stream.setItem(COSName.DECODE_PARMS, parms);
            try (OutputStream os = stream.createRawOutputStream()) {
                os.write(G4);
            }
            PDImageXObject image = new PDImageXObject(new PDStream(stream), page.getResources());
            page.getResources().put(COSName.getPDFName("Im1"), image);
            try (PDPageContentStream cs = new PDPageContentStream(d, page)) {
                cs.drawImage(image, 0, 0, 64, 16);
            }
            d.save(in.toFile());
        }
        return in;
    }

    private static PDImageXObject image(PDDocument d) throws Exception {
        for (COSName name : d.getPage(0).getResources().getXObjectNames()) {
            if (d.getPage(0).getResources().getXObject(name) instanceof PDImageXObject image) {
                return image;
            }
        }
        throw new AssertionError("no image");
    }

    private static void assertPattern(BufferedImage image) {
        assertEquals(64, image.getWidth());
        assertEquals(16, image.getHeight());
        for (int y = 0; y < 16; y++) {
            for (int x = 0; x < 64; x++) {
                int gray = (image.getRGB(x, y) >> 16) & 0xFF;
                assertEquals(ROWS[y].charAt(x) == '#', gray < 128, "pixel " + x + "," + y);
            }
        }
    }

    @Test
    void group4DataDeclaredAsGroup3IsRepaired() throws Exception {
        Path out = dir.resolve("repaired.pdf");
        PdfToPdfA.Result result = PdfToPdfA.convert(input("k0lie", 0), out,
                PdfToPdfA.Options.defaults().level(PdfALevel.A2B));
        assertTrue(result.warnings().stream().anyMatch(w -> w.contains("CCITTFaxDecode")),
                result.warnings().toString());
        try (PDDocument d = Loader.loadPDF(out.toFile())) {
            PDImageXObject image = image(d);
            COSDictionary parms = (COSDictionary) image.getCOSObject()
                    .getDictionaryObject(COSName.DECODE_PARMS, COSName.DP);
            assertEquals(-1, parms.getInt(COSName.K, 0));
            assertEquals(64, parms.getInt(COSName.COLUMNS, -1));
            assertPattern(image.getImage());
        }
    }

    @Test
    void correctParametersAreLeftAlone() throws Exception {
        Path out = dir.resolve("correct.pdf");
        PdfToPdfA.Result result = PdfToPdfA.convert(input("correct", -1), out,
                PdfToPdfA.Options.defaults().level(PdfALevel.A2B));
        assertFalse(result.warnings().stream().anyMatch(w -> w.contains("CCITTFaxDecode")),
                result.warnings().toString());
        try (PDDocument d = Loader.loadPDF(out.toFile())) {
            assertPattern(image(d).getImage());
        }
    }
}

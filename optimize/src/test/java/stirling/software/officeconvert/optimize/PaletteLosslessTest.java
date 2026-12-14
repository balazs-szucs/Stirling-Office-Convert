package stirling.software.officeconvert.optimize;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Random;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Lossless exact-palette conversion: an 8-bit DeviceRGB image whose pixels
 * use at most 256 colours is re-encoded as Indexed/DeviceRGB (same colour
 * interpretation, no ICC profile) when that is smaller. Runs in the plain
 * lossless optimizer path, where the lossy downsampler previously never
 * looked at images at all. Gates: indexed form chosen for the mosaic, the
 * >256-colour gradient untouched by palette conversion, and pixel-identical
 * rendering for both.
 */
class PaletteLosslessTest {

    private static BufferedImage mosaic(int w, int h, int colours, int tile) {
        Random rnd = new Random(7);
        int[][] palette = new int[colours][3];
        for (int i = 0; i < colours; i++) {
            palette[i] = new int[] {rnd.nextInt(256), rnd.nextInt(256), rnd.nextInt(256)};
        }
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        for (int ty = 0; ty < h; ty += tile) {
            for (int tx = 0; tx < w; tx += tile) {
                int[] c = palette[rnd.nextInt(colours)];
                int rgb = c[0] << 16 | c[1] << 8 | c[2];
                for (int y = ty; y < Math.min(ty + tile, h); y++) {
                    for (int x = tx; x < Math.min(tx + tile, w); x++) {
                        img.setRGB(x, y, rgb);
                    }
                }
            }
        }
        return img;
    }

    private static BufferedImage gradient(int w, int h) {
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                img.setRGB(x, y,
                        ((x * 3 + y) & 0xFF) << 16 | ((x + y * 2) & 0xFF) << 8 | ((x / 8 + y / 6) & 0xFF));
            }
        }
        return img;
    }

    private static byte[] rgbBytes(BufferedImage img) {
        int w = img.getWidth();
        int h = img.getHeight();
        byte[] out = new byte[w * h * 3];
        int i = 0;
        int[] row = new int[w];
        for (int y = 0; y < h; y++) {
            img.getRGB(0, y, w, 1, row, 0, w);
            for (int x = 0; x < w; x++) {
                out[i++] = (byte) (row[x] >> 16);
                out[i++] = (byte) (row[x] >> 8);
                out[i++] = (byte) row[x];
            }
        }
        return out;
    }

    private static Path rgbPdf(Path dir, String name, BufferedImage img) throws IOException {
        RawPdf r = new RawPdf();
        r.add("<</Type/Catalog/Pages 2 0 R>>");
        r.add("<</Type/Pages/Kids[3 0 R]/Count 1>>");
        r.add("<</Type/Page/Parent 2 0 R/MediaBox[0 0 612 792]/Resources<</XObject<</Im0 5 0 R>>>>/Contents 4 0 R>>");
        r.add(RawPdf.stream("", "q 612 0 0 792 0 0 cm /Im0 Do Q"));
        r.add(RawPdf.stream("/Type/XObject/Subtype/Image/Width " + img.getWidth() + "/Height " + img.getHeight()
                + "/BitsPerComponent 8/ColorSpace/DeviceRGB", rgbBytes(img)));
        return r.write(dir, name);
    }

    private static COSStream imageStream(Path pdf) throws IOException {
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            COSStream found = null;
            for (var key : doc.getDocument().getXrefTable().keySet()) {
                var obj = doc.getDocument().getObjectFromPool(key).getObject();
                if (obj instanceof COSStream s && COSName.IMAGE.equals(s.getCOSName(COSName.SUBTYPE))) {
                    found = s;
                }
            }
            return found;
        }
    }

    @Test
    void sixteenColourMosaicBecomesDeviceIndexedLosslessly(@TempDir Path dir) throws Exception {
        Path in = rgbPdf(dir, "mosaic", mosaic(1600, 1200, 16, 12));
        Path out = dir.resolve("mosaic-opt.pdf");
        PdfOptimizer.optimize(in, out);

        COSStream image = imageStream(out);
        COSBase cs = image.getItem(COSName.COLORSPACE);
        assertTrue(cs instanceof COSArray, "expected an Indexed array, got " + cs);
        COSArray space = (COSArray) cs;
        assertEquals(COSName.INDEXED, space.get(0));
        assertEquals(COSName.DEVICERGB, space.get(1));
        assertEquals(15, ((org.apache.pdfbox.cos.COSNumber) space.get(2)).intValue());
        assertEquals(4, image.getInt(COSName.BITS_PER_COMPONENT), "16 colours pack at 4 bits");
        assertEquals(COSName.FLATE_DECODE, image.getCOSName(COSName.FILTER));

        assertTrue(Files.size(out) < Files.size(in) / 10,
                "output must be far smaller than the stored RGB: " + Files.size(out)
                        + " vs " + Files.size(in));
        Pages.assertSameRendering(in, out);

        String fixtureDir = System.getProperty("ghfeat.fixture.dir");
        if (fixtureDir != null) {
            Path fixture = Path.of(fixtureDir);
            Files.createDirectories(fixture);
            Files.copy(in, fixture.resolve("input.pdf"), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            Files.copy(out, fixture.resolve("compressed.pdf"), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        }
    }

    @Test
    void plainRgbCandidateNeverSwapsDeviceRgbToSrgbIccInLosslessMode(@TempDir Path dir) throws Exception {
        // Random gray shades (at most 256 colours): lossless mode must accept only the DeviceRGB
        // palette candidate (or nothing), never the plain RGB candidate, which would rewrite
        // DeviceRGB as an sRGB ICCBased space.
        BufferedImage shades = new BufferedImage(96, 96, BufferedImage.TYPE_INT_RGB);
        Random rnd = new Random(7);
        for (int y = 0; y < 96; y++) {
            for (int x = 0; x < 96; x++) {
                int v = rnd.nextInt(256);
                shades.setRGB(x, y, v << 16 | v << 8 | v);
            }
        }
        Path in = rgbPdf(dir, "shades", shades);
        Path out = dir.resolve("shades-opt.pdf");
        PdfOptimizer.optimize(in, out);

        COSStream image = imageStream(out);
        COSBase cs = image.getItem(COSName.COLORSPACE);
        assertTrue(cs instanceof COSArray, "expected an Indexed palette, got " + cs);
        COSArray space = (COSArray) cs;
        assertEquals(COSName.INDEXED, space.get(0));
        assertEquals(COSName.DEVICERGB, space.get(1),
                "the palette must stay DeviceRGB, not swap to an sRGB ICC profile");
        Pages.assertSameRendering(in, out);
    }

    @Test
    void gradientWithManyColoursIsNotPalettised(@TempDir Path dir) throws Exception {
        Path in = rgbPdf(dir, "gradient", gradient(800, 600));
        Path out = dir.resolve("gradient-opt.pdf");
        PdfOptimizer.optimize(in, out);

        COSStream image = imageStream(out);
        assertEquals(COSName.DEVICERGB, image.getCOSName(COSName.COLORSPACE),
                "images with more than 256 colours must keep DeviceRGB in lossless mode");
        assertTrue(Files.size(out) < Files.size(in));
        Pages.assertSameRendering(in, out);
    }
}

package stirling.software.officeconvert.lineart;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Random;

import javax.imageio.ImageIO;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Guard: JBIG2 must not be forced onto continuous-tone photos, and must
 * never replace a source stream with a larger one. Synthetic numbers behind
 * the thresholds are in {@code synth/jbig2-guard/README.txt}.
 */
class Jbig2GuardTest {

    @TempDir
    Path dir;

    @Test
    void continuousTonePhotoKeepsItsJpegEncodingUnderSmallestAndJbig2() throws IOException {
        BufferedImage picture = photo(800, 600);
        for (LineArt.Codec codec : new LineArt.Codec[] {LineArt.Codec.SMALLEST, LineArt.Codec.JBIG2}) {
            try (PDDocument doc = photoDoc(picture)) {
                PDImageXObject before = Pictures.firstImage(doc);
                long sourceLength = before.getCOSObject().getLength();
                BufferedImage sourcePixels = before.getImage();
                // Precondition: this is the census trigger, not the size trigger -
                // JBIG2 of the binarised photo would be far smaller than the JPEG.
                Bitmap binarised = LineArt.binarize(sourcePixels, LineArt.Options.defaults());
                int jbig2 = Codecs.jbig2(binarised).data().length;
                assertTrue(jbig2 < sourceLength, codec + ": JBIG2 " + jbig2 + " !< JPEG " + sourceLength);

                LineArt.Result result = LineArt.convert(doc, LineArt.Options.defaults().codec(codec));

                assertEquals(0, result.converted(), codec + " " + result);
                assertTrue(result.codecs().isEmpty(), codec + " " + result.codecs());
                assertTrue(result.warnings().stream().anyMatch(w -> w.contains("continuous-tone photo")),
                        codec + " " + result.warnings());
                PDImageXObject after = Pictures.firstImage(doc);
                assertEquals(COSName.DCT_DECODE, after.getCOSObject().getCOSName(COSName.FILTER));
                assertEquals(8, after.getBitsPerComponent());
                assertEquals(sourceLength, after.getCOSObject().getLength());
                assertPixelsEqual(sourcePixels, after.getImage());
            }
        }
    }

    @Test
    void jbig2NotSmallerThanTheSourceStreamIsKept() throws IOException {
        Bitmap bits = Bitmap.blank(512, 384);
        Random random = new Random(7);
        for (int y = 0; y < bits.height(); y++) {
            for (int x = 0; x < bits.width(); x++) {
                if (random.nextBoolean()) {
                    bits.set(x, y);
                }
            }
        }
        try (PDDocument doc = Pictures.onePage(bits.toImage())) {
            PDImageXObject before = Pictures.firstImage(doc);
            COSName sourceFilter = before.getCOSObject().getCOSName(COSName.FILTER);
            long sourceLength = before.getCOSObject().getLength();
            Bitmap roundTripped = LineArt.binarize(before.getImage(),
                    LineArt.Options.defaults().method(LineArt.Method.FIXED));
            assertEquals(bits, roundTripped);
            int jbig2 = Codecs.jbig2(roundTripped).data().length;
            // Precondition for the size trigger: JBIG2 of random bits loses to the
            // Flate source stream (probe: 27397 vs 24592 bytes at this size).
            assertTrue(jbig2 >= sourceLength, "JBIG2 " + jbig2 + " !>= source " + sourceLength);

            LineArt.Result result = LineArt.convert(doc, LineArt.Options.defaults()
                    .method(LineArt.Method.FIXED).codec(LineArt.Codec.JBIG2));

            assertEquals(0, result.converted(), result.toString());
            assertTrue(result.warnings().stream().anyMatch(w -> w.contains("not smaller than the source image")),
                    result.warnings().toString());
            PDImageXObject after = Pictures.firstImage(doc);
            assertEquals(sourceFilter, after.getCOSObject().getCOSName(COSName.FILTER));
            assertNotEquals(COSName.JBIG2_DECODE, after.getCOSObject().getCOSName(COSName.FILTER));
            assertEquals(1, after.getBitsPerComponent());
            assertEquals(sourceLength, after.getCOSObject().getLength());
            BufferedImage decoded = after.getImage();
            for (int y = 0; y < bits.height(); y++) {
                for (int x = 0; x < bits.width(); x++) {
                    assertEquals(bits.ink(x, y), Pictures.dark(decoded.getRGB(x, y)), x + "," + y);
                }
            }
        }
    }

    @Test
    void scansAndLineArtStillConvertToJbig2() throws IOException {
        try (PDDocument doc = Pictures.onePage(Pictures.scan(400, 300, 5))) {
            BufferedImage sourcePixels = Pictures.firstImage(doc).getImage();
            Bitmap expected = LineArt.binarize(sourcePixels, LineArt.Options.defaults());
            LineArt.Result result = LineArt.convert(doc, LineArt.Options.defaults());
            assertEquals(1, result.converted(), result.toString());
            assertTrue(result.bytesAfter() < result.bytesBefore(), result.toString());
            PDImageXObject after = Pictures.firstImage(doc);
            assertEquals(COSName.JBIG2_DECODE, after.getCOSObject().getCOSName(COSName.FILTER));
            assertEquals(1, after.getBitsPerComponent());
            BufferedImage decoded = after.getImage();
            for (int y = 0; y < expected.height(); y++) {
                for (int x = 0; x < expected.width(); x++) {
                    assertEquals(expected.ink(x, y), Pictures.dark(decoded.getRGB(x, y)), x + "," + y);
                }
            }
        }
    }

    @Test
    void tinyImagesAreBelowBothGuards() throws IOException {
        // 80x60 is under the census pixel floor and its JBIG2 stream is under the
        // material-size floor, so a thumbnail photo still converts as before.
        try (PDDocument doc = photoDoc(photo(80, 60))) {
            assertFalse(Census.of(Source.of(photo(80, 60)), 60).photoLike());
            LineArt.Result result = LineArt.convert(doc, LineArt.Options.defaults());
            assertEquals(1, result.converted(), result.toString());
            assertEquals(1, Pictures.firstImage(doc).getBitsPerComponent());
        }
    }

    @Test
    void censusSeparatesPhotosFromScansAndDrawings() throws IOException {
        Census photo = Census.of(Source.of(photo(800, 600)), 600);
        assertTrue(photo.photoLike(), photo.distinctGreys() + " / " + photo.midtoneFraction());
        assertTrue(photo.distinctGreys() >= 32 && photo.midtoneFraction() > 0.9, photo.midtoneFraction() + "");

        Census scan = Census.of(Source.of(Pictures.scan(800, 600, 5)), 600);
        assertFalse(scan.photoLike(), scan.distinctGreys() + " / " + scan.midtoneFraction());
        assertTrue(scan.midtoneFraction() < 0.85, scan.midtoneFraction() + "");

        Census drawing = Census.of(Source.of(Pictures.drawing(800, 600,
                java.awt.Color.BLACK, java.awt.Color.WHITE, 3)), 600);
        assertFalse(drawing.photoLike(), drawing.distinctGreys() + " / " + drawing.midtoneFraction());
        assertTrue(drawing.midtoneFraction() < 0.1, drawing.midtoneFraction() + "");
    }

    @Test
    void synthTrioInputIsKeptAndMatchesOutput() throws IOException {
        byte[] inputBytes = resource("/synth/jbig2-guard/input.pdf");
        byte[] expectedBytes = resource("/synth/jbig2-guard/output.pdf");
        assertTrue(resource("/synth/jbig2-guard/README.txt").length > 0);
        Path in = dir.resolve("input.pdf");
        Path out = dir.resolve("output.pdf");
        Files.write(in, inputBytes);

        LineArt.Result result = LineArt.convert(in, out, LineArt.Options.defaults());

        assertEquals(0, result.converted(), result.toString());
        assertTrue(result.warnings().stream().anyMatch(w -> w.contains("continuous-tone photo")),
                result.warnings().toString());
        try (PDDocument input = Loader.loadPDF(inputBytes);
                PDDocument expected = Loader.loadPDF(expectedBytes);
                PDDocument actual = Loader.loadPDF(out.toFile())) {
            PDImageXObject inImage = Pictures.firstImage(input);
            PDImageXObject outImage = Pictures.firstImage(actual);
            assertEquals(COSName.DCT_DECODE, inImage.getCOSObject().getCOSName(COSName.FILTER));
            assertEquals(inImage.getCOSObject().getCOSName(COSName.FILTER),
                    outImage.getCOSObject().getCOSName(COSName.FILTER));
            assertEquals(8, outImage.getBitsPerComponent());
            assertEquals(inImage.getCOSObject().getLength(), outImage.getCOSObject().getLength());
            assertPixelsEqual(inImage.getImage(), Pictures.firstImage(expected).getImage());
            assertPixelsEqual(inImage.getImage(), outImage.getImage());
        }
    }

    private static byte[] resource(String name) throws IOException {
        try (var in = Jbig2GuardTest.class.getResourceAsStream(name)) {
            assertTrue(in != null, name);
            return in.readAllBytes();
        }
    }

    private static void assertPixelsEqual(BufferedImage a, BufferedImage b) {
        assertEquals(a.getWidth(), b.getWidth());
        assertEquals(a.getHeight(), b.getHeight());
        for (int y = 0; y < a.getHeight(); y++) {
            for (int x = 0; x < a.getWidth(); x++) {
                assertEquals(a.getRGB(x, y) & 0xFFFFFF, b.getRGB(x, y) & 0xFFFFFF, x + "," + y);
            }
        }
    }

    /** The synth photo of the trio: upscaled random blobs plus a luminance wave. */
    static BufferedImage photo(int w, int h) {
        BufferedImage small = new BufferedImage(24, 18, BufferedImage.TYPE_INT_RGB);
        Random random = new Random(42);
        for (int y = 0; y < 18; y++) {
            for (int x = 0; x < 24; x++) {
                small.setRGB(x, y, (80 + random.nextInt(120)) << 16 | (80 + random.nextInt(120)) << 8
                        | (80 + random.nextInt(120)));
            }
        }
        BufferedImage image = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.drawImage(small, 0, 0, w, h, null);
        g.dispose();
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int p = image.getRGB(x, y);
                int lum = (int) (18 * Math.sin(x * 0.11) + 14 * Math.cos(y * 0.09 + x * 0.013));
                int r = Math.clamp(((p >> 16) & 255) + lum, 0, 255);
                int gg = Math.clamp(((p >> 8) & 255) + lum, 0, 255);
                int b = Math.clamp((p & 255) + lum, 0, 255);
                image.setRGB(x, y, r << 16 | gg << 8 | b);
            }
        }
        return image;
    }

    static PDDocument photoDoc(BufferedImage picture) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        assertTrue(ImageIO.write(picture, "jpeg", bytes));
        PDDocument doc = new PDDocument();
        COSStream stream = doc.getDocument().createCOSStream();
        stream.setItem(COSName.TYPE, COSName.XOBJECT);
        stream.setItem(COSName.SUBTYPE, COSName.IMAGE);
        stream.setInt(COSName.WIDTH, picture.getWidth());
        stream.setInt(COSName.HEIGHT, picture.getHeight());
        stream.setInt(COSName.BITS_PER_COMPONENT, 8);
        stream.setItem(COSName.COLORSPACE, COSName.DEVICERGB);
        stream.setItem(COSName.FILTER, COSName.DCT_DECODE);
        try (OutputStream os = stream.createRawOutputStream()) {
            os.write(bytes.toByteArray());
        }
        PDPage page = new PDPage(new PDRectangle(picture.getWidth(), picture.getHeight()));
        doc.addPage(page);
        PDResources resources = new PDResources();
        resources.getCOSObject().setItem(COSName.XOBJECT, new COSDictionary());
        resources.getCOSObject().getCOSDictionary(COSName.XOBJECT).setItem(COSName.getPDFName("Im0"), stream);
        page.setResources(resources);
        try (var cs = new org.apache.pdfbox.pdmodel.PDPageContentStream(doc, page)) {
            cs.drawImage(new PDImageXObject(new org.apache.pdfbox.pdmodel.common.PDStream(stream), resources),
                    0, 0, picture.getWidth(), picture.getHeight());
        }
        return doc;
    }
}

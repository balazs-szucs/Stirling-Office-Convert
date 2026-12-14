package stirling.software.officeconvert.optimize;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Random;
import java.util.Set;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSFloat;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.graphics.image.JPEGFactory;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.jpx.JpxEncoder;

/**
 * Duplicate and repeated image streams are prepared once (by content fingerprint)
 * and reused, while each placement still gets its own correct size and encoding.
 * Assertions are on observable output (sizes, pixels, kept colour spaces); decode
 * counts are not exposed.
 */
class DownsampleDecodeOnceTest {

    private static final PdfOptimizer.Options AT_150_DPI = PdfOptimizer.Options.defaults()
            .images(new PdfOptimizer.Images(150, 0.7f));

    private static final PdfOptimizer.Images IMAGES_150 = new PdfOptimizer.Images(150, 0.7f);

    @TempDir
    Path dir;

    @Test
    void anImagePlacedAtThreeSizesIsDownsampledConsistently() throws Exception {
        Path in = pdf("multi", doc -> {
            PDImageXObject image = LosslessFactory.createFromImage(doc, photo(1200, 1200));
            draw(doc, image, 72);
            draw(doc, image, 144);
            draw(doc, image, 288);
        });

        Downsample.Applied applied = applied(in, IMAGES_150);

        assertEquals(0, applied.failed());
        COSStream image = imageOnPage(optimize(in, AT_150_DPI), 0);
        assertTrue(Math.abs(image.getInt(COSName.WIDTH) - 600) <= 5, "width " + image.getInt(COSName.WIDTH));
    }

    @Test
    void duplicateJpegStreamsRewriteConsistently() throws Exception {
        Path in = pdf("dup-jpeg", doc -> {
            BufferedImage image = photo(1200, 1200);
            for (int i = 0; i < 3; i++) {
                draw(doc, JPEGFactory.createFromImage(doc, image, 0.9f), 144);
            }
        });

        Downsample.Applied applied = applied(in, IMAGES_150);

        assertEquals(0, applied.failed());
        Path out = optimize(in, AT_150_DPI);
        for (int page = 0; page < 3; page++) {
            assertEquals(300, imageOnPage(out, page).getInt(COSName.WIDTH), "page " + page);
        }
        assertArrayEquals(pixels(decodedOnPage(out, 0)), pixels(decodedOnPage(out, 2)));
    }

    @Test
    void duplicateLosslessStreamsRewriteConsistently() throws Exception {
        Path in = pdf("dup-lossless", doc -> {
            BufferedImage image = photo(1200, 1200);
            for (int i = 0; i < 3; i++) {
                draw(doc, LosslessFactory.createFromImage(doc, image), 144);
            }
        });

        Downsample.Applied applied = applied(in, IMAGES_150);

        assertEquals(0, applied.failed());
        Path out = optimize(in, AT_150_DPI);
        for (int page = 0; page < 3; page++) {
            assertEquals(300, imageOnPage(out, page).getInt(COSName.WIDTH), "page " + page);
        }
    }

    @Test
    void anImageWaitingForTheColourProfileIsStillApplied() throws Exception {
        Path in = pdf("deferred", doc -> {
            draw(doc, LosslessFactory.createFromImage(doc, checks(240, 240)), 144);
            draw(doc, LosslessFactory.createFromImage(doc, photo(1200, 1200)), 144);
        });
        PdfOptimizer.Images images = new PdfOptimizer.Images(72, 0.3f);
        PdfOptimizer.Options options = PdfOptimizer.Options.defaults().images(images);

        Downsample.Applied applied = applied(in, images);

        assertEquals(0, applied.failed());
        Path out = optimize(in, options);
        assertTrue(Math.abs(imageOnPage(out, 0).getInt(COSName.WIDTH) - 144) <= 2,
                "width " + imageOnPage(out, 0).getInt(COSName.WIDTH));
    }

    @Test
    void duplicateStreamsAtDifferentPlacementsKeepTheirOwnSizes() throws Exception {
        Path in = pdf("dup-mixed", doc -> {
            BufferedImage image = photo(1200, 1200);
            draw(doc, JPEGFactory.createFromImage(doc, image, 0.9f), 72);
            draw(doc, JPEGFactory.createFromImage(doc, image, 0.9f), 288);
        });

        Downsample.Applied applied = applied(in, IMAGES_150);

        // The placements need different output sizes, so each keeps its own.
        Path out = optimize(in, AT_150_DPI);
        assertTrue(Math.abs(imageOnPage(out, 0).getInt(COSName.WIDTH) - 150) <= 5,
                "width " + imageOnPage(out, 0).getInt(COSName.WIDTH));
        assertTrue(Math.abs(imageOnPage(out, 1).getInt(COSName.WIDTH) - 600) <= 5,
                "width " + imageOnPage(out, 1).getInt(COSName.WIDTH));
    }

    @Test
    void aJpxImagePlacedRepeatedlyIsKeptConsistently() throws Exception {
        Path in = pdf("jpx-multi", doc -> {
            byte[] jpx = JpxEncoder.encode(photo(600, 600), JpxEncoder.Options.rate(4));
            PDImageXObject image = jpxImage(doc, jpx, 600, 600);
            draw(doc, image, 72);
            draw(doc, image, 144);
            draw(doc, image, 288);
        });

        Downsample.Applied applied = applied(in, IMAGES_150);

        assertEquals(600, imageOnPage(optimize(in, AT_150_DPI), 0).getInt(COSName.WIDTH));
    }

    @Test
    void anIccImageWhoseProfileDisagreesWithItsNIsKept() throws Exception {
        Path in = iccNLiePdf();

        Downsample.Applied applied = applied(in, IMAGES_150);

        COSStream image = imageOnPage(optimize(in, AT_150_DPI), 0);
        assertEquals(100, image.getInt(COSName.WIDTH));
        COSArray space = assertInstanceOf(COSArray.class, image.getDictionaryObject(COSName.COLORSPACE));
        assertEquals(COSName.ICCBASED, space.getObject(0));
        assertEquals(2, space.size());
    }

    @Test
    void aLabImageWithoutTheD50WhitePointIsKept() throws Exception {
        Path in = pdf("lab-d65", doc -> draw(doc, solidLab(doc, "0.9505 1 1.089", 600), 144));

        Downsample.Applied applied = applied(in, IMAGES_150);

        COSStream image = imageOnPage(optimize(in, AT_150_DPI), 0);
        assertEquals(600, image.getInt(COSName.WIDTH));
        COSArray space = assertInstanceOf(COSArray.class, image.getDictionaryObject(COSName.COLORSPACE));
        assertEquals(COSName.LAB, space.getObject(0));
    }

    @Test
    void aLabImageWithTheD50WhitePointIsResampled() throws Exception {
        Path in = pdf("lab-d50", doc -> draw(doc, solidLab(doc, "0.9642 1 0.8249", 600), 144));

        Downsample.Applied applied = applied(in, IMAGES_150);

        assertEquals(300, imageOnPage(optimize(in, AT_150_DPI), 0).getInt(COSName.WIDTH));
    }

    @Test
    void aFaithfulIccTwinIsResampledWhileItsNLieTwinIsKept() throws Exception {
        Path in = pdf("icc-twins", doc -> {
            byte[] samples = rgbSamples(photo(600, 600));
            draw(doc, iccImage(doc, srgbProfile(), 3, COSName.DEVICERGB, samples, 600, 600), 144);
            draw(doc, iccImage(doc, cmykProfile(), 3, COSName.DEVICERGB, samples, 600, 600), 144);
        });

        Downsample.Applied applied = applied(in, IMAGES_150);

        // Identical samples, different profiles: only the faithful twin is resampled.
        Path out = optimize(in, AT_150_DPI);
        assertEquals(300, imageOnPage(out, 0).getInt(COSName.WIDTH));
        COSStream kept = imageOnPage(out, 1);
        assertEquals(600, kept.getInt(COSName.WIDTH));
        COSArray space = assertInstanceOf(COSArray.class, kept.getDictionaryObject(COSName.COLORSPACE));
        assertEquals(COSName.ICCBASED, space.getObject(0));
    }

    @Test
    void identicalImagesWithDifferentSoftMasksKeepTheirOwnMasks() throws Exception {
        // Same pixels, same mask size and filter, different mask bytes: the dedup key hashes the
        // mask fully, so the second image must not reuse the first one's prepared encoding in a
        // way that loses its own mask.
        Path in = pdf("smask-dedup", doc -> {
            BufferedImage image = photo(600, 600);
            PDImageXObject first = LosslessFactory.createFromImage(doc, image);
            first.getCOSObject().setItem(COSName.SMASK,
                    LosslessFactory.createFromImage(doc, solidGray(600, 0)).getCOSObject());
            draw(doc, first, 144);
            PDImageXObject second = LosslessFactory.createFromImage(doc, image);
            second.getCOSObject().setItem(COSName.SMASK,
                    LosslessFactory.createFromImage(doc, solidGray(600, 255)).getCOSObject());
            draw(doc, second, 144);
        });

        Path out = optimize(in, AT_150_DPI);
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            assertEquals(300, imageOnPage(doc, 0).getInt(COSName.WIDTH));
            assertEquals(300, imageOnPage(doc, 1).getInt(COSName.WIDTH));
            assertEquals(0, maskGray(doc, 0), "first image keeps its black soft mask");
            assertEquals(255, maskGray(doc, 1), "second image keeps its white soft mask");
        }
    }

    private static COSStream imageOnPage(PDDocument doc, int page) throws Exception {
        PDResources resources = doc.getPage(page).getResources();
        return ((PDImageXObject) resources.getXObject(resources.getXObjectNames().iterator().next()))
                .getCOSObject();
    }

    private static int maskGray(PDDocument doc, int page) throws Exception {
        COSStream mask = (COSStream) imageOnPage(doc, page).getDictionaryObject(COSName.SMASK);
        BufferedImage decoded = new PDImageXObject(new PDStream(mask), null).getImage();
        return decoded.getRGB(decoded.getWidth() / 2, decoded.getHeight() / 2) & 0xFF;
    }

    private static BufferedImage solidGray(int size, int value) {
        BufferedImage image = new BufferedImage(size, size, BufferedImage.TYPE_BYTE_GRAY);
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                image.setRGB(x, y, value << 16 | value << 8 | value);
            }
        }
        return image;
    }

    private Downsample.Applied applied(Path in, PdfOptimizer.Images images) throws Exception {
        try (PDDocument doc = Loader.loadPDF(in.toFile())) {
            return Downsample.apply(doc, images, false, Set.of(), new Fresh(1000000));
        }
    }

    private interface Builder {
        void build(PDDocument doc) throws Exception;
    }

    private Path pdf(String name, Builder builder) throws Exception {
        Path in = dir.resolve(name + ".pdf");
        try (PDDocument doc = new PDDocument()) {
            builder.build(doc);
            doc.save(in.toFile());
        }
        return in;
    }

    private Path optimize(Path in, PdfOptimizer.Options options) throws Exception {
        Path out = dir.resolve("out.pdf");
        PdfOptimizer.optimize(in, out, options);
        return out;
    }

    private Path iccNLiePdf() throws Exception {
        int side = 100;
        RawPdf pdf = RawPdf.page("/XObject<</Im1 5 0 R>>", "q 24 0 0 24 28 28 cm /Im1 Do Q");
        byte[] samples = new byte[side * side * 3];
        for (int i = 0; i < samples.length; i += 3) {
            samples[i] = 51;
            samples[i + 1] = 102;
            samples[i + 2] = (byte) 204;
        }
        pdf.add(RawPdf.stream("/Type/XObject/Subtype/Image/Width " + side + "/Height " + side
                + "/BitsPerComponent 8/ColorSpace 6 0 R", samples));
        pdf.add("[/ICCBased 7 0 R]");
        pdf.add(RawPdf.stream("/N 3/Alternate/DeviceRGB", cmykProfile()));
        Path in = dir.resolve("icc-n-lie.pdf");
        Files.write(in, pdf.bytes());
        return in;
    }

    private static COSStream imageOnPage(Path pdf, int page) throws Exception {
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            PDResources resources = doc.getPage(page).getResources();
            return ((PDImageXObject) resources.getXObject(resources.getXObjectNames().iterator().next()))
                    .getCOSObject();
        }
    }

    private static BufferedImage decodedOnPage(Path pdf, int page) throws Exception {
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            PDResources resources = doc.getPage(page).getResources();
            return ((PDImageXObject) resources.getXObject(resources.getXObjectNames().iterator().next())).getImage();
        }
    }

    private static int[] pixels(BufferedImage image) {
        return image.getRGB(0, 0, image.getWidth(), image.getHeight(), null, 0, image.getWidth());
    }

    private static void draw(PDDocument doc, PDImageXObject image, float sizePt) throws Exception {
        PDPage page = new PDPage(PDRectangle.A4);
        doc.addPage(page);
        try (PDPageContentStream content = new PDPageContentStream(doc, page)) {
            content.drawImage(image, 50, 50, sizePt, sizePt);
        }
    }

    private static PDImageXObject iccImage(PDDocument doc, byte[] profile, int n, COSName alternate, byte[] samples,
            int width, int height) throws Exception {
        COSStream profileStream = doc.getDocument().createCOSStream();
        try (OutputStream out = profileStream.createOutputStream(COSName.FLATE_DECODE)) {
            out.write(profile);
        }
        profileStream.setInt(COSName.N, n);
        profileStream.setItem(COSName.ALTERNATE, alternate);
        COSArray space = new COSArray();
        space.add(COSName.ICCBASED);
        space.add(profileStream);
        COSStream stream = doc.getDocument().createCOSStream();
        try (OutputStream out = stream.createRawOutputStream()) {
            out.write(samples);
        }
        stream.setItem(COSName.TYPE, COSName.XOBJECT);
        stream.setItem(COSName.SUBTYPE, COSName.IMAGE);
        stream.setInt(COSName.WIDTH, width);
        stream.setInt(COSName.HEIGHT, height);
        stream.setInt(COSName.BITS_PER_COMPONENT, 8);
        stream.setItem(COSName.COLORSPACE, space);
        return new PDImageXObject(new PDStream(stream), null);
    }

    private static PDImageXObject solidLab(PDDocument doc, String whitePoint, int side) throws Exception {
        COSArray lab = new COSArray();
        lab.add(COSName.LAB);
        COSDictionary dict = new COSDictionary();
        COSArray wp = new COSArray();
        for (String part : whitePoint.split(" ")) {
            wp.add(new COSFloat(Float.parseFloat(part)));
        }
        dict.setItem(COSName.WHITE_POINT, wp);
        COSArray range = new COSArray();
        range.setFloatArray(new float[] {-128, 127, -128, 127});
        dict.setItem(COSName.RANGE, range);
        lab.add(dict);
        COSStream stream = doc.getDocument().createCOSStream();
        try (OutputStream out = stream.createRawOutputStream()) {
            for (int i = 0; i < side * side; i++) {
                out.write(new byte[] {(byte) 128, (byte) 148, (byte) 108});
            }
        }
        stream.setItem(COSName.TYPE, COSName.XOBJECT);
        stream.setItem(COSName.SUBTYPE, COSName.IMAGE);
        stream.setInt(COSName.WIDTH, side);
        stream.setInt(COSName.HEIGHT, side);
        stream.setInt(COSName.BITS_PER_COMPONENT, 8);
        stream.setItem(COSName.COLORSPACE, lab);
        return new PDImageXObject(new PDStream(stream), null);
    }

    private static byte[] rgbSamples(BufferedImage image) {
        byte[] samples = new byte[image.getWidth() * image.getHeight() * 3];
        int at = 0;
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                int rgb = image.getRGB(x, y);
                samples[at++] = (byte) (rgb >> 16);
                samples[at++] = (byte) (rgb >> 8);
                samples[at++] = (byte) rgb;
            }
        }
        return samples;
    }

    private static byte[] srgbProfile() {
        return java.awt.color.ICC_Profile.getInstance(java.awt.color.ColorSpace.CS_sRGB).getData();
    }

    private static byte[] cmykProfile() throws Exception {
        try (InputStream in = DownsampleDecodeOnceTest.class
                .getResourceAsStream("/org/apache/pdfbox/resources/icc/CGATS001Compat-v2-micro.icc")) {
            return in.readAllBytes();
        }
    }

    private static PDImageXObject jpxImage(PDDocument doc, byte[] data, int width, int height) throws Exception {
        COSStream stream = doc.getDocument().createCOSStream();
        try (OutputStream out = stream.createRawOutputStream()) {
            out.write(data);
        }
        stream.setItem(COSName.TYPE, COSName.XOBJECT);
        stream.setItem(COSName.SUBTYPE, COSName.IMAGE);
        stream.setItem(COSName.FILTER, COSName.JPX_DECODE);
        stream.setInt(COSName.WIDTH, width);
        stream.setInt(COSName.HEIGHT, height);
        stream.setInt(COSName.BITS_PER_COMPONENT, 8);
        stream.setItem(COSName.COLORSPACE, COSName.DEVICERGB);
        return new PDImageXObject(new PDStream(stream), null);
    }

    static BufferedImage photo(int width, int height) {
        Random random = new Random(7);
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int r = clamp(x * 255 / width + random.nextInt(9) - 4);
                int g = clamp(y * 255 / height + random.nextInt(9) - 4);
                int b = clamp((x + y) * 127 / (width + height) + 64 + random.nextInt(9) - 4);
                image.setRGB(x, y, r << 16 | g << 8 | b);
            }
        }
        return image;
    }

    private static BufferedImage checks(int width, int height) {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                image.setRGB(x, y, ((x / 20 + y / 20) & 1) == 0 ? 0xFFFFFF : 0x2040A0);
            }
        }
        return image;
    }

    private static int clamp(int v) {
        return Math.max(0, Math.min(255, v));
    }
}

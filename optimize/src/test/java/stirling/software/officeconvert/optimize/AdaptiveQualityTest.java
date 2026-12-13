package stirling.software.officeconvert.optimize;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import javax.imageio.ImageIO;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.graphics.image.JPEGFactory;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AdaptiveQualityTest {

    private static final PdfOptimizer.Options AT_150_DPI_Q85 = PdfOptimizer.Options.defaults()
            .images(new PdfOptimizer.Images(150, 0.85f));

    @TempDir
    Path dir;

    @Test
    void smoothPhotoDropsQualityWithinDistortionBounds() throws Exception {
        BufferedImage image = smoothPhoto(480, 480);

        byte[] baseline = Downsample.jpeg(image, 0.85f);
        Downsample.QualityChoice choice = Downsample.chooseJpeg(image, 0.85f);

        assertTrue(choice.quality() < 0.85f, "quality " + choice.quality());
        assertTrue(choice.data().length < baseline.length * 0.8,
                choice.data().length + " >= 80% of " + baseline.length);
        assertTrue(choice.psnr() >= 36, "psnr " + choice.psnr());
        assertTrue(choice.meanAbsError() <= 3, "mae " + choice.meanAbsError());
        assertTrue(choice.badFraction() <= 0.01, "bad " + choice.badFraction());
        assertTrue(choice.edgeBadFraction() <= 0.05, "edgeBad " + choice.edgeBadFraction());
    }

    @Test
    void gradientDropsQualityWithinDistortionBounds() throws Exception {
        BufferedImage image = gradient(480, 480);

        byte[] baseline = Downsample.jpeg(image, 0.85f);
        Downsample.QualityChoice choice = Downsample.chooseJpeg(image, 0.85f);

        assertTrue(choice.quality() < 0.85f, "quality " + choice.quality());
        assertTrue(choice.data().length < baseline.length * 0.85,
                choice.data().length + " >= 85% of " + baseline.length);
        assertTrue(choice.psnr() >= 40, "psnr " + choice.psnr());
        assertTrue(choice.meanAbsError() <= 3, "mae " + choice.meanAbsError());
        assertTrue(choice.badFraction() <= 0.01, "bad " + choice.badFraction());
    }

    @Test
    void noisyPhotoKeepsTheRequestedQuality() throws Exception {
        BufferedImage image = noisyPhoto(480, 480);

        Downsample.QualityChoice choice = Downsample.chooseJpeg(image, 0.85f);

        assertEquals(0.85f, choice.quality(), 0.001f);
        assertArrayEquals(Downsample.jpeg(image, 0.85f), choice.data());
        assertTrue(choice.content().meanAbsDiff() > 12, "meanDiff " + choice.content().meanAbsDiff());
    }

    @Test
    void textShotKeepsTheRequestedQualityInTheJpegLadder() throws Exception {
        BufferedImage image = textShot(480, 480);

        Downsample.QualityChoice choice = Downsample.chooseJpeg(image, 0.85f);

        assertEquals(0.85f, choice.quality(), 0.001f);
        assertArrayEquals(Downsample.jpeg(image, 0.85f), choice.data());
        assertTrue(choice.content().sharpEdgeFraction() >= 0.02,
                "edges " + choice.content().sharpEdgeFraction());
    }

    @Test
    void flatGraphicsJpegChoiceStaysWithinDistortionBounds() throws Exception {
        BufferedImage image = flat(480, 480);

        Downsample.QualityChoice choice = Downsample.chooseJpeg(image, 0.85f);
        Downsample.Distortion measured = Downsample.distortion(image,
                ImageIO.read(new ByteArrayInputStream(choice.data())));

        assertTrue(measured.psnr() >= 36, "psnr " + measured.psnr());
        assertTrue(measured.badFraction() <= 0.02, "bad " + measured.badFraction());
    }

    @Test
    void smoothPhotoPdfIsAJpegSmallerThanTheFixedQuality() throws Exception {
        BufferedImage source = smoothPhoto(480, 480);
        Path in = pdf(doc -> draw(doc, LosslessFactory.createFromImage(doc, source), 288));

        Path out = optimize(in, AT_150_DPI_Q85);
        COSStream image = onlyImage(out, 0);

        assertEquals(480, image.getInt(COSName.WIDTH));
        assertTrue(filters(image).contains(COSName.DCT_DECODE), "filters " + filters(image));
        assertTrue(image.getLength() < Downsample.jpeg(source, 0.85f).length * 0.8,
                image.getLength() + " not below 80% of fixed-quality JPEG");
        Downsample.Distortion measured = Downsample.distortion(source, decodedImage(out, 0));
        assertTrue(measured.psnr() >= 36, "psnr " + measured.psnr());
        assertTrue(measured.badFraction() <= 0.01, "bad " + measured.badFraction());
    }

    @Test
    void gradientPdfIsAJpegSmallerThanTheFixedQuality() throws Exception {
        BufferedImage source = gradient(480, 480);
        Path in = pdf(doc -> draw(doc, JPEGFactory.createFromImage(doc, source, 0.9f), 288));

        Path out = optimize(in, AT_150_DPI_Q85);
        COSStream image = onlyImage(out, 0);

        assertTrue(filters(image).contains(COSName.DCT_DECODE), "filters " + filters(image));
        assertTrue(image.getLength() < Downsample.jpeg(source, 0.85f).length * 0.9,
                image.getLength() + " not below 90% of fixed-quality JPEG");
        Downsample.Distortion measured = Downsample.distortion(source, decodedImage(out, 0));
        assertTrue(measured.psnr() >= 40, "psnr " + measured.psnr());
    }

    @Test
    void screenshotTextResampledKeepsTheRequestedJpegQuality() throws Exception {
        BufferedImage source = textShot(480, 480);
        Path in = pdf(doc -> draw(doc, LosslessFactory.createFromImage(doc, source), 144));

        Path out = optimize(in, AT_150_DPI_Q85);
        COSStream image = onlyImage(out, 0);

        assertTrue(image.getInt(COSName.WIDTH) < 480 && image.getInt(COSName.WIDTH) >= 250,
                "width " + image.getInt(COSName.WIDTH));
        assertTrue(filters(image).contains(COSName.DCT_DECODE), "filters " + filters(image));
        BufferedImage resized = new BufferedImage(image.getInt(COSName.WIDTH),
                image.getInt(COSName.HEIGHT), BufferedImage.TYPE_INT_RGB);
        Graphics2D g = resized.createGraphics();
        g.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION,
                java.awt.RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.setRenderingHint(java.awt.RenderingHints.KEY_RENDERING,
                java.awt.RenderingHints.VALUE_RENDER_QUALITY);
        g.drawImage(source, 0, 0, resized.getWidth(), resized.getHeight(), null);
        g.dispose();
        Downsample.Distortion measured = Downsample.distortion(resized, decodedImage(out, 0));
        assertTrue(measured.psnr() >= 30, "psnr " + measured.psnr());
        assertEquals(0.85f, Downsample.chooseJpeg(source, 0.85f).quality(), 0.001f);
    }

    @Test
    void flatGraphicsStayLosslessAndExact() throws Exception {
        Path in = pdf(doc -> draw(doc, LosslessFactory.createFromImage(doc, flat(480, 480)), 288));

        Path out = optimize(in, AT_150_DPI_Q85);
        COSStream image = onlyImage(out, 0);

        assertEquals(480, image.getInt(COSName.WIDTH));
        assertEquals(List.of(COSName.FLATE_DECODE), filters(image), "filters " + filters(image));
        BufferedImage decoded = decodedImage(out, 0);
        int[] cols = {0x2040A0, 0xC03020, 0x2A9A4E, 0xE8A020, 0xFFFFFF, 0x303030};
        int i = 0;
        for (int by = 0; by < 4; by++) {
            for (int bx = 0; bx < 4; bx++) {
                int expected = cols[i++ % cols.length];
                int x = bx * 120 + 60;
                int y = by * 120 + 60;
                assertEquals(expected, decoded.getRGB(x, y) & 0xFFFFFF,
                        "block " + bx + "," + by);
            }
        }
    }

    @Test
    void theSynthTrioMatchesItsRecordedOutput() throws Exception {
        Path in = dir.resolve("trio-in.pdf");
        try (InputStream stream = getClass().getResourceAsStream("/synth/adaptive-quality/input.pdf")) {
            assertTrue(stream != null, "synth input missing");
            Files.copy(stream, in);
        }
        Path recorded = dir.resolve("trio-recorded.pdf");
        try (InputStream stream = getClass().getResourceAsStream("/synth/adaptive-quality/output.pdf")) {
            assertTrue(stream != null, "synth output missing");
            Files.copy(stream, recorded);
        }

        Path out = optimize(in, AT_150_DPI_Q85);

        assertTrue(Files.size(out) < Files.size(in), "trio output not smaller than its input");
        assertTrue(Files.size(recorded) < Files.size(in), "recorded output not smaller than its input");
        for (int page = 0; page < 4; page++) {
            assertEquals(onlyImage(recorded, page).getInt(COSName.WIDTH),
                    onlyImage(out, page).getInt(COSName.WIDTH), "width page " + page);
            assertEquals(filters(onlyImage(recorded, page)), filters(onlyImage(out, page)),
                    "filters page " + page);
            assertArrayEquals(pixels(decodedImage(recorded, page)), pixels(decodedImage(out, page)),
                    "pixels page " + page);
        }
    }

    private interface Builder {
        void build(PDDocument doc) throws Exception;
    }

    private Path pdf(Builder builder) throws Exception {
        Path in = dir.resolve("in.pdf");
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

    private static COSStream onlyImage(Path pdf, int pageIndex) throws Exception {
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            PDPage page = doc.getPage(pageIndex);
            for (COSName name : page.getResources().getXObjectNames()) {
                if (page.getResources().getXObject(name) instanceof PDImageXObject image) {
                    return image.getCOSObject();
                }
            }
        }
        throw new AssertionError("no image on page " + pageIndex);
    }

    private static BufferedImage decodedImage(Path pdf, int pageIndex) throws Exception {
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            PDPage page = doc.getPage(pageIndex);
            COSName name = page.getResources().getXObjectNames().iterator().next();
            return ((PDImageXObject) page.getResources().getXObject(name)).getImage();
        }
    }

    private static int[] pixels(BufferedImage image) {
        return image.getRGB(0, 0, image.getWidth(), image.getHeight(), null, 0, image.getWidth());
    }

    private static List<COSBase> filters(COSStream stream) {
        COSBase filter = stream.getDictionaryObject(COSName.FILTER);
        if (filter instanceof org.apache.pdfbox.cos.COSArray array) {
            List<COSBase> names = new ArrayList<>();
            array.forEach(names::add);
            return names;
        }
        return filter == null ? List.of() : List.of(filter);
    }

    private static void draw(PDDocument doc, PDImageXObject image, float sizePt) throws Exception {
        PDPage page = new PDPage(PDRectangle.A4);
        doc.addPage(page);
        try (PDPageContentStream content = new PDPageContentStream(doc, page)) {
            content.drawImage(image, 50, 50, sizePt, sizePt);
        }
    }

    private static int clamp(int v) {
        return Math.max(0, Math.min(255, v));
    }

    static BufferedImage smoothPhoto(int w, int h) {
        Random r = new Random(7);
        BufferedImage im = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                double fx = x / (double) w;
                double fy = y / (double) h;
                int rr = clamp((int) (128 + 90 * Math.sin(fx * 6.283 * 2 + fy * 3) + r.nextInt(7) - 3));
                int gg = clamp((int) (128 + 80 * Math.cos(fy * 6.283 * 2 - fx * 2) + r.nextInt(7) - 3));
                int bb = clamp((int) (140 + 70 * Math.sin((fx + fy) * 6.283) + r.nextInt(7) - 3));
                im.setRGB(x, y, rr << 16 | gg << 8 | bb);
            }
        }
        return im;
    }

    static BufferedImage gradient(int w, int h) {
        BufferedImage im = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                im.setRGB(x, y, (x * 255 / w) << 16 | (y * 255 / h) << 8 | ((x + y) * 127 / (w + h)));
            }
        }
        return im;
    }

    static BufferedImage noisyPhoto(int w, int h) {
        Random r = new Random(7);
        BufferedImage im = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int rr = clamp(x * 255 / w + r.nextInt(49) - 24);
                int gg = clamp(y * 255 / h + r.nextInt(49) - 24);
                int bb = clamp((x + y) * 127 / (w + h) + 64 + r.nextInt(49) - 24);
                im.setRGB(x, y, rr << 16 | gg << 8 | bb);
            }
        }
        return im;
    }

    static BufferedImage textShot(int w, int h) {
        BufferedImage im = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = im.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, w, h);
        g.setColor(new Color(0x2040A0));
        g.fillRect(0, 0, w, 40);
        g.setColor(Color.BLACK);
        g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 20));
        Random r = new Random(3);
        for (int y = 80; y < h; y += 30) {
            StringBuilder s = new StringBuilder();
            for (int i = 0; i < 55; i++) {
                s.append((char) ('a' + r.nextInt(26)));
            }
            g.drawString(s.toString(), 20, y);
        }
        g.dispose();
        return im;
    }

    static BufferedImage flat(int w, int h) {
        BufferedImage im = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = im.createGraphics();
        int[] cols = {0x2040A0, 0xC03020, 0x2A9A4E, 0xE8A020, 0xFFFFFF, 0x303030};
        int i = 0;
        for (int by = 0; by < 4; by++) {
            for (int bx = 0; bx < 4; bx++) {
                g.setColor(new Color(cols[i++ % cols.length]));
                g.fillRect(bx * w / 4, by * h / 4, w / 4, h / 4);
            }
        }
        g.setColor(Color.WHITE);
        g.fillRect(w / 4, h / 4, w / 2, 20);
        g.dispose();
        return im;
    }
}

package stirling.software.officeconvert.optimize;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageOutputStream;
import javax.imageio.stream.MemoryCacheImageOutputStream;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DownscaleQualityTest {

    private static final PdfOptimizer.Options AT_150_DPI = PdfOptimizer.Options.defaults()
            .images(new PdfOptimizer.Images(150, 0.7f));

    // Bounds are calibrated below from the Lanczos reference and the bilinear
    // round trip computed in each test, with a margin under the measured gap.
    private static final double MIN_PHOTO_PSNR = 48.0;

    private static final double MIN_PHOTO_GAIN_DB = -0.5;

    private static final double MIN_TEXT_PSNR = 27.0;

    private static final double MIN_TEXT_GAIN_DB = 0.8;

    @TempDir
    Path dir;

    @Test
    void photoDownscaleStaysCloseToALanczosReferenceAtTheSameBytes() throws Exception {
        BufferedImage source = photo(1200, 1200);
        Path in = pdf(doc -> draw(doc, LosslessFactory.createFromImage(doc, source), 144));
        Path out = optimize(in, PdfOptimizer.Options.defaults().images(new PdfOptimizer.Images(150, 1.0f)));

        COSStream stream = onlyImage(out, 0);
        BufferedImage decoded = decodedImage(out, 0);
        BufferedImage reference = referenceLanczos(source, decoded.getWidth(), decoded.getHeight());
        BufferedImage legacy = legacyJpegBack(source, decoded.getWidth(), decoded.getHeight(), 1.0f);

        assertTrue(Math.abs(decoded.getWidth() - 300) <= 5, "width " + decoded.getWidth());
        assertTrue(psnr(decoded, reference) >= MIN_PHOTO_PSNR,
                "photo psnr " + psnr(decoded, reference));
        assertTrue(psnr(decoded, reference) >= psnr(legacy, reference) + MIN_PHOTO_GAIN_DB,
                "photo " + psnr(decoded, reference) + " vs legacy " + psnr(legacy, reference));
        assertTrue(stream.getLength() <= jpegBytes(legacyBilinear(source, decoded.getWidth(),
                decoded.getHeight()), 1.0f).length * 1.10 + 64,
                "stream " + stream.getLength() + " vs legacy jpeg");
    }

    @Test
    void textDownscaleStaysCloseToALanczosReferenceAtTheSameBytes() throws Exception {
        byte[] sourceJpeg = jpegBytes(textImage(1200, 1200), 0.95f);
        BufferedImage scanned = decodeJpeg(sourceJpeg);
        Path in = pdf(doc -> draw(doc, jpegImage(doc, sourceJpeg, 1200, 1200), 144));
        Path out = optimize(in, AT_150_DPI);

        COSStream stream = onlyImage(out, 0);
        BufferedImage decoded = decodedImage(out, 0);
        BufferedImage reference = referenceLanczos(scanned, decoded.getWidth(), decoded.getHeight());
        BufferedImage legacy = legacyJpegBack(scanned, decoded.getWidth(), decoded.getHeight(), 0.7f);

        assertTrue(Math.abs(decoded.getWidth() - 300) <= 5, "width " + decoded.getWidth());
        assertTrue(psnr(decoded, reference) >= MIN_TEXT_PSNR,
                "text psnr " + psnr(decoded, reference));
        assertTrue(psnr(decoded, reference) >= psnr(legacy, reference) + MIN_TEXT_GAIN_DB,
                "text " + psnr(decoded, reference) + " vs legacy " + psnr(legacy, reference));
        assertTrue(stream.getLength() <= jpegBytes(legacyBilinear(scanned, decoded.getWidth(),
                decoded.getHeight()), 0.7f).length * 1.05 + 64,
                "stream " + stream.getLength() + " vs legacy jpeg");
    }

    @Test
    void synthTrioDownscalesWithinTheDistortionBound() throws Exception {
        Path in = resourcePdf();
        Path out = optimize(in, PdfOptimizer.Options.defaults().images(new PdfOptimizer.Images(150, 0.75f)));

        assertTrio(out);
        assertTrio(resourceOutput());
    }

    @Test
    void imageAtTheTargetResolutionKeepsEveryPixel() throws Exception {
        BufferedImage source = checks(300, 300);
        Path in = pdf(doc -> draw(doc, LosslessFactory.createFromImage(doc, source), 144));

        assertArrayEquals(pixels(source), pixels(decodedImage(optimize(in, AT_150_DPI), 0)));
    }

    @Test
    void imageWithoutImageSettingsKeepsEveryPixel() throws Exception {
        BufferedImage source = noise(600, 600);
        Path in = pdf(doc -> draw(doc, LosslessFactory.createFromImage(doc, source), 144));

        assertArrayEquals(pixels(source),
                pixels(decodedImage(optimize(in, PdfOptimizer.Options.defaults()), 0)));
    }

    private void assertTrio(Path pdf) throws Exception {
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            assertEquals(2, doc.getNumberOfPages());
        }
        for (int page = 0; page < 2; page++) {
            COSStream stream = onlyImage(pdf, page);
            BufferedImage decoded = decodedImage(pdf, page);
            BufferedImage source = decodedImage(resourceInput(), page);
            assertEquals(1200, source.getWidth(), "input page " + page);
            assertTrue(Math.abs(decoded.getWidth() - 300) <= 5,
                    "page " + page + " width " + decoded.getWidth());
            boolean photographic = filters(stream).contains(COSName.DCT_DECODE);
            assertTrue(page == 0 ? photographic
                    : photographic || filters(stream).contains(COSName.FLATE_DECODE),
                    "page " + page + " filters " + filters(stream));
            BufferedImage reference = referenceLanczos(source, decoded.getWidth(), decoded.getHeight());
            double bound = page == 0 ? 30.0 : MIN_TEXT_PSNR;
            assertTrue(psnr(decoded, reference) >= bound,
                    "page " + page + " psnr " + psnr(decoded, reference) + " < " + bound);
        }
    }

    private Path resourcePdf() throws Exception {
        Path copy = dir.resolve("synth-downscale-input.pdf");
        try (InputStream in = getClass().getResourceAsStream("/synth/downscale/input.pdf")) {
            assertNotNull(in, "synth/downscale/input.pdf missing");
            Files.copy(in, copy);
        }
        return copy;
    }

    private Path resourceInput() throws Exception {
        return Path.of(getClass().getResource("/synth/downscale/input.pdf").toURI());
    }

    private Path resourceOutput() throws Exception {
        return Path.of(getClass().getResource("/synth/downscale/output.pdf").toURI());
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
            for (COSName name : page.getResources().getXObjectNames()) {
                if (page.getResources().getXObject(name) instanceof PDImageXObject image) {
                    return image.getImage();
                }
            }
        }
        throw new AssertionError("no image on page " + pageIndex);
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

    private static PDImageXObject jpegImage(PDDocument doc, byte[] data, int width, int height) throws Exception {
        COSStream stream = doc.getDocument().createCOSStream();
        try (OutputStream out = stream.createRawOutputStream()) {
            out.write(data);
        }
        stream.setItem(COSName.TYPE, COSName.XOBJECT);
        stream.setItem(COSName.SUBTYPE, COSName.IMAGE);
        stream.setItem(COSName.FILTER, COSName.DCT_DECODE);
        stream.setInt(COSName.WIDTH, width);
        stream.setInt(COSName.HEIGHT, height);
        stream.setInt(COSName.BITS_PER_COMPONENT, 8);
        stream.setItem(COSName.COLORSPACE, COSName.DEVICERGB);
        return new PDImageXObject(new PDStream(stream), null);
    }

    private static int[] pixels(BufferedImage image) {
        return image.getRGB(0, 0, image.getWidth(), image.getHeight(), null, 0, image.getWidth());
    }

    private static double psnr(BufferedImage a, BufferedImage b) {
        assertEquals(b.getWidth(), a.getWidth());
        assertEquals(b.getHeight(), a.getHeight());
        int[] pa = pixels(a);
        int[] pb = pixels(b);
        double error = 0;
        for (int i = 0; i < pa.length; i++) {
            int dr = (pa[i] >> 16 & 0xFF) - (pb[i] >> 16 & 0xFF);
            int dg = (pa[i] >> 8 & 0xFF) - (pb[i] >> 8 & 0xFF);
            int db = (pa[i] & 0xFF) - (pb[i] & 0xFF);
            error += dr * dr + dg * dg + db * db;
        }
        double mse = error / (3.0 * pa.length);
        return mse == 0 ? 999 : 10 * Math.log10(255.0 * 255.0 / mse);
    }

    private static byte[] jpegBytes(BufferedImage image, float quality) throws Exception {
        BufferedImage rgb = image.getType() == BufferedImage.TYPE_INT_RGB ? image : toIntRgb(image);
        ImageWriter writer = ImageIO.getImageWritersByFormatName("jpeg").next();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ImageOutputStream out = new MemoryCacheImageOutputStream(bytes)) {
            ImageWriteParam param = writer.getDefaultWriteParam();
            param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            param.setCompressionQuality(quality);
            writer.setOutput(out);
            writer.write(null, new javax.imageio.IIOImage(rgb, null, null), param);
        } finally {
            writer.dispose();
        }
        return bytes.toByteArray();
    }

    private static BufferedImage decodeJpeg(byte[] data) throws Exception {
        return ImageIO.read(new ByteArrayInputStream(data));
    }

    private static BufferedImage legacyJpegBack(BufferedImage source, int width, int height, float quality)
            throws Exception {
        return decodeJpeg(jpegBytes(legacyBilinear(source, width, height), quality));
    }

    private static BufferedImage toIntRgb(BufferedImage source) {
        BufferedImage target = new BufferedImage(source.getWidth(), source.getHeight(),
                BufferedImage.TYPE_INT_RGB);
        Graphics2D g = target.createGraphics();
        try {
            g.drawImage(source, 0, 0, null);
        } finally {
            g.dispose();
        }
        return target;
    }

    private static BufferedImage drawBilinear(BufferedImage source, int width, int height) {
        BufferedImage target = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = target.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            g.drawImage(source, 0, 0, width, height, null);
        } finally {
            g.dispose();
        }
        return target;
    }

    private static BufferedImage legacyBilinear(BufferedImage source, int width, int height) {
        BufferedImage current = source.getType() == BufferedImage.TYPE_INT_RGB ? source : toIntRgb(source);
        int w = current.getWidth();
        int h = current.getHeight();
        while (w / 2 >= width && h / 2 >= height) {
            w /= 2;
            h /= 2;
            current = drawBilinear(current, w, h);
        }
        if (w != width || h != height || current.getType() != BufferedImage.TYPE_INT_RGB) {
            current = drawBilinear(current, width, height);
        }
        return current;
    }

    private record Taps(int[] starts, double[][] weights) {}

    private static BufferedImage referenceLanczos(BufferedImage source, int width, int height) {
        BufferedImage rgb = source.getType() == BufferedImage.TYPE_INT_RGB ? source : toIntRgb(source);
        Taps horizontal = taps(rgb.getWidth(), width);
        Taps vertical = taps(rgb.getHeight(), height);
        float[] wide = new float[width * rgb.getHeight() * 3];
        int[] row = new int[rgb.getWidth()];
        for (int y = 0; y < rgb.getHeight(); y++) {
            rgb.getRGB(0, y, rgb.getWidth(), 1, row, 0, rgb.getWidth());
            for (int x = 0; x < width; x++) {
                double r = 0;
                double g = 0;
                double b = 0;
                int start = horizontal.starts[x];
                double[] weights = horizontal.weights[x];
                for (int i = 0; i < weights.length; i++) {
                    int c = row[start + i];
                    double wgt = weights[i];
                    r += wgt * (c >> 16 & 0xFF);
                    g += wgt * (c >> 8 & 0xFF);
                    b += wgt * (c & 0xFF);
                }
                int at = (y * width + x) * 3;
                wide[at] = (float) r;
                wide[at + 1] = (float) g;
                wide[at + 2] = (float) b;
            }
        }
        BufferedImage target = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < height; y++) {
            int start = vertical.starts[y];
            double[] weights = vertical.weights[y];
            for (int x = 0; x < width; x++) {
                double r = 0;
                double g = 0;
                double b = 0;
                for (int i = 0; i < weights.length; i++) {
                    int at = ((start + i) * width + x) * 3;
                    double wgt = weights[i];
                    r += wgt * wide[at];
                    g += wgt * wide[at + 1];
                    b += wgt * wide[at + 2];
                }
                target.setRGB(x, y, clamp(r) << 16 | clamp(g) << 8 | clamp(b));
            }
        }
        return target;
    }

    private static int clamp(double value) {
        return Math.max(0, Math.min(255, (int) Math.round(value)));
    }

    private static Taps taps(int source, int destination) {
        double scale = (double) source / destination;
        double stretch = Math.max(1.0, scale);
        double support = 3 * stretch;
        int[] starts = new int[destination];
        double[][] weights = new double[destination][];
        for (int i = 0; i < destination; i++) {
            double centre = (i + 0.5) * scale - 0.5;
            int lo = Math.max(0, (int) Math.ceil(centre - support));
            int hi = Math.min(source - 1, (int) Math.floor(centre + support));
            double[] tap = new double[hi - lo + 1];
            double total = 0;
            for (int j = lo; j <= hi; j++) {
                double x = (j - centre) / stretch;
                double value = Math.abs(x) < 3 ? sinc(x) * sinc(x / 3) : 0;
                if (x == 0) {
                    value = 1;
                }
                tap[j - lo] = value;
                total += value;
            }
            for (int j = 0; j < tap.length; j++) {
                tap[j] /= total;
            }
            starts[i] = lo;
            weights[i] = tap;
        }
        return new Taps(starts, weights);
    }

    private static double sinc(double x) {
        return x == 0 ? 1 : Math.sin(Math.PI * x) / (Math.PI * x);
    }

    private static BufferedImage photo(int width, int height) {
        Random random = new Random(7);
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int r = clampInt(x * 255 / width + random.nextInt(9) - 4);
                int g = clampInt(y * 255 / height + random.nextInt(9) - 4);
                int b = clampInt((x + y) * 127 / (width + height) + 64 + random.nextInt(9) - 4);
                image.setRGB(x, y, r << 16 | g << 8 | b);
            }
        }
        return image;
    }

    private static BufferedImage textImage(int width, int height) {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        try {
            g.setColor(Color.WHITE);
            g.fillRect(0, 0, width, height);
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g.setColor(new Color(200, 40, 40));
            g.fillRect(40, 40, 460, 160);
            g.setColor(new Color(30, 90, 200));
            g.fillOval(700, 80, 300, 260);
            g.setColor(Color.BLACK);
            g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 28));
            for (int y = 420; y < height - 200; y += 42) {
                g.drawString("The quick brown fox jumps over 12345", 40, y);
            }
            g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 64));
            g.drawString("Large Headline 0123456789", 40, height - 120);
        } finally {
            g.dispose();
        }
        return image;
    }

    private static BufferedImage noise(int width, int height) {
        Random random = new Random(7);
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                image.setRGB(x, y, random.nextInt(0xFFFFFF));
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

    private static int clampInt(int value) {
        return Math.max(0, Math.min(255, value));
    }
}

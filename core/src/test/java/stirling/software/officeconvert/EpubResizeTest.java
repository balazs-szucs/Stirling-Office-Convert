package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import javax.imageio.ImageIO;

import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.graphics.PDXObject;
import org.apache.pdfbox.pdmodel.graphics.image.JPEGFactory;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** EPUB pictures far above their display extent are shrunk to ~2x display pixels; office lanes are untouched. */
class EpubResizeTest {

    // 360x270 pt displayed JPEG: at 96 dpi that is 480x360 px, so the 2x cap is 960x720
    private static final int JPEG_W = 3600;
    private static final int JPEG_H = 2700;
    private static final int DISPLAY_W = 480;
    private static final int DISPLAY_H = 360;

    @TempDir static Path dir;

    static Path pdf;
    static Map<String, byte[]> epub;
    static Map<String, byte[]> losslessEpub;
    static Map<String, byte[]> docx;
    static byte[] embeddedJpeg;
    static BufferedImage embeddedImage;

    record Img(String name, byte[] bytes, BufferedImage image) {}

    static BufferedImage photo(int w, int h, long seed) {
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Random r = new Random(seed);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int red = Math.min(255, x * 200 / w + r.nextInt(56));
                int green = Math.min(255, y * 200 / h + r.nextInt(56));
                int blue = Math.min(255, (x + y) * 100 / (w + h) + 100 + r.nextInt(56));
                img.setRGB(x, y, red << 16 | green << 8 | blue);
            }
        }
        return img;
    }

    static void writePdf(Path out) throws IOException {
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.LETTER);
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.beginText();
                cs.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD), 20);
                cs.newLineAtOffset(72, 720);
                cs.showText("Huge scan");
                cs.endText();
                cs.drawImage(JPEGFactory.createFromImage(doc, photo(JPEG_W, JPEG_H, 11), 0.92f), 72, 400, 360, 270);
                cs.drawImage(LosslessFactory.createFromImage(doc, photo(2400, 1800, 22)), 72, 250, 144, 108);
                cs.drawImage(LosslessFactory.createFromImage(doc, photo(120, 80, 33)), 300, 250, 180, 120);
            }
            doc.getDocumentInformation().setTitle("Huge Scan");
            doc.save(out.toFile());
        }
    }

    @BeforeAll
    static void convert() throws IOException {
        pdf = dir.resolve("scan.pdf");
        writePdf(pdf);
        try (PDDocument doc = org.apache.pdfbox.Loader.loadPDF(pdf.toFile())) {
            for (COSName name : doc.getPage(0).getResources().getXObjectNames()) {
                PDXObject x = doc.getPage(0).getResources().getXObject(name);
                if (x instanceof PDImageXObject im && "jpg".equals(im.getSuffix())) {
                    try (InputStream in = im.getStream().createInputStream(
                            java.util.List.of(COSName.DCT_DECODE.getName()))) {
                        embeddedJpeg = in.readAllBytes();
                    }
                }
            }
        }
        assertNotNull(embeddedJpeg, "embedded JPEG");
        embeddedImage = ImageIO.read(new ByteArrayInputStream(embeddedJpeg));
        assertEquals(JPEG_W, embeddedImage.getWidth());

        Path epubPath = dir.resolve("scan.epub");
        OfficeConvert.convert(pdf, epubPath);
        epub = parts(epubPath);

        Path losslessPath = dir.resolve("scan-lossless.epub");
        OfficeConvert.convert(pdf, losslessPath, OfficeConvert.Settings.defaults().pictures(Pictures.LOSSLESS));
        losslessEpub = parts(losslessPath);

        Path docxPath = dir.resolve("scan.docx");
        OfficeConvert.convert(pdf, docxPath);
        docx = parts(docxPath);
    }

    static Map<String, byte[]> parts(Path file) throws IOException {
        Map<String, byte[]> out = new LinkedHashMap<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(Files.readAllBytes(file)))) {
            for (ZipEntry e; (e = zip.getNextEntry()) != null; ) {
                out.put(e.getName(), zip.readAllBytes());
            }
        }
        return out;
    }

    static List<Img> images(Map<String, byte[]> parts) throws IOException {
        List<Img> out = new ArrayList<>();
        for (Map.Entry<String, byte[]> e : parts.entrySet()) {
            String n = e.getKey();
            if (n.contains("cover") || !(n.endsWith(".jpg") || n.endsWith(".jpeg") || n.endsWith(".png"))) {
                continue;
            }
            BufferedImage img = ImageIO.read(new ByteArrayInputStream(e.getValue()));
            if (img != null) {
                out.add(new Img(n, e.getValue(), img));
            }
        }
        return out;
    }

    static Img find(List<Img> imgs, int w, int h) {
        return imgs.stream().filter(i -> i.image().getWidth() == w && i.image().getHeight() == h)
                .findFirst().orElse(null);
    }

    @Test
    void hugeJpegIsDownscaledToDisplayExtentWithSizeWin() throws IOException {
        List<Img> imgs = images(epub);
        Img big = find(imgs, 960, 720);
        assertNotNull(big, "360pt wide image capped at 960x720: " + imgs);
        assertTrue(imgs.stream().allMatch(i -> i.image().getWidth() <= 960), imgs.toString());
        System.out.println("epub jpeg bytes=" + big.bytes().length + " embedded=" + embeddedJpeg.length);
        assertTrue(big.bytes().length * 4L < embeddedJpeg.length,
                big.bytes().length + " vs embedded " + embeddedJpeg.length);
    }

    @Test
    void rendersMatchAtDisplaySize() throws IOException {
        Img big = find(images(epub), 960, 720);
        assertNotNull(big);
        BufferedImage want = renderAtDisplaySize(embeddedImage, DISPLAY_W, DISPLAY_H);
        BufferedImage got = renderAtDisplaySize(big.image(), DISPLAY_W, DISPLAY_H);
        double mae = mae(want, got);
        System.out.println("display-size MAE=" + mae);
        assertTrue(mae < 6.0, "MAE " + mae);
    }

    @Test
    void smallImageIsUnchanged() throws IOException {
        Img small = find(images(epub), 120, 80);
        assertNotNull(small, "120x80 displayed at 180x120pt stays: " + images(epub));
    }

    @Test
    void losslessEpubStillDownscalesHugePng() throws IOException {
        List<Img> imgs = images(losslessEpub);
        // 144x108 pt at 2x96 dpi is 384x288; the 2400x1800 source must not survive whole
        assertNotNull(find(imgs, 384, 288), "lossless png downscaled: " + imgs);
        assertTrue(imgs.stream().allMatch(i -> i.image().getWidth() <= 960), imgs.toString());
        long total = losslessEpub.values().stream().mapToLong(b -> b.length).sum();
        System.out.println("lossless epub parts bytes=" + total);
        assertTrue(total < 8_000_000L, "lossless epub parts bytes=" + total);
    }

    @Test
    void docxLaneKeepsFullResolution() throws IOException {
        assertNotNull(find(images(docx), JPEG_W, JPEG_H), "docx media: " + images(docx));
    }

    @Test
    void trioInputAndOutputShowTheShrink() throws IOException {
        byte[] input = resource("/synth/epub-resize/input.pdf");
        assertNotNull(input, "trio input.pdf on classpath");
        Path in = dir.resolve("trio-input.pdf");
        Files.write(in, input);
        Path out = dir.resolve("trio-output.epub");
        OfficeConvert.convert(in, out);
        List<Img> imgs = images(parts(out));
        assertNotNull(find(imgs, 960, 720), "converted trio: " + imgs);
        assertTrue(imgs.stream().allMatch(i -> i.image().getWidth() <= 960), imgs.toString());

        byte[] expected = resource("/synth/epub-resize/output.epub");
        assertNotNull(expected, "trio output.epub on classpath");
        Map<String, byte[]> trio = new LinkedHashMap<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(expected))) {
            for (ZipEntry e; (e = zip.getNextEntry()) != null; ) {
                trio.put(e.getName(), zip.readAllBytes());
            }
        }
        assertEquals("application/epub+zip",
                new String(trio.get("mimetype"), StandardCharsets.US_ASCII));
        assertNotNull(find(images(trio), 960, 720), "trio output.epub image");
        assertNotNull(resource("/synth/epub-resize/README.txt"), "trio README");
    }

    private static byte[] resource(String name) throws IOException {
        try (InputStream in = EpubResizeTest.class.getResourceAsStream(name)) {
            return in == null ? null : in.readAllBytes();
        }
    }

    /** A renderer at display dpi averages by halving, like the production scaler. */
    static BufferedImage renderAtDisplaySize(BufferedImage src, int w, int h) {
        BufferedImage cur = src;
        while (cur.getWidth() > w || cur.getHeight() > h) {
            int nw = cur.getWidth() > w ? Math.max(w, cur.getWidth() / 2) : cur.getWidth();
            int nh = cur.getHeight() > h ? Math.max(h, cur.getHeight() / 2) : cur.getHeight();
            if (nw == cur.getWidth() && nh == cur.getHeight()) {
                break;
            }
            cur = scale(cur, nw, nh);
        }
        return cur.getWidth() == w && cur.getHeight() == h ? cur : scale(cur, w, h);
    }

    static BufferedImage scale(BufferedImage src, int w, int h) {
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = out.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            g.drawImage(src, 0, 0, w, h, null);
        } finally {
            g.dispose();
        }
        return out;
    }

    static double mae(BufferedImage a, BufferedImage b) {
        long sum = 0;
        for (int y = 0; y < a.getHeight(); y++) {
            for (int x = 0; x < a.getWidth(); x++) {
                int p = a.getRGB(x, y);
                int q = b.getRGB(x, y);
                sum += Math.abs(((p >> 16) & 0xFF) - ((q >> 16) & 0xFF));
                sum += Math.abs(((p >> 8) & 0xFF) - ((q >> 8) & 0xFF));
                sum += Math.abs((p & 0xFF) - (q & 0xFF));
            }
        }
        return (double) sum / ((double) a.getWidth() * a.getHeight() * 3);
    }
}

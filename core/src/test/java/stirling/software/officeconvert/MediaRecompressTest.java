package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import javax.imageio.ImageIO;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.graphics.image.JPEGFactory;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * A huge source JPEG drawn small must not be embedded at its original size in COMPACT
 * office output: it is thinned to the display size (220 dpi embed target, at most twice
 * that) and recompressed, while LOSSLESS keeps every pixel. The synth trio under
 * {@code synth/media-recompress} is a 2400x1800 JPEG shown at 2 x 1.5 inches.
 */
class MediaRecompressTest {

    private static final int SOURCE_W = 2400;
    private static final int SOURCE_H = 1800;
    private static final int DISPLAY_W_PX = 288; // 2 inches rendered at 144 dpi
    private static final int DISPLAY_H_PX = 216;
    private static final int CAP_W = 880; // 2 inches x 220 dpi x 2

    @TempDir Path dir;

    record Media(String name, byte[] bytes, BufferedImage image) {
        int width() {
            return image.getWidth();
        }
    }

    @Test
    void oversizedJpegIsThinnedAndRecompressedInDocx() throws IOException {
        Path input = trio("input.pdf");
        BufferedImage reference = sourceImage(input);

        Media golden = singleMedia(trio("output.docx"), "word/media/");
        assertBounded(golden, reference);

        Path fresh = dir.resolve("fresh.docx");
        OfficeConvert.convert(input, fresh, OfficeConvert.Settings.defaults());
        Media media = singleMedia(fresh, "word/media/");
        assertBounded(media, reference);
        assertEquals(golden.width(), media.width(), "fresh conversion matches the trio golden");
        assertEquals(golden.image().getHeight(), media.image().getHeight());
        assertTrue(media.name().endsWith(".jpeg"), media.name() + " is recompressed as JPEG");

        assertTrue(documentExtentInches(fresh).equals("2.0x1.5"),
                "document.xml extent is the 2 x 1.5 inch display size: " + documentExtentInches(fresh));
    }

    @Test
    void losslessKeepsTheSourcePixels() throws IOException {
        Path fresh = dir.resolve("lossless.docx");
        OfficeConvert.convert(trio("input.pdf"), fresh,
                OfficeConvert.Settings.defaults().pictures(Pictures.LOSSLESS));
        Media media = singleMedia(fresh, "word/media/");
        assertEquals(SOURCE_W, media.width());
        assertEquals(SOURCE_H, media.image().getHeight());
        assertTrue(media.bytes().length > 200_000, "lossless embeds the full source JPEG");
    }

    @Test
    void oversizedJpegIsBoundedInSlidesOdtAndEpubToo() throws IOException {
        for (String format : List.of("pptx", "odt", "epub")) {
            Path out = dir.resolve("fresh." + format);
            OfficeConvert.convert(trio("input.pdf"), out, OfficeConvert.Settings.defaults());
            List<Media> media = media(out).stream()
                    .filter(m -> !m.name().contains("cover"))
                    .toList();
            assertTrue(media.stream().anyMatch(m -> m.width() == 480),
                    format + ": thinned to 480 px: " + media.stream().map(Media::name).toList());
            for (Media m : media) {
                assertTrue(m.width() <= CAP_W,
                        format + " " + m.name() + " is " + m.width() + " px, over the display cap");
            }
        }
    }

    @Test
    void aJpegAlreadyWithinTheCapIsCopiedUnchanged() throws IOException {
        Path pdf = dir.resolve("small.pdf");
        BufferedImage small = gradient(200, 150);
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.LETTER);
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.drawImage(JPEGFactory.createFromImage(doc, small, 0.92f), 72, 500, 144, 108);
            }
            doc.save(pdf.toFile());
        }
        Path out = dir.resolve("small.docx");
        OfficeConvert.convert(pdf, out, OfficeConvert.Settings.defaults());
        Media media = singleMedia(out, "word/media/");
        assertEquals(200, media.width(), "a JPEG below the needed side keeps its own pixels");
        assertEquals(150, media.image().getHeight());
    }

    private void assertBounded(Media media, BufferedImage reference) {
        assertTrue(media.width() < SOURCE_W, "thinned below the 2400 px source: " + media.width());
        assertTrue(media.width() >= 440,
                "not thinned below the 220 dpi needed side for 2 inches: " + media.width());
        assertTrue(media.width() <= CAP_W, "at most twice the needed side: " + media.width());
        assertTrue(media.bytes().length < 60_000,
                "recompressed well below the ~218 KB source JPEG: " + media.bytes().length);
        double rms = rmsError(scaled(reference, DISPLAY_W_PX, DISPLAY_H_PX),
                scaled(media.image(), DISPLAY_W_PX, DISPLAY_H_PX));
        assertTrue(rms < 4.0, "visually identical at display size, RMS " + rms);
    }

    private static Path trio(String name) throws IOException {
        var url = MediaRecompressTest.class.getResource("/synth/media-recompress/" + name);
        assertNotNull(url, "trio resource " + name);
        try {
            return Path.of(url.toURI());
        } catch (java.net.URISyntaxException e) {
            throw new IOException(e);
        }
    }

    private static BufferedImage sourceImage(Path pdf) throws IOException {
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            PDResources resources = doc.getPage(0).getResources();
            for (COSName name : resources.getXObjectNames()) {
                if (resources.getXObject(name) instanceof PDImageXObject image) {
                    return image.getImage();
                }
            }
        }
        throw new AssertionError("no image in " + pdf);
    }

    private static Media singleMedia(Path file, String folder) throws IOException {
        List<Media> media = media(file).stream()
                .filter(m -> m.name().startsWith(folder))
                .toList();
        assertEquals(1, media.size(), file + " media: " + media.stream().map(Media::name).toList());
        return media.getFirst();
    }

    private static List<Media> media(Path file) throws IOException {
        List<Media> out = new ArrayList<>();
        try (ZipFile zip = new ZipFile(file.toFile())) {
            for (ZipEntry entry : Collections.list(zip.entries())) {
                String lower = entry.getName().toLowerCase(Locale.ROOT);
                if (entry.isDirectory() || !(lower.endsWith(".jpg") || lower.endsWith(".jpeg")
                        || lower.endsWith(".png"))) {
                    continue;
                }
                byte[] bytes = zip.getInputStream(entry).readAllBytes();
                BufferedImage image = ImageIO.read(new ByteArrayInputStream(bytes));
                if (image != null) {
                    out.add(new Media(entry.getName(), bytes, image));
                }
            }
        }
        return out;
    }

    private static String documentExtentInches(Path docx) throws IOException {
        try (ZipFile zip = new ZipFile(docx.toFile())) {
            ZipEntry entry = zip.getEntry("word/document.xml");
            String xml = new String(zip.getInputStream(entry).readAllBytes(), StandardCharsets.UTF_8);
            var matcher = java.util.regex.Pattern.compile("wp:extent cx=\"(\\d+)\" cy=\"(\\d+)\"")
                    .matcher(xml);
            if (matcher.find()) {
                double cx = Long.parseLong(matcher.group(1)) / 914400.0;
                double cy = Long.parseLong(matcher.group(2)) / 914400.0;
                return cx + "x" + cy;
            }
        }
        return "";
    }

    private static BufferedImage scaled(BufferedImage src, int w, int h) {
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = out.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, w, h);
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.drawImage(src, 0, 0, w, h, null);
        g.dispose();
        return out;
    }

    private static double rmsError(BufferedImage a, BufferedImage b) {
        double sum = 0;
        for (int y = 0; y < a.getHeight(); y++) {
            for (int x = 0; x < a.getWidth(); x++) {
                int p = a.getRGB(x, y);
                int q = b.getRGB(x, y);
                for (int shift = 0; shift <= 16; shift += 8) {
                    int d = (p >> shift & 0xff) - (q >> shift & 0xff);
                    sum += (double) d * d;
                }
            }
        }
        return Math.sqrt(sum / (a.getWidth() * a.getHeight() * 3.0));
    }

    private static BufferedImage gradient(int w, int h) {
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int r = 80 + 120 * x / w;
                int g = 70 + 110 * y / h;
                int b = 160;
                img.setRGB(x, y, (r << 16) | (g << 8) | b);
            }
        }
        return img;
    }
}

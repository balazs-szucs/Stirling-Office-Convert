package stirling.software.officeconvert.html;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.graphics.image.JPEGFactory;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.OfficeConvert;

/**
 * Synthetic PDF to MOBI/KF8 (AZW3) image-sizing tests. A picture drawn far smaller than its
 * pixel size is embedded at its display size (points at 300 ppi, the densest Kindle screens,
 * capped at 2560 px) instead of at full resolution; pictures near their display size keep
 * their original bytes. The trio fixture is a checked-in PDF with a 4000x3000 photograph
 * drawn at 360x270 pt and the MOBI produced from it.
 */
class MobiImagesSynthTest {

    @TempDir Path dir;

    // 360x270 pt shown at 300 ppi is 1500x1125 px; the 4000x3000 source is far larger.
    private static final int DISPLAY_W = 1500, DISPLAY_H = 1125;

    @Test
    void oversizedPictureIsEmbeddedAtItsDisplaySize() throws Exception {
        BufferedImage source = photo(4000, 3000);
        Path pdf = synthPdf(dir.resolve("big.pdf"), source, true, 360, 270);
        Path azw3 = dir.resolve("big.azw3");
        OfficeConvert.convert(pdf, azw3);
        List<byte[]> records = records(azw3);
        byte[] picture = resource(records, 0);
        BufferedImage embedded = decode(picture);
        assertNotNull(embedded);
        assertEquals(DISPLAY_W, embedded.getWidth());
        assertEquals(DISPLAY_H, embedded.getHeight());
        assertTrue(picture.length < 160_000, "scaled picture bytes: " + picture.length);
        assertTrue(Files.size(azw3) < Files.size(pdf),
                "book shrank: " + Files.size(azw3) + " vs pdf " + Files.size(pdf));
        // Pixel identity at display size: scaling the embedded picture down to the size it is
        // shown at matches scaling the full-resolution source to the same size.
        BufferedImage shownEmbedded = scale(embedded, 360, 270);
        BufferedImage shownSource = scale(decodeJpegSource(pdf), 360, 270);
        double error = meanAbsDiff(shownEmbedded, shownSource);
        assertTrue(error < 5.0, "mean abs pixel error at display size: " + error);
    }

    @Test
    void pictureNearItsDisplaySizeKeepsItsPixels() throws Exception {
        // 1600 px shown at 1500 px: not far larger, so it is embedded verbatim, not re-encoded.
        Path pdf = synthPdf(dir.resolve("near.pdf"), photo(1600, 1200), true, 360, 270);
        Path azw3 = dir.resolve("near.azw3");
        OfficeConvert.convert(pdf, azw3);
        BufferedImage embedded = decode(resource(records(azw3), 0));
        assertNotNull(embedded);
        assertEquals(1600, embedded.getWidth());
        assertEquals(1200, embedded.getHeight());
    }

    @Test
    void smallPictureIsEmbeddedVerbatim() throws Exception {
        BufferedImage img = new BufferedImage(120, 80, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(Color.ORANGE);
        g.fillRect(0, 0, 120, 80);
        g.dispose();
        Path pdf = synthPdf(dir.resolve("small.pdf"), img, false, 180, 120);
        Path azw3 = dir.resolve("small.azw3");
        OfficeConvert.convert(pdf, azw3);
        byte[] picture = resource(records(azw3), 0);
        assertEquals(0x89, picture[0] & 0xFF, "PNG signature");
        BufferedImage embedded = decode(picture);
        assertNotNull(embedded);
        assertEquals(120, embedded.getWidth());
        assertEquals(80, embedded.getHeight());
    }

    @Test
    void trioFixtureRecordsMatchTheCheckedInMobi() throws Exception {
        byte[] expectedPdf;
        byte[] expectedMobi;
        try (InputStream in = getClass().getResourceAsStream("/synth/mobi-images/input.pdf")) {
            assertNotNull(in);
            expectedPdf = in.readAllBytes();
        }
        try (InputStream in = getClass().getResourceAsStream("/synth/mobi-images/output.mobi")) {
            assertNotNull(in);
            expectedMobi = in.readAllBytes();
        }
        Path pdf = dir.resolve("input.pdf");
        Files.write(pdf, expectedPdf);
        Path azw3 = dir.resolve("output.azw3");
        OfficeConvert.convert(pdf, azw3);
        List<byte[]> actual = records(azw3);
        List<byte[]> wanted = records(expectedMobi);
        assertEquals(wanted.size(), actual.size());
        for (int i = 0; i < wanted.size(); i++) {
            assertArrayEquals(wanted.get(i), actual.get(i), "record " + i);
        }
        // The checked-in book holds the photograph at display size, not at 4000x3000.
        BufferedImage picture = decode(resource(wanted, 0));
        assertNotNull(picture);
        assertEquals(DISPLAY_W, picture.getWidth());
        assertEquals(DISPLAY_H, picture.getHeight());
        assertTrue(expectedMobi.length < expectedPdf.length,
                "mobi " + expectedMobi.length + " vs pdf " + expectedPdf.length);
    }

    // -- synthetic PDF construction --

    static BufferedImage photo(int w, int h) {
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        int[] px = ((DataBufferInt) img.getRaster().getDataBuffer()).getData();
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int r = x * 255 / w;
                int g = y * 255 / h;
                int b = (x / 200 + y / 200) % 2 == 0 ? 180 : 60;
                px[y * w + x] = r << 16 | g << 8 | b;
            }
        }
        return img;
    }

    static Path synthPdf(Path pdf, BufferedImage img, boolean jpeg, float drawW, float drawH)
            throws IOException {
        try (PDDocument doc = new PDDocument()) {
            PDImageXObject picture = jpeg ? JPEGFactory.createFromImage(doc, img, 0.9f)
                    : LosslessFactory.createFromImage(doc, img);
            PDPage page = new PDPage(PDRectangle.LETTER);
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.beginText();
                cs.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD), 24);
                cs.newLineAtOffset(72, 700);
                cs.showText("Oversized Photo Chapter");
                cs.endText();
                cs.drawImage(picture, 72, 380, drawW, drawH);
                cs.beginText();
                cs.setFont(new PDType1Font(Standard14Fonts.FontName.TIMES_ROMAN), 12);
                cs.newLineAtOffset(72, 340);
                cs.showText("The photograph above was drawn at " + (int) drawW + " by " + (int) drawH
                        + " points.");
                cs.endText();
            }
            doc.getDocumentInformation().setTitle("Oversized Photo Book");
            doc.getDocumentInformation().setAuthor("Probe");
            doc.save(pdf.toFile());
        }
        return pdf;
    }

    private static BufferedImage decodeJpegSource(Path pdf) throws IOException {
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            for (var resource : doc.getPage(0).getResources().getXObjectNames()) {
                var x = doc.getPage(0).getResources().getXObject(resource);
                if (x instanceof PDImageXObject image) {
                    return image.getImage();
                }
            }
        }
        throw new IOException("no image in the synthetic PDF");
    }

    // -- MOBI record parsing (mirrors PdfToAzw3Test) --

    private static List<byte[]> records(Path azw3) throws IOException {
        return records(Files.readAllBytes(azw3));
    }

    private static List<byte[]> records(byte[] book) {
        List<byte[]> out = new ArrayList<>();
        int n = u16(book, 76);
        for (int i = 0; i < n; i++) {
            int from = (int) u32(book, 78 + 8 * i);
            int to = i + 1 < n ? (int) u32(book, 78 + 8 * (i + 1)) : book.length;
            byte[] r = new byte[to - from];
            System.arraycopy(book, from, r, 0, r.length);
            out.add(r);
        }
        return out;
    }

    private static byte[] resource(List<byte[]> records, int index) {
        byte[] r0 = records.get(0);
        int firstResource = (int) u32(r0, 108);
        return records.get(firstResource + index);
    }

    private static BufferedImage decode(byte[] bytes) throws IOException {
        // Memory-cached streams keep document bytes out of ImageIO's temp-file cache; read closes its input
        return ImageIO.read(new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes)));
    }

    private static BufferedImage scale(BufferedImage img, int w, int h) {
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = out.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        g.drawImage(img, 0, 0, w, h, null);
        g.dispose();
        return out;
    }

    private static double meanAbsDiff(BufferedImage a, BufferedImage b) {
        int w = a.getWidth(), h = a.getHeight();
        assertEquals(w, b.getWidth());
        assertEquals(h, b.getHeight());
        long total = 0;
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int p = a.getRGB(x, y), q = b.getRGB(x, y);
                total += Math.abs(((p >> 16) & 0xFF) - ((q >> 16) & 0xFF));
                total += Math.abs(((p >> 8) & 0xFF) - ((q >> 8) & 0xFF));
                total += Math.abs((p & 0xFF) - (q & 0xFF));
            }
        }
        return (double) total / (3.0 * w * h);
    }

    private static int u16(byte[] b, int i) {
        return (b[i] & 0xFF) << 8 | (b[i + 1] & 0xFF);
    }

    private static long u32(byte[] b, int i) {
        return (long) (b[i] & 0xFF) << 24 | (b[i + 1] & 0xFF) << 16 | (b[i + 2] & 0xFF) << 8 | (b[i + 3] & 0xFF);
    }
}

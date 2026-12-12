package stirling.software.officeconvert.topdf;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import javax.imageio.ImageIO;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** An EPUB photo stored sideways with an EXIF orientation tag must be drawn the way a browser
 * draws it: turned, with the turned aspect ratio. */
class EpubExifOrientationTest {

    @TempDir
    Path dir;

    // Stored quadrants 400x200: TL red, TR green, BL blue, BR yellow
    private static byte[] jpeg(int orientation) throws IOException {
        BufferedImage img = new BufferedImage(400, 200, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(Color.RED);
        g.fillRect(0, 0, 200, 100);
        g.setColor(Color.GREEN);
        g.fillRect(200, 0, 200, 100);
        g.setColor(Color.BLUE);
        g.fillRect(0, 100, 200, 100);
        g.setColor(Color.YELLOW);
        g.fillRect(200, 100, 200, 100);
        g.dispose();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, "jpeg", out);
        byte[] plain = out.toByteArray();
        byte[] payload = new byte[32];
        byte[] head = {'E', 'x', 'i', 'f', 0, 0, 'I', 'I', 42, 0, 8, 0, 0, 0, 1, 0, 0x12, 0x01, 3, 0, 1, 0, 0, 0};
        System.arraycopy(head, 0, payload, 0, head.length);
        payload[24] = (byte) orientation;
        byte[] segment = new byte[4 + payload.length];
        segment[0] = (byte) 0xFF;
        segment[1] = (byte) 0xE1;
        segment[2] = (byte) ((payload.length + 2) >> 8);
        segment[3] = (byte) (payload.length + 2);
        System.arraycopy(payload, 0, segment, 4, payload.length);
        byte[] withExif = new byte[segment.length + plain.length];
        System.arraycopy(plain, 0, withExif, 0, 2);
        System.arraycopy(segment, 0, withExif, 2, segment.length);
        System.arraycopy(plain, 2, withExif, 2 + segment.length, plain.length - 2);
        return withExif;
    }

    private static byte[] utf8(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    private Path epub(int orientation) throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put("META-INF/container.xml", utf8("<?xml version=\"1.0\"?><container version=\"1.0\" "
                + "xmlns=\"urn:oasis:names:tc:opendocument:xmlns:container\"><rootfiles>"
                + "<rootfile full-path=\"OEBPS/content.opf\" media-type=\"application/oebps-package+xml\"/>"
                + "</rootfiles></container>"));
        entries.put("OEBPS/content.opf", utf8("<?xml version=\"1.0\"?><package xmlns=\"http://www.idpf.org/2007/opf\" "
                + "version=\"3.0\"><metadata xmlns:dc=\"http://purl.org/dc/elements/1.1/\"><dc:title>T</dc:title>"
                + "</metadata><manifest>"
                + "<item id=\"c\" href=\"text/one.xhtml\" media-type=\"application/xhtml+xml\"/>"
                + "<item id=\"i1\" href=\"images/photo.jpg\" media-type=\"image/jpeg\"/>"
                + "</manifest><spine><itemref idref=\"c\"/></spine></package>"));
        String chapter = "<?xml version='1.0' encoding='utf-8'?>\n<!DOCTYPE html>\n"
                + "<html xmlns=\"http://www.w3.org/1999/xhtml\"><head><title>t</title></head><body>"
                + "<p>Photo</p><p><img src=\"../images/photo.jpg\" style=\"width:200px\" alt=\"\"/></p></body></html>";
        entries.put("OEBPS/text/one.xhtml", utf8(chapter));
        entries.put("OEBPS/images/photo.jpg", jpeg(orientation));
        Path file = dir.resolve("exif" + orientation + ".epub");
        try (OutputStream os = Files.newOutputStream(file); ZipOutputStream zip = new ZipOutputStream(os)) {
            byte[] mimetype = utf8("application/epub+zip");
            ZipEntry first = new ZipEntry("mimetype");
            first.setMethod(ZipEntry.STORED);
            first.setSize(mimetype.length);
            CRC32 crc = new CRC32();
            crc.update(mimetype);
            first.setCrc(crc.getValue());
            zip.putNextEntry(first);
            zip.write(mimetype);
            zip.closeEntry();
            for (Map.Entry<String, byte[]> e : entries.entrySet()) {
                zip.putNextEntry(new ZipEntry(e.getKey()));
                zip.write(e.getValue());
                zip.closeEntry();
            }
        }
        return file;
    }

    private static boolean near(int rgb, Color c) {
        return Math.abs((rgb >> 16 & 0xFF) - c.getRed()) < 40 && Math.abs((rgb >> 8 & 0xFF) - c.getGreen()) < 40
                && Math.abs((rgb & 0xFF) - c.getBlue()) < 40;
    }

    private static double[] centroid(BufferedImage img, Color c) {
        long sx = 0;
        long sy = 0;
        long n = 0;
        int minX = Integer.MAX_VALUE;
        int maxX = 0;
        int minY = Integer.MAX_VALUE;
        int maxY = 0;
        for (int y = 0; y < img.getHeight(); y++) {
            for (int x = 0; x < img.getWidth(); x++) {
                if (near(img.getRGB(x, y), c)) {
                    sx += x;
                    sy += y;
                    n++;
                    minX = Math.min(minX, x);
                    maxX = Math.max(maxX, x);
                    minY = Math.min(minY, y);
                    maxY = Math.max(maxY, y);
                }
            }
        }
        assertTrue(n > 100, "colour " + c + " not drawn");
        return new double[] {(double) sx / n, (double) sy / n, maxX - minX, maxY - minY};
    }

    private BufferedImage convert(int orientation) throws Exception {
        Path out = dir.resolve("exif" + orientation + ".pdf");
        OfficeToPdf.convert(epub(orientation), out, OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            return new PDFRenderer(doc).renderImage(0, 2f);
        }
    }

    @Test
    void orientation6PhotoIsDrawnSidewaysTurned() throws Exception {
        BufferedImage img = convert(6);
        double[] blue = centroid(img, Color.BLUE);
        double[] red = centroid(img, Color.RED);
        double[] yellow = centroid(img, Color.YELLOW);
        double[] green = centroid(img, Color.GREEN);
        // Displayed 200x400 (taller than wide), quadrants TL blue, TR red, BL yellow, BR green
        assertTrue(blue[3] > blue[2] * 1.5, "image not drawn taller than wide");
        assertTrue(blue[0] < red[0] && blue[1] < yellow[1], "blue quadrant not top-left");
        assertTrue(red[0] > blue[0] && green[1] > red[1], "red/green quadrants misplaced");
    }

    @Test
    void orientation3PhotoIsDrawnUpsideDown() throws Exception {
        BufferedImage img = convert(3);
        double[] red = centroid(img, Color.RED);
        double[] yellow = centroid(img, Color.YELLOW);
        // 180 degrees: red (stored TL) now bottom-right, yellow (stored BR) now top-left
        assertTrue(red[0] > yellow[0] && red[1] > yellow[1], "180 degree turn not applied");
    }
}

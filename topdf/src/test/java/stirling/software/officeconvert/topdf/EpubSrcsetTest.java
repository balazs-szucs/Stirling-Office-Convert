package stirling.software.officeconvert.topdf;

import static org.junit.jupiter.api.Assertions.assertFalse;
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
import java.util.Base64;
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

class EpubSrcsetTest {

    @TempDir
    Path dir;

    private static byte[] png(Color c) throws IOException {
        return png(c, 60, 80);
    }

    private static byte[] png(Color c, int w, int h) throws IOException {
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(c);
        g.fillRect(0, 0, w, h);
        g.dispose();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, "png", out);
        return out.toByteArray();
    }

    private static byte[] utf8(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    private Path epub(String name, Map<String, byte[]> entries) throws IOException {
        Path file = dir.resolve(name);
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

    private static String chapter(String body) {
        return "<?xml version='1.0' encoding='utf-8'?>\n<!DOCTYPE html>\n<html xmlns=\"http://www.w3.org/1999/xhtml\">"
                + "<head><title>t</title></head><body>" + body + "</body></html>";
    }

    private Map<String, byte[]> srcsetBook(String imgTag) throws IOException {
        Map<String, byte[]> e = new LinkedHashMap<>();
        e.put("META-INF/container.xml", utf8("<?xml version=\"1.0\"?><container version=\"1.0\" "
                + "xmlns=\"urn:oasis:names:tc:opendocument:xmlns:container\"><rootfiles>"
                + "<rootfile full-path=\"OEBPS/content.opf\" media-type=\"application/oebps-package+xml\"/>"
                + "</rootfiles></container>"));
        e.put("OEBPS/content.opf", utf8("<?xml version=\"1.0\"?><package xmlns=\"http://www.idpf.org/2007/opf\" "
                + "version=\"3.0\"><metadata xmlns:dc=\"http://purl.org/dc/elements/1.1/\"><dc:title>T</dc:title>"
                + "</metadata><manifest>"
                + "<item id=\"c\" href=\"text/one.xhtml\" media-type=\"application/xhtml+xml\"/>"
                + "<item id=\"i1\" href=\"images/placeholder.png\" media-type=\"image/png\"/>"
                + "<item id=\"i2\" href=\"images/small.png\" media-type=\"image/png\"/>"
                + "<item id=\"i3\" href=\"images/medium.png\" media-type=\"image/png\"/>"
                + "<item id=\"i4\" href=\"images/large.png\" media-type=\"image/png\"/>"
                + "<item id=\"i5\" href=\"images/first.png\" media-type=\"image/png\"/>"
                + "<item id=\"i6\" href=\"images/second.png\" media-type=\"image/png\"/>"
                + "<item id=\"i7\" href=\"images/dense.png\" media-type=\"image/png\"/>"
                + "</manifest><spine><itemref idref=\"c\"/></spine></package>"));
        e.put("OEBPS/text/one.xhtml", utf8(chapter("<h1>Srcset</h1>" + imgTag)));
        e.put("OEBPS/images/placeholder.png", png(Color.MAGENTA, 10, 10));
        e.put("OEBPS/images/small.png", png(Color.RED));
        e.put("OEBPS/images/medium.png", png(Color.GREEN));
        e.put("OEBPS/images/large.png", png(Color.BLUE));
        e.put("OEBPS/images/first.png", png(Color.ORANGE));
        e.put("OEBPS/images/second.png", png(new Color(128, 0, 128)));
        e.put("OEBPS/images/dense.png", png(Color.CYAN));
        e.put("OEBPS/images/my, image.png", png(Color.YELLOW));
        return e;
    }

    private String rewrittenHtml(String name, Map<String, byte[]> entries) throws IOException {
        try (HtmlPackage pkg = HtmlPackage.open(epub(name, entries))) {
            return EpubBook.read(pkg).html();
        }
    }

    private static String img(String srcset) {
        return "<p><img src=\"../images/placeholder.png\" srcset=\"" + srcset + "\" alt=\"\"/></p>";
    }

    @Test
    void widestWidthCandidateReplacesPlaceholderSrc() throws IOException {
        String html = rewrittenHtml("w.epub", srcsetBook(img(
                "../images/small.png 480w, ../images/large.png 1200w, ../images/medium.png 800w")));
        assertTrue(html.contains("src=\"/OEBPS/images/large.png\""), html);
        assertFalse(html.contains("placeholder"), html);
        assertFalse(html.contains("srcset"), html);
    }

    @Test
    void densestDensityCandidateReplacesPlaceholderSrc() throws IOException {
        String html = rewrittenHtml("x.epub", srcsetBook(img(
                "../images/small.png 1x, ../images/dense.png 3x, ../images/medium.png 2x")));
        assertTrue(html.contains("src=\"/OEBPS/images/dense.png\""), html);
        assertFalse(html.contains("placeholder"), html);
    }

    @Test
    void firstCandidateWinsWhenNoDescriptors() throws IOException {
        String html = rewrittenHtml("first.epub", srcsetBook(img(
                "../images/first.png, ../images/second.png")));
        assertTrue(html.contains("src=\"/OEBPS/images/first.png\""), html);
        assertFalse(html.contains("placeholder"), html);
    }

    @Test
    void srcsetWithoutSrcPromotesBestCandidate() throws IOException {
        String html = rewrittenHtml("nosrc.epub", srcsetBook(
                "<p><img srcset=\"../images/small.png 480w, ../images/large.png 1200w\" alt=\"\"/></p>"));
        assertTrue(html.contains("src=\"/OEBPS/images/large.png\""), html);
    }

    @Test
    void dataUriCandidateIsNotSplitAtItsComma() throws IOException {
        String data = "data:image/png;base64," + Base64.getEncoder().encodeToString(png(Color.CYAN));
        String html = rewrittenHtml("data.epub", srcsetBook(img(
                "../images/small.png 480w, " + data + " 1200w")));
        assertTrue(html.contains("src=\"" + data + "\""), html);
        assertFalse(html.contains("placeholder"), html);
    }

    @Test
    void dataUriSmallerCandidateDoesNotHideLargerPackagedCandidate() throws IOException {
        String data = "data:image/png;base64," + Base64.getEncoder().encodeToString(png(Color.CYAN));
        String html = rewrittenHtml("data2.epub", srcsetBook(img(
                data + " 480w, ../images/large.png 1200w")));
        assertTrue(html.contains("src=\"/OEBPS/images/large.png\""), html);
        assertFalse(html.contains("data:image"), html);
    }

    @Test
    void quotedUrlWithCommaIsOneCandidate() throws IOException {
        String html = rewrittenHtml("quoted.epub", srcsetBook(
                "<p><img src=\"../images/placeholder.png\" alt=\"\" "
                        + "srcset='\"../images/my, image.png\" 800w, ../images/small.png 400w'/></p>"));
        assertTrue(html.contains("src=\"/OEBPS/images/my, image.png\""), html);
        assertFalse(html.contains("placeholder"), html);
    }

    @Test
    void malformedSrcsetKeepsExistingSrc() throws IOException {
        String html = rewrittenHtml("bad.epub", srcsetBook(img(
                "../images/large.png banana, ../images/small.png 400w")));
        assertTrue(html.contains("src=\"/OEBPS/images/placeholder.png\""), html);
        assertFalse(html.contains("srcset"), html);
    }

    @Test
    void promotedCandidateIsDrawnInThePdf() throws IOException {
        Map<String, byte[]> entries = srcsetBook(img(
                "../images/small.png 480w, ../images/large.png 1200w"));
        Path out = dir.resolve("out.pdf");
        OfficeToPdf.convert(epub("pdf.epub", entries), out,
                OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            BufferedImage rendered = new PDFRenderer(doc).renderImage(0, 1f);
            assertTrue(hasColor(rendered, Color.BLUE), "expected blue large.png in PDF");
            assertFalse(hasColor(rendered, Color.MAGENTA), "placeholder must not be drawn");
        }
    }

    @Test
    void pictureSourceSrcsetIsPackagedAndItsMediaKept() throws IOException {
        String html = rewrittenHtml("picture.epub", srcsetBook("<p><picture>"
                + "<source media=\"(min-width: 100px)\" srcset=\"../images/small.png 480w,"
                + " ../images/large.png 1200w\"/>"
                + "<img src=\"../images/placeholder.png\" alt=\"\"/></picture></p>"));
        assertTrue(html.contains("srcset=\"/OEBPS/images/large.png\""), html);
        assertTrue(html.contains("media=\"(min-width: 100px)\""), html);
        assertFalse(html.contains("../images/large.png"), html);
    }

    @Test
    void epubPictureSourceIsDrawnInsteadOfTheImgPlaceholder() throws IOException {
        Map<String, byte[]> entries = srcsetBook("<p><picture>"
                + "<source media=\"(min-width: 100px)\" srcset=\"../images/large.png 1200w\"/>"
                + "<img src=\"../images/placeholder.png\" alt=\"\"/></picture></p>");
        Path out = dir.resolve("picture.pdf");
        OfficeToPdf.convert(epub("picture-drawn.epub", entries), out,
                OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            BufferedImage rendered = new PDFRenderer(doc).renderImage(0, 1f);
            assertTrue(hasColor(rendered, Color.BLUE), "expected the blue picture source in PDF");
            assertFalse(hasColor(rendered, Color.MAGENTA), "img placeholder src must not be drawn");
        }
    }

    @Test
    void synthFixtureDrawsBestCandidatesNotPlaceholders() throws IOException {
        Path in = Path.of("src/test/resources/synth/epub-srcset/input.epub");
        assertTrue(Files.exists(in), "missing synth fixture " + in.toAbsolutePath());
        Path out = dir.resolve("fixture.pdf");
        OfficeToPdf.convert(in, out, OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            boolean blue = false;
            boolean cyan = false;
            boolean orange = false;
            boolean green = false;
            for (int p = 0; p < doc.getNumberOfPages(); p++) {
                BufferedImage rendered = new PDFRenderer(doc).renderImage(p, 1f);
                assertFalse(hasColor(rendered, Color.MAGENTA), "placeholder drawn on page " + p);
                blue |= hasColor(rendered, Color.BLUE);
                cyan |= hasColor(rendered, Color.CYAN);
                orange |= hasColor(rendered, Color.ORANGE);
                green |= hasColor(rendered, Color.GREEN);
            }
            assertTrue(blue && cyan && orange && green,
                    "blue=" + blue + " cyan=" + cyan + " orange=" + orange + " green=" + green);
        }
    }

    private static boolean hasColor(BufferedImage img, Color c) {
        for (int y = 0; y < img.getHeight(); y++) {
            for (int x = 0; x < img.getWidth(); x++) {
                int rgb = img.getRGB(x, y);
                int r = (rgb >> 16 & 0xFF);
                int g = (rgb >> 8 & 0xFF);
                int b = (rgb & 0xFF);
                if (Math.abs(r - c.getRed()) < 40 && Math.abs(g - c.getGreen()) < 40
                        && Math.abs(b - c.getBlue()) < 40) {
                    return true;
                }
            }
        }
        return false;
    }
}

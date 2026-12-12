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
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import javax.imageio.ImageIO;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** EPUB -> assembled HTML preservation: percent-encoded fragments must land on the
 * rewritten ids, and url() references in embedded styles and inline style
 * attributes must be rebased to package paths like linked sheets already are. */
class EpubHtmlPreservationTest {

    @TempDir
    Path dir;

    private static byte[] png(Color c) throws IOException {
        BufferedImage img = new BufferedImage(60, 80, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(c);
        g.fillRect(0, 0, 60, 80);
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

    private static String chapter(String head, String body) {
        return "<?xml version='1.0' encoding='utf-8'?>\n<!DOCTYPE html>\n"
                + "<html xmlns=\"http://www.w3.org/1999/xhtml\"><head><title>t</title>" + head
                + "</head><body>" + body + "</body></html>";
    }

    private Map<String, byte[]> book(String ch1Head, String ch1Body, String ch2Head, String ch2Body)
            throws IOException {
        Map<String, byte[]> e = new LinkedHashMap<>();
        e.put("META-INF/container.xml", utf8("<?xml version=\"1.0\"?><container version=\"1.0\" "
                + "xmlns=\"urn:oasis:names:tc:opendocument:xmlns:container\"><rootfiles>"
                + "<rootfile full-path=\"OEBPS/content.opf\" media-type=\"application/oebps-package+xml\"/>"
                + "</rootfiles></container>"));
        e.put("OEBPS/content.opf", utf8("<?xml version=\"1.0\"?><package xmlns=\"http://www.idpf.org/2007/opf\" "
                + "version=\"3.0\"><metadata xmlns:dc=\"http://purl.org/dc/elements/1.1/\">"
                + "<dc:title>Preservation Book</dc:title><dc:creator>A. Writer</dc:creator></metadata><manifest>"
                + "<item id=\"c1\" href=\"text/one.xhtml\" media-type=\"application/xhtml+xml\"/>"
                + "<item id=\"c2\" href=\"text/two.xhtml\" media-type=\"application/xhtml+xml\"/>"
                + "<item id=\"emb\" href=\"images/emb.png\" media-type=\"image/png\"/>"
                + "<item id=\"inl\" href=\"images/inl.png\" media-type=\"image/png\"/>"
                + "</manifest><spine><itemref idref=\"c1\"/><itemref idref=\"c2\"/></spine></package>"));
        e.put("OEBPS/text/one.xhtml", utf8(chapter(ch1Head, ch1Body)));
        e.put("OEBPS/text/two.xhtml", utf8(chapter(ch2Head, ch2Body)));
        e.put("OEBPS/images/emb.png", png(Color.MAGENTA));
        e.put("OEBPS/images/inl.png", png(Color.CYAN));
        return e;
    }

    private String assembled(Path epub) throws IOException {
        try (HtmlPackage pkg = HtmlPackage.open(epub)) {
            return EpubBook.read(pkg).html();
        }
    }

    @Test
    void percentEncodedFragmentsLandOnTheRewrittenIds() throws IOException {
        // Cross-chapter (one.xhtml -> two.xhtml) and same-chapter encoded fragments. The
        // assembled hrefs keep their encoding: Flow percent-decodes a fragment once when
        // laying the link out, so EpubBook must not decode it first (that double-decode
        // would turn an id literally containing "%20" into a space).
        Path in = epub("fragments.epub", book("",
                "<h1>One</h1><p><a href=\"two.xhtml#caf%C3%A9\">EB11ENC</a></p>"
                        + "<p><a href=\"two.xhtml#a%2520b\">EB11PCTENC</a></p>",
                "", "<h1>Two</h1><p id=\"caf\u00e9\">EB11CAFE</p><p id=\"a%20b\">EB11PCT</p>"
                        + "<p><a href=\"#caf%C3%A9\">EB11ENCSELF</a></p>"
                        + "<p><a href=\"#a%2520b\">EB11PCTSELF</a></p>"));
        String html = assembled(in);
        assertTrue(html.contains("id=\"epub-c1-caf\u00e9\""), html);
        assertTrue(html.contains("id=\"epub-c1-a%20b\""), html);
        assertTrue(html.contains("href=\"#epub-c1-caf%C3%A9\""), html);
        assertTrue(html.contains("href=\"#epub-c1-a%2520b\""), html);
        assertFalse(html.contains("%25C3"), html);
        // every fragment href, decoded once as Flow decodes it, resolves to a rewritten id
        var ids = new TreeSet<String>();
        Matcher im = Pattern.compile(" id=\"([^\"]+)\"").matcher(html);
        while (im.find()) {
            ids.add(im.group(1));
        }
        Matcher hm = Pattern.compile("href=\"#([^\"]+)\"").matcher(html);
        while (hm.find()) {
            String decoded = java.net.URLDecoder.decode(hm.group(1), StandardCharsets.UTF_8);
            assertTrue(ids.contains(decoded),
                    "unresolved fragment #" + hm.group(1) + " (decoded: " + decoded + ") in " + html);
        }
        // and the book still renders end to end
        Path out = dir.resolve("fragments.pdf");
        OfficeToPdf.convert(in, out, OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        assertTrue(Files.size(out) > 0);
    }

    @Test
    void embeddedAndInlineStyleUrlsAreRebasedToPackagePaths() throws IOException {
        Path in = epub("styleurls.epub",
                book("<style>.emb{background:url(../images/emb.png);width:60px;height:80px}</style>",
                        "<h1>One</h1><div class=\"emb\">EB11EMBBG</div>"
                                + "<div style=\"background:url(../images/inl.png);width:60px;height:80px\">"
                                + "EB11INLBG</div>",
                        "", "<h1>Two</h1><p>EB11TAIL</p>"));
        String html = assembled(in).replace("&quot;", "\"");
        assertTrue(html.contains("url(\"/OEBPS/images/emb.png\")"), html);
        assertTrue(html.contains("url(\"/OEBPS/images/inl.png\")"), html);
        assertFalse(html.contains("url(../images/"), html);
        // both pictures are found when the assembled page is rendered
        Path out = dir.resolve("styleurls.pdf");
        OfficeToPdf.Result r = OfficeToPdf
                .convert(in, out, OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        assertTrue(r.warnings().stream().noneMatch(w -> w.contains("could not be found")), r.toString());
    }
}

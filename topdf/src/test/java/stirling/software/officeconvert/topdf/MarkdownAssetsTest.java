package stirling.software.officeconvert.topdf;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Base64;
import java.util.zip.ZipFile;

import javax.imageio.ImageIO;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.sun.net.httpserver.HttpServer;

import stirling.software.officeconvert.PdfToDocx;
import stirling.software.officeconvert.PdfToEpub;
import stirling.software.officeconvert.PdfToHtml;

class MarkdownAssetsTest {

    private static final OfficeToPdf.Options OPTIONS = OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2));

    private static final String WEBP_B64 = "UklGRh4AAABXRUJQVlA4TBEAAAAvH8AHAAdQjyLXo/+BiOh/AAA=";

    @TempDir
    Path dir;

    private HttpServer server;

    private byte[] png;

    private String origin;

    private int requests;

    @BeforeEach
    void listen() throws Exception {
        png = pngBytes();
        requests = 0;
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            requests++;
            exchange.sendResponseHeaders(200, png.length);
            exchange.getResponseBody().write(png);
            exchange.close();
        });
        server.start();
        origin = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private static byte[] pngBytes() throws Exception {
        BufferedImage img = new BufferedImage(32, 32, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(Color.RED);
        g.fillRect(0, 0, 32, 32);
        g.dispose();
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        ImageIO.write(img, "png", b);
        return b.toByteArray();
    }

    private Path site() throws Exception {
        Path site = Files.createDirectories(dir.resolve("site"));
        Files.createDirectories(site.resolve("pics"));
        Files.write(site.resolve("red.png"), png);
        Files.write(site.resolve("pics/red.png"), tinted(Color.BLUE, 24));
        Files.write(site.resolve("my pic.png"), tinted(Color.GREEN, 16));
        Files.write(dir.resolve("outside.png"), png);
        return site;
    }

    private static byte[] tinted(Color color, int size) throws Exception {
        BufferedImage img = new BufferedImage(size, size, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(color);
        g.fillRect(0, 0, size, size);
        g.dispose();
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        ImageIO.write(img, "png", b);
        return b.toByteArray();
    }

    private PDDocument convert(Path md, Path pdf, OfficeToPdf.Options options) throws Exception {
        OfficeToPdf.convert(md, pdf, options);
        return Loader.loadPDF(pdf.toFile());
    }

    private static int images(PDDocument doc) throws Exception {
        int n = 0;
        for (PDPage page : doc.getPages()) {
            for (var name : page.getResources().getXObjectNames()) {
                if (page.getResources().getXObject(name) instanceof PDImageXObject) {
                    n++;
                }
            }
        }
        return n;
    }

    private WebAssets fetching(Path page) throws Exception {
        WebAssets.Access access = new WebAssets.Access(true, true, false, true, true, Duration.ofSeconds(5),
                WebAssets.Access.DEFAULT_MAX_BYTES, 50, 3);
        return WebAssets.linkedFrom(HtmlAssets.folder(page.getParent(), page.getFileName().toString()), access);
    }

    @Test
    void remoteHttpImageEmbedsWhenFetchingIsAllowed() throws Exception {
        Path site = site();
        Path md = Files.writeString(site.resolve("page.md"), "![remotealt](" + origin + "/r.png)\n",
                StandardCharsets.UTF_8);
        try (PDDocument doc = convert(md, dir.resolve("remote.pdf"), OPTIONS.htmlAssets(fetching(md)))) {
            assertEquals(1, images(doc));
            assertTrue(requests >= 1, "requests=" + requests);
        }
    }

    @Test
    void remoteHttpImageIsNotFetchedWithoutTheOptIn() throws Exception {
        Path site = site();
        Path md = Files.writeString(site.resolve("page.md"), "![remotealt](" + origin + "/r.png)\n",
                StandardCharsets.UTF_8);
        try (PDDocument doc = convert(md, dir.resolve("remote.pdf"),
                OPTIONS.htmlAssets(HtmlAssets.folder(site, "page.md")))) {
            assertEquals(0, images(doc));
            assertEquals(0, requests);
            assertTrue(new PDFTextStripper().getText(doc).contains("[remotealt]"));
        }
    }

    @Test
    void rootRelativeImagesEmbedFromThePageFolder() throws Exception {
        Path site = site();
        Path md = Files.writeString(site.resolve("page.md"), "![a](/red.png) ![b](/pics/red.png)\n",
                StandardCharsets.UTF_8);
        try (PDDocument doc = convert(md, dir.resolve("root.pdf"),
                OPTIONS.htmlAssets(HtmlAssets.folder(site, "page.md")))) {
            assertEquals(2, images(doc));
        }
    }

    @Test
    void relativeFormsThatStayInTheFolderEmbed() throws Exception {
        Path site = site();
        Path md = Files.writeString(site.resolve("page.md"),
                "![a](pics/../red.png) ![b](./pics/red.png) ![c](my%20pic.png)\n", StandardCharsets.UTF_8);
        try (PDDocument doc = convert(md, dir.resolve("rel.pdf"),
                OPTIONS.htmlAssets(HtmlAssets.folder(site, "page.md")))) {
            assertEquals(3, images(doc));
        }
    }

    @Test
    void traversalOutsideThePageFolderIsRefused() throws Exception {
        Path site = site();
        String abs = dir.resolve("outside.png").toAbsolutePath().toString();
        Path md = Files.writeString(site.resolve("page.md"),
                "![up](../outside.png) ![enc](%2e%2e/outside.png) ![encslash](..%2foutside.png) ![abs](" + abs + ")\n",
                StandardCharsets.UTF_8);
        try (PDDocument doc = convert(md, dir.resolve("trav.pdf"),
                OPTIONS.htmlAssets(HtmlAssets.folder(site, "page.md")))) {
            assertEquals(0, images(doc));
            String text = new PDFTextStripper().getText(doc);
            assertTrue(text.contains("[up]") && text.contains("[abs]"), text);
        }
    }

    @Test
    void missingImageWithTitleShowsTheTitle() throws Exception {
        Path site = site();
        Path md = Files.writeString(site.resolve("page.md"), "![](nope.png \"TitleWords\")\n",
                StandardCharsets.UTF_8);
        try (PDDocument doc = convert(md, dir.resolve("title.pdf"),
                OPTIONS.htmlAssets(HtmlAssets.folder(site, "page.md")))) {
            assertEquals(0, images(doc));
            assertTrue(new PDFTextStripper().getText(doc).contains("[TitleWords]"),
                    new PDFTextStripper().getText(doc));
        }
    }

    @Test
    void dataUriWebpAndSvgEmbed() throws Exception {
        String svg = "<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"32\" height=\"32\">"
                + "<rect width=\"32\" height=\"32\" fill=\"red\"/></svg>";
        Path site = site();
        Path md = Files.writeString(site.resolve("page.md"),
                "![w](data:image/webp;base64," + WEBP_B64 + ") ![s](data:image/svg+xml;base64,"
                        + Base64.getEncoder().encodeToString(svg.getBytes(StandardCharsets.UTF_8)) + ")\n",
                StandardCharsets.UTF_8);
        try (PDDocument doc = convert(md, dir.resolve("data.pdf"), OPTIONS)) {
            assertTrue(images(doc) >= 1, "expected at least the webp to embed, got " + images(doc));
        }
    }

    @Test
    void resolvedPicturesReachDocxEpubAndHtml() throws Exception {
        Path site = site();
        Path md = Files.writeString(site.resolve("page.md"), "![a](pics/red.png)\n", StandardCharsets.UTF_8);
        Path pdf = dir.resolve("down.pdf");
        try (PDDocument doc = convert(md, pdf, OPTIONS.htmlAssets(HtmlAssets.folder(site, "page.md")))) {
            assertEquals(1, images(doc));
        }
        Path docx = dir.resolve("down.docx");
        PdfToDocx.convert(pdf, docx, PdfToDocx.Options.defaults());
        assertTrue(hasEntry(docx, "word/media/"), docx.toString());
        Path epub = dir.resolve("down.epub");
        PdfToEpub.convert(pdf, epub, PdfToDocx.Options.defaults());
        assertTrue(hasImageEntry(epub), epub.toString());
        Path html = dir.resolve("down.html");
        PdfToHtml.convert(pdf, html, PdfToDocx.Options.defaults());
        String page = Files.readString(html, StandardCharsets.UTF_8);
        assertTrue(page.contains("<img") && (page.contains("data:image") || page.contains("src=")), page);
    }

    private static boolean hasEntry(Path zip, String prefix) throws Exception {
        try (ZipFile file = new ZipFile(zip.toFile())) {
            return file.stream().anyMatch(e -> e.getName().startsWith(prefix));
        }
    }

    private static boolean hasImageEntry(Path zip) throws Exception {
        try (ZipFile file = new ZipFile(zip.toFile())) {
            return file.stream().anyMatch(e -> {
                String n = e.getName().toLowerCase();
                return n.endsWith(".png") || n.endsWith(".jpg") || n.endsWith(".jpeg");
            });
        }
    }
}

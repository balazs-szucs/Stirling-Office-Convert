package stirling.software.officeconvert.topdf.markdown;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.interactive.action.PDActionURI;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotation;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.PdfToDocx;
import stirling.software.officeconvert.PdfToEpub;
import stirling.software.officeconvert.topdf.OfficeToPdf;

/**
 * MDF29: markdown URL sanitization. Dangerous schemes in every markdown link/data emission point
 * (inline links, reference definitions, autolinks/bare autolinks, images, and raw-HTML passthrough
 * attributes) must be neutralized and render as plain text, never as a live link/image. The strict
 * allowlist is http/https/mailto/tel/relative/#anchors for links; images additionally allow
 * relative paths and inert data:image/* payloads only (remote http(s) images are never fetched or
 * hotlinked from markdown, matching the pre-existing picture policy).
 */
class SafeUrlsSecurityTest {

    @TempDir
    Path dir;

    private static String body(String markdown) {
        String html = MarkdownPage.html(markdown);
        return html.substring(html.indexOf("<body"));
    }

    private static void assertPlainLink(String markdown) {
        String html = body(markdown);
        assertFalse(html.contains("<a "), markdown + " :: " + html);
        assertFalse(html.contains("href="), markdown + " :: " + html);
        assertTrue(html.contains(">a<"), markdown + " :: " + html);
    }

    @Test
    void dangerousMarkdownLinkSchemesRenderAsPlainText() {
        String[] cases = {
            "[a](javascript:alert(1))\n",
            "[a](JaVaScRiPt:alert(1))\n",
            "[a](vbscript:x)\n",
            "[a](data:text/html,<script>alert(1)</script>)\n",
            "[a](file:///etc/passwd)\n",
            "[a](ftp://example.com/x)\n",
            "[a](//evil.example/x)\n",
            "[a](&#106;avascript:alert(1))\n",
            "[a](javascript&#58;alert(1))\n",
            "[a](jav&#x09;ascript:alert(1))\n",
            "[a](jav&#10;ascript:alert(1))\n",
            "[a](java&Tab;script:alert(1))\n",
            "[a](<java\tscript:alert(1)>)\n",
            "[a](<   javascript:alert(1)>)\n",
            "[a](<javascript :alert(1)>)\n",
            "[a](&#14;javascript:alert(1))\n",
            "[a](<\u0001javascript:alert(1)>)\n",
            "[a]()\n",
            "[a][r]\n\n[r]: javascript:alert(1)\n",
            "[a][r]\n\n[r]: &#106;avascript:alert(1)\n",
            "[a][r]\n\n[r]: <java\tscript:alert(1)>\n",
            "<javascript:alert(1)>\n",
        };
        for (String md : cases) {
            // the <javascript:...> autolink shows the destination itself as its text
            if (md.startsWith("<javascript")) {
                String html = body(md);
                assertFalse(html.contains("<a "), md + " :: " + html);
                assertFalse(html.contains("href="), md + " :: " + html);
                assertTrue(html.contains("javascript:alert(1)"), md + " :: " + html);
            } else {
                assertPlainLink(md);
            }
        }
        String ftp = body("See ftp://foo.bar.baz/x now\n");
        assertFalse(ftp.contains("<a "), ftp);
        assertTrue(ftp.contains("ftp://foo.bar.baz/x"), ftp);
    }

    @Test
    void allowedMarkdownLinkSchemesAreKept() {
        String[][] cases = {
            {"[a](https://example.com/ok)\n", "href=\"https://example.com/ok\""},
            {"[a](http://example.com/ok)\n", "href=\"http://example.com/ok\""},
            {"[a](HTTPS://example.com/ok)\n", "href=\"HTTPS://example.com/ok\""},
            {"[a](mailto:a@example.com)\n", "href=\"mailto:a@example.com\""},
            {"[a](tel:+123456)\n", "href=\"tel:+123456\""},
            {"[a](other.md)\n", "href=\"other.md\""},
            {"[a](./other.md)\n", "href=\"./other.md\""},
            {"[a](../other.md)\n", "href=\"../other.md\""},
            {"[a](/abs/path)\n", "href=\"/abs/path\""},
            {"[a](?q=1)\n", "href=\"?q=1\""},
            {"[a](#here)\n", "href=\"#here\""},
            {"[a][r]\n\n[r]: https://example.com/ok\n", "href=\"https://example.com/ok\""},
            {"[a][r]\n\n[r]: other.md\n", "href=\"other.md\""},
            {"Visit www.example.com/help now\n", "href=\"http://www.example.com/help\""},
            {"See https://example.com/x now\n", "href=\"https://example.com/x\""},
            {"Mail foo@bar.baz now\n", "href=\"mailto:foo@bar.baz\""},
        };
        for (String[] c : cases) {
            assertTrue(body(c[0]).contains(c[1]), c[0] + " :: " + body(c[0]));
        }
    }

    @Test
    void dangerousMarkdownImagesRenderAsAltText() {
        String svgScript = "data:image/svg+xml;base64,"
                + Base64.getEncoder().encodeToString("<svg><script>alert(1)</script></svg>".getBytes(StandardCharsets.UTF_8));
        String[] cases = {
            "![p](javascript:alert(1))\n",
            "![p](data:text/html,<script>alert(1)</script>)\n",
            "![p](file:///etc/passwd)\n",
            "![p](//evil.example/x.png)\n",
            "![p](jav&#x09;ascript:alert(1))\n",
            "![p](https://x.example/a.png)\n",
            "![p](" + svgScript + ")\n",
        };
        for (String md : cases) {
            String html = body(md);
            assertFalse(html.contains("<img"), md + " :: " + html);
            assertTrue(html.contains("[p]"), md + " :: " + html);
        }
    }

    @Test
    void allowedMarkdownImagesAreKept() {
        String svgOk = "data:image/svg+xml;base64," + Base64.getEncoder().encodeToString(
                "<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"1\" height=\"1\"></svg>".getBytes(StandardCharsets.UTF_8));
        String[][] cases = {
            {"![p](data:image/png;base64,AAAA)\n", "src=\"data:image/png;base64,AAAA\""},
            {"![p](pics/b.png)\n", "src=\"pics/b.png\""},
            {"![p](./pics/b.png)\n", "src=\"./pics/b.png\""},
            {"![p](../pics/b.png)\n", "src=\"../pics/b.png\""},
            {"![p](" + svgOk + ")\n", "src=\"" + svgOk + "\""},
        };
        for (String[] c : cases) {
            assertTrue(body(c[0]).contains(c[1]), c[0] + " :: " + body(c[0]));
        }
    }

    @Test
    void rawHtmlDangerousHrefsAreNeutralizedToPlainText() {
        String[] cases = {
            "<a href=\"javascript:alert(2)\">raw</a>\n",
            "<a href=\"JaVaScRiPt:alert(2)\">raw</a>\n",
            "<a href=\"&#106;avascript:alert(2)\">raw</a>\n",
            "<a href=\"java&Tab;script&colon;alert(2)\">raw</a>\n",
            "<a href=\"   javascript:alert(2)\">raw</a>\n",
            "<a href=\"&#14;javascript:alert(2)\">raw</a>\n",
            "<a href=\"vbscript:x\">raw</a>\n",
            "<a href=\"data:text/html,x\">raw</a>\n",
            "<a href=\"file:///etc/passwd\">raw</a>\n",
            "<a href=\"//evil.example/x\">raw</a>\n",
        };
        for (String md : cases) {
            String html = body(md);
            assertFalse(html.contains("<a href"), md + " :: " + html);
            assertTrue(html.contains(">raw<"), md + " :: " + html);
        }
    }

    @Test
    void rawHtmlAllowedHrefsAreKept() {
        String[][] cases = {
            {"<a href=\"https://example.com/ok\">raw</a>\n", "href=\"https://example.com/ok\""},
            {"<a href=\"tel:+123\">raw</a>\n", "href=\"tel:+123\""},
            {"<a href=\"other.md\">raw</a>\n", "href=\"other.md\""},
            {"<a href=\"#here\">raw</a>\n", "href=\"#here\""},
            {"<a href=\"mailto:a@example.com\">raw</a>\n", "href=\"mailto:a@example.com\""},
        };
        for (String[] c : cases) {
            assertTrue(body(c[0]).contains(c[1]), c[0] + " :: " + body(c[0]));
        }
    }

    @Test
    void rawHtmlActiveContentIsInert() {
        String html = body("<script>alert(3)</script>\n\n<style>p{color:red}</style>\n\n"
                + "<iframe src=\"https://evil.example/x\"></iframe>\n\n"
                + "<object data=\"x.exe\"></object><embed src=\"x.swf\">\n\n"
                + "<form action=\"https://example.com/post\" onsubmit=\"alert(6)\"><input name=\"q\" value=\"v\">"
                + "<button>Go</button></form>\n\n"
                + "<meta http-equiv=\"refresh\" content=\"0;url=javascript:alert(1)\">\n\n"
                + "<link rel=\"stylesheet\" href=\"https://evil.example/x.css\">\n");
        for (String live : new String[] {"<script", "<style", "<iframe", "<object", "<embed", "<form", "<meta",
                "<link", "onsubmit"}) {
            assertFalse(html.toLowerCase(java.util.Locale.ROOT).contains(live), live + " :: " + html);
        }
        String div = body("<div onclick=\"alert(4)\" onmouseover=\"alert(5)\">handlers</div>\n");
        assertFalse(div.contains("onclick"), div);
        assertFalse(div.contains("onmouseover"), div);
        assertTrue(div.contains("handlers"), div);
        String linked = body("<a href=\"https://example.com/ok\" onclick=\"alert(1)\">raw</a>\n");
        assertTrue(linked.contains("href=\"https://example.com/ok\""), linked);
        assertFalse(linked.contains("onclick"), linked);
        String video = body("<video><source src=\"javascript:alert(1)\"></video>\n");
        assertFalse(video.contains("<source src"), video);
        assertFalse(video.contains("javascript:"), video);
        String svg = body("<svg onload=\"alert(1)\"><a xlink:href=\"javascript:alert(2)\">"
                + "<text x=\"5\" y=\"20\">visible</text></a></svg>\n");
        assertFalse(svg.contains("onload"), svg);
        assertFalse(svg.contains("javascript:"), svg);
        assertTrue(svg.contains("visible"), svg);
    }

    @Test
    void rawHtmlDangerousImagesAreNeutralizedToAltText() {
        String svgScript = "data:image/svg+xml;base64,"
                + Base64.getEncoder().encodeToString("<svg><script>alert(1)</script></svg>".getBytes(StandardCharsets.UTF_8));
        String[] cases = {
            "<img src=\"javascript:alert(1)\" alt=\"x\">\n",
            "<img src=\"java&Tab;script&colon;alert(1)\" alt=\"x\">\n",
            "<img src=\"data&colon;text/html,x\" alt=\"x\">\n",
            "<img src=\"&#47;&#47;evil.example/x.png\" alt=\"x\">\n",
            "<img src=\"https://x.example/a.png\" alt=\"x\">\n",
            "<img src=\"" + svgScript + "\" alt=\"x\">\n",
        };
        for (String md : cases) {
            String html = body(md);
            assertFalse(html.contains("<img"), md + " :: " + html);
            assertTrue(html.contains("[x]"), md + " :: " + html);
        }
        // a safe raw picture keeps its exact markup, quotes included
        assertTrue(body("<img src='pics/b.png' alt=\"x\">\n").contains("<img src='pics/b.png' alt=\"x\">"));
        assertTrue(body("<img src=\"data:image/png;base64,AAAA\" alt=\"x\">\n")
                .contains("<img src=\"data:image/png;base64,AAAA\" alt=\"x\">"));
    }

    private static final String HOSTILE_MD = "[mdjs](javascript:alert(1)) [ok](https://example.com/ok) "
            + "[mail](mailto:a@example.com) [tel](tel:+123) [rel](other.md)\n\n"
            + "<a href=\"javascript:alert(2)\">rawjs</a> <a href=\"https://example.com/rawok\">rawok</a>\n\n"
            + "<script>alert(3)</script> <object data=\"x.exe\"></object> "
            + "<form action=\"https://example.com/post\" onsubmit=\"alert(6)\"><button>Go</button></form>\n\n"
            + "<div onclick=\"alert(4)\">handlers</div> "
            + "<svg onload=\"alert(5)\"><a xlink:href=\"javascript:alert(6)\"><text x=\"5\" y=\"20\">svgtext</text></a></svg>\n\n"
            + "![imgjs](javascript:alert(7))\n";

    private static String unzipText(Path zip) throws IOException {
        StringBuilder out = new StringBuilder();
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(Files.readAllBytes(zip)))) {
            ZipEntry e;
            while ((e = in.getNextEntry()) != null) {
                byte[] data = in.readAllBytes();
                out.append(new String(data, StandardCharsets.UTF_8)).append('\n');
            }
        }
        return out.toString();
    }

    @Test
    void hostileMarkdownStaysInertInPdfDocxAndEpub() throws IOException {
        OfficeToPdf.Options options = OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2));
        Path page = Files.writeString(dir.resolve("hostile.md"), HOSTILE_MD, StandardCharsets.UTF_8);

        Path pdf = dir.resolve("hostile.pdf");
        OfficeToPdf.convert(page, pdf, options);
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            List<String> uris = new ArrayList<>();
            for (var p : doc.getPages()) {
                for (PDAnnotation a : p.getAnnotations()) {
                    if (a instanceof PDAnnotationLink link && link.getAction() instanceof PDActionURI uri) {
                        uris.add(uri.getURI());
                    }
                }
            }
            assertEquals(List.of("https://example.com/ok", "mailto:a@example.com", "https://example.com/rawok"), uris);
            String text = new PDFTextStripper().getText(doc);
            assertTrue(text.contains("mdjs") && text.contains("rawjs") && text.contains("handlers"), text);
            assertFalse(new String(Files.readAllBytes(pdf), StandardCharsets.ISO_8859_1).contains("/JavaScript"));
        }

        // SOC routes md -> docx/epub through the PDF stage (see cli OutputFormat), so derive both
        // downstream targets from the PDF produced above, exactly as the CLI does.
        Path docx = dir.resolve("hostile.docx");
        PdfToDocx.convert(pdf, docx, PdfToDocx.Options.defaults());
        String docxText = unzipText(docx);
        assertFalse(docxText.contains("javascript:"), docxText);
        assertFalse(docxText.contains("vbscript:"), docxText);
        assertTrue(docxText.contains("https://example.com/ok"), docxText);
        assertTrue(docxText.contains("https://example.com/rawok"), docxText);

        Path epub = dir.resolve("hostile.epub");
        PdfToEpub.convert(pdf, epub, PdfToDocx.Options.defaults());
        String epubText = unzipText(epub);
        assertFalse(epubText.toLowerCase(java.util.Locale.ROOT).contains("javascript:"), epubText);
        assertFalse(epubText.contains("<script"), epubText);
        assertFalse(epubText.contains("<object"), epubText);
        assertFalse(epubText.contains("<form"), epubText);
        assertFalse(epubText.contains("onclick"), epubText);
        assertTrue(epubText.contains("https://example.com/ok"), epubText);
        assertTrue(epubText.contains("handlers"), epubText);
    }
}

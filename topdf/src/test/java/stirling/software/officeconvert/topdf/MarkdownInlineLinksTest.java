package stirling.software.officeconvert.topdf;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import javax.imageio.ImageIO;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.pdmodel.interactive.action.PDActionURI;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotation;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.topdf.html.HtmlDocument;
import stirling.software.officeconvert.topdf.markdown.MarkdownPage;

class MarkdownInlineLinksTest {

    @TempDir
    Path dir;

    private static final OfficeToPdf.Options OPTIONS = OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2));

    private Path write(String name, String text) throws IOException {
        Path file = dir.resolve(name);
        Files.createDirectories(file.getParent());
        Files.writeString(file, text, StandardCharsets.UTF_8);
        return file;
    }

    private Map<String, String> uriTitles(PDDocument doc) throws IOException {
        Map<String, String> out = new HashMap<>();
        for (int i = 0; i < doc.getNumberOfPages(); i++) {
            for (PDAnnotation a : doc.getPage(i).getAnnotations()) {
                if (a instanceof PDAnnotationLink link && link.getAction() instanceof PDActionURI uri) {
                    out.put(uri.getURI(), link.getContents());
                }
            }
        }
        return out;
    }

    private static String zipText(Path zip, String suffix) throws IOException {
        try (ZipInputStream in = new ZipInputStream(Files.newInputStream(zip))) {
            ZipEntry e;
            while ((e = in.getNextEntry()) != null) {
                if (e.getName().endsWith(suffix)) {
                    return new String(in.readAllBytes(), StandardCharsets.UTF_8);
                }
            }
        }
        return "";
    }

    private Path docxOf(String markdown) throws IOException {
        Path html = write("inline.html", MarkdownPage.html(markdown.getBytes(StandardCharsets.UTF_8)));
        Path docx = dir.resolve("inline.docx");
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            HtmlDocument.write(html, out);
            Files.write(docx, out.toByteArray());
        }
        return docx;
    }

    @Test
    void linkTitlesBecomePdfAnnotationContents() throws IOException {
        String md = """
                # Head

                [dq](https://one.example/a "T-dq")

                [sq](https://two.example/b 'T-sq')

                [paren](https://three.example/c (T-paren))

                [angle](<https://four.example/d e> "T-angle")

                [empty](https://five.example/e "")
                """;
        Path pdf = dir.resolve("titles.pdf");
        OfficeToPdf.convert(write("titles.md", md), pdf, OPTIONS);
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            Map<String, String> titles = uriTitles(doc);
            assertEquals("T-dq", titles.get("https://one.example/a"), titles.toString());
            assertEquals("T-sq", titles.get("https://two.example/b"), titles.toString());
            assertEquals("T-paren", titles.get("https://three.example/c"), titles.toString());
            assertEquals("T-angle", titles.get("https://four.example/d%20e"), titles.toString());
            assertTrue(titles.containsKey("https://five.example/e"), titles.toString());
            assertEquals(null, titles.get("https://five.example/e"));
        }
    }

    @Test
    void fragmentTitleBecomesPdfAnnotationContents() throws IOException {
        String md = "# Head\n\n[frag](#head \"T-frag\")\n";
        Path pdf = dir.resolve("frag.pdf");
        OfficeToPdf.convert(write("frag.md", md), pdf, OPTIONS);
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            List<String> contents = new ArrayList<>();
            for (int i = 0; i < doc.getNumberOfPages(); i++) {
                for (PDAnnotation a : doc.getPage(i).getAnnotations()) {
                    if (a instanceof PDAnnotationLink link && !(link.getAction() instanceof PDActionURI)) {
                        contents.add(link.getContents());
                    }
                }
            }
            assertEquals(List.of("T-frag"), contents);
        }
    }

    @Test
    void linkTitlesBecomeDocxScreenTips() throws IOException {
        Path docx = docxOf("[dq](https://one.example/a \"T-dq\") [sq](https://two.example/b 'T-sq') "
                + "[paren](https://three.example/c (T-paren)) [angle](<https://four.example/d e> \"T-angle\")\n");
        String rels = zipText(docx, "document.xml.rels");
        assertTrue(rels.contains("Target=\"https://one.example/a\""), rels);
        assertTrue(rels.contains("Target=\"https://four.example/d%20e\""), rels);
        String document = zipText(docx, "word/document.xml");
        assertTrue(document.contains("w:tooltip=\"T-dq\""), document);
        assertTrue(document.contains("w:tooltip=\"T-sq\""), document);
        assertTrue(document.contains("w:tooltip=\"T-paren\""), document);
        assertTrue(document.contains("w:tooltip=\"T-angle\""), document);
    }

    @Test
    void linkedLocalImageKeepsItsLinkInPdfAndDocx() throws IOException {
        Path site = Files.createDirectories(dir.resolve("site"));
        BufferedImage img = new BufferedImage(20, 20, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(Color.RED);
        g.fillRect(0, 0, 20, 20);
        g.dispose();
        ImageIO.write(img, "png", site.resolve("pic.png").toFile());
        String md = "[![alt](pic.png)](https://linked.example/ \"T-img\")\n";
        Path page = site.resolve("page.md");
        Files.writeString(page, md, StandardCharsets.UTF_8);
        Path pdf = dir.resolve("linked.pdf");
        OfficeToPdf.convert(page, pdf, OPTIONS.htmlAssets(HtmlAssets.folder(site, "page.md")));
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            int images = 0;
            for (int i = 0; i < doc.getNumberOfPages(); i++) {
                for (var name : doc.getPage(i).getResources().getXObjectNames()) {
                    if (doc.getPage(i).getResources().getXObject(name) instanceof PDImageXObject) {
                        images++;
                    }
                }
            }
            assertEquals(1, images);
            Map<String, String> titles = uriTitles(doc);
            assertEquals("T-img", titles.get("https://linked.example/"), titles.toString());
        }
        String html = MarkdownPage.html(md.getBytes(StandardCharsets.UTF_8));
        Path htmlPath = site.resolve("page.html");
        Files.writeString(htmlPath, html, StandardCharsets.UTF_8);
        Path docx = dir.resolve("linked.docx");
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            HtmlDocument.lay(htmlPath, out, null, 1f, HtmlAssets.folder(site, "page.html"));
            Files.write(docx, out.toByteArray());
        }
        String rels = zipText(docx, "document.xml.rels");
        assertTrue(rels.contains("Target=\"https://linked.example/\""), rels);
        String document = zipText(docx, "word/document.xml");
        assertTrue(document.contains("<w:hyperlink"), document);
        assertTrue(document.contains("w:tooltip=\"T-img\""), document);
        assertFalse(zipText(docx, "word/media/image1.png").isEmpty());
        assertTrue(zipText(docx, "word/document.xml").contains("<w:drawing"), document);
    }

    @Test
    void nestedLinkKeepsInnerDestination() throws IOException {
        String md = "[outer [inner](https://inner.example/x) tail](https://outer.example/y)\n";
        Path pdf = dir.resolve("nested.pdf");
        OfficeToPdf.convert(write("nested.md", md), pdf, OPTIONS);
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            assertTrue(uriTitles(doc).containsKey("https://inner.example/x"), uriTitles(doc).toString());
        }
    }
}

package stirling.software.officeconvert.topdf.markdown;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Enumeration;
import java.util.HexFormat;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import javax.xml.parsers.DocumentBuilderFactory;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class MarkdownEpubTest {

    @TempDir
    Path dir;

    private static final byte[] PNG = Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8Xw8AAwMCAO+ip1sAAAAASUVORK5CYII=");

    private static final byte[] JPEG = HexFormat.of().parseHex("FFD8FFE000104A4649460001FFD9");

    private record Book(Path epub, List<String> names) {}

    private static String entry(Book book, String name) throws IOException {
        try (ZipFile zip = new ZipFile(book.epub().toFile(), StandardCharsets.UTF_8)) {
            ZipEntry entry = zip.getEntry(name);
            assertTrue(entry != null, name + " in " + book.names());
            try (InputStream in = zip.getInputStream(entry)) {
                return new String(in.readAllBytes(), StandardCharsets.UTF_8);
            }
        }
    }

    private static byte[] entryBytes(Book book, String name) throws IOException {
        try (ZipFile zip = new ZipFile(book.epub().toFile(), StandardCharsets.UTF_8)) {
            ZipEntry entry = zip.getEntry(name);
            assertTrue(entry != null, name + " in " + book.names());
            try (InputStream in = zip.getInputStream(entry)) {
                return in.readAllBytes();
            }
        }
    }

    private static void wellFormed(String xhtml) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        factory.setXIncludeAware(false);
        factory.setExpandEntityReferences(false);
        factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
        factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
        factory.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
        factory.newDocumentBuilder().parse(new java.io.ByteArrayInputStream(
                xhtml.getBytes(StandardCharsets.UTF_8)));
    }

    private static int occurrences(String text, String needle) {
        int count = 0;
        for (int at = 0; (at = text.indexOf(needle, at)) >= 0; at += needle.length()) {
            count++;
        }
        return count;
    }

    @Test
    void markdownBecomesAStructuredEpubBook() throws Exception {
        Path base = Files.createDirectories(dir.resolve("src"));
        Files.write(dir.resolve("outside.png"), PNG);
        Path bookDir = Files.createDirectories(base.resolve("pages"));
        Files.write(bookDir.resolve("pic.png"), PNG);
        Files.write(bookDir.resolve("misleading.png"), JPEG);
        String markdown = "---\n"
                + "title: My Book\n"
                + "author: Jane Doe\n"
                + "language: en\n"
                + "description: A nice book\n"
                + "---\n\n"
                + "# Top Heading\n\n"
                + "Intro with `inline code` and [jump](#second-chapter) and [below](#sub-heading).\n\n"
                + "## Sub Heading\n\n"
                + "- one\n- two\n\n"
                + "1. first\n2. second\n\n"
                + "- [x] done task\n\n"
                + "> A quote\n> more quote\n\n"
                + "```java\nint x = 1;\n```\n\n"
                + "| Name | Value |\n|---|---:|\n| a | 1 |\n\n"
                + "![Alt text](pages/pic.png)\n\n"
                + "![data pic](data:image/png;base64," + Base64.getEncoder().encodeToString(PNG) + ")\n\n"
                + "![](pages/misleading.png)\n\n"
                + "![outside](../outside.png)\n\n"
                + "### Deep Heading\n\n"
                + "## Sub Heading\n\n"
                + "End of chapter one.\n\n"
                + "# Second Chapter\n\n"
                + "See [back](#top-heading).\n\n"
                + "Content two.\n";
        // the Markdown file sits beside pages/, so relative pictures resolve from its folder
        Files.writeString(base.resolve("book.md"), markdown, StandardCharsets.UTF_8);
        Path epub = base.resolve("book.epub");
        MarkdownEpub.convert(base.resolve("book.md"), epub);
        List<String> names = new ArrayList<>();
        try (ZipFile zip = new ZipFile(epub.toFile(), StandardCharsets.UTF_8)) {
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                names.add(entries.nextElement().getName());
            }
            ZipEntry mimetype = zip.getEntry("mimetype");
            assertEquals(ZipEntry.STORED, mimetype.getMethod());
            assertEquals("application/epub+zip", new String(
                    zip.getInputStream(mimetype).readAllBytes(), StandardCharsets.US_ASCII));
        }
        Book book = new Book(epub, names);
        assertEquals("mimetype", names.get(0), names.toString());
        assertTrue(names.contains("OEBPS/content.opf"), names.toString());
        assertTrue(names.contains("OEBPS/text/ch1.xhtml"), names.toString());
        assertTrue(names.contains("OEBPS/text/ch2.xhtml"), names.toString());

        String container = entry(book, "META-INF/container.xml");
        assertTrue(container.contains("full-path=\"OEBPS/content.opf\""), container);

        String opf = entry(book, "OEBPS/content.opf");
        assertTrue(opf.contains("<dc:title>My Book</dc:title>"), opf);
        assertTrue(opf.contains("<dc:creator>Jane Doe</dc:creator>"), opf);
        assertTrue(opf.contains("<dc:language>en</dc:language>"), opf);
        assertTrue(opf.contains("<dc:description>A nice book</dc:description>"), opf);
        assertTrue(opf.contains("href=\"images/p1.png\" media-type=\"image/png\""), opf);
        assertTrue(opf.contains("media-type=\"image/jpeg\""), opf);
        assertTrue(opf.contains("<itemref idref=\"ch1\"/>"), opf);
        assertTrue(opf.contains("<itemref idref=\"ch2\"/>"), opf);

        String chapter = entry(book, "OEBPS/text/ch1.xhtml");
        wellFormed(chapter);
        assertTrue(chapter.contains("<html xmlns=\"http://www.w3.org/1999/xhtml\""), chapter);
        assertTrue(chapter.contains("lang=\"en\""), chapter);
        int firstSection = chapter.indexOf("<section>");
        int h1 = chapter.indexOf("<h1");
        int secondSection = chapter.indexOf("<section>", firstSection + 1);
        int h2 = chapter.indexOf("<h2");
        assertTrue(firstSection >= 0 && firstSection < h1 && h1 < secondSection && secondSection < h2, chapter);
        assertEquals(occurrences(chapter, "<section>"), occurrences(chapter, "</section>"), chapter);
        assertEquals(4, occurrences(chapter, "<section>"), chapter);
        assertTrue(chapter.contains("<h1 id=\"top-heading\">Top Heading</h1>"), chapter);
        assertTrue(chapter.contains("<h2 id=\"sub-heading\">Sub Heading</h2>"), chapter);
        assertTrue(chapter.contains("<h2 id=\"sub-heading-1\">Sub Heading</h2>"), chapter);
        assertTrue(chapter.contains("<h3 id=\"deep-heading\">Deep Heading</h3>"), chapter);
        assertTrue(chapter.contains("href=\"ch2.xhtml#second-chapter\""), chapter);
        assertTrue(chapter.contains("href=\"#sub-heading\""), chapter);
        assertTrue(chapter.contains("<code>inline code</code>"), chapter);
        assertTrue(chapter.contains("<pre><code class=\"language-java\">int x = 1;"), chapter);
        assertTrue(chapter.contains("<blockquote>"), chapter);
        assertTrue(chapter.contains("<ul>"), chapter);
        assertTrue(chapter.contains("<ol>"), chapter);
        assertTrue(chapter.contains("<input type=\"checkbox\""), chapter);
        assertTrue(chapter.contains("<thead>"), chapter);
        assertTrue(chapter.contains("<th scope=\"col\">Name</th>"), chapter);
        assertTrue(chapter.contains("src=\"../images/p1.png\" alt=\"Alt text\""), chapter);
        assertTrue(chapter.contains("alt=\"data pic\""), chapter);
        assertTrue(chapter.contains("alt=\"\""), chapter);
        assertFalse(chapter.contains("outside.png"), chapter);
        // Unpackaged pictures degrade to their alt text; no src-less <img> may remain.
        assertTrue(chapter.contains(">outside<"), chapter);
        assertFalse(chapter.contains("<img alt="), chapter);
        assertArrayEquals(PNG, entryBytes(book, "OEBPS/images/p1.png"));
        assertArrayEquals(JPEG, entryBytes(book, "OEBPS/images/p2.jpg"));

        String second = entry(book, "OEBPS/text/ch2.xhtml");
        wellFormed(second);
        assertTrue(second.contains("<h1 id=\"second-chapter\">Second Chapter</h1>"), second);
        assertTrue(second.contains("href=\"ch1.xhtml#top-heading\""), second);

        String css = entry(book, "OEBPS/styles/book.css");
        assertFalse(css.contains("@page"), css);
        assertTrue(css.contains("blockquote"), css);

        String nav = entry(book, "OEBPS/nav.xhtml");
        wellFormed(nav);
        assertTrue(nav.contains("epub:type=\"toc\""), nav);
        assertTrue(nav.contains("href=\"text/ch1.xhtml#top-heading\""), nav);
        assertTrue(nav.contains("href=\"text/ch1.xhtml#deep-heading\""), nav);
        assertTrue(nav.contains("href=\"text/ch2.xhtml#second-chapter\""), nav);
        int toc = nav.indexOf("epub:type=\"toc\"");
        int level1 = nav.indexOf("<ol>", toc);
        int level2 = nav.indexOf("<ol>", level1 + 1);
        int level3 = nav.indexOf("<ol>", level2 + 1);
        assertTrue(level1 < nav.indexOf("#top-heading") && nav.indexOf("#top-heading") < level2, nav);
        assertTrue(level2 < nav.indexOf("#sub-heading") && nav.indexOf("#sub-heading") < level3, nav);
        assertTrue(level3 < nav.indexOf("#deep-heading"), nav);

        String ncx = entry(book, "OEBPS/toc.ncx");
        assertTrue(ncx.contains("<meta name=\"dtb:depth\" content=\"3\"/>"), ncx);
        assertTrue(ncx.contains("src=\"text/ch2.xhtml#second-chapter\""), ncx);
    }

    @Test
    void missingFrontMatterOmitsCreatorAndUsesUndLanguage() throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        MarkdownEpub.write("# Only Heading\n\nText.\n".getBytes(StandardCharsets.UTF_8), null, out);
        Path epub = dir.resolve("plain.epub");
        Files.write(epub, out.toByteArray());
        Book book = new Book(epub, List.of());
        String opf = entry(book, "OEBPS/content.opf");
        assertTrue(opf.contains("<dc:title>Only Heading</dc:title>"), opf);
        assertTrue(opf.contains("<dc:language>und</dc:language>"), opf);
        assertFalse(opf.contains("<dc:creator>"), opf);
        assertFalse(opf.contains("<dc:description>"), opf);
        String chapter = entry(book, "OEBPS/text/ch1.xhtml");
        wellFormed(chapter);
        assertFalse(chapter.contains("lang=\"und\""), chapter);
    }

    @Test
    void remotePicturesDegradeToTheirAltText() throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        MarkdownEpub.write("# T\n\n![remote](https://example.com/a.png) ![gone](missing.png)\n"
                .getBytes(StandardCharsets.UTF_8), dir, out);
        Path epub = dir.resolve("remote.epub");
        Files.write(epub, out.toByteArray());
        String chapter = entry(new Book(epub, List.of()), "OEBPS/text/ch1.xhtml");
        wellFormed(chapter);
        // EPUB content documents require img/src, so unpackaged pictures become their alt text.
        assertFalse(chapter.contains("<img"), chapter);
        assertTrue(chapter.contains("remote"), chapter);
        assertTrue(chapter.contains("gone"), chapter);
        assertFalse(chapter.contains("example.com"), chapter);
        assertFalse(chapter.contains("missing.png"), chapter);
    }
}

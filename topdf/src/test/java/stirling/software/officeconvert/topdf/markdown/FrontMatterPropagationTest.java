package stirling.software.officeconvert.topdf.markdown;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.Pictures;
import stirling.software.officeconvert.html.EpubWriter;
import stirling.software.officeconvert.html.HtmlWriter;
import stirling.software.officeconvert.topdf.html.HtmlDocument;

class FrontMatterPropagationTest {

    @TempDir
    Path dir;

    private static final String MD = "---\ntitle: FM Title Marker\nauthor: FM Author Marker\n"
            + "description: FM Description Marker\nsubtitle: FM Subtitle Marker\ndate: 2024-03-04\nlang: fr\n"
            + "---\n# Heading\n\nBody text.\n";

    private Path page() throws IOException {
        Path page = dir.resolve("page.html");
        Files.writeString(page, MarkdownPage.html(MD), StandardCharsets.UTF_8);
        return page;
    }

    private static Map<String, String> parts(byte[] zipBytes) throws IOException {
        Map<String, String> parts = new LinkedHashMap<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(zipBytes))) {
            for (ZipEntry e; (e = zip.getNextEntry()) != null; ) {
                parts.put(e.getName(), new String(zip.readAllBytes(), StandardCharsets.UTF_8));
            }
        }
        return parts;
    }

    @Test
    void frontMatterReachesTheDocxCoreProperties() throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        HtmlDocument.write(page(), out);
        String core = parts(out.toByteArray()).get("docProps/core.xml");
        assertNotNull(core, "no core.xml");
        assertTrue(core.contains("<dc:title>FM Title Marker</dc:title>"), core);
        assertTrue(core.contains("<dc:creator>FM Author Marker</dc:creator>"), core);
        assertTrue(core.contains("<dc:description>FM Description Marker</dc:description>"), core);
        assertTrue(core.contains("<dc:subject>FM Subtitle Marker</dc:subject>"), core);
        assertTrue(core.contains("<dc:language>fr</dc:language>"), core);
        assertTrue(core.contains(">2024-03-04T00:00:00Z</dcterms:created>"), core);
    }

    @Test
    void frontMatterReachesTheEpubPackageMetadata() throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (EpubWriter writer = new EpubWriter(out, Pictures.COMPACT)) {
            HtmlDocument.write(page(), writer);
        }
        String opf = parts(out.toByteArray()).get("OEBPS/content.opf");
        assertNotNull(opf, "no content.opf");
        assertTrue(opf.contains("<dc:title>FM Title Marker</dc:title>"), opf);
        assertTrue(opf.contains("<dc:creator>FM Author Marker</dc:creator>"), opf);
        assertTrue(opf.contains("<dc:description>FM Description Marker</dc:description>"), opf);
        assertTrue(opf.contains("<dc:subject>FM Subtitle Marker</dc:subject>"), opf);
        assertTrue(opf.contains("<dc:language>fr</dc:language>"), opf);
        assertTrue(opf.contains("<dc:date>2024-03-04T00:00:00Z</dc:date>"), opf);
    }

    @Test
    void frontMatterReachesTheHtmlWriterHead() throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (HtmlWriter writer = new HtmlWriter(out, Pictures.COMPACT)) {
            HtmlDocument.write(page(), writer);
        }
        String html = out.toString(StandardCharsets.UTF_8);
        assertTrue(html.contains("<title>FM Title Marker</title>"), html);
        assertTrue(html.contains("<meta name=\"author\" content=\"FM Author Marker\">"), html);
        assertTrue(html.contains("<meta name=\"description\" content=\"FM Description Marker\">"), html);
        assertTrue(html.contains("<meta name=\"subtitle\" content=\"FM Subtitle Marker\">"), html);
        assertTrue(html.contains("<meta name=\"date\" content=\"2024-03-04\">"), html);
        assertTrue(html.contains("<html lang=\"fr\">"), html);
        assertEquals(-1, html.indexOf("FM Author Marker", html.indexOf("</head>")));
    }
}

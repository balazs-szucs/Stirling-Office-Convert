package stirling.software.officeconvert.topdf.odf;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocumentInformation;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.topdf.OfficeToPdf;

// The synth/rtf-odt-epub/odt-meta fixture: meta.xml carries dc:title and dc:creator (plus
// meta:initial-creator). Calibre keeps both when it converts the same book to EPUB; the ODT
// rewrite must carry them into the rewritten package's core properties so the PDF Info
// dictionary, and any EPUB made from that PDF, keeps the book's title and author instead of
// falling back to the first heading.
class OdfMetaInfoTest {

    @TempDir
    Path dir;

    private PDDocumentInformation convert(Path in, String name) throws IOException {
        Path out = dir.resolve(name);
        OfficeToPdf.convert(in, out, OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        try (var doc = Loader.loadPDF(Files.readAllBytes(out))) {
            var info = doc.getDocumentInformation();
            // copy out before close
            var copy = new PDDocumentInformation();
            copy.setTitle(info.getTitle());
            copy.setAuthor(info.getAuthor());
            return copy;
        }
    }

    private Path fixture() throws IOException {
        Path in = dir.resolve("input.odt");
        try (InputStream s = getClass().getResourceAsStream("/synth/rtf-odt-epub/odt-meta/input.odt")) {
            assertTrue(s != null, "synth/rtf-odt-epub/odt-meta/input.odt is on the test classpath");
            Files.copy(s, in);
        }
        return in;
    }

    private Path odfWithMeta(String meta) throws IOException {
        String content = OdfFixtures.content("", OdfFixtures.text("<text:p>Body token META359</text:p>"));
        Map<String, byte[]> parts = new LinkedHashMap<>();
        parts.put("content.xml", content.getBytes(StandardCharsets.UTF_8));
        if (meta != null) {
            parts.put("meta.xml", meta.getBytes(StandardCharsets.UTF_8));
        }
        parts.put("META-INF/manifest.xml", ("<manifest:manifest xmlns:manifest=\"urn:oasis:names:tc:opendocument:"
                + "xmlns:manifest:1.0\"><manifest:file-entry manifest:full-path=\"/\" manifest:media-type=\""
                + OdfFixtures.TEXT + "\"/></manifest:manifest>").getBytes(StandardCharsets.UTF_8));
        return OdfFixtures.write(dir, "minimal.odt", OdfFixtures.zip(OdfFixtures.TEXT, parts));
    }

    private static String meta(String inner) {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<office:document-meta xmlns:office=\"urn:oasis:names:tc:opendocument:xmlns:office:1.0\""
                + " xmlns:meta=\"urn:oasis:names:tc:opendocument:xmlns:meta:1.0\""
                + " xmlns:dc=\"http://purl.org/dc/elements/1.1/\" office:version=\"1.2\">"
                + "<office:meta>" + inner + "</office:meta></office:document-meta>";
    }

    @Test
    void theFixtureTitleAndCreatorReachThePdf() throws IOException {
        PDDocumentInformation info = convert(fixture(), "fixture.pdf");
        assertEquals("FD359 Test Book", info.getTitle());
        assertEquals("Ada Tester", info.getAuthor());
    }

    @Test
    void theInitialCreatorIsTheAuthorWhenThereIsNoCreator() throws IOException {
        Path in = odfWithMeta(meta("<meta:initial-creator>Initial Author</meta:initial-creator>"
                + "<dc:title>Minimal Book</dc:title>"));
        PDDocumentInformation info = convert(in, "minimal.pdf");
        assertEquals("Minimal Book", info.getTitle());
        assertEquals("Initial Author", info.getAuthor());
    }

    @Test
    void aDocumentWithoutMetaGetsNoCoreProperties() throws IOException {
        Path in = odfWithMeta(null);
        assertTrue(OdfFixtures.rewrite(in).keySet().stream().noneMatch(n -> n.equals("docProps/core.xml")));
        assertNull(convert(in, "nometa.pdf").getTitle());
    }
}

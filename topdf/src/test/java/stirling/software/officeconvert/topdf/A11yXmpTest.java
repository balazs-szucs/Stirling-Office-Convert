package stirling.software.officeconvert.topdf;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.topdf.testing.Fixtures;

class A11yXmpTest {

    @TempDir
    Path dir;

    private String xmp(String name, byte[] content) throws IOException {
        Path in = Files.write(dir.resolve(name), content);
        Path out = dir.resolve(name + ".pdf");
        OfficeToPdf.convert(in, out, OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            var metadata = doc.getDocumentCatalog().getMetadata();
            assertNotNull(metadata, "catalog Metadata stream");
            try (var inStream = metadata.exportXMPMetadata()) {
                return new String(inStream.readAllBytes(), StandardCharsets.UTF_8);
            }
        }
    }

    @Test
    void aTitledDocxGetsAnXmpPacketWithItsTitle() throws IOException {
        String core = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<cp:coreProperties xmlns:cp=\"http://schemas.openxmlformats.org/package/2006/metadata/core-properties\""
                + " xmlns:dc=\"http://purl.org/dc/elements/1.1/\">"
                + "<dc:title>Xmp Words</dc:title><dc:creator>Tester</dc:creator>"
                + "<dc:language>en-GB</dc:language></cp:coreProperties>";
        byte[] docx = Fixtures.edit(Fixtures.docx("Body words")).put("docProps/core.xml", core).bytes();
        String xmp = xmp("titled.docx", docx);
        assertTrue(xmp.contains("<dc:title>"), xmp);
        assertTrue(xmp.contains("Xmp Words"), xmp);
        assertTrue(xmp.contains("<dc:creator>"), xmp);
        assertTrue(xmp.contains("Tester"), xmp);
        assertTrue(xmp.contains("en-GB"), xmp);
        assertTrue(xmp.contains("<xmp:CreateDate>"), xmp);
    }

    @Test
    void anUntitledHtmlDocumentStillGetsAMetadataStream() throws IOException {
        String html = "<!doctype html><html><body><p>Body words.</p></body></html>";
        String xmp = xmp("bare.html", html.getBytes(StandardCharsets.UTF_8));
        assertTrue(xmp.contains("Stirling Office Convert"), xmp);
        assertTrue(xmp.contains("<xmp:CreatorTool>"), xmp);
    }

    @Test
    void xmpTextIsEscaped() throws IOException {
        String html = "<!doctype html><html><head><title>A &amp; B &lt;C&gt;</title></head>"
                + "<body><p>Body words.</p></body></html>";
        String xmp = xmp("escaped.html", html.getBytes(StandardCharsets.UTF_8));
        assertTrue(xmp.contains("A &amp; B &lt;C&gt;"), xmp);
        assertTrue(!xmp.contains("<dc:title><rdf:Alt><rdf:li xml:lang=\"x-default\">A & B <C>"), xmp);
    }
}

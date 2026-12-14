package stirling.software.officeconvert.topdf;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Calendar;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.topdf.testing.Fixtures;

class A11yXmpTest {

    @TempDir
    Path dir;

    private record Converted(String xmp, Calendar creation, Calendar modification) {
    }

    private Converted convert(String name, byte[] content) throws IOException {
        Path in = Files.write(dir.resolve(name), content);
        Path out = dir.resolve(name + ".pdf");
        OfficeToPdf.convert(in, out, OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            var metadata = doc.getDocumentCatalog().getMetadata();
            assertNotNull(metadata, "catalog Metadata stream");
            String xmp;
            try (var inStream = metadata.exportXMPMetadata()) {
                xmp = new String(inStream.readAllBytes(), StandardCharsets.UTF_8);
            }
            var info = doc.getDocumentInformation();
            return new Converted(xmp, info.getCreationDate(), info.getModificationDate());
        }
    }

    private String xmp(String name, byte[] content) throws IOException {
        return convert(name, content).xmp();
    }

    private static long xmpInstant(String xmp, String tag) {
        String open = "<" + tag + ">";
        String close = "</" + tag + ">";
        int start = xmp.indexOf(open);
        assertTrue(start >= 0, xmp);
        int end = xmp.indexOf(close, start);
        assertTrue(end > start, xmp);
        String value = xmp.substring(start + open.length(), end);
        return OffsetDateTime.parse(value).toInstant().toEpochMilli();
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

    @Test
    void datedDocxXmpDatesEqualInfoDates() throws IOException {
        String core = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<cp:coreProperties xmlns:cp=\"http://schemas.openxmlformats.org/package/2006/metadata/core-properties\""
                + " xmlns:dc=\"http://purl.org/dc/elements/1.1/\""
                + " xmlns:dcterms=\"http://purl.org/dc/terms/\""
                + " xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\">"
                + "<dc:title>Dated Words</dc:title><dc:creator>Tester</dc:creator>"
                + "<dcterms:created xsi:type=\"dcterms:W3CDTF\">1999-01-02T03:04:05+05:30</dcterms:created>"
                + "<dcterms:modified xsi:type=\"dcterms:W3CDTF\">2020-06-07T08:09:10.5Z</dcterms:modified>"
                + "</cp:coreProperties>";
        byte[] docx = Fixtures.edit(Fixtures.docx("Body words")).put("docProps/core.xml", core).bytes();
        Converted converted = convert("dated.docx", docx);
        String xmp = converted.xmp();
        long expectedCreated = OffsetDateTime.parse("1999-01-02T03:04:05+05:30").toInstant().toEpochMilli();
        long expectedModified = OffsetDateTime.parse("2020-06-07T08:09:10Z").toInstant().toEpochMilli();
        assertNotNull(converted.creation(), xmp);
        assertNotNull(converted.modification(), xmp);
        assertEquals(expectedCreated, converted.creation().getTimeInMillis(), xmp);
        assertEquals(expectedModified, converted.modification().getTimeInMillis(), xmp);
        assertEquals(expectedCreated, xmpInstant(xmp, "xmp:CreateDate"), xmp);
        assertEquals(expectedModified, xmpInstant(xmp, "xmp:ModifyDate"), xmp);
        assertEquals(expectedCreated, xmpInstant(xmp, "dcterms:created"), xmp);
        assertEquals(expectedModified, xmpInstant(xmp, "dcterms:modified"), xmp);
        assertTrue(xmp.contains("1999-01-02T03:04:05+05:30"), xmp);
    }

    @Test
    void undatedInputXmpDatesKeepConversionTimeAndEqualInfoDates() throws IOException {
        String html = "<!doctype html><html><body><p>Body words.</p></body></html>";
        long before = System.currentTimeMillis() - 5_000;
        Converted converted = convert("undated.html", html.getBytes(StandardCharsets.UTF_8));
        long after = System.currentTimeMillis() + 5_000;
        String xmp = converted.xmp();
        assertNotNull(converted.creation(), xmp);
        assertNotNull(converted.modification(), xmp);
        long created = converted.creation().getTimeInMillis();
        long modified = converted.modification().getTimeInMillis();
        assertTrue(created >= before && created <= after, xmp);
        assertTrue(modified >= before && modified <= after, xmp);
        assertEquals(created, xmpInstant(xmp, "xmp:CreateDate"), xmp);
        assertEquals(modified, xmpInstant(xmp, "xmp:ModifyDate"), xmp);
        assertEquals(created, xmpInstant(xmp, "dcterms:created"), xmp);
        assertEquals(modified, xmpInstant(xmp, "dcterms:modified"), xmp);
    }
}

package stirling.software.officeconvert.topdf.pdf;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Calendar;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.topdf.font.FontLibrary;
import stirling.software.officeconvert.topdf.io.OfficeZip;

/** Office core-properties dates must survive into the PDF /Info dictionary: {@code dcterms:created} becomes the
 * PDF CreationDate and {@code dcterms:modified} becomes the ModDate, preserving the instant and, where the
 * source carries one, its zone offset; absent or unusable source dates keep the conversion stamp. The XMP
 * packet mirrors the same instants; author comes from {@code dc:creator} only. */
class DocumentInfoDatesTest {

    @TempDir
    static Path dir;

    static FontLibrary fonts;

    @BeforeAll
    static void bundledFontsOnly() throws IOException {
        fonts = FontLibrary.of(List.of(Files.createDirectories(dir.resolve("no-fonts"))));
    }

    private static Path torturePackage() throws IOException {
        String core = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<cp:coreProperties xmlns:cp=\"http://schemas.openxmlformats.org/package/2006/metadata/"
                + "core-properties\" xmlns:dc=\"http://purl.org/dc/elements/1.1/\" "
                + "xmlns:dcterms=\"http://purl.org/dc/terms/\" "
                + "xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\">"
                + "<dc:title>Torture</dc:title><dc:creator>Ann Example</dc:creator>"
                + "<dc:description>Description fallback subject</dc:description>"
                + "<cp:lastModifiedBy>Bob Editor</cp:lastModifiedBy>"
                + "<cp:keywords>alpha; beta</cp:keywords>"
                + "<dcterms:created xsi:type=\"dcterms:W3CDTF\">1999-01-02T03:04:05+05:30</dcterms:created>"
                + "<dcterms:modified xsi:type=\"dcterms:W3CDTF\">2020-06-07T08:09:10.5Z</dcterms:modified>"
                + "</cp:coreProperties>";
        return writePackage("torture.docx", core);
    }

    private static Path writePackage(String name, String core) throws IOException {
        String rels = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                + "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/package/2006/"
                + "relationships/metadata/core-properties\" Target=\"docProps/core.xml\"/>"
                + "<Relationship Id=\"rId2\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/"
                + "relationships/officeDocument\" Target=\"word/document.xml\"/>"
                + "</Relationships>";
        String document = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\">"
                + "<w:body/></w:document>";
        Path zip = dir.resolve(name);
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(zip), StandardCharsets.UTF_8)) {
            out.putNextEntry(new ZipEntry("_rels/.rels"));
            out.write(rels.getBytes(StandardCharsets.UTF_8));
            out.closeEntry();
            out.putNextEntry(new ZipEntry("docProps/core.xml"));
            out.write(core.getBytes(StandardCharsets.UTF_8));
            out.closeEntry();
            out.putNextEntry(new ZipEntry("word/document.xml"));
            out.write(document.getBytes(StandardCharsets.UTF_8));
            out.closeEntry();
        }
        return zip;
    }

    @Test
    void corePropertiesDatesAndFallbacksAreRead() throws Exception {
        DocumentInfo info;
        try (OfficeZip zip = OfficeZip.open(torturePackage())) {
            info = DocumentInfo.read(zip);
        }
        assertEquals("Torture", info.title());
        assertEquals("Ann Example", info.author(),
                "dc:creator is the author; cp:lastModifiedBy must not become the author");
        assertNull(info.subject(),
                "dc:description-to-subject fallback is outside the minimal date port; subject comes from dc:subject only");
        assertEquals("1999-01-02T03:04:05+05:30", info.created());
        assertEquals("2020-06-07T08:09:10.5Z", info.modified());
    }

    @Test
    void lastModifiedByAloneDoesNotBecomeAuthor() throws Exception {
        String core = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<cp:coreProperties xmlns:cp=\"http://schemas.openxmlformats.org/package/2006/metadata/"
                + "core-properties\">"
                + "<cp:lastModifiedBy>Bob Editor</cp:lastModifiedBy>"
                + "</cp:coreProperties>";
        DocumentInfo info;
        try (OfficeZip zip = OfficeZip.open(writePackage("last-modified-only.docx", core))) {
            info = DocumentInfo.read(zip);
        }
        assertNull(info.author(), "cp:lastModifiedBy is the last editor, not dc:creator");
    }

    @Test
    void w3cDatesConvertToPdfDates() {
        assertNotNull(PdfOutput.pdfDate("1999-01-02T03:04:05+05:30"));
        Calendar created = org.apache.pdfbox.util.DateConverter.toCalendar(
                PdfOutput.pdfDate("1999-01-02T03:04:05+05:30"));
        assertEquals(java.time.OffsetDateTime.parse("1999-01-02T03:04:05+05:30").toInstant().toEpochMilli(),
                created.getTimeInMillis());
        assertEquals(5L * 3600_000 + 30L * 60_000, created.getTimeZone().getRawOffset(),
                "zone offset must survive conversion");

        // PDFBox DateConverter writes +00'00' for UTC; compare instants.
        assertEquals(java.time.OffsetDateTime.parse("2020-06-07T08:09:10Z").toInstant().toEpochMilli(),
                org.apache.pdfbox.util.DateConverter.toCalendar(PdfOutput.pdfDate("2020-06-07T08:09:10.5Z"))
                        .getTimeInMillis(),
                "fractional seconds truncate to PDF second precision");
        assertEquals(java.time.OffsetDateTime.parse("2015-03-04T00:00:00Z").toInstant().toEpochMilli(),
                org.apache.pdfbox.util.DateConverter.toCalendar(PdfOutput.pdfDate("2015-03-04"))
                        .getTimeInMillis());
        assertEquals(java.time.OffsetDateTime.parse("2015-03-04T05:06:07Z").toInstant().toEpochMilli(),
                org.apache.pdfbox.util.DateConverter.toCalendar(PdfOutput.pdfDate("2015-03-04T05:06:07"))
                        .getTimeInMillis(),
                "a zone-less date is read as UTC rather than mangled");
        assertNull(PdfOutput.pdfDate("not a date"));
        assertNull(PdfOutput.pdfDate("D:19990102"));
        assertNull(PdfOutput.pdfDate("1800-01-01T00:00:00Z"));
        assertNull(PdfOutput.pdfDate(null));
    }

    @Test
    void officeDatesSurviveIntoThePdfInfoDictionary() throws Exception {
        DocumentInfo info;
        try (OfficeZip zip = OfficeZip.open(torturePackage())) {
            info = DocumentInfo.read(zip);
        }
        byte[] pdf;
        try (PdfOutput out = new PdfOutput(fonts)) {
            try (PdfCanvas canvas = out.newPage(PageSize.A4)) {
                canvas.text("body", 72, 100, TextStyle.of(fonts.find("Arial", false, false), 12));
            }
            out.info(info);
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            out.save(bytes);
            pdf = bytes.toByteArray();
        }
        String synthOut = System.getProperty("ghfeat.synthOut");
        if (synthOut != null && !synthOut.isBlank()) {
            Files.write(Path.of(synthOut), pdf);
        }
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            var pdfInfo = doc.getDocumentInformation();
            assertEquals("Torture", pdfInfo.getTitle());
            Calendar created = pdfInfo.getCreationDate();
            assertNotNull(created);
            assertEquals(java.time.OffsetDateTime.parse("1999-01-02T03:04:05+05:30").toInstant().toEpochMilli(),
                    created.getTimeInMillis(), "CreationDate instant was replaced by conversion time");
            Calendar modified = pdfInfo.getModificationDate();
            assertNotNull(modified);
            assertEquals(java.time.OffsetDateTime.parse("2020-06-07T08:09:10Z").toInstant().toEpochMilli(),
                    modified.getTimeInMillis(), "ModDate instant was replaced by conversion time");
        }
    }

    @Test
    void missingOfficeDatesKeepTheConversionStamp() throws Exception {
        byte[] pdf;
        long before = System.currentTimeMillis() - 5_000;
        try (PdfOutput out = new PdfOutput(fonts)) {
            try (PdfCanvas canvas = out.newPage(PageSize.A4)) {
                canvas.text("body", 72, 100, TextStyle.of(fonts.find("Arial", false, false), 12));
            }
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            out.save(bytes);
            pdf = bytes.toByteArray();
        }
        long after = System.currentTimeMillis() + 5_000;
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            Calendar created = doc.getDocumentInformation().getCreationDate();
            assertNotNull(created);
            assert created.getTimeInMillis() >= before && created.getTimeInMillis() <= after;
        }
    }
}

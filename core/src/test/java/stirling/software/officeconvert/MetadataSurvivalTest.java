package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.GregorianCalendar;
import java.util.Map;
import java.util.TimeZone;
import java.util.TreeMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;

import javax.xml.parsers.DocumentBuilderFactory;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.PDDocumentInformation;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.docx.DocxWriter;
import stirling.software.officeconvert.json.Json;
import stirling.software.officeconvert.json.JsonModel;
import stirling.software.officeconvert.json.JsonWriter;
import stirling.software.officeconvert.model.DocMeta;
import stirling.software.officeconvert.odt.OdtWriter;

class MetadataSurvivalTest {

    private static final String SUBJECT = "Quarterly subject line";
    private static final String KEYWORDS = "alpha, beta";
    private static final String CREATED = "2024-01-02T03:04:05Z";
    private static final String MODIFIED = "2024-03-04T05:06:07Z";

    @TempDir static Path dir;
    static Path pdf;

    @BeforeAll
    static void makePdf() throws IOException {
        pdf = dir.resolve("meta.pdf");
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.LETTER);
            doc.addPage(page);
            PDType1Font font = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.beginText();
                cs.setFont(font, 12);
                cs.newLineAtOffset(72, 720);
                cs.showText("A modest page of body text for metadata carriage checks today.");
                cs.endText();
            }
            PDDocumentInformation info = doc.getDocumentInformation();
            info.setTitle("Meta Title");
            info.setAuthor("Meta Author");
            info.setSubject(SUBJECT);
            info.setKeywords(KEYWORDS);
            info.setCustomMetadataValue("CustomKeyXYZ", "CustomVal123");
            info.setCreationDate(date(2024, 0, 2, 3, 4, 5));
            info.setModificationDate(date(2024, 2, 4, 5, 6, 7));
            doc.save(pdf.toFile());
        }
    }

    private static Calendar date(int year, int month, int day, int hour, int minute, int second) {
        Calendar cal = new GregorianCalendar(TimeZone.getTimeZone("UTC"));
        cal.clear();
        cal.set(year, month, day, hour, minute, second);
        return cal;
    }

    private static String part(Path file, String name) throws IOException {
        try (ZipFile zip = new ZipFile(file.toFile())) {
            var entry = zip.getEntry(name);
            return entry == null ? "" : new String(zip.getInputStream(entry).readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static Path convert(String outName) throws IOException {
        Path out = dir.resolve(outName);
        OfficeConvert.convert(pdf, out);
        return out;
    }

    @Test
    void docxCarriesSubjectKeywordsDatesAndCustomProperties() throws IOException {
        Path docx = convert("meta.docx");
        String core = part(docx, "docProps/core.xml");
        assertTrue(core.contains("<dc:subject>" + SUBJECT + "</dc:subject>"), core);
        assertTrue(core.contains("<cp:keywords>" + KEYWORDS + "</cp:keywords>"), core);
        assertTrue(core.contains(CREATED), core);
        assertTrue(core.contains(MODIFIED), core);
        String custom = part(docx, "docProps/custom.xml");
        assertTrue(custom.contains("name=\"CustomKeyXYZ\""), custom);
        assertTrue(custom.contains("CustomVal123"), custom);
        String types = part(docx, "[Content_Types].xml");
        assertTrue(types.contains("/docProps/custom.xml"), types);
    }

    @Test
    void odtCarriesSubjectKeywordsAndCustomProperties() throws IOException {
        Path odt = convert("meta.odt");
        String meta = part(odt, "meta.xml");
        assertTrue(meta.contains("<dc:subject>" + SUBJECT + "</dc:subject>"), meta);
        assertTrue(meta.contains("<meta:keyword>alpha</meta:keyword>"), meta);
        assertTrue(meta.contains("<meta:keyword>beta</meta:keyword>"), meta);
        assertTrue(meta.contains("<meta:user-defined meta:name=\"CustomKeyXYZ\">CustomVal123</meta:user-defined>"), meta);
        assertTrue(meta.contains("2024-01-02T03:04:05"), meta);
    }

    @Test
    void epubCarriesSubjectAndKeywords() throws IOException {
        Path epub = convert("meta.epub");
        String opf = part(epub, "OEBPS/content.opf");
        assertTrue(opf.contains("<dc:subject>" + SUBJECT + "</dc:subject>"), opf);
        assertTrue(opf.contains("<dc:subject>alpha</dc:subject>"), opf);
        assertTrue(opf.contains("<dc:subject>beta</dc:subject>"), opf);
    }

    @Test
    void htmlCarriesSubjectAndKeywordsMeta() throws IOException {
        Path html = convert("meta.html");
        String text = Files.readString(html);
        assertTrue(text.contains("<meta name=\"subject\" content=\"" + SUBJECT + "\">"), text);
        assertTrue(text.contains("<meta name=\"keywords\" content=\"" + KEYWORDS + "\">"), text);
    }

    @Test
    void rtfCarriesSubjectAndKeywords() throws IOException {
        Path rtf = convert("meta.rtf");
        String text = Files.readString(rtf);
        assertTrue(text.contains("{\\subject " + SUBJECT + "}"), text);
        assertTrue(text.contains("{\\keywords " + KEYWORDS + "}"), text);
    }

    @Test
    void pptxAndXlsxCarrySubjectAndKeywords() throws IOException {
        String pptxCore = part(convert("meta.pptx"), "docProps/core.xml");
        assertTrue(pptxCore.contains("<dc:subject>" + SUBJECT + "</dc:subject>"), pptxCore);
        assertTrue(pptxCore.contains("<cp:keywords>" + KEYWORDS + "</cp:keywords>"), pptxCore);
        String xlsxCore = part(convert("meta.xlsx"), "docProps/core.xml");
        assertTrue(xlsxCore.contains("<dc:subject>" + SUBJECT + "</dc:subject>"), xlsxCore);
        assertTrue(xlsxCore.contains("<cp:keywords>" + KEYWORDS + "</cp:keywords>"), xlsxCore);
    }

    @Test
    void jsonModelCarriesTheFullPropertySet() throws IOException {
        Path json = convert("meta.json");
        String text = Files.readString(json);
        assertTrue(text.contains("\"subject\":\"" + SUBJECT + "\""), text);
        assertTrue(text.contains("\"keywords\":\"" + KEYWORDS + "\""), text);
        assertTrue(text.contains("\"created\":\"" + CREATED + "\""), text);
        assertTrue(text.contains("\"CustomKeyXYZ\":\"CustomVal123\""), text);
    }

    private static Map<String, String> zipParts(byte[] zip) throws IOException {
        Map<String, String> parts = new TreeMap<>();
        try (ZipInputStream z = new ZipInputStream(new ByteArrayInputStream(zip))) {
            for (ZipEntry e; (e = z.getNextEntry()) != null;) {
                parts.put(e.getName(), new String(z.readAllBytes(), StandardCharsets.UTF_8));
            }
        }
        return parts;
    }

    private static Map<String, String> docxFromJson(String json) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (DocxWriter writer = new DocxWriter(out)) {
            JsonModel.replay(Json.parse(json), writer, new ArrayList<>());
        }
        return zipParts(out.toByteArray());
    }

    private static void assertWellFormed(String xml) throws Exception {
        DocumentBuilderFactory.newInstance().newDocumentBuilder()
                .parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
    }

    private static String evilJson(String created, String modified, String language) {
        String evil = "</dc:creator><script>alert(1)</script>";
        return "{\"format\":\"" + JsonWriter.FORMAT + "\""
                + ",\"title\":\"T" + evil + "\",\"author\":\"A" + evil + "\""
                + ",\"subject\":\"S" + evil + "\",\"keywords\":\"K" + evil + "\""
                + ",\"created\":\"" + created + "\",\"modified\":\"" + modified + "\""
                + ",\"language\":\"" + language + "\""
                + ",\"identifier\":\"urn:uuid:A1B0D67E-2E81-4DF5-9E67-A64CBE366809\""
                + ",\"custom\":{\"K" + evil + "\":\"V" + evil + "\"}"
                + ",\"body\":[{\"content\":[{\"text\":\"x\"}]}]}";
    }

    @Test
    void jsonMetadataCannotInjectMarkupIntoCoreProperties() throws Exception {
        String core = docxFromJson(evilJson(
                "2024-01-02T03:04:05Z</dcterms:created><script>alert(2)</script>",
                "not-a-date</dcterms:modified><evil/>", "en-GB"))
                .get("docProps/core.xml");
        assertWellFormed(core);
        assertFalse(core.contains("<script>"), core);
        assertFalse(core.contains("<evil"), core);
        assertFalse(core.contains("not-a-date"), core);
        assertTrue(core.contains("&lt;/dc:creator&gt;"), core);
        // valid language and identifier ride the same unified core() overload
        assertTrue(core.contains("<dc:language>en-GB</dc:language>"), core);
        assertTrue(core.contains("<dc:identifier>urn:uuid:A1B0D67E-2E81-4DF5-9E67-A64CBE366809</dc:identifier>"), core);
    }

    @Test
    void validJsonDatesSurviveAndInvalidLanguageIsDropped() throws Exception {
        String core = docxFromJson(evilJson(CREATED, MODIFIED, "en </dc:language><script>x</script>"))
                .get("docProps/core.xml");
        assertWellFormed(core);
        assertTrue(core.contains(CREATED), core);
        assertTrue(core.contains(MODIFIED), core);
        assertFalse(core.contains("<dc:language>"), core);
        assertFalse(core.contains("<script>"), core);
    }

    @Test
    void odtMetadataCannotInjectMarkup() throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (OdtWriter writer = new OdtWriter(out, false)) {
            JsonModel.replay(Json.parse(evilJson(
                    "2024-01-02T03:04:05Z</meta:creation-date><script>alert(2)</script>",
                    "not-a-date", "en-GB")), writer, new ArrayList<>());
        }
        String meta = zipParts(out.toByteArray()).get("meta.xml");
        assertWellFormed(meta);
        assertFalse(meta.contains("<script>"), meta);
        assertFalse(meta.contains("not-a-date"), meta);
    }

    @Test
    void docMetaDropsInvalidDatesAndLanguageKeepsValidW3C() {
        DocMeta meta = new DocMeta("t", "a", null, null,
                "2024-01-02T05:04:05+02:00</dcterms:created><script>x</script>", "2024-03-04",
                Map.of(), "not a language!", "  urn:isbn:9780123456789  ");
        assertEquals("", meta.created());
        assertEquals("2024-03-04T00:00:00Z", meta.modified());
        assertEquals("", meta.language());
        assertEquals("urn:isbn:9780123456789", meta.identifier());

        DocMeta valid = new DocMeta("t", "a", null, null,
                "2024-01-02T05:04:05+02:00", "2024-03-04T05:06:07Z",
                Map.of(), "en-GB", null);
        assertEquals("2024-01-02T03:04:05Z", valid.created());
        assertEquals("2024-03-04T05:06:07Z", valid.modified());
        assertEquals("en-GB", valid.language());
        assertEquals(valid.withLanguage("fr").language(), "fr");
        assertEquals(valid.withIdentifier("urn:uuid:X").identifier(), "urn:uuid:X");
    }
}

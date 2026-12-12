package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Calendar;
import java.util.GregorianCalendar;
import java.util.TimeZone;
import java.util.zip.ZipFile;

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
}

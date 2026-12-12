package stirling.software.officeconvert.topdf;

import static org.junit.jupiter.api.Assertions.assertEquals;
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

class A11yCatalogLangTest {

    @TempDir
    Path dir;

    private String catalogLanguage(String name, byte[] content) throws IOException {
        Path in = Files.write(dir.resolve(name), content);
        Path out = dir.resolve(name + ".pdf");
        OfficeToPdf.convert(in, out, OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            assertTrue(doc.getNumberOfPages() >= 1);
            return doc.getDocumentCatalog().getLanguage();
        }
    }

    @Test
    void htmlLangBecomesTheCatalogLanguage() throws IOException {
        String html = "<!doctype html><html lang=\"en-GB\"><head><title>Words</title></head>"
                + "<body><h1>Heading</h1><p>Body words.</p></body></html>";
        assertEquals("en-GB", catalogLanguage("lang.html", html.getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void aMalformedHtmlLangIsDroppedNotCopied() throws IOException {
        String html = "<!doctype html><html lang=\"not a language!\"><head><title>Words</title></head>"
                + "<body><p>Body words.</p></body></html>";
        String lang = catalogLanguage("bad-lang.html", html.getBytes(StandardCharsets.UTF_8));
        // never the malformed value verbatim; a downstream detected tag (or none) is acceptable
        assertTrue(lang == null || lang.matches("[A-Za-z]{1,8}(-[A-Za-z0-9]{1,8})*"), String.valueOf(lang));
    }

    private static final String STYLES_DE =
            "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                    + "<w:styles xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\">"
                    + "<w:docDefaults><w:rPrDefault><w:rPr><w:lang w:val=\"de-DE\"/></w:rPr></w:rPrDefault>"
                    + "</w:docDefaults>"
                    + "<w:style w:type=\"paragraph\" w:default=\"1\" w:styleId=\"Normal\">"
                    + "<w:name w:val=\"Normal\"/></w:style></w:styles>";

    @Test
    void docxDefaultLanguageBecomesTheCatalogLanguage() throws IOException {
        byte[] docx = Fixtures.edit(Fixtures.docx("Body words"))
                .put("word/styles.xml", STYLES_DE)
                .bytes();
        assertEquals("de-DE", catalogLanguage("defaults.docx", docx));
    }

    @Test
    void docxCoreLanguageWinsOverTheDefault() throws IOException {
        String core = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<cp:coreProperties xmlns:cp=\"http://schemas.openxmlformats.org/package/2006/metadata/core-properties\""
                + " xmlns:dc=\"http://purl.org/dc/elements/1.1/\">"
                + "<dc:title>Words</dc:title><dc:language>en-GB</dc:language></cp:coreProperties>";
        byte[] docx = Fixtures.edit(Fixtures.docx("Body words"))
                .put("word/styles.xml", STYLES_DE)
                .put("docProps/core.xml", core)
                .bytes();
        assertEquals("en-GB", catalogLanguage("core-lang.docx", docx));
    }
}

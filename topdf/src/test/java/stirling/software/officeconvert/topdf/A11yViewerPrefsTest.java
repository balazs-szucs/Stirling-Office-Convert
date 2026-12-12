package stirling.software.officeconvert.topdf;

import static org.junit.jupiter.api.Assertions.assertFalse;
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

class A11yViewerPrefsTest {

    @TempDir
    Path dir;

    private boolean displaysTitle(String name, byte[] content) throws IOException {
        Path in = Files.write(dir.resolve(name), content);
        Path out = dir.resolve(name + ".pdf");
        OfficeToPdf.convert(in, out, OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            var prefs = doc.getDocumentCatalog().getViewerPreferences();
            return prefs != null && prefs.displayDocTitle();
        }
    }

    @Test
    void aTitledHtmlDocumentDisplaysItsTitle() throws IOException {
        String html = "<!doctype html><html><head><title>Titled Words</title></head>"
                + "<body><p>Body words.</p></body></html>";
        assertTrue(displaysTitle("titled.html", html.getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void aTitledDocxDocumentDisplaysItsTitle() throws IOException {
        String core = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<cp:coreProperties xmlns:cp=\"http://schemas.openxmlformats.org/package/2006/metadata/core-properties\""
                + " xmlns:dc=\"http://purl.org/dc/elements/1.1/\">"
                + "<dc:title>Docx Words</dc:title></cp:coreProperties>";
        byte[] docx = Fixtures.edit(Fixtures.docx("Body words")).put("docProps/core.xml", core).bytes();
        assertTrue(displaysTitle("titled.docx", docx));
    }

    @Test
    void anUntitledDocumentDoesNotClaimATitle() throws IOException {
        String html = "<!doctype html><html><body><p>Body words.</p></body></html>";
        assertFalse(displaysTitle("untitled.html", html.getBytes(StandardCharsets.UTF_8)));
    }
}

package stirling.software.officeconvert.topdf.html;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.junit.jupiter.api.Test;

import stirling.software.officeconvert.topdf.OfficeToPdf;

class HtmlMetadataTest {

    private static PDDocument convert(String head) throws Exception {
        String html = "<html><head><title>Html Meta Title</title>" + head + "</head>"
                + "<body><p>Body text for the metadata conversion check.</p></body></html>";
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        OfficeToPdf.convert(new ByteArrayInputStream(html.getBytes(StandardCharsets.UTF_8)), OfficeToPdf.Format.HTML,
                out, OfficeToPdf.Options.defaults());
        return Loader.loadPDF(out.toByteArray());
    }

    @Test
    void descriptionAndKeywordsBecomeSubjectAndKeywords() throws Exception {
        try (PDDocument doc = convert("<meta name=author content=\"Html Author\">"
                + "<meta name=description content=\"A described page\">"
                + "<meta name=keywords content=\"alpha, beta\">")) {
            var info = doc.getDocumentInformation();
            assertEquals("Html Meta Title", info.getTitle());
            assertEquals("Html Author", info.getAuthor());
            assertEquals("A described page", info.getSubject());
            assertEquals("alpha, beta", info.getKeywords());
        }
    }

    @Test
    void withoutTheMetaElementsSubjectAndKeywordsStayEmpty() throws Exception {
        try (PDDocument doc = convert("<meta name=author content=\"Html Author\">")) {
            var info = doc.getDocumentInformation();
            assertEquals("Html Meta Title", info.getTitle());
            assertEquals("Html Author", info.getAuthor());
            assertNull(info.getSubject());
            assertNull(info.getKeywords());
        }
    }
}

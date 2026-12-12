package stirling.software.officeconvert.topdf;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class A11yLinkAnnotTest {

    @TempDir
    Path dir;

    private PDDocument convert(String name, String html) throws IOException {
        Path in = Files.writeString(dir.resolve(name), html, StandardCharsets.UTF_8);
        Path out = dir.resolve(name + ".pdf");
        OfficeToPdf.convert(in, out, OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        return Loader.loadPDF(out.toFile());
    }

    @Test
    void anExternalLinkCarriesItsDestinationAsContents() throws IOException {
        String html = "<!doctype html><html><body><p>See "
                + "<a href=\"https://example.invalid/page\">the destination</a> now.</p></body></html>";
        try (PDDocument doc = convert("link.html", html)) {
            PDPage page = doc.getPage(0);
            List<PDAnnotationLink> links = page.getAnnotations().stream()
                    .filter(PDAnnotationLink.class::isInstance)
                    .map(PDAnnotationLink.class::cast)
                    .toList();
            assertEquals(1, links.size());
            assertEquals("https://example.invalid/page", links.get(0).getContents());
            assertEquals(COSName.S, page.getCOSObject().getCOSName(COSName.getPDFName("Tabs")));
        }
    }

    @Test
    void aPageWithoutAnnotationsHasNoTabsEntry() throws IOException {
        String html = "<!doctype html><html><body><p>Plain words, no links.</p></body></html>";
        try (PDDocument doc = convert("plain.html", html)) {
            PDPage page = doc.getPage(0);
            assertTrue(page.getAnnotations().isEmpty());
            assertNull(page.getCOSObject().getCOSName(COSName.getPDFName("Tabs")));
        }
    }

    @Test
    void anInternalAnchorLinkKeepsThePageTabOrderWithoutInventingContents() throws IOException {
        String html = "<!doctype html><html><body><p><a href=\"#target\">Jump</a></p>"
                + "<h2 id=\"target\">Target heading</h2></body></html>";
        try (PDDocument doc = convert("anchor.html", html)) {
            PDPage page = doc.getPage(0);
            assertTrue(page.getAnnotations().stream().anyMatch(PDAnnotationLink.class::isInstance));
            assertEquals(COSName.S, page.getCOSObject().getCOSName(COSName.getPDFName("Tabs")));
            for (var annot : page.getAnnotations()) {
                if (annot instanceof PDAnnotationLink link) {
                    // the destination name is an internal bookmark id, never a Contents description
                    assertNull(link.getContents());
                }
            }
        }
    }
}

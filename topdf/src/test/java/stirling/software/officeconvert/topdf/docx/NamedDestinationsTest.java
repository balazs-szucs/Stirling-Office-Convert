package stirling.software.officeconvert.topdf.docx;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDDocumentNameDestinationDictionary;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.destination.PDDestination;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageDestination;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageXYZDestination;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.topdf.OfficeToPdf;

class NamedDestinationsTest {

    @TempDir
    Path dir;

    private static int destPage(PDDocument doc, String name) throws Exception {
        PDDocumentNameDestinationDictionary dests = doc.getDocumentCatalog().getDests();
        assertNotNull(dests, "the catalog carries no /Dests table");
        PDDestination dest = dests.getDestination(name);
        assertNotNull(dest, "no named destination called " + name);
        return PDPageDestination.class.cast(dest).retrievePageNumber();
    }

    @Test
    void wordBookmarkBecomesANamedDestination() throws Exception {
        String body = "<w:p><w:hyperlink w:anchor=\"targetbookmark\">" + DocxDocRun("GoTarget")
                + "</w:hyperlink></w:p>"
                + "<w:p><w:r><w:br w:type=\"page\"/></w:r></w:p>"
                + "<w:p><w:bookmarkStart w:id=\"10\" w:name=\"targetbookmark\"/>"
                + DocxDocRun("TargetHeadingText")
                + "<w:bookmarkEnd w:id=\"10\"/></w:p>";
        DocxDoc.Rendered r = DocxDoc.render(dir, "nameddocx", new DocxDoc().body(body).bytes());
        try (PDDocument doc = r.open()) {
            assertEquals(1, destPage(doc, "targetbookmark"), "the name resolves to the target's page");
        }
    }

    private static String DocxDocRun(String text) {
        return "<w:r><w:t xml:space=\"preserve\">" + text + "</w:t></w:r>";
    }

    @Test
    void htmlIdBecomesANamedDestinationAndTheLinkStaysClickable() throws Exception {
        String html = "<style>@page{size:300pt 400pt;margin:30pt}p,h2{margin:0}</style>"
                + "<a href='#target-section'>Contents</a>"
                + "<h2 id=target-section style='page-break-before:always'>Target section</h2>";
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        OfficeToPdf.convert(new ByteArrayInputStream(html.getBytes(StandardCharsets.UTF_8)), OfficeToPdf.Format.HTML,
                out, OfficeToPdf.Options.defaults());
        try (PDDocument doc = Loader.loadPDF(out.toByteArray())) {
            assertEquals(2, doc.getNumberOfPages());
            assertEquals(1, destPage(doc, "target-section"), "the element id resolves to the second page");
            List<PDAnnotationLink> links = doc.getPage(0).getAnnotations().stream()
                    .filter(PDAnnotationLink.class::isInstance).map(PDAnnotationLink.class::cast).toList();
            assertEquals(1, links.size());
            PDPageXYZDestination dest = (PDPageXYZDestination) links.getFirst().getDestination();
            assertEquals(1, dest.retrievePageNumber());
        }
    }

    @Test
    void aDocumentWithoutBookmarksGetsNoDestsTable() throws Exception {
        DocxDoc.Rendered r = DocxDoc.render(dir, "plainnamed",
                new DocxDoc().body(DocxDoc.p("Just text")).bytes());
        try (PDDocument doc = r.open()) {
            assertNull(doc.getDocumentCatalog().getCOSObject().getItem(COSName.DESTS),
                    "no bookmarks, no named destination table");
            assertTrue(doc.getDocumentCatalog().getDests() == null
                    || doc.getDocumentCatalog().getDests().getDestination("anything") == null);
        }
    }
}

package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.junit.jupiter.api.Test;

/**
 * One conversion sanitizes the same document's page boxes at three gates (PdfFiles open,
 * PageReader construction, FixedHtml write). The per-page walk must run once per document;
 * later gates are no-ops, so a multi-page open pays one pass, not three.
 */
class PageBoxesSanitizeOnceTest {

    private static PDDocument degenerateDoc() {
        PDDocument doc = new PDDocument();
        PDPage page = new PDPage(PDRectangle.LETTER);
        page.setMediaBox(new PDRectangle(0, 0, 0, 0));
        page.setCropBox(new PDRectangle(0, 0, 0, 0));
        doc.addPage(page);
        return doc;
    }

    private static long runs() {
        return PageBoxes.SANITIZE_RUNS.get();
    }

    @Test
    void sanitizeRunsOncePerDocumentAcrossRepeatedGates() throws Exception {
        try (PDDocument doc = degenerateDoc()) {
            long before = runs();
            PageBoxes.sanitize(doc);
            PageBoxes.sanitize(doc);
            PageBoxes.sanitize(doc);
            assertEquals(before + 1, runs(), "three gates, one walk");
            PDRectangle media = doc.getPage(0).getMediaBox();
            assertTrue(media.getWidth() > 0 && media.getHeight() > 0, "the walk still repairs the box");
        }
    }

    @Test
    void aPageReaderConstructionSanitizesItsDocumentOnce() throws Exception {
        try (PDDocument doc = degenerateDoc()) {
            long before = runs();
            new PageReader(doc);
            PageBoxes.sanitize(doc);
            assertEquals(before + 1, runs(), "the reader gate consumed the one walk");
            assertTrue(doc.getPage(0).getCropBox().getWidth() > 0);
        }
    }

    @Test
    void distinctDocumentsEachSanitizeOnce() throws Exception {
        try (PDDocument a = degenerateDoc(); PDDocument b = degenerateDoc()) {
            long before = runs();
            PageBoxes.sanitize(a);
            PageBoxes.sanitize(b);
            assertEquals(before + 2, runs());
        }
    }
}

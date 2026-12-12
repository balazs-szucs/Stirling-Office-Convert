package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.List;

import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.junit.jupiter.api.Test;

class PdfFootprintHugePageCountTest {

    private static long allocated() {
        return ((com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean())
                .getCurrentThreadAllocatedBytes();
    }

    private static COSDictionary box(COSDictionary dict) {
        COSArray mediaBox = new COSArray();
        mediaBox.add(org.apache.pdfbox.cos.COSInteger.ZERO);
        mediaBox.add(org.apache.pdfbox.cos.COSInteger.ZERO);
        mediaBox.add(org.apache.pdfbox.cos.COSInteger.get(612));
        mediaBox.add(org.apache.pdfbox.cos.COSInteger.get(792));
        dict.setItem(COSName.MEDIA_BOX, mediaBox);
        return dict;
    }

    private static PDDocument wideDocument(int pages) {
        PDDocument doc = new PDDocument();
        COSDictionary root = doc.getDocumentCatalog().getPages().getCOSObject();
        COSDictionary page = box(new COSDictionary());
        page.setItem(COSName.TYPE, COSName.PAGE);
        page.setItem(COSName.PARENT, root);
        COSArray kids = new COSArray();
        for (int i = 0; i < pages; i++) {
            kids.add(page);
        }
        root.setItem(COSName.TYPE, COSName.PAGES);
        root.setItem(COSName.KIDS, kids);
        root.setInt(COSName.COUNT, pages);
        return doc;
    }

    @Test
    void aWidePageTreeIsScannedInOneWalkNotOneLookupPerSampledPage() throws IOException {
        int pages = 20_000;
        try (PDDocument doc = wideDocument(pages)) {
            assertEquals(pages, doc.getNumberOfPages());
            long before = allocated();
            long estimate = PdfFootprint.estimate(doc, 0, 0, 150f);
            long used = allocated() - before;
            assertTrue(used < (64L << 20),
                    "the scan re-resolved the root kids per page, allocated " + used);
            long model = PdfFootprint.SAMPLED_PAGES * PdfFootprint.SAMPLED_PAGE_BYTES
                    + (long) pages * PdfFootprint.PAGE_BYTES;
            assertEquals(model + PdfFootprint.UNSCANNED_PICTURE, estimate);
        }
    }

    @Test
    void aDeepPageTreeIsScannedWithoutRecursingTheChain() throws IOException {
        int depth = 5_000;
        try (PDDocument doc = new PDDocument()) {
            COSDictionary root = doc.getDocumentCatalog().getPages().getCOSObject();
            root.setItem(COSName.TYPE, COSName.PAGES);
            root.setInt(COSName.COUNT, 1);
            COSDictionary parent = root;
            List<COSDictionary> nodes = new ArrayList<>();
            for (int i = 0; i < depth; i++) {
                COSDictionary node = new COSDictionary();
                node.setItem(COSName.TYPE, COSName.PAGES);
                node.setItem(COSName.PARENT, parent);
                node.setInt(COSName.COUNT, 1);
                COSArray kids = new COSArray();
                kids.add(node);
                parent.setItem(COSName.KIDS, kids);
                nodes.add(node);
                parent = node;
            }
            COSDictionary page = box(new COSDictionary());
            page.setItem(COSName.TYPE, COSName.PAGE);
            page.setItem(COSName.PARENT, parent);
            COSArray kids = new COSArray();
            kids.add(page);
            parent.setItem(COSName.KIDS, kids);
            assertEquals(1, doc.getNumberOfPages());
            long before = allocated();
            long estimate = PdfFootprint.estimate(doc, 0, 0, 150f);
            long used = allocated() - before;
            assertTrue(used < (64L << 20), "the deep scan allocated " + used);
            assertEquals(PdfFootprint.SAMPLED_PAGE_BYTES + PdfFootprint.PAGE_BYTES, estimate);
        }
    }

    @Test
    void theWideTreeFixtureEstimatesTheSameValueInOneWalk() throws Exception {
        java.net.URL url = getClass().getResource("/synth/wide-page-tree/input.pdf");
        assertTrue(url != null, "synth fixture missing");
        java.nio.file.Path pdf = java.nio.file.Path.of(url.toURI());
        try (PDDocument doc = PdfFiles.open(pdf, "")) {
            assertEquals(3_000, doc.getNumberOfPages());
            long before = allocated();
            long estimate = PdfFootprint.estimate(doc, 0, 0, 150f);
            long used = allocated() - before;
            assertTrue(used < (64L << 20), "the fixture scan allocated " + used);
            long model = PdfFootprint.SAMPLED_PAGES * PdfFootprint.SAMPLED_PAGE_BYTES
                    + 3_000L * PdfFootprint.PAGE_BYTES;
            assertEquals(model + PdfFootprint.UNSCANNED_PICTURE, estimate);
        }
    }

    @Test
    void annotsPastTheScanBudgetStillRefuseTheEstimate() throws IOException {
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage();
            doc.addPage(page);
            COSArray annots = new COSArray();
            for (int i = 0; i < 30_000; i++) {
                COSDictionary annot = new COSDictionary();
                annot.setItem(COSName.SUBTYPE, COSName.getPDFName("Text"));
                annots.add(annot);
            }
            page.getCOSObject().setItem(COSName.ANNOTS, annots);
            assertEquals(Long.MAX_VALUE, PdfFootprint.estimate(doc, 0, 0, 150f));
        }
    }
}

package stirling.software.officeconvert.pdfa;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSInteger;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PageLabelRepairPdfATest {

    @TempDir Path dir;

    @Test
    void malformedPageLabelsAreRebuiltAndReported() throws Exception {
        Path in = dir.resolve("labels.pdf");
        try (PDDocument doc = new PDDocument()) {
            for (int i = 0; i < 4; i++) {
                Samples.page(doc);
            }
            COSDictionary first = new COSDictionary();
            first.setString(COSName.P, "FIRST-");
            first.setItem(COSName.S, COSName.D);
            COSDictionary second = new COSDictionary();
            second.setString(COSName.P, "SECOND-");
            second.setItem(COSName.S, COSName.D);
            COSArray nums = new COSArray();
            nums.add(COSInteger.get(0));
            nums.add(first);
            nums.add(COSInteger.get(0));
            nums.add(second);
            COSDictionary labels = new COSDictionary();
            labels.setItem(COSName.NUMS, nums);
            doc.getDocumentCatalog().getCOSObject().setItem(COSName.PAGE_LABELS, labels);
            doc.save(in.toFile());
        }
        Path out = dir.resolve("labels-pdfa.pdf");
        PdfToPdfA.Result result = PdfToPdfA.convert(in, out,
                PdfToPdfA.Options.defaults().level(PdfALevel.A2B));
        assertTrue(result.warnings().stream().anyMatch(w -> w.contains("page labels")),
                result.warnings().toString());
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            assertArrayEquals(new String[] {"SECOND-1", "SECOND-2", "SECOND-3", "SECOND-4"},
                    doc.getDocumentCatalog().getPageLabels().getLabelsByPageIndices());
        }
    }
}

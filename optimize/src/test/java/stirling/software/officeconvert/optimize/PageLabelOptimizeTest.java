package stirling.software.officeconvert.optimize;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.testing.DamagedPdf;

class PageLabelOptimizeTest {

    @TempDir Path dir;

    @Test
    void overlappingPageLabelRangesAreRebuilt() throws Exception {
        String page = "<< /Parent 1 0 R /MediaBox [0 0 612 792] /Resources 3 0 R /Type /Page /Contents [4 0 R] >>";
        DamagedPdf pdf = DamagedPdf.hello()
                .object(1, "<< /Kids [2 0 R 6 0 R 7 0 R 8 0 R 9 0 R 10 0 R] /Type /Pages /Count 6 >>")
                .object(5, "<< /Pages 1 0 R /Type /Catalog /PageLabels"
                        + " << /Nums [3 <</P(X-)/S/D/St 1>> 0 <</P(FIRST-)/S/D>> 0 <</P(SECOND-)/S/D>>] >> >>");
        for (int n = 6; n <= 10; n++) {
            pdf.object(n, page);
        }
        Path in = pdf.write(Files.createTempFile(dir, "labels-", ".pdf"));
        Path out = dir.resolve("labels-optimized.pdf");
        PdfOptimizer.Result result = PdfOptimizer.optimize(in, out,
                PdfOptimizer.Options.defaults().alwaysRewrite(true));
        assertTrue(result.warnings().stream().anyMatch(w -> w.contains("Page labels")), result.warnings().toString());
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            assertArrayEquals(new String[] {"SECOND-1", "SECOND-2", "SECOND-3", "X-1", "X-2", "X-3"},
                    doc.getDocumentCatalog().getPageLabels().getLabelsByPageIndices());
        }
    }
}

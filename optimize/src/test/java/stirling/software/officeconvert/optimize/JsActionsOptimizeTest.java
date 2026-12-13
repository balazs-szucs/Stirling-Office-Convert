package stirling.software.officeconvert.optimize;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.extract.JavaScriptActions;

/** The optimizer's rewrite keeps this fixture's JavaScript (packed in object streams) and says so. */
class JsActionsOptimizeTest {

    @TempDir Path dir;

    static final Path IN = Path.of("../core/src/test/resources/synth/js-actions/input.pdf");

    private static boolean stillHasJavaScript(Path pdf) throws Exception {
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            return JavaScriptActions.hasJavaScript(doc);
        }
    }

    @Test
    void aRewriteReportsTheJavaScriptItKept() throws Exception {
        Path out = dir.resolve("out.pdf");
        PdfOptimizer.Result result = PdfOptimizer.optimize(IN, out,
                PdfOptimizer.Options.defaults().alwaysRewrite(true));
        assertTrue(result.rewritten(), result::toString);
        assertTrue(stillHasJavaScript(out));
        assertTrue(result.warnings().stream()
                .anyMatch(w -> w.contains("JavaScript actions were kept in the rewritten PDF")), () -> result.warnings().toString());
    }
}

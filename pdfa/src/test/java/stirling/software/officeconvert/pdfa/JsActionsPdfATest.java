package stirling.software.officeconvert.pdfa;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.extract.JavaScriptActions;

/** PDF/A removal warnings name JavaScript where the removed actions held it, at every level. */
class JsActionsPdfATest {

    @TempDir Path dir;

    static final Path IN = Path.of("../core/src/test/resources/synth/js-actions/input.pdf");

    private static boolean stillHasJavaScript(Path pdf) throws Exception {
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            return JavaScriptActions.hasJavaScript(doc);
        }
    }

    @Test
    void pdfa2RemovesEveryJavaScriptActionAndNamesThem() throws Exception {
        Path out = dir.resolve("out.pdf");
        PdfToPdfA.Result result = PdfToPdfA.convert(IN, out,
                PdfToPdfA.Options.defaults().level(PdfALevel.A2B));
        assertFalse(stillHasJavaScript(out));
        assertTrue(result.warnings().stream().anyMatch(w -> w.contains("Removed document JavaScript triggers")),
                () -> result.warnings().toString());
        assertTrue(result.warnings().stream().anyMatch(w -> w.contains("Removed page JavaScript triggers")),
                () -> result.warnings().toString());
        assertTrue(result.warnings().stream()
                .anyMatch(w -> w.contains("Removed annotation JavaScript actions")), () -> result.warnings().toString());
        assertTrue(result.warnings().stream().anyMatch(w -> w.contains("Removed document JavaScript,")),
                () -> result.warnings().toString());
        assertTrue(result.warnings().stream().anyMatch(w -> w.contains("Removed a JavaScript action")),
                () -> result.warnings().toString());
    }

    @Test
    void pdfa4KeepsTheJavaScriptItAllowsAndStillNamesTheTriggersItRemoves() throws Exception {
        Path out = dir.resolve("out4.pdf");
        PdfToPdfA.Result result = PdfToPdfA.convert(IN, out,
                PdfToPdfA.Options.defaults().level(PdfALevel.A4));
        // PDF/A-4 allows JavaScript actions and the name tree, so they stay (see PdfA4FeaturesTest:
        // kept without a JavaScript warning); the converter never runs them
        assertTrue(stillHasJavaScript(out));
        assertFalse(result.warnings().stream().anyMatch(w -> w.contains("Removed a JavaScript action")),
                () -> result.warnings().toString());
        // the document and page triggers are still removed at PDF/A-4, and the warning names them
        assertTrue(result.warnings().stream().anyMatch(w -> w.contains("Removed document JavaScript triggers")),
                () -> result.warnings().toString());
        assertTrue(result.warnings().stream().anyMatch(w -> w.contains("Removed page JavaScript triggers")),
                () -> result.warnings().toString());
    }
}

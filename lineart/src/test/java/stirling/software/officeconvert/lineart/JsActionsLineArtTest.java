package stirling.software.officeconvert.lineart;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.extract.JavaScriptActions;

/** Line-art rewrites pictures only, so JavaScript survives unchanged, and the result says it was kept. */
class JsActionsLineArtTest {

    @TempDir Path dir;

    static final Path IN = Path.of("../core/src/test/resources/synth/js-actions/input.pdf");

    @Test
    void theResultSaysJavaScriptWasKeptAsItWas() throws Exception {
        Path out = dir.resolve("out.pdf");
        LineArt.Result result = LineArt.convert(IN, out, LineArt.Options.defaults());
        assertTrue(result.warnings().stream()
                .anyMatch(w -> w.contains("JavaScript actions were kept as they are")), () -> result.warnings().toString());
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            assertTrue(JavaScriptActions.hasJavaScript(doc));
        }
    }
}

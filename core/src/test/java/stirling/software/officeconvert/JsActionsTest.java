package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipFile;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.extract.JavaScriptActions;
import stirling.software.officeconvert.extract.Warnings;
import stirling.software.officeconvert.html.FixedHtml;

/** PDF JavaScript actions are never run, and a conversion that cannot keep them says so by name. */
class JsActionsTest {

    @TempDir Path dir;

    private static Path fixture(String name) throws URISyntaxException {
        URL url = JsActionsTest.class.getResource("/synth/js-actions/" + name);
        assertTrue(url != null, "missing synth fixture " + name);
        return Path.of(url.toURI());
    }

    private static boolean names(OfficeConvert.Result result, String fragment) {
        return result.warnings().stream().anyMatch(w -> w.contains(fragment));
    }

    private static void assertJavaScriptLeftOut(OfficeConvert.Result result) {
        assertTrue(result.partial(), result::toString);
        assertTrue(names(result, "Document JavaScript was left out"), result::toString);
        assertTrue(names(result, "Page JavaScript triggers were left out"), result::toString);
        assertTrue(names(result, "JavaScript actions on links, annotations or form fields were left out"),
                result::toString);
        assertTrue(result.warnings().stream().allMatch(w -> w.contains("not run")), result::toString);
    }

    @Test
    void theDetectorFindsTheFixtureJavaScript() throws Exception {
        try (PDDocument doc = Loader.loadPDF(fixture("input.pdf").toFile())) {
            assertTrue(JavaScriptActions.hasJavaScript(doc));
        }
    }

    @Test
    void textConversionKeepsOnlyTheVisibleTextAndNamesTheJavaScriptLeftOut() throws Exception {
        Path out = dir.resolve("out.txt");
        OfficeConvert.Result result = OfficeConvert.convertWithResult(fixture("input.pdf"), out);
        assertJavaScriptLeftOut(result);
        String expected;
        try (InputStream in = JsActionsTest.class.getResourceAsStream("/synth/js-actions/output.txt")) {
            expected = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        String text = Files.readString(out);
        assertEquals(expected, text);
        assertFalse(text.contains("app.alert"), text);
        assertFalse(text.contains("FD452_LINK"), text);
    }

    @Test
    void theTextApiReportsThroughTheSinkToo() throws Exception {
        try (Warnings.Sink sink = Warnings.open()) {
            String text = OfficeConvert.text(fixture("input.pdf"));
            assertTrue(text.contains("Visible text FD452"), text);
            assertTrue(sink.partial());
            assertTrue(sink.messages().stream().anyMatch(w -> w.contains("Document JavaScript")), () -> sink.messages().toString());
        }
    }

    @Test
    void documentConversionNamesTheJavaScriptAndCarriesNoPayload() throws Exception {
        Path out = dir.resolve("out.docx");
        assertJavaScriptLeftOut(OfficeConvert.convertWithResult(fixture("input.pdf"), out));
        StringBuilder all = new StringBuilder();
        try (ZipFile zip = new ZipFile(out.toFile())) {
            zip.stream().forEach(e -> {
                try {
                    all.append(new String(zip.getInputStream(e).readAllBytes(), StandardCharsets.UTF_8));
                } catch (IOException ignored) {
                    // a binary part (picture) carries no text to check
                }
            });
        }
        assertFalse(all.toString().contains("app.alert"));
        assertFalse(all.toString().toLowerCase().contains("javascript:"));
    }

    @Test
    void svgConversionNamesTheJavaScriptAndKeepsOnlyThePlainUriLink() throws Exception {
        Path out = dir.resolve("out.svg");
        try (Warnings.Sink sink = Warnings.open()) {
            PdfToSvg.convert(fixture("input.pdf"), out, PdfToSvg.Options.defaults());
            assertTrue(sink.messages().stream().anyMatch(w -> w.contains("Document JavaScript")), () -> sink.messages().toString());
            assertTrue(sink.messages().stream().anyMatch(w -> w.contains("links, annotations")), () -> sink.messages().toString());
        }
        String svg = Files.readString(out);
        assertTrue(svg.contains("https://example.invalid/fd452"), svg);
        assertFalse(svg.contains("example.invalid/chain"), svg);
        assertFalse(svg.contains("app.alert"), svg);
    }

    @Test
    void fixedHtmlConversionNamesTheJavaScriptAndKeepsOnlyThePlainUriLink() throws Exception {
        Path out = dir.resolve("fixed.html");
        try (Warnings.Sink sink = Warnings.open()) {
            PdfToHtml.convertFixed(fixture("input.pdf"), out, FixedHtml.Options.defaults());
            assertTrue(sink.messages().stream().anyMatch(w -> w.contains("Page JavaScript triggers")), () -> sink.messages().toString());
        }
        String html = Files.readString(out);
        assertTrue(html.contains("https://example.invalid/fd452"), html);
        assertFalse(html.contains("example.invalid/chain"), html);
        assertFalse(html.contains("app.alert"), html);
    }

    @Test
    void aDocumentWithoutJavaScriptReportsNothingLeftOut() throws Exception {
        Path pdf = dir.resolve("clean.pdf");
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage();
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.beginText();
                cs.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                cs.newLineAtOffset(72, 700);
                cs.showText("Plain text, no scripts");
                cs.endText();
            }
            doc.save(pdf.toFile());
        }
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            assertFalse(JavaScriptActions.hasJavaScript(doc));
        }
        OfficeConvert.Result result = OfficeConvert.convertWithResult(pdf, dir.resolve("clean.txt"));
        assertFalse(result.partial(), result::toString);
        assertTrue(result.warnings().isEmpty(), result::toString);
    }
}

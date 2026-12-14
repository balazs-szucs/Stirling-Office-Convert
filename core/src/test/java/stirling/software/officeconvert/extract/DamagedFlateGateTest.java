package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.Deflater;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.OfficeConvert;

/**
 * The strict inflate check behind damaged-stream attribution runs only when decoding signalled
 * damage (it threw, which the catch already attributes, or it produced no glyphs at all). A
 * healthy page with text must never pay a trial re-inflate of its content streams.
 */
class DamagedFlateGateTest {

    @TempDir Path dir;

    private static final String FONT = "<</Type/Font/Subtype/Type1/BaseFont/Helvetica/Encoding/WinAnsiEncoding>>";

    private static String stream(String data) {
        return "<</Length " + data.length() + ">>\nstream\n" + data + "\nendstream";
    }

    private static String stream(String dict, String data) {
        return "<< " + dict + " /Length " + data.length() + ">>\nstream\n" + data + "\nendstream";
    }

    private static String flateStream(String data) throws IOException {
        Deflater deflater = new Deflater();
        deflater.setInput(data.getBytes(StandardCharsets.ISO_8859_1));
        deflater.finish();
        byte[] buf = new byte[1024];
        int n = deflater.deflate(buf);
        deflater.end();
        String raw = new String(buf, 0, n, StandardCharsets.ISO_8859_1);
        return stream("/Filter/FlateDecode", raw);
    }

    private static String text(String words) {
        return "BT /F1 24 Tf 72 720 Td (" + words + ") Tj ET";
    }

    private Path write(String name, String... bodies) throws IOException {
        StringBuilder pdf = new StringBuilder("%PDF-1.4\n");
        for (int i = 0; i < bodies.length; i++) {
            pdf.append(i + 1).append(" 0 obj\n").append(bodies[i]).append("\nendobj\n");
        }
        Path path = dir.resolve(name);
        Files.write(path, pdf.toString().getBytes(StandardCharsets.ISO_8859_1));
        return path;
    }

    private static String page(int contents) {
        return "<</Type/Page/Parent 2 0 R/MediaBox[0 0 612 792]/Contents " + contents
                + " 0 R/Resources<</Font<</F1 7 0 R>>>>>>";
    }

    private static long flateChecks() {
        return GlyphCollector.FLATE_CHECKS.get();
    }

    @Test
    void aHealthyFlatePageIsNotReinflated() throws IOException {
        Path pdf = write("healthy-flate.pdf",
                "<</Type/Catalog/Pages 2 0 R>>",
                "<</Type/Pages/Kids[3 0 R]/Count 1/MediaBox[0 0 612 792]>>",
                page(4),
                flateStream(text("FirstPageText")),
                FONT,
                FONT,
                FONT);
        long before = flateChecks();
        OfficeConvert.Result result = OfficeConvert.convertWithResult(pdf, dir.resolve("healthy.docx"));
        assertFalse(result.partial(), result::toString);
        assertEquals(before, flateChecks(), "a page that decoded to glyphs never trial-inflates");
    }

    @Test
    void aSilentGarbageStreamIsStillCheckedAndAttributed() throws IOException {
        Path pdf = write("garbage-flate.pdf",
                "<</Type/Catalog/Pages 2 0 R>>",
                "<</Type/Pages/Kids[3 0 R 4 0 R]/Count 2/MediaBox[0 0 612 792]>>",
                page(5),
                page(6),
                stream(text("FirstPageText")),
                stream("/Filter/FlateDecode", "garbage-garbage-not-zlib"),
                FONT);
        long before = flateChecks();
        OfficeConvert.Result result = OfficeConvert.convertWithResult(pdf, dir.resolve("garbage.docx"));
        assertTrue(result.partial(), result::toString);
        assertTrue(result.warnings().stream()
                        .anyMatch(w -> w.contains("Page 2") && w.contains("damaged content stream")),
                result::toString);
        assertTrue(flateChecks() > before, "the silent page pays exactly the gated check");
    }

    @Test
    void aCleanTextlessFlatePageIsCheckedButNotWarned() throws IOException {
        Path pdf = write("textless-flate.pdf",
                "<</Type/Catalog/Pages 2 0 R>>",
                "<</Type/Pages/Kids[3 0 R 4 0 R]/Count 2/MediaBox[0 0 612 792]>>",
                page(5),
                page(6),
                stream(text("FirstPageText")),
                flateStream("q\nQ\n"),
                FONT);
        long before = flateChecks();
        OfficeConvert.Result result = OfficeConvert.convertWithResult(pdf, dir.resolve("textless.docx"));
        assertFalse(result.partial(), result::toString);
        assertTrue(flateChecks() > before, "a page that decoded silently is checked once");
    }
}

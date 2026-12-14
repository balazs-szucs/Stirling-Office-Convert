package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * A conversion must say when the damage was already in the PDF, so a blank or missing page is not blamed on the
 * conversion (and real converter losses are not hidden behind it). Hand-written PDFs without an xref table, as
 * elsewhere in this suite; the tolerant opener rebuilds what it can and the conversion reports the rest.
 */
class DamagedInputAttributionTest {

    @TempDir Path dir;

    private static final String FONT = "<</Type/Font/Subtype/Type1/BaseFont/Helvetica/Encoding/WinAnsiEncoding>>";

    private static String stream(String data) {
        return "<</Length " + data.length() + ">>\nstream\n" + data + "\nendstream";
    }

    private static String stream(String dict, String data) {
        return "<< " + dict + " /Length " + data.length() + ">>\nstream\n" + data + "\nendstream";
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

    private static String[] twoPages(String pageTwo, String pageTwoStream) {
        return new String[] {
            "<</Type/Catalog/Pages 2 0 R>>",
            "<</Type/Pages/Kids[3 0 R 4 0 R]/Count 2/MediaBox[0 0 612 792]>>",
            page(5),
            pageTwo,
            stream(text("FirstPageText")),
            pageTwoStream,
            FONT,
        };
    }

    @Test
    void aDamagedContentStreamIsReportedAsDamageInThePdf() throws IOException {
        Path pdf = write("broken-stream.pdf",
                twoPages(page(6), stream("/Filter/FlateDecode", "garbage-garbage-not-zlib")));
        OfficeConvert.Result result = OfficeConvert.convertWithResult(pdf, dir.resolve("broken-stream.docx"));
        assertTrue(result.partial(), result::toString);
        assertTrue(result.warnings().stream()
                        .anyMatch(w -> w.contains("Page 2") && w.contains("damaged content stream")),
                result::toString);
    }

    @Test
    void contentsPointingAtAMissingObjectAreReported() throws IOException {
        String[] bodies = twoPages("<</Type/Page/Parent 2 0 R/MediaBox[0 0 612 792]/Contents 99 0 R"
                + "/Resources<</Font<</F1 7 0 R>>>>>>", stream(text("LostPageText")));
        Path pdf = write("missing-contents.pdf", bodies);
        OfficeConvert.Result result = OfficeConvert.convertWithResult(pdf, dir.resolve("missing-contents.docx"));
        assertTrue(result.partial(), result::toString);
        assertTrue(result.warnings().stream()
                        .anyMatch(w -> w.contains("Page 2") && w.contains("contents are missing")),
                result::toString);
    }

    @Test
    void aRebuiltPageTreeIsNoted() throws IOException {
        String[] bodies = twoPages("not a dictionary at all {{{", stream(text("LostPageText")));
        Path pdf = write("garbled-page.pdf", bodies);
        OfficeConvert.Result result = OfficeConvert.convertWithResult(pdf, dir.resolve("garbled-page.docx"));
        assertEquals(2, result.pages(), result::toString);
        assertTrue(result.warnings().stream().anyMatch(w -> w.contains("page tree was not well formed")),
                result::toString);
    }

    @Test
    void aCleanPdfWithALegitimatelyBlankPageReportsNothing() throws IOException {
        Path pdf = write("clean.pdf",
                "<</Type/Catalog/Pages 2 0 R>>",
                "<</Type/Pages/Kids[3 0 R 4 0 R 5 0 R]/Count 3/MediaBox[0 0 612 792]>>",
                page(6),
                "<</Type/Page/Parent 2 0 R/MediaBox[0 0 612 792]/Resources<</Font<</F1 7 0 R>>>>>>",
                page(8),
                stream(text("FirstPageText")),
                FONT,
                stream(text("ThirdPageText")));
        assertEquals(new OfficeConvert.Result(3, List.of(), false),
                OfficeConvert.convertWithResult(pdf, dir.resolve("clean.docx")));
    }

    @Test
    void aPdfThatOnlyOpensAfterASalvageRebuildSaysSo() throws IOException {
        // No catalog or page tree at all: the normal parse cannot open it, so the opener rebuilds both by scanning.
        Path pdf = dir.resolve("no-catalog.pdf");
        String body = "%PDF-1.4\n"
                + "3 0 obj\n<</Type/Page/MediaBox[0 0 612 792]/Contents 5 0 R"
                + "/Resources<</Font<</F1 7 0 R>>>>>>\nendobj\n"
                + "4 0 obj\n<</Type/Page/MediaBox[0 0 612 792]/Contents 6 0 R"
                + "/Resources<</Font<</F1 7 0 R>>>>>>\nendobj\n"
                + "5 0 obj\n" + stream(text("FirstPageText")) + "\nendobj\n"
                + "6 0 obj\n" + stream(text("SecondPageText")) + "\nendobj\n"
                + "7 0 obj\n" + FONT + "\nendobj\n"
                + "trailer\n<</Root 99 0 R>>\nstartxref\n0\n%%EOF\n";
        Files.write(pdf, body.getBytes(StandardCharsets.ISO_8859_1));
        OfficeConvert.Result result = OfficeConvert.convertWithResult(pdf, dir.resolve("no-catalog.docx"));
        assertTrue(result.warnings().stream()
                        .anyMatch(w -> w.startsWith("The PDF was damaged past its own repair data")),
                result::toString);
        assertTrue(result.partial(), result::toString);
        assertFalse(result.warnings().isEmpty());
    }
}

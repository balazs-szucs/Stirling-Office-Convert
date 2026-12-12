package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.testing.DamagedPdf;

class XrefCompletenessTest {

    @TempDir Path dir;

    private static String text(PDDocument doc) throws IOException {
        return new PDFTextStripper().getText(doc).strip();
    }

    private Path write(byte[] bytes) throws IOException {
        Path file = Files.createTempFile(dir, "incomplete-", ".pdf");
        Files.write(file, bytes);
        return file;
    }

    private Path fixture(String name) throws IOException {
        try (InputStream in = getClass().getResourceAsStream("/synth/xref-completeness/" + name)) {
            return write(in.readAllBytes());
        }
    }

    // Rewrites the xref entry of the nth object (1-based, in xref order) to point at another object.
    private static byte[] shiftEntry(byte[] pdf, int nthObjectEntry, String targetHeader) {
        String s = new String(pdf, StandardCharsets.ISO_8859_1);
        int target = s.indexOf(targetHeader);
        assertTrue(target >= 0, targetHeader);
        Matcher entries = Pattern.compile("(\\d{10}) 00000 n").matcher(s);
        for (int i = 0; i < nthObjectEntry; i++) {
            assertTrue(entries.find());
        }
        String lied = s.substring(0, entries.start(1)) + String.format("%010d", target)
                + s.substring(entries.end(1));
        return lied.getBytes(StandardCharsets.ISO_8859_1);
    }

    private static String content(String marker) {
        String data = "BT\n/F0 36. Tf\n(" + marker + ") Tj\nET\n";
        return "<< /Length " + data.length() + " >>\nstream\n" + data + "\nendstream";
    }

    @Test
    void aContentsEntryPointingAtAnotherObjectIsRebuiltByScan() throws IOException {
        // hello() xref order is objects 1..5; entry 4 is the content stream.
        byte[] lied = shiftEntry(DamagedPdf.hello().bytes(), 4, "3 0 obj");
        try (PDDocument doc = PdfFiles.open(write(lied), null)) {
            assertEquals("Hello PDF-world!", text(doc));
        }
    }

    @Test
    void aBogusCompressedEntryForAContentStreamIsRecovered() throws IOException {
        try (PDDocument doc = PdfFiles.open(fixture("input-type2-entry.pdf"), null)) {
            String text = text(doc);
            assertTrue(text.contains("P1ALPHAone"), text);
            assertTrue(text.contains("P2BRAVOtwo"), text);
            assertTrue(text.contains("P3CHARLIEthree"), text);
            assertNotNull(PdfFiles.repairs(doc).salvaged());
        }
    }

    @Test
    void aLyingPredictorColumnsLieIsRecovered() throws IOException {
        try (PDDocument doc = PdfFiles.open(fixture("input-predictor-columns.pdf"), null)) {
            String text = text(doc);
            assertTrue(text.contains("P1ALPHAone"), text);
            assertTrue(text.contains("P2BRAVOtwo"), text);
            assertTrue(text.contains("P3CHARLIEthree"), text);
        }
    }

    @Test
    void anXrefPredictorColumnsLieRecoversOrFailsLoudly() throws IOException {
        // MU02 gap2 shape: the xref stream decodes to garbage offsets but PDFBox still opens.
        // Empty-but-successful is the failure being guarded against.
        Path in = fixture("input-xref-predictor-columns99.pdf");
        try (PDDocument doc = PdfFiles.open(in, null)) {
            String text = text(doc);
            assertTrue(text.contains("HelloMU02"),
                    "opened without the page text and without failing: " + text);
        } catch (IOException e) {
            assertTrue(e.getMessage().contains("could not be opened"), e.getMessage());
        }
    }

    @Test
    void aBadContentsOffsetOnTheLastPageIsRebuiltByScanAtOpenAsStored() throws IOException {
        // RD10-E shape: page 2's Contents entry points at the font object.
        try (PDDocument doc = PdfFiles.openAsStored(fixture("input-bad-contents-offset.pdf"), null)) {
            String text = text(doc);
            assertTrue(text.contains("PAGEONETEXTALPHA11"), text);
            assertTrue(text.contains("PAGE2TEXTDELTA4444"), text);
            assertNotNull(PdfFiles.repairs(doc).salvaged());
        }
    }

    @Test
    void aBadContentsOffsetOnAMiddlePageIsRecoveredWhenThatPageIsRead() throws IOException {
        // Xref-stream entry for the middle page's content claims type 2 in a nonexistent
        // object stream: first/last probes pass, so only the use-time fallback can recover it.
        try (PDDocument doc = PdfFiles.open(fixture("input-type2-middle.pdf"), null)) {
            assertNull(PdfFiles.repairs(doc).salvaged());
            List<PageData> pages = new ArrayList<>();
            new PageReader(doc).read(0, 2, false, pages::add);
            StringBuilder all = new StringBuilder();
            for (PageData page : pages) {
                page.glyphs().forEach(g -> all.append(g.text));
            }
            assertTrue(all.toString().contains("P2BRAVOtwo"), all.toString());
            assertNotNull(PdfFiles.repairs(doc).salvaged());
        }
    }

    @Test
    void aCleanLargeDocumentDoesNotTriggerAScanRebuild() throws IOException {
        DamagedPdf pdf = DamagedPdf.hello();
        StringBuilder kids = new StringBuilder();
        for (int i = 0; i < 500; i++) {
            int page = 100 + i;
            int contents = 1000 + i;
            kids.append(page).append(" 0 R ");
            pdf.object(page, "<< /Parent 1 0 R /MediaBox [0 0 612 792] /Resources 3 0 R /Type /Page "
                    + "/Contents [" + contents + " 0 R] >>");
            pdf.object(contents, content("Page" + (i + 1) + "MARKER"));
        }
        pdf.object(1, "<< /Kids [" + kids + "] /Type /Pages /Count 500 >>");
        try (PDDocument doc = PdfFiles.open(pdf.write(dir.resolve("big500.pdf")), null)) {
            assertEquals(500, doc.getNumberOfPages());
            assertNull(PdfFiles.repairs(doc).salvaged());
            assertTrue(text(doc).contains("Page500MARKER"));
        }
    }
}

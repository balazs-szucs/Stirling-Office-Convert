package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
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

    @Test
    void aContentsEntryPointingAtAnotherObjectIsRebuiltByScan() throws IOException {
        byte[] pdf = DamagedPdf.hello().bytes();
        String s = new String(pdf, StandardCharsets.ISO_8859_1);
        int pageOffset = s.indexOf("3 0 obj");
        Matcher entries = Pattern.compile("(\\d{10}) 00000 n").matcher(s);
        for (int i = 0; i < 4; i++) {
            assertTrue(entries.find());
        }
        String lied = s.substring(0, entries.start(1)) + String.format("%010d", pageOffset)
                + s.substring(entries.end(1));
        try (PDDocument doc = PdfFiles.open(write(lied.getBytes(StandardCharsets.ISO_8859_1)), null)) {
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
}

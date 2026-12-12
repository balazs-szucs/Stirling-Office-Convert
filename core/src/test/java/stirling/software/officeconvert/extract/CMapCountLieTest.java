package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CMapCountLieTest {

    @TempDir Path dir;

    private static byte[] fixture() throws IOException {
        try (InputStream in = CMapCountLieTest.class
                .getResourceAsStream("/synth/cmap-count-lie/input.pdf")) {
            assertNotNull(in, "synth/cmap-count-lie/input.pdf");
            return in.readAllBytes();
        }
    }

    private static byte[] withCount(String count) throws IOException {
        String text = new String(fixture(), StandardCharsets.ISO_8859_1);
        return text.replace("00 beginbfchar", count + " beginbfchar")
                .getBytes(StandardCharsets.ISO_8859_1);
    }

    private Path write(String name, byte[] bytes) throws IOException {
        Path file = dir.resolve(name);
        Files.write(file, bytes);
        return file;
    }

    private static String textOf(Path file) throws IOException {
        try (PDDocument doc = PdfFiles.open(file, null)) {
            return new PDFTextStripper().getText(doc);
        }
    }

    private void assertWord(String name, byte[] bytes) throws IOException {
        String text = textOf(write(name, bytes));
        assertTrue(text.contains("CmapWords"), text);
    }

    @Test
    void theUndamagedCMapReads() throws IOException {
        assertWord("cmap-clean.pdf", withCount("10"));
    }

    @Test
    void aZeroCountIsRecovered() throws IOException {
        assertWord("cmap-zero.pdf", fixture());
    }

    @Test
    void aHugeCountIsRecovered() throws IOException {
        assertWord("cmap-huge.pdf", withCount("99"));
    }

    @Test
    void aMistypedBeginKeywordIsRecovered() throws IOException {
        String text = new String(withCount("10"), StandardCharsets.ISO_8859_1)
                .replace("beginbfchar", "beginbfchaX");
        assertWord("cmap-typo.pdf", text.getBytes(StandardCharsets.ISO_8859_1));
    }

    @Test
    void aTruncatedCMapKeepsThePairsThatSurvive() throws IOException {
        String clean = new String(withCount("10"), StandardCharsets.ISO_8859_1);
        int cut = clean.indexOf("<65>");
        int end = clean.indexOf("endstream", cut);
        String truncated = clean.substring(0, cut) + "endstream" + clean.substring(end + 9);
        String text = textOf(write("cmap-truncated.pdf",
                truncated.getBytes(StandardCharsets.ISO_8859_1)));
        assertTrue(text.contains("Cmap"), text);
    }
}

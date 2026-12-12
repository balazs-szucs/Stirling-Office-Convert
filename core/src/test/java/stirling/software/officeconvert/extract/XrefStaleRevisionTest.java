package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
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

class XrefStaleRevisionTest {

    @TempDir Path dir;

    private static String text(PDDocument doc) throws IOException {
        return new PDFTextStripper().getText(doc).strip();
    }

    private Path write(byte[] bytes) throws IOException {
        Path file = Files.createTempFile(dir, "stale-", ".pdf");
        Files.write(file, bytes);
        return file;
    }

    private Path fixture(String name) throws IOException {
        try (InputStream in = getClass().getResourceAsStream("/synth/xref-stale-revision/" + name)) {
            return write(in.readAllBytes());
        }
    }

    private static byte[] revised(String tail) {
        String base = new String(DamagedPdf.hello().bytes(), StandardCharsets.ISO_8859_1);
        Matcher sx = Pattern.compile("startxref\\n(\\d+)").matcher(base);
        assertTrue(sx.find());
        int rev1Xref = Integer.parseInt(sx.group(1));
        String content = DamagedPdf.HELLO.replace("Hello PDF-world!", "Hello REVISED-world!");
        String seg = "4 0 obj\n<< /Length " + content.getBytes(StandardCharsets.ISO_8859_1).length
                + " >>\nstream\n" + content + "\nendstream\nendobj\n";
        int off = base.length();
        String xref = "xref\n4 1\n" + String.format("%010d", off) + " 00000 n \n";
        int xpos = off + seg.length();
        String sxValue = tail.equals("sxrev1") ? String.valueOf(rev1Xref) : String.valueOf(xpos);
        String out = base + seg + xref + "trailer\n<< /Size 6 /Root 5 0 R /Prev " + rev1Xref + " >>\n"
                + "startxref\n" + sxValue + "\n" + (tail.equals("noeof") ? "" : "%%EOF\n");
        return out.getBytes(StandardCharsets.ISO_8859_1);
    }

    @Test
    void aFinalStartxrefPointingAtTheFirstRevisionServesTheLatestObject() throws IOException {
        try (PDDocument doc = PdfFiles.open(write(revised("sxrev1")), null)) {
            assertEquals("Hello REVISED-world!", text(doc));
        }
    }

    @Test
    void aMissingFinalEofServesTheLatestObject() throws IOException {
        try (PDDocument doc = PdfFiles.open(write(revised("noeof")), null)) {
            assertEquals("Hello REVISED-world!", text(doc));
        }
    }

    @Test
    void anIntactIncrementalFileIsParsedAsStored() throws IOException {
        try (PDDocument doc = PdfFiles.open(write(revised("")), null)) {
            assertEquals("Hello REVISED-world!", text(doc));
            assertNull(PdfFiles.repairs(doc).salvaged());
        }
    }

    @Test
    void aStartxrefIntoTheObjectAreaServesTheLatestRevision() throws IOException {
        try (PDDocument doc = PdfFiles.open(fixture("input-startxref-to-content.pdf"), null)) {
            String text = text(doc);
            assertTrue(text.contains("P1ALPHAone"), text);
            assertTrue(text.contains("P2REVISEDtwo"), text);
            assertFalse(text.contains("P2BRAVOtwo"), text);
            assertTrue(text.contains("P3CHARLIEthree"), text);
        }
    }

    @Test
    void aMissingTrailingEofServesTheLatestRevision() throws IOException {
        try (PDDocument doc = PdfFiles.open(fixture("input-eof-missing.pdf"), null)) {
            String text = text(doc);
            assertTrue(text.contains("P2REVISEDtwo"), text);
            assertFalse(text.contains("P2BRAVOtwo"), text);
        }
    }
}

package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.TreeMap;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Salvage rebuild over multi-revision incremental chains: the latest page
 * tree is authoritative, so pages deleted from {@code /Kids} or superseded by
 * a new page object in a later revision must not be resurrected from their
 * old bodies, and interleaved revisions must not leak into a neighbouring
 * object's head (which once counted the catalog as a page). Synth PDFs are
 * built in-test (classic xref tables, 20-byte entries).
 */
class SalvageIncrementalChainTest {

    @TempDir Path dir;

    private static String content(String token) {
        return "BT /F1 24 Tf 72 720 Td (" + token + ") Tj ET";
    }

    private static String stream(String data) {
        return "<< /Length " + data.length() + " >>\nstream\n" + data + "\nendstream";
    }

    private static String page(int contents) {
        return "<< /Type /Page /Parent 2 0 R /Contents " + contents
                + " 0 R /MediaBox [0 0 612 792] /Resources << /Font << /F1 6 0 R >> >> >>";
    }

    /** Incremental builder: revisions append objects plus a classic xref section. */
    private static final class Synth {
        private final StringBuilder out = new StringBuilder("%PDF-1.7\n");
        private int prev = -1;

        Map<Integer, Integer> emit(Map<Integer, String> objects) {
            Map<Integer, Integer> offsets = new TreeMap<>();
            for (Map.Entry<Integer, String> e : new TreeMap<>(objects).entrySet()) {
                offsets.put(e.getKey(), out.length());
                out.append(e.getKey()).append(" 0 obj\n").append(e.getValue()).append("\nendobj\n");
            }
            return offsets;
        }

        void xref(Map<Integer, Integer> entries) {
            int start = out.length();
            out.append("xref\n");
            for (Map.Entry<Integer, Integer> e : new TreeMap<>(entries).entrySet()) {
                out.append(e.getKey()).append(" 1\n");
                out.append(String.format("%010d 00000 n\r\n", e.getValue()));
            }
            out.append("trailer\n<< /Size 14 /Root 1 0 R /Info 7 0 R");
            if (prev >= 0) {
                out.append(" /Prev ").append(prev);
            }
            out.append(" >>\nstartxref\n").append(start).append("\n%%EOF\n");
            prev = start;
        }

        void corruptLastStartxref(int delta) {
            int at = out.lastIndexOf("startxref\n");
            int from = at + "startxref\n".length();
            int to = out.indexOf("\n", from);
            int value = Integer.parseInt(out.substring(from, to).toString()) + delta;
            out.replace(from, to, Integer.toString(value));
        }

        byte[] bytes() {
            return out.toString().getBytes(StandardCharsets.ISO_8859_1);
        }
    }

    private static Synth twoPageBase() {
        Synth synth = new Synth();
        synth.xref(synth.emit(Map.of(
                1, "<< /Type /Catalog /Pages 2 0 R >>",
                2, "<< /Type /Pages /Kids [3 0 R 4 0 R] /Count 2 >>",
                3, page(5),
                4, page(9),
                5, stream(content("ONE-A")),
                6, "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>",
                9, stream(content("ONE-B")),
                7, "<< /Title (TITLE-ONE) /Author (Ann) >>")));
        return synth;
    }

    private Salvage.Rebuilt rebuild(Synth synth, String name) throws IOException {
        Path in = Files.write(dir.resolve(name + ".pdf"), synth.bytes());
        Path rebuilt = dir.resolve(name + "-salvaged.pdf");
        Salvage.Rebuilt result = Salvage.rebuild(in, rebuilt);
        assertNotNull(result, name);
        return result;
    }

    private static String text(Path pdf) throws IOException {
        try (PDDocument doc = PdfFiles.open(pdf, null)) {
            return new PDFTextStripper().getText(doc);
        }
    }

    @Test
    void pageDeletedFromKidsIsNotResurrected() throws IOException {
        Synth synth = twoPageBase();
        synth.xref(synth.emit(Map.of(2, "<< /Type /Pages /Kids [3 0 R] /Count 1 >>")));
        synth.corruptLastStartxref(29);
        assertEquals(1, rebuild(synth, "deleted").pages());
        String text = text(dir.resolve("deleted-salvaged.pdf"));
        assertTrue(text.contains("ONE-A"), text);
        assertFalse(text.contains("ONE-B"), text);
    }

    @Test
    void pageSupersededByNewObjectIsNotResurrected() throws IOException {
        Synth synth = twoPageBase();
        synth.xref(synth.emit(Map.of(
                8, page(5),
                2, "<< /Type /Pages /Kids [8 0 R 4 0 R] /Count 2 >>",
                5, stream(content("TWO-A")))));
        synth.corruptLastStartxref(29);
        assertEquals(2, rebuild(synth, "replaced").pages());
        String text = text(dir.resolve("replaced-salvaged.pdf"));
        assertTrue(text.contains("TWO-A"), text);
        assertTrue(text.contains("ONE-B"), text);
    }

    @Test
    void catalogRevisionIsNotCountedAsPage() throws IOException {
        Synth synth = twoPageBase();
        // Rev2 rewrites the catalog/pages/page (signing-style revision); rev3
        // rewrites the page again. Interleaved revision bytes used to leak
        // into the catalog's scan span and count it as a third page.
        synth.xref(synth.emit(Map.of(
                1, "<< /Type /Catalog /Pages 2 0 R /AcroForm << /Fields [] /SigFlags 3 >> >>",
                3, page(5),
                5, stream(content("TWO-A")))));
        synth.xref(synth.emit(Map.of(3, page(5))));
        assertEquals(2, rebuild(synth, "catalog").pages());
        String text = text(dir.resolve("catalog-salvaged.pdf"));
        assertTrue(text.contains("TWO-A"), text);
        assertTrue(text.contains("ONE-B"), text);
    }
}

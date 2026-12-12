package stirling.software.officeconvert.topdf.html;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.topdf.OfficeToPdf;

/**
 * A table inside a {@code break-inside:avoid} box (or on a table that avoids breaks itself) is held
 * whole across pages, like an avoiding paragraph box. A table taller than a page still breaks.
 * Page geometry: 200x280pt at 20pt margins, 10pt/10pt lines, 24 lines per page.
 */
class It16AvoidTableTest {

    @TempDir
    Path dir;

    record Word(String text, int page, float top) {}

    record Laid(int pages, List<Word> words) {
        Word word(String text) {
            return words.stream().filter(w -> w.text().equals(text)).findFirst()
                    .orElseThrow(() -> new AssertionError(text + " not found in " + words));
        }
    }

    Laid lay(String body) throws IOException {
        String html = """
                <!doctype html><html><head><meta charset=utf-8><style>
                @page{size:200pt 280pt;margin:20pt}
                body{margin:0}
                p{margin:0;padding:0;font-size:10pt;line-height:10pt}
                table{border-collapse:collapse;margin:0;border:0}
                td{padding:0;margin:0;font-size:10pt;line-height:10pt;border:0}
                </style></head><body>
                """ + body + "</body></html>";
        Path in = Files.writeString(dir.resolve("page.html"), html);
        Path out = dir.resolve("page.pdf");
        OfficeToPdf.convert(in, out, OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            List<Word> words = new ArrayList<>();
            PDFTextStripper stripper = new PDFTextStripper() {
                @Override
                protected void writeString(String text, List<TextPosition> positions) throws IOException {
                    List<TextPosition> run = new ArrayList<>();
                    for (TextPosition p : positions) {
                        boolean apart = !run.isEmpty()
                                && Math.abs(run.getLast().getXDirAdj() + run.getLast().getWidthDirAdj()
                                        - p.getXDirAdj()) > 2;
                        if (p.getUnicode().isBlank() || apart) {
                            add(run);
                            run.clear();
                        }
                        if (!p.getUnicode().isBlank()) {
                            run.add(p);
                        }
                    }
                    add(run);
                    super.writeString(text, positions);
                }

                private void add(List<TextPosition> run) {
                    if (run.isEmpty()) {
                        return;
                    }
                    StringBuilder sb = new StringBuilder();
                    run.forEach(p -> sb.append(p.getUnicode()));
                    words.add(new Word(sb.toString(), getCurrentPageNo(), run.getFirst().getYDirAdj()));
                }
            };
            stripper.getText(doc);
            return new Laid(doc.getNumberOfPages(), words);
        }
    }

    static String filler(int n) {
        StringBuilder sb = new StringBuilder();
        for (int i = 1; i <= n; i++) sb.append("<p>f").append(String.format("%02d", i)).append("</p>");
        return sb.toString();
    }

    static String tableRows(String stem, int n) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < n; i++) sb.append("<tr><td>").append(stem).append((char) ('a' + i))
                .append("</td><td>x</td></tr>");
        return sb.toString();
    }

    @Test
    void aTableInAnAvoidingBoxMovesWholeToTheNextPage() throws IOException {
        // 20 filler lines leave room for 4 of the table's 6 rows
        Laid l = lay(filler(20) + "<div style='break-inside:avoid'><table>" + tableRows("KTR", 6)
                + "</table></div>");
        assertEquals(2, l.pages());
        for (char c = 'a'; c <= 'f'; c++) {
            assertEquals(2, l.word("KTR" + c).page(), "KTR" + c);
        }
    }

    @Test
    void aTableThatAvoidsBreaksItselfMovesWholeToTheNextPage() throws IOException {
        Laid l = lay(filler(20) + "<table style='break-inside:avoid'>" + tableRows("KTR", 6) + "</table>");
        assertEquals(2, l.pages());
        for (char c = 'a'; c <= 'f'; c++) {
            assertEquals(2, l.word("KTR" + c).page(), "KTR" + c);
        }
    }

    @Test
    void anAvoidingTableTallerThanAPageStillBreaksWithoutLosingRows() throws IOException {
        StringBuilder big = new StringBuilder();
        for (int i = 1; i <= 30; i++) big.append("<tr><td>BIG").append(String.format("%02d", i))
                .append("</td><td>x</td></tr>");
        Laid l = lay(filler(4) + "<div style='break-inside:avoid'><table>" + big + "</table></div>");
        assertEquals(2, l.pages());
        assertEquals(1, l.word("BIG01").page());
        assertEquals(2, l.word("BIG30").page());
        assertTrue(l.pages() == 2, "no blank page invented: " + l.pages());
    }
}

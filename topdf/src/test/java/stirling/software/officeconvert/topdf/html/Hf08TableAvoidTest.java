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

/** A native table (or one row group in it) that asks to avoid breaks moves whole to the next page
 * when it fits there; one taller than a page still breaks. */
class Hf08TableAvoidTest {

    @TempDir
    Path dir;

    record Word(String text, int page) {}

    record Laid(int pages, String text, List<Word> words) {
        Word word(String t) {
            return words.stream().filter(w -> w.text().equals(t)).findFirst()
                    .orElseThrow(() -> new AssertionError(t + " not found in " + words));
        }
    }

    Laid lay(String html) throws IOException {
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
                        boolean apart = !run.isEmpty() && Math.abs(run.getLast().getXDirAdj()
                                + run.getLast().getWidthDirAdj() - p.getXDirAdj()) > 2;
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
                    words.add(new Word(sb.toString(), getCurrentPageNo()));
                }
            };
            String text = stripper.getText(doc);
            return new Laid(doc.getNumberOfPages(), text, words);
        }
    }

    // Filler that leaves the first rows of what follows at the foot of page one
    private static String filler(int paragraphs) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < paragraphs; i++) {
            sb.append("<p>Fill").append(i).append(" filler words to fill the page up</p>");
        }
        return sb.toString();
    }

    private static String rows(String prefix, int count, int lines) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < count; i++) {
            sb.append("<tr><td><p>").append(prefix).append(i).append("Top</p>");
            for (int j = 0; j < lines - 2; j++) {
                sb.append("<p>mid ").append(i).append(" line ").append(j).append("</p>");
            }
            sb.append("<p>").append(prefix).append(i).append("Bot</p></td><td>side ").append(i)
                    .append("</td></tr>");
        }
        return sb.toString();
    }

    @Test
    void aTableThatAvoidsBreaksMovesWhollyToTheNextPage() throws IOException {
        Laid l = lay("<html><head><style>table.avoid{break-inside:avoid}"
                + "table{border-collapse:collapse}td{border:1px solid #999}</style></head><body>"
                + filler(24)
                + "<table class=avoid>" + rows("Row", 6, 4) + "</table></body></html>");
        assertEquals(2, l.pages(), l.text());
        for (int i = 0; i < 6; i++) {
            assertEquals(2, l.word("Row" + i + "Top").page(), "row " + i + " top: " + l.words());
            assertEquals(2, l.word("Row" + i + "Bot").page(), "row " + i + " bottom split: " + l.words());
        }
    }

    @Test
    void aBodyThatAvoidsBreaksMovesWhollyButLeavesEarlierRows() throws IOException {
        Laid l = lay("<html><head><style>tbody.avoid{page-break-inside:avoid}"
                + "table{border-collapse:collapse}td{border:1px solid #999}</style></head><body>"
                + filler(24)
                + "<table><thead><tr><th>HeadRow</th></tr></thead><tbody class=avoid>"
                + rows("Body", 5, 4)
                + "</tbody></table></body></html>");
        assertEquals(2, l.pages(), l.text());
        assertEquals(1, l.word("HeadRow").page(), l.words().toString());
        for (int i = 0; i < 5; i++) {
            assertEquals(2, l.word("Body" + i + "Top").page(), "body row " + i + ": " + l.words());
            assertEquals(2, l.word("Body" + i + "Bot").page(), "body row " + i + " bottom: " + l.words());
        }
    }

    @Test
    void anAvoidingTableTallerThanAPageStillBreaks() throws IOException {
        StringBuilder rows = new StringBuilder();
        for (int i = 0; i < 90; i++) {
            rows.append("<tr><td><p>Big").append(i).append("Top</p><p>bigline ").append(i)
                    .append("</p></td></tr>");
        }
        Laid l = lay("<html><head><style>table.avoid{break-inside:avoid}"
                + "table{border-collapse:collapse}td{border:1px solid #999}</style></head><body>"
                + "<table class=avoid>" + rows + "</table></body></html>");
        assertTrue(l.pages() >= 2, "pages=" + l.pages());
        assertEquals(1, l.word("Big0Top").page(), l.words().toString());
        assertTrue(l.word("Big89Top").page() > 1, l.words().toString());
    }

    @Test
    void aPlainTableStillSplitsBetweenRows() throws IOException {
        Laid l = lay("<html><head><style>table{border-collapse:collapse}td{border:1px solid #999}</style></head><body>"
                + filler(24)
                + "<table>" + rows("Row", 6, 4) + "</table></body></html>");
        assertEquals(2, l.pages(), l.text());
        assertEquals(1, l.word("Row0Top").page(), l.words().toString());
        assertEquals(2, l.word("Row5Bot").page(), l.words().toString());
    }
}

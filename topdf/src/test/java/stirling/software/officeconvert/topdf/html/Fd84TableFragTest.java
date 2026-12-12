package stirling.software.officeconvert.topdf.html;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.topdf.OfficeToPdf;

/** Table fragmentation across pages: spans stop at their row group, footers render last, a repeating
 * header repeats only as browsers repeat it, stacked one-column tables keep their table semantics,
 * and a row that avoids a break after it stays with the row after it. */
class Fd84TableFragTest {

    @TempDir
    Path dir;

    record Word(String text, int page, float left, float top) {}

    record Laid(int pages, List<Word> words) {
        // Neighbouring cells with no gap merge into one extracted word, and a long word in a narrow
        // column wraps in two, so markers match by prefix
        Word word(String t) {
            return words.stream().filter(w -> w.text().startsWith(t)).findFirst()
                    .orElseThrow(() -> new AssertionError(t + " not found in " + words));
        }

        List<Word> wordsNamed(String t) {
            return words.stream().filter(w -> w.text().startsWith(t)).toList();
        }

        Set<Integer> pagesOf(String t) {
            Set<Integer> pages = new HashSet<>();
            for (Word w : wordsNamed(t)) {
                pages.add(w.page());
            }
            return pages;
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
                    words.add(new Word(sb.toString(), getCurrentPageNo(), run.getFirst().getXDirAdj(),
                            run.getFirst().getYDirAdj()));
                }
            };
            stripper.getText(doc);
            return new Laid(doc.getNumberOfPages(), words);
        }
    }

    // 240pt of 10pt lines: 24 to a page in both this layout and a browser's
    private static final String HEAD = "<html><head><style>@page{size:200pt 280pt;margin:20pt}"
            + "body{margin:0}p{margin:0;padding:0;font-size:10pt;line-height:10pt}"
            + "table{border-collapse:collapse;margin:0}"
            + "td{padding:0;margin:0;font-size:10pt;line-height:10pt}%s</style></head><body>";

    private static final String BORDER = "td{border:1pt solid black}";

    private static String filler(int paragraphs) {
        StringBuilder sb = new StringBuilder();
        for (int i = 1; i <= paragraphs; i++) {
            sb.append("<p>f").append(i).append("</p>");
        }
        return sb.toString();
    }

    private static String bodyRows(int rows) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < rows; i++) {
            sb.append("<tr><td>ROW").append(i).append("A</td><td>ROW").append(i).append("B</td></tr>");
        }
        return sb.toString();
    }

    @Test
    void rowspanZeroInTheadStaysInsideTheThead() throws IOException {
        String html = HEAD.formatted(BORDER)
                + "<table><thead><tr><td rowspan=0><p>HEADSPAN00<br>HEADSPAN01</p></td><td>HEADB</td><td>HEADC</td></tr>"
                + "<tr><td>HEADB2</td><td>HEADC2</td></tr></thead><tbody>"
                + "<tr><td>FIRST00</td><td>SECOND00</td><td>THIRD00</td></tr></tbody></table></body></html>";
        Laid l = lay(html);
        // The spanned column ends with the thead: the first body cell sits under the spanning cell
        assertTrue(Math.abs(l.word("FIRST00").left() - l.word("HEADSPAN00").left()) < 2,
                "FIRST00 left " + l.word("FIRST00").left() + " vs HEADSPAN00 left "
                        + l.word("HEADSPAN00").left());
        assertTrue(l.word("FIRST00").left() < l.word("SECOND").left());
    }

    @Test
    void rowspanZeroInTbodyStaysOutOfTheTfoot() throws IOException {
        String html = HEAD.formatted(BORDER)
                + "<table><tbody><tr><td rowspan=0><p>BODYSIDE00<br>BODYSIDE01</p></td><td>BODYAA</td></tr>"
                + "<tr><td>BODYBB</td></tr></tbody>"
                + "<tfoot><tr><td>FOOTAA</td><td>FOOTBB</td></tr></tfoot></table></body></html>";
        Laid l = lay(html);
        assertTrue(l.word("FOOTAA").left() < l.word("BODYAA").left(),
                "FOOTAA left " + l.word("FOOTAA").left() + " vs BODYAA left " + l.word("BODYAA").left());
    }

    @Test
    void footerRendersAfterTheBodyRows() throws IOException {
        String html = HEAD.formatted(BORDER)
                + "<table><thead><tr><td>HEADAA</td><td>HEADAB</td></tr></thead>"
                + "<tfoot><tr><td>FOOTAA</td><td>FOOTAB</td></tr></tfoot>"
                + "<tbody><tr><td>BODYAA</td><td>BODYAB</td></tr><tr><td>BODYBA</td><td>BODYBB</td></tr></tbody>"
                + "</table></body></html>";
        Laid l = lay(html);
        assertTrue(l.word("HEADAA").top() < l.word("BODYAA").top(), l.words().toString());
        assertTrue(l.word("BODYAA").top() < l.word("FOOTAA").top(), l.words().toString());
    }

    @Test
    void aTallHeaderDoesNotRepeat() throws IOException {
        StringBuilder thead = new StringBuilder();
        for (int i = 0; i < 10; i++) {
            thead.append("<tr><td>HEAD").append(i).append("</td><td>HCOL</td></tr>");
        }
        String html = HEAD.formatted(BORDER) + "<table><thead>" + thead + "</thead><tbody>"
                + bodyRows(40) + "</tbody></table></body></html>";
        Laid l = lay(html);
        assertTrue(l.pages() >= 2);
        assertEquals(Set.of(1), l.pagesOf("HEAD0"), "a header over a quarter of the page repeats nowhere");
    }

    @Test
    void aShortHeaderStillRepeats() throws IOException {
        String html = HEAD.formatted(BORDER)
                + "<table><thead><tr><td>HEADAA</td><td>HEADAB</td></tr></thead><tbody>"
                + bodyRows(60) + "</tbody></table></body></html>";
        Laid l = lay(html);
        assertTrue(l.pagesOf("HEADAA").size() >= 2, "HEADAA pages " + l.pagesOf("HEADAA"));
    }

    @Test
    void aHeaderThatAllowsBreaksDoesNotRepeat() throws IOException {
        String html = HEAD.formatted(BORDER + "thead{break-inside:auto}")
                + "<table><thead><tr><td>HEADAA</td><td>HEADAB</td></tr></thead><tbody>"
                + bodyRows(60) + "</tbody></table></body></html>";
        Laid l = lay(html);
        assertTrue(l.pages() >= 2);
        assertEquals(Set.of(1), l.pagesOf("HEADAA"));
    }

    @Test
    void aStackedTableKeepsItsRepeatingHeader() throws IOException {
        StringBuilder rows = new StringBuilder();
        for (int i = 0; i < 60; i++) {
            rows.append("<tr><td>ROW").append(i).append("</td></tr>");
        }
        String html = HEAD.formatted("")
                + "<table><thead><tr><td>HEADROW</td></tr></thead><tbody>" + rows + "</tbody></table></body></html>";
        Laid l = lay(html);
        assertTrue(l.pagesOf("HEADROW").size() >= 2, "HEADROW pages " + l.pagesOf("HEADROW"));
    }

    @Test
    void aStackedTableKeepsItsAvoidingRowWhole() throws IOException {
        for (int fill = 20; fill <= 22; fill++) {
            String html = HEAD.formatted(".av{break-inside:avoid}") + filler(fill)
                    + "<table><tr class=av><td><p>AVOIDROW00<br>AVOIDROW01<br>AVOIDROW02<br>AVOIDROW03<br>"
                    + "AVOIDROW04<br>AVOIDROW05</p></td></tr><tr><td>ROW00</td></tr></table></body></html>";
            Laid l = lay(html);
            Set<Integer> pages = new HashSet<>();
            for (int i = 0; i < 6; i++) {
                pages.add(l.word("AVOIDROW0" + i).page());
            }
            assertEquals(1, pages.size(), "with " + fill + " filled the avoiding row split across " + pages);
        }
    }

    @Test
    void aRowThatAvoidsABreakAfterItStaysWithTheNextRow() throws IOException {
        for (int fill = 22; fill <= 23; fill++) {
            String html = HEAD.formatted("") + filler(fill)
                    + "<table><tr><td>TOPROW</td><td>TOPC</td></tr>"
                    + "<tr style='break-after:avoid'><td><p>KEPTROW</p></td><td>KEPTC</td></tr>"
                    + "<tr><td>NEXTROW</td><td>NEXTC</td></tr><tr><td>LASTROW</td><td>LASTC</td></tr></table>"
                    + "</body></html>";
            Laid l = lay(html);
            assertEquals(l.word("NEXTROW").page(), l.word("KEPTROW").page(),
                    "with " + fill + " filled KEPTROW stranded on page " + l.word("KEPTROW").page());
            assertEquals(l.word("NEXTROW").page(), l.word("KEPTC").page());
        }
    }
}

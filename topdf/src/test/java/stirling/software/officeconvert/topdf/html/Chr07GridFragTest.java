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

class Chr07GridFragTest {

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

    private static String filler(int paragraphs) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < paragraphs; i++) {
            sb.append("<p>Fill").append(i).append(" filler words to fill the page up</p>");
        }
        return sb.toString();
    }

    private static String avoidingCards() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 2; i++) {
            sb.append("<div class=card><p>Start").append(i).append("</p>");
            for (int j = 0; j < 6; j++) {
                sb.append("<p>middle ").append(i).append(" line ").append(j).append(" words</p>");
            }
            sb.append("<p>End").append(i).append("</p></div>");
        }
        return sb.toString();
    }

    @Test
    void aGridItemThatAvoidsBreaksKeepsItsRowOnOnePage() throws IOException {
        Laid l = lay("<html><head><style>.g{display:grid;grid-template-columns:1fr 1fr}.card{break-inside:avoid}</style></head><body>"
                + filler(24)
                + "<div class=g><div><p>TopLeft</p></div><div><p>TopRight</p></div>"
                + avoidingCards()
                + "</div></body></html>");
        assertEquals(2, l.pages(), l.text());
        assertEquals(1, l.word("TopLeft").page());
        assertEquals(2, l.word("Start0").page(), l.words().toString());
        assertEquals(l.word("Start0").page(), l.word("End0").page(), "card 0 split across pages");
        assertEquals(l.word("Start1").page(), l.word("End1").page(), "card 1 split across pages");
    }

    @Test
    void anAvoidingItemInNamedAreasKeepsItsRowOnOnePage() throws IOException {
        Laid l = lay("<html><head><style>.g{display:grid;grid-template-areas:\"a b\" \"c d\"}"
                + ".card{break-inside:avoid}</style></head><body>"
                + filler(24)
                + "<div class=g><div><p>TopLeft</p></div><div><p>TopRight</p></div>"
                + avoidingCards()
                + "</div></body></html>");
        assertEquals(2, l.pages(), l.text());
        assertEquals(l.word("Start0").page(), l.word("End0").page(), "areas card 0 split across pages");
        assertTrue(l.word("Start0").page() > l.word("TopLeft").page(), l.words().toString());
    }

    @Test
    void anAvoidingGridItemTallerThanAPageStillBreaks() throws IOException {
        StringBuilder card = new StringBuilder("<div class=card><p>BigStart</p>");
        for (int i = 0; i < 120; i++) {
            card.append("<p>bigline").append(i).append("</p>");
        }
        card.append("<p>BigEnd</p></div>");
        Laid l = lay("<html><head><style>.g{display:grid;grid-template-columns:1fr 1fr}.card{break-inside:avoid}</style></head><body>"
                + "<div class=g>" + card + "<div><p>SideSmall</p></div></div></body></html>");
        assertTrue(l.pages() >= 3, "pages=" + l.pages());
        assertEquals(1, l.word("BigStart").page());
        assertTrue(l.word("BigEnd").page() > 1, l.words().toString());
    }

    @Test
    void aTallGridStillSplitsBetweenRows() throws IOException {
        StringBuilder items = new StringBuilder();
        for (int i = 0; i < 200; i++) {
            items.append("<div><p>Item").append(i).append(" row text here</p></div>");
        }
        Laid l = lay("<html><head><style>.g{display:grid;grid-template-columns:1fr 1fr}</style></head><body><div class=g>"
                + items + "</div></body></html>");
        assertEquals(2, l.pages(), l.text());
        assertEquals(1, l.word("Item0").page());
        assertEquals(2, l.word("Item199").page());
    }
}

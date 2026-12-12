package stirling.software.officeconvert.topdf.html;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.topdf.OfficeToPdf;

/** {@code float: footnote} (CSS GCPM): the element leaves the flow, a superscript call stays
 * inline, and the note body lands in the footnote area at the foot of the call's page. */
class FootnoteTest {

    @TempDir
    Path dir;

    record Word(String text, int page, float left, float right, float top) {}

    record Laid(int pages, String text, List<Word> words, BufferedImage first) {

        Word word(String text) {
            return words.stream().filter(w -> w.text().equals(text)).findFirst()
                    .orElseThrow(() -> new AssertionError(text + " not found in " + words));
        }

        /** A note body word: the auto-numbered marker is set straight against the first word. */
        Word note(String prefix) {
            return words.stream().filter(w -> w.text().endsWith(prefix)).findFirst()
                    .orElseThrow(() -> new AssertionError(prefix + " not found in " + words));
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
                    TextPosition last = run.getLast();
                    words.add(new Word(sb.toString(), getCurrentPageNo(), run.getFirst().getXDirAdj(),
                            last.getXDirAdj() + last.getWidthDirAdj(), run.getFirst().getYDirAdj()));
                }
            };
            String text = stripper.getText(doc);
            return new Laid(doc.getNumberOfPages(), text, words, new PDFRenderer(doc).renderImage(0, 1f));
        }
    }

    @Test
    void aFootnoteLeavesTheLineAndLandsAtTheFootOfThePageBelowASeparator() throws IOException {
        Laid l = lay("""
                <html><head><style>@page{size:300pt 400pt;margin:36pt}
                body{margin:0} p{margin:0;font-size:12pt;line-height:14pt}
                .fn{float:footnote}</style></head><body>
                <p>Alpha body text <span class="fn">FootnoteBodyWord secret note</span> continues here after the call.</p>
                </body></html>""");
        assertEquals(1, l.pages(), l.words().toString());
        Word body = l.word("Alpha");
        Word note = l.note("FootnoteBodyWord");
        assertEquals(1, note.page());
        // the call stays inline as a raised marker between the words around it
        Word call = l.word("1");
        assertTrue(call.top() < body.top(), "call is not raised: " + l.words());
        assertTrue(call.left() > l.word("text").right() && call.left() < l.word("continues").left(),
                l.words().toString());
        // the text after the call stays on the body line: the note is out of the flow
        assertEquals(body.top(), l.word("continues").top(), 3f, l.words().toString());
        assertTrue(l.word("continues").left() < note.left() || l.word("continues").top() < note.top(),
                l.words().toString());
        // the note sits below the body text, in the footnote area at the foot of the page
        assertTrue(note.top() > body.top() + 14, l.words().toString());
        assertTrue(note.top() > 300, "note is not near the page foot: " + l.words());
        // a separator rule is drawn between the body and the note
        int widest = 0;
        StringBuilder rows = new StringBuilder();
        for (int y = (int) (body.top() + 18); y < l.first().getHeight(); y++) {
            int dark = 0;
            int firstDark = -1;
            int lastDark = -1;
            for (int x = 0; x < l.first().getWidth(); x++) {
                int rgb = l.first().getRGB(x, y) & 0xFFFFFF;
                int lum = (rgb >> 16 & 0xFF) + (rgb >> 8 & 0xFF) + (rgb & 0xFF);
                // a half-point rule anti-aliases to about half grey at this scale
                if (lum < 3 * 200) {
                    dark++;
                    if (firstDark < 0) {
                        firstDark = x;
                    }
                    lastDark = x;
                }
            }
            if (dark > 8) {
                rows.append(y).append(':').append(dark).append('@').append(firstDark).append('-').append(lastDark)
                        .append(' ');
            }
            if (y < note.top() - 2) {
                widest = Math.max(widest, dark);
            }
        }
        assertTrue(widest > 40, "no separator rule between body and note, widest dark row = " + widest
                + " rows " + rows + " image " + l.first().getWidth() + "x" + l.first().getHeight());
    }

    @Test
    void twoFootnotesKeepTheirOrderAndBothLandBelowTheBody() throws IOException {
        Laid l = lay("""
                <html><head><style>@page{size:300pt 400pt;margin:36pt}
                body{margin:0} p{margin:0;font-size:12pt;line-height:14pt}
                .fn{float:footnote}</style></head><body>
                <p>Alpha <span class="fn">FirstNote</span> beta <span class="fn">SecondNote</span> gamma tail.</p>
                </body></html>""");
        assertEquals(1, l.pages(), l.words().toString());
        Word alpha = l.word("Alpha");
        assertEquals(alpha.top(), l.word("gamma").top(), 3f, l.words().toString());
        Word first = l.note("FirstNote");
        Word second = l.note("SecondNote");
        assertEquals(1, first.page());
        assertEquals(1, second.page());
        assertTrue(first.top() > alpha.top() + 14, l.words().toString());
        assertTrue(second.top() > first.top(), "second note above the first: " + l.words());
        assertTrue(l.text().contains("1") && l.text().contains("2"), l.text());
    }

    @Test
    void aFootnoteStaysOnItsCallsPageWhileTheBodyFlowsPastIt() throws IOException {
        String filler = "<p>fillerline</p>".repeat(40);
        String more = "<p>afterline</p>".repeat(40);
        Laid l = lay("<html><head><style>@page{margin:72pt}"
                + "p{margin:0;font-size:12pt;line-height:14pt} .fn{float:footnote}</style></head><body>"
                + filler
                + "<p>CallHere <span class=\"fn\">PageOneNote</span> tail.</p>"
                + more + "</body></html>");
        assertEquals(2, l.pages(), l.words().toString());
        Word note = l.note("PageOneNote");
        assertEquals(1, note.page(), "note left its call's page: " + l.words());
        assertEquals(1, l.word("CallHere").page());
        assertTrue(note.top() > l.word("CallHere").top() + 60,
                "note is not at the foot of page 1: " + l.words());
        assertTrue(l.words().stream().anyMatch(w -> w.text().equals("afterline") && w.page() == 2),
                "body did not flow past page 1: " + l.words());
    }
}

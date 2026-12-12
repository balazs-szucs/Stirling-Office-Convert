package stirling.software.officeconvert.topdf.html;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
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

class FlexOrderTest {

    @TempDir
    Path dir;

    record Word(String text, float left, float top) {}

    record Laid(String text, List<Word> words) {

        Word word(String text) {
            return words.stream().filter(w -> w.text().equals(text)).findFirst()
                    .orElseThrow(() -> new AssertionError(text + " not found in " + words));
        }
    }

    private Laid lay(String fixture) throws IOException {
        String html;
        try (InputStream in = getClass().getResourceAsStream("/synth/flexwrap/" + fixture)) {
            if (in == null) {
                throw new IllegalStateException("missing fixture " + fixture);
            }
            html = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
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
                    words.add(new Word(sb.toString(), run.getFirst().getXDirAdj(), run.getFirst().getYDirAdj()));
                }
            };
            return new Laid(stripper.getText(doc), words);
        }
    }

    @Test
    void orderReordersItemsBeforeWrapping() throws IOException {
        Laid l = lay("order-wrap.html");
        assertEquals(l.word("Delta").top(), l.word("Charlie").top(), 2f, l.words().toString());
        assertTrue(l.word("Delta").left() < l.word("Charlie").left(), l.words().toString());
        assertTrue(l.word("Alpha").top() > l.word("Delta").top() + 25, l.words().toString());
        assertEquals(l.word("Alpha").top(), l.word("Bravo").top(), 2f, l.words().toString());
        assertTrue(l.word("Alpha").left() < l.word("Bravo").left(), l.words().toString());
        assertTrue(l.text().indexOf("Delta") < l.text().indexOf("Charlie")
                && l.text().indexOf("Charlie") < l.text().indexOf("Alpha")
                && l.text().indexOf("Alpha") < l.text().indexOf("Bravo"), l.text());
    }

    @Test
    void orderReordersItemsOnOneLine() throws IOException {
        Laid l = lay("order-nowrap.html");
        assertEquals(l.word("Bravo").top(), l.word("Alpha").top(), 2f, l.words().toString());
        assertTrue(l.word("Bravo").left() < l.word("Charlie").left(), l.words().toString());
        assertTrue(l.word("Charlie").left() < l.word("Alpha").left(), l.words().toString());
    }
}

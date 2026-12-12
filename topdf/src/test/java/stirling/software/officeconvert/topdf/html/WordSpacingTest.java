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
 * {@code word-spacing} geometry. Chrome reference (Arial 20px, "alpha beta gamma"):
 * 20px adds exactly 20px per inter-word space, 1em and 100% equal the font size,
 * -4px subtracts 4px, and 50% equals 0.5em (percent of the font size). In points
 * (px × 0.75) the per-space deltas asserted below are 15, 7.5 and -3 pt.
 */
class WordSpacingTest {

    @TempDir
    Path dir;

    record Word(String text, float left, float right, float top) {}

    record Laid(List<Word> words) {

        Word word(String text) {
            return words.stream().filter(w -> w.text().equals(text)).findFirst()
                    .orElseThrow(() -> new AssertionError(text + " not found in " + words));
        }

        float gap(String a, String b) {
            return word(b).left() - word(a).right();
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
                    words.add(new Word(sb.toString(), run.getFirst().getXDirAdj(),
                            last.getXDirAdj() + last.getWidthDirAdj(), run.getFirst().getYDirAdj()));
                }
            };
            stripper.getText(doc);
            return new Laid(words);
        }
    }

    private static String spaced(String declaration) {
        return "<html><head><style>body{margin:0}div{font-size:20px;font-family:Arial;white-space:nowrap;"
                + declaration + "}</style></head><body><div>alpha beta gamma</div></body></html>";
    }

    private float gapDelta(String declaration) throws IOException {
        Laid control = lay(spaced(""));
        Laid test = lay(spaced(declaration));
        float delta = test.gap("alpha", "beta") - control.gap("alpha", "beta");
        assertEquals(delta, test.gap("beta", "gamma") - control.gap("beta", "gamma"), 1.5f,
                "both gaps for " + declaration);
        float shift = test.word("gamma").left() - control.word("gamma").left();
        assertEquals(2 * delta, shift, 2f, "gamma shift for " + declaration);
        return delta;
    }

    @Test
    void pixelsAddPerSpace() throws IOException {
        assertEquals(15f, gapDelta("word-spacing:20px"), 1.5f);
    }

    @Test
    void pointsAddPerSpace() throws IOException {
        assertEquals(20f, gapDelta("word-spacing:20pt"), 1.5f);
    }

    @Test
    void emEqualsTheFontSize() throws IOException {
        assertEquals(15f, gapDelta("word-spacing:1em"), 1.5f);
        assertEquals(7.5f, gapDelta("word-spacing:0.5em"), 1.5f);
    }

    @Test
    void percentEqualsTheFontSize() throws IOException {
        assertEquals(7.5f, gapDelta("word-spacing:50%"), 1.5f);
        assertEquals(15f, gapDelta("word-spacing:100%"), 1.5f);
    }

    @Test
    void negativeTightens() throws IOException {
        assertEquals(-3f, gapDelta("word-spacing:-4px"), 1.5f);
    }

    @Test
    void normalResetsAnInheritedSpacing() throws IOException {
        String html = "<html><head><style>body{margin:0}div{font-size:20px;font-family:Arial;"
                + "white-space:nowrap;word-spacing:20px}span{word-spacing:normal}</style></head>"
                + "<body><div>alpha <span>beta gamma</span></div></body></html>";
        Laid control = lay(spaced(""));
        Laid test = lay(html);
        assertEquals(control.gap("beta", "gamma"), test.gap("beta", "gamma"), 1.5f);
        assertEquals(15f, test.gap("alpha", "beta") - control.gap("alpha", "beta"), 1.5f);
    }

    @Test
    void inheritKeepsAnInheritedSpacing() throws IOException {
        String html = "<html><head><style>body{margin:0}div{font-size:20px;font-family:Arial;"
                + "white-space:nowrap;word-spacing:20px}span{word-spacing:inherit}</style></head>"
                + "<body><div><span>alpha beta gamma</span></div></body></html>";
        Laid control = lay(spaced(""));
        Laid test = lay(html);
        assertEquals(15f, test.gap("alpha", "beta") - control.gap("alpha", "beta"), 1.5f);
    }

    @Test
    void emResolvesAtTheDeclaringElementNotTheChild() throws IOException {
        // Chrome: parent 40px with 0.5em computes 20px; a 10px child inherits that fixed 20px
        String html = "<html><head><style>body{margin:0}div{font-size:40px;font-family:Arial;"
                + "white-space:nowrap;word-spacing:0.5em}span{font-size:10px}</style></head>"
                + "<body><div><span>alpha beta gamma</span></div></body></html>";
        String plain = "<html><head><style>body{margin:0}div{font-family:Arial;"
                + "white-space:nowrap}span{font-size:10px}</style></head>"
                + "<body><div><span>alpha beta gamma</span></div></body></html>";
        Laid control = lay(plain);
        Laid test = lay(html);
        assertEquals(15f, test.gap("alpha", "beta") - control.gap("alpha", "beta"), 1.5f);
    }

    @Test
    void justifiedLinesStayFlushWithWordSpacing() throws IOException {
        String html = "<html><head><style>body{margin:0}div{font-size:20px;font-family:Arial;"
                + "width:400px;text-align:justify;word-spacing:20px}</style></head><body><div>"
                + "alpha beta gamma delta epsilon zeta eta theta iota kappa lambda mu nu xi omicron pi rho sigma"
                + "</div></body></html>";
        Laid laid = lay(html);
        float top = (float) laid.words().stream().mapToDouble(Word::top).min().orElse(0);
        List<Word> first = laid.words().stream().filter(w -> Math.abs(w.top() - top) < 1).toList();
        assertTrue(first.size() > 2, laid.words().toString());
        Word last = first.get(first.size() - 1);
        // 400px box = 300pt wide; justification must distribute the remainder on top of word-spacing
        assertEquals(first.get(0).left() + 300f, last.right(), 2f, laid.words().toString());
    }

    @Test
    void lastLineIsNotStretched() throws IOException {
        String html = "<html><head><style>body{margin:0}div{font-size:20px;font-family:Arial;"
                + "width:400px;text-align:justify;word-spacing:20px}</style></head><body><div>"
                + "alpha beta gamma delta epsilon zeta eta theta iota kappa lambda mu nu xi omicron pi rho sigma tau upsilon"
                + "</div></body></html>";
        Laid laid = lay(html);
        float bottom = (float) laid.words().stream().mapToDouble(Word::top).max().orElse(0);
        List<Word> lastLine = laid.words().stream().filter(w -> Math.abs(w.top() - bottom) < 1).toList();
        assertTrue(lastLine.get(lastLine.size() - 1).right() < 290f, laid.words().toString());
    }
}

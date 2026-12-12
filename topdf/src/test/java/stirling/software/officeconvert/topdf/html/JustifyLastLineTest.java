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

class JustifyLastLineTest {

    @TempDir
    Path dir;

    record Word(String text, float left, float right, float top) {}

    private static final String LONG = "The quick brown fox jumps over the lazy dog and then runs through "
            + "the green forest while the bright sun shines over the quiet river valley today now";

    List<Word> words(String html) throws IOException {
        Path in = Files.writeString(dir.resolve("page.html"), html);
        Path out = dir.resolve("page.pdf");
        OfficeToPdf.convert(in, out, OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        List<Word> words = new ArrayList<>();
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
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
        }
        return words;
    }

    private static List<Word[]> lines(List<Word> words) {
        List<Word[]> out = new ArrayList<>();
        for (Word w : words) {
            if (!out.isEmpty() && Math.abs(out.getLast()[0].top() - w.top()) < 3) {
                out.set(out.size() - 1, new Word[] {out.getLast()[0], w});
            } else {
                out.add(new Word[] {w, w});
            }
        }
        return out;
    }

    private static String block(String style) {
        return "<html><head><style>body{margin:0}.w{width:300px;" + style
                + "}</style></head><body><p class='w'>" + LONG + "</p></body></html>";
    }

    @Test
    void centredLastLineOfJustifiedBlock() throws IOException {
        List<Word[]> lines = lines(words(block("text-align:justify;text-align-last:center")));
        assertTrue(lines.size() >= 3, lines.toString());
        Word[] first = lines.get(0);
        Word[] last = lines.get(lines.size() - 1);
        float centre = (first[0].left() + first[1].right()) / 2;
        assertEquals(centre, (last[0].left() + last[1].right()) / 2, 2f,
                "last line centred: " + last[0].left() + ".." + last[1].right());
        assertTrue(last[0].left() > first[0].left() + 20, "last line indented: " + last[0].left());
    }

    @Test
    void rightLastLineOfJustifiedBlock() throws IOException {
        List<Word[]> lines = lines(words(block("text-align:justify;text-align-last:right")));
        Word[] first = lines.get(0);
        Word[] last = lines.get(lines.size() - 1);
        assertEquals(first[1].right(), last[1].right(), 1.5f,
                "last line flush right: " + last[1].right() + " vs " + first[1].right());
    }

    @Test
    void justifiedLastLineStretchesToEdge() throws IOException {
        List<Word[]> lines = lines(words(block("text-align:justify;text-align-last:justify")));
        Word[] first = lines.get(0);
        Word[] last = lines.get(lines.size() - 1);
        assertEquals(first[1].right(), last[1].right(), 1.5f,
                "last line stretched flush: " + last[1].right() + " vs " + first[1].right());
        assertEquals(first[0].left(), last[0].left(), 1.5f);
    }

    @Test
    void plainJustifyKeepsLastLineStartAligned() throws IOException {
        List<Word[]> lines = lines(words(block("text-align:justify")));
        Word[] first = lines.get(0);
        Word[] last = lines.get(lines.size() - 1);
        assertEquals(first[0].left(), last[0].left(), 1.5f);
        assertTrue(last[1].right() < first[1].right() - 40,
                "last line short: " + last[1].right() + " vs " + first[1].right());
    }

    @Test
    void lastLineBeforeForcedBreakUsesAlignLast() throws IOException {
        String html = "<html><head><style>body{margin:0}.w{width:300px;text-align:justify;"
                + "text-align-last:center}</style></head><body><p class='w'>BBB first part here<br>"
                + "second line short</p></body></html>";
        List<Word[]> lines = lines(words(html));
        assertEquals(2, lines.size(), lines.toString());
        float c0 = (lines.get(0)[0].left() + lines.get(0)[1].right()) / 2;
        float c1 = (lines.get(1)[0].left() + lines.get(1)[1].right()) / 2;
        assertEquals(c1, c0, 2f, "both lines centred: " + c0 + " vs " + c1);
    }
}

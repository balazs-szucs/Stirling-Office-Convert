package stirling.software.officeconvert.topdf.html;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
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

// Border or new formatting context stops margin collapse (CSS2.1 8.3.1); fixtures in synth/margin-collapse/.
class HtmlMarginCollapseTest {

    @TempDir
    Path dir;

    record Word(String text, float top) {}

    private List<Word> lay(String html) throws IOException {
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
                    if (!run.isEmpty()) {
                        StringBuilder sb = new StringBuilder();
                        run.forEach(p -> sb.append(p.getUnicode()));
                        words.add(new Word(sb.toString(), run.getFirst().getYDirAdj()));
                    }
                }
            };
            stripper.getText(doc);
            return words;
        }
    }

    private List<Word> layFixture(String name) throws IOException {
        try (InputStream in = getClass().getResourceAsStream("/synth/margin-collapse/" + name)) {
            if (in == null) {
                throw new AssertionError("missing fixture " + name);
            }
            return lay(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        }
    }

    private static float top(List<Word> words, String text) {
        return words.stream().filter(w -> w.text().startsWith(text)).findFirst()
                .orElseThrow(() -> new AssertionError(text + " not found in " + words)).top();
    }

    // The line pitch of the fixture pages: two plain lines with no margins between them
    private float pitch() throws IOException {
        List<Word> words = lay("<html><head><style>@page{size:480px 640px;margin:0}"
                + "body{margin:0;font-size:16px;line-height:20px}p{margin:0}</style></head>"
                + "<body><p>Alpha</p><p>Beta</p></body></html>");
        return top(words, "Beta") - top(words, "Alpha");
    }

    // 1 CSS px is 0.75 pt in print; gaps below are (delta between word tops) - pitch, in pt

    @Test
    void aTopBorderSeparatesParentAndChildMargins() throws IOException {
        List<Word> words = layFixture("border-top.html");
        // parent 30px + border 4px + child 50px, none of them collapsed into the others
        assertEquals(pitch() + 63f, top(words, "Alpha") - top(words, "Lead"), 2.5f, words.toString());
    }

    @Test
    void aBottomBorderSeparatesLastChildAndParentMargins() throws IOException {
        List<Word> words = layFixture("border-bottom.html");
        // child 50px + border 4px + parent 30px
        assertEquals(pitch() + 63f, top(words, "Beta") - top(words, "Alpha"), 2.5f, words.toString());
    }

    @Test
    void overflowHiddenSeparatesParentAndChildMargins() throws IOException {
        List<Word> words = layFixture("overflow-bfc.html");
        // a block formatting context: parent 30px outside it, child 50px inside it
        assertEquals(pitch() + 60f, top(words, "Alpha") - top(words, "Lead"), 2.5f, words.toString());
    }

    @Test
    void flowRootSeparatesParentAndChildMargins() throws IOException {
        List<Word> words = layFixture("flow-root.html");
        assertEquals(pitch() + 60f, top(words, "Alpha") - top(words, "Lead"), 2.5f, words.toString());
    }

    @Test
    void siblingMarginsStillCollapseToTheLarger() throws IOException {
        List<Word> words = layFixture("sibling-collapse.html");
        // max(40px, 24px)
        assertEquals(pitch() + 30f, top(words, "Beta") - top(words, "Alpha"), 2.5f, words.toString());
    }

    // A 12px border (9pt, under BoxCss's 12pt width cap) discriminates a single border-width
    // contribution from a doubled one: parent 30px + border 12px + child 50px = 92px = 69pt;
    // counting the border twice adds another 9pt.
    @Test
    void aWideTopBorderWidthIsCountedOnce() throws IOException {
        List<Word> words = layFixture("border-top-12.html");
        assertEquals(pitch() + 69f, top(words, "Alpha") - top(words, "Lead"), 2.5f, words.toString());
    }

    @Test
    void aWideBottomBorderWidthIsCountedOnce() throws IOException {
        List<Word> words = layFixture("border-bottom-12.html");
        assertEquals(pitch() + 69f, top(words, "Beta") - top(words, "Alpha"), 2.5f, words.toString());
    }

    @Test
    void overflowHiddenSeparatesLastChildAndParentBottomMargins() throws IOException {
        List<Word> words = layFixture("overflow-bfc-bottom.html");
        // a block formatting context at the bottom edge: child 50px inside it, parent 30px outside
        assertEquals(pitch() + 60f, top(words, "Beta") - top(words, "Alpha"), 2.5f, words.toString());
    }

    @Test
    void plainParentAndChildTopMarginsStillCollapse() throws IOException {
        List<Word> words = layFixture("parentchild-collapse.html");
        // no border, padding or formatting context: max(30px, 50px)
        assertEquals(pitch() + 37.5f, top(words, "Alpha") - top(words, "Lead"), 2.5f, words.toString());
    }

    @Test
    void blockFlowRootSeparatesParentAndChildMargins() throws IOException {
        List<Word> words = layFixture("block-flow-root.html");
        // two-value display: block flow-root is still a flow-root formatting context
        assertEquals(pitch() + 60f, top(words, "Alpha") - top(words, "Lead"), 2.5f, words.toString());
    }

    @Test
    void bodyOverflowDoesNotSeparateFirstChildMargin() throws IOException {
        // overflow on body propagates to the viewport in Chrome, so the child's margin still
        // collapses with body's: both pages put Alpha at max(30px, 50px) from the top
        String head = "<html><head><style>@page{size:480px 640px;margin:0}"
                + "body{margin:30px 0 0;font-size:16px;line-height:20px}p{margin:0}div{margin:0}"
                + ".kid{margin-top:50px}</style></head><body><div class=\"kid\">Alpha</div></body></html>";
        float plain = top(lay(head), "Alpha");
        String hidden = head.replace("body{margin:30px 0 0;", "body{margin:30px 0 0;overflow:hidden;");
        float overflow = top(lay(hidden), "Alpha");
        assertEquals(plain, overflow, 2.5f, "plain=" + plain + " overflow=" + overflow);
    }

    @Test
    void paddingStillSeparatesParentAndChildMargins() throws IOException {
        List<Word> words = layFixture("padding-separates.html");
        // parent 30px + padding 10px + child 50px
        assertEquals(pitch() + 67.5f, top(words, "Alpha") - top(words, "Lead"), 2.5f, words.toString());
    }
}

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
 * CSS Text 4 text-wrap: balance chooses even line lengths without changing the line count (Chrome
 * bisects the fit width, six lines at most); pretty leaves earlier lines greedy and only avoids a
 * lone word on the last line. Box is 200pt wide at x=72 (A4, 72pt margins), so the right edge is
 * 272 and the centre 172.
 */
class Hf11TextWrapTest {
    @TempDir Path dir;

    private static final float LEFT = 72f;
    private static final float RIGHT = 272f;
    private static final float CENTRE = 172f;

    private static final String BALANCED =
            "Designing balanced headlines is quite difficult because the first line fills the box "
                    + "and the last word hangs alone";
    private static final String ORPHAN =
            "A paragraph set in ordinary text usually fills each line as far as the measure allows "
                    + "before an orphan remains";
    private static final String LONG =
            "Designing balanced headlines is quite difficult because the first line fills the box "
                    + "and the last word hangs alone in the narrow measure while the remaining copy "
                    + "continues below it across several more lines of the block until the end";

    record Word(String text, float x, float right) {}
    record Line(List<Word> words) {
        float x0() { return words.stream().map(Word::x).min(Float::compare).orElse(0f); }
        float x1() { return words.stream().map(Word::right).max(Float::compare).orElse(0f); }
        float centre() { return (x0() + x1()) / 2; }
        float length() { return x1() - x0(); }
        String text() { return String.join(" ", words.stream().map(Word::text).toList()); }
    }

    private List<Line> linesOf(String name, String html) throws IOException {
        Path in = Files.writeString(dir.resolve(name), html);
        Path out = dir.resolve(name + ".pdf");
        OfficeToPdf.convert(in, out, OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        List<Word> words = new ArrayList<>();
        List<Float> ys = new ArrayList<>();
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            var stripper = new PDFTextStripper() {
                @Override protected void writeString(String text, List<TextPosition> pos) {
                    int at = 0;
                    for (String tok : text.split("(?<= )|(?= )")) {
                        String clean = tok.strip();
                        if (!clean.isEmpty() && at < pos.size()) {
                            var p = pos.get(at);
                            float right = p.getXDirAdj();
                            for (int k = at; k < Math.min(at + tok.length(), pos.size()); k++) {
                                right = Math.max(right,
                                        pos.get(k).getXDirAdj() + pos.get(k).getWidthDirAdj());
                            }
                            words.add(new Word(clean, p.getXDirAdj(), right));
                            ys.add(p.getYDirAdj());
                        }
                        at += tok.length();
                    }
                }
            };
            stripper.setSortByPosition(false);
            stripper.getText(doc);
        }
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < words.size(); i++) order.add(i);
        order.sort((a, b) -> {
            int byY = Float.compare(ys.get(a), ys.get(b));
            return Math.abs(ys.get(a) - ys.get(b)) > 2 ? byY : Float.compare(words.get(a).x(), words.get(b).x());
        });
        List<Line> lines = new ArrayList<>();
        List<Word> cur = new ArrayList<>();
        float curY = -9999;
        for (int i : order) {
            if (Math.abs(ys.get(i) - curY) > 2 && !cur.isEmpty()) {
                lines.add(new Line(cur));
                cur = new ArrayList<>();
            }
            curY = ys.get(i);
            cur.add(words.get(i));
        }
        if (!cur.isEmpty()) lines.add(new Line(cur));
        return lines;
    }

    private static String doc(String body) {
        return "<style>@page{size:A4;margin:72pt}body{margin:0}p{margin:0}</style>" + body;
    }

    private static String block(String style, String text) {
        return "<div style='width:200pt;font-size:14pt;line-height:18pt;" + style + "'>" + text + "</div>";
    }

    private static float range(List<Line> lines) {
        float max = lines.stream().map(Line::length).max(Float::compare).orElse(0f);
        float min = lines.stream().map(Line::length).min(Float::compare).orElse(0f);
        return max - min;
    }

    private static List<String> texts(List<Line> lines) {
        return lines.stream().map(Line::text).toList();
    }

    @Test void balanceEvensLineLengthsWithoutChangingCount() throws IOException {
        var plain = linesOf("plain-bal.html", doc(block("", BALANCED)));
        var balanced = linesOf("bal-bal.html", doc(block("text-wrap:balance", BALANCED)));
        assertTrue(plain.size() >= 3, "greedy text should wrap: " + texts(plain));
        assertEquals(plain.size(), balanced.size());
        assertTrue(balanced.get(0).length() < plain.get(0).length() - 5,
                "balanced first line must give up width: plain=" + plain.get(0).length()
                        + " balanced=" + balanced.get(0).length() + " " + texts(balanced));
        assertTrue(range(balanced) < range(plain) * 0.6f,
                "balanced range " + range(balanced) + " must be well under greedy " + range(plain));
        assertTrue(range(balanced) < 55f, "balanced range too wide: " + range(balanced)
                + " lines=" + texts(balanced));
        assertTrue(balanced.get(balanced.size() - 1).length()
                        > plain.get(plain.size() - 1).length() + 20,
                "balanced last line must grow from the lone tail");
    }

    @Test void balanceCentredLinesStayCentredInTheBox() throws IOException {
        var balanced = linesOf("bal-centre.html",
                doc(block("text-wrap:balance;text-align:center", BALANCED)));
        assertTrue(range(balanced) < 55f, "balanced range too wide: " + range(balanced));
        for (Line line : balanced) {
            assertTrue(Math.abs(line.centre() - CENTRE) <= 2f,
                    "line must stay centred in the 200pt box: " + line.text() + " centre=" + line.centre());
        }
        assertTrue(balanced.get(0).x1() < RIGHT - 10 || balanced.get(0).x0() > LEFT + 10,
                "balanced lines must not fill the box edge to edge");
    }

    @Test void balanceBeyondSixLinesStaysGreedy() throws IOException {
        var plain = linesOf("plain-long.html", doc(block("", LONG)));
        var balanced = linesOf("bal-long.html", doc(block("text-wrap:balance", LONG)));
        assertTrue(plain.size() > 6, "long text should exceed six lines: " + texts(plain));
        assertEquals(texts(plain), texts(balanced));
    }

    @Test void balanceSingleLineUnchanged() throws IOException {
        var plain = linesOf("plain-one.html", doc(block("", "Short heading")));
        var balanced = linesOf("bal-one.html", doc(block("text-wrap:balance", "Short heading")));
        assertEquals(1, balanced.size());
        assertEquals(texts(plain), texts(balanced));
    }

    @Test void prettyAvoidsLoneWordOnLastLine() throws IOException {
        var plain = linesOf("plain-orphan.html", doc(block("", ORPHAN)));
        var pretty = linesOf("pretty-orphan.html", doc(block("text-wrap:pretty", ORPHAN)));
        assertEquals(1, plain.get(plain.size() - 1).words().size(),
                "greedy last line should be a lone word: " + texts(plain));
        assertEquals(plain.size(), pretty.size());
        assertTrue(pretty.get(pretty.size() - 1).words().size() >= 2,
                "pretty last line must carry at least two words: " + texts(pretty));
        assertTrue(pretty.get(pretty.size() - 1).text().endsWith(
                        plain.get(plain.size() - 1).text()),
                "pretty last line must end with the former lone word");
        assertTrue(pretty.get(pretty.size() - 2).words().size()
                        < plain.get(plain.size() - 2).words().size(),
                "pretty must move a word off the penultimate line");
    }

    @Test void prettyLeavesACompleteLastLineAlone() throws IOException {
        String text = ORPHAN + " alone";
        var plain = linesOf("plain-full.html", doc(block("", text)));
        var pretty = linesOf("pretty-full.html", doc(block("text-wrap:pretty", text)));
        assertTrue(plain.get(plain.size() - 1).words().size() >= 2,
                "greedy last line should already have two words: " + texts(plain));
        assertEquals(texts(plain), texts(pretty));
    }

    @Test void balanceIsInheritedAndLonghandWorks() throws IOException {
        var plain = linesOf("plain-inh.html", doc(block("", BALANCED)));
        var inherited = linesOf("bal-inh.html",
                doc("<div style='text-wrap:balance'>" + block("", BALANCED) + "</div>"));
        var longhand = linesOf("bal-longhand.html", doc(block("text-wrap-style:balance", BALANCED)));
        assertTrue(range(inherited) < range(plain) * 0.6f,
                "inherited balance range " + range(inherited) + " vs greedy " + range(plain));
        assertEquals(texts(inherited), texts(longhand));
    }

    @Test void wrapShorthandResetsBalance() throws IOException {
        var plain = linesOf("plain-reset.html", doc(block("", BALANCED)));
        var reset = linesOf("bal-reset.html",
                doc("<div style='text-wrap:balance'>" + block("text-wrap:wrap", BALANCED) + "</div>"));
        assertEquals(texts(plain), texts(reset));
    }
}

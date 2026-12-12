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

class Chr16LineLayoutTest {
    @TempDir Path dir;

    private static final float LEFT = 72f;
    private static final float RIGHT = 272f;
    private static final float CENTRE = 172f;
    private static final String SENT =
            "alpha bravo charlie delta echo foxtrot golf hotel india juliet kilo lima";

    record Word(String text, float x, float right) {}
    record Line(List<Word> words) {
        float x0() { return words.stream().map(Word::x).min(Float::compare).orElse(0f); }
        float x1() { return words.stream().map(Word::right).max(Float::compare).orElse(0f); }
        float centre() { return (x0() + x1()) / 2; }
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

    private static void assertClose(String what, float expected, float actual) {
        assertTrue(Math.abs(expected - actual) <= 2f,
                what + ": expected " + expected + " +/-2, got " + actual);
    }

    @Test void justifyLastLineAutoStaysStartAligned() throws IOException {
        var lines = linesOf("auto.html", doc("<div style='width:200pt;text-align:justify'>" + SENT + "</div>"));
        assertEquals(2, lines.size());
        assertClose("justified line right edge", RIGHT, lines.get(0).x1());
        assertClose("auto last line left edge", LEFT, lines.get(1).x0());
        assertTrue(lines.get(1).x1() < RIGHT - 20, "auto last line must not be justified");
    }

    @Test void justifyLastLineCentered() throws IOException {
        var lines = linesOf("lc.html",
                doc("<div style='width:200pt;text-align:justify;text-align-last:center'>" + SENT + "</div>"));
        assertEquals(2, lines.size());
        assertClose("justified line right edge", RIGHT, lines.get(0).x1());
        assertClose("last line centre", CENTRE, lines.get(1).centre());
        assertTrue(lines.get(1).x0() > LEFT + 10, "last line must move off the left edge");
    }

    @Test void justifyLastLineRight() throws IOException {
        var lines = linesOf("lr.html",
                doc("<div style='width:200pt;text-align:justify;text-align-last:right'>" + SENT + "</div>"));
        assertEquals(2, lines.size());
        assertClose("last line right edge", RIGHT, lines.get(1).x1());
    }

    @Test void justifyLastLineJustified() throws IOException {
        var lines = linesOf("lj.html",
                doc("<div style='width:200pt;text-align:justify;text-align-last:justify'>" + SENT + "</div>"));
        assertEquals(2, lines.size());
        assertClose("last line left edge", LEFT, lines.get(1).x0());
        assertClose("last line right edge", RIGHT, lines.get(1).x1());
    }

    @Test void leftAlignedLastLineCentered() throws IOException {
        var lines = linesOf("llc.html",
                doc("<div style='width:200pt;text-align:left;text-align-last:center'>" + SENT + "</div>"));
        assertEquals(2, lines.size());
        assertClose("first line left edge", LEFT, lines.get(0).x0());
        assertClose("last line centre", CENTRE, lines.get(1).centre());
    }

    @Test void alignLastInheritedByChildParagraph() throws IOException {
        var lines = linesOf("inh.html",
                doc("<div style='width:200pt;text-align-last:center'><p>" + SENT + "</p></div>"));
        assertEquals(2, lines.size());
        assertClose("last line centre", CENTRE, lines.get(1).centre());
    }

    @Test void justifyAllJustifiesLastLine() throws IOException {
        var lines = linesOf("jall.html", doc("<div style='width:200pt;text-align:justify-all'>" + SENT + "</div>"));
        assertEquals(2, lines.size());
        assertClose("last line left edge", LEFT, lines.get(1).x0());
        assertClose("last line right edge", RIGHT, lines.get(1).x1());
    }

    @Test void lineBeforeForcedBreakUsesAlignLast() throws IOException {
        var lines = linesOf("br.html",
                doc("<div style='width:200pt;text-align:justify;text-align-last:center'>"
                        + "alpha bravo charlie<br>delta echo</div>"));
        assertEquals(2, lines.size());
        assertClose("line before <br> centre", CENTRE, lines.get(0).centre());
        assertClose("final line centre", CENTRE, lines.get(1).centre());
    }

    @Test void unexpandableJustifiedLastLineCentres() throws IOException {
        var lines = linesOf("unexp.html",
                doc("<div style='width:200pt;text-align:justify;text-align-last:justify'>"
                        + "alpha<br>bravo charlie</div>"));
        assertEquals(2, lines.size());
        assertClose("unexpandable last line centre", CENTRE, lines.get(0).centre());
    }

    @Test void textAlignShorthandResetsInheritedAlignLast() throws IOException {
        var lines = linesOf("reset.html",
                doc("<div style='width:200pt;text-align-last:center'>"
                        + "<p style='text-align:justify'>" + SENT + "</p></div>"));
        assertEquals(2, lines.size());
        assertClose("justified line right edge", RIGHT, lines.get(0).x1());
        assertClose("last line left edge", LEFT, lines.get(1).x0());
        assertTrue(lines.get(1).x1() < RIGHT - 20, "shorthand reset must keep auto (start) last line");
    }
}

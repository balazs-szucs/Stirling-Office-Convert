package stirling.software.officeconvert.topdf.html;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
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

/** Fieldset/legend placement on the top border, and details open/closed handling with a summary marker. */
class HtmlDetailsFieldsetTest {

    @TempDir
    Path dir;

    record Word(String text, float left, float right, float top) {}

    record Laid(String text, List<Word> words, BufferedImage first) {}

    private Laid lay(String name, String html) throws IOException {
        Path in = Files.writeString(dir.resolve(name), html, StandardCharsets.UTF_8);
        Path out = dir.resolve(name + ".pdf");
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
            String text = stripper.getText(doc);
            return new Laid(text, words, new PDFRenderer(doc).renderImage(0, 1f));
        }
    }

    private static Word word(Laid laid, String text) {
        return laid.words().stream().filter(w -> w.text().equals(text)).findFirst()
                .orElseThrow(() -> new AssertionError(text + " not found in " + laid.words()));
    }

    private static String page(String body) {
        return "<!DOCTYPE html><html><head><meta charset=utf-8>"
                + "<style>body{font-family:Arial;font-size:12pt}</style></head><body>" + body
                + "</body></html>";
    }

    @Test
    void closedDetailsHidesItsContentAndOpenDetailsShowsIt() throws IOException {
        Laid l = lay("details-state.html", page("""
                <details><summary>ClosedSummary</summary><p>HiddenClosed</p></details>
                <details open><summary>OpenSummary</summary><p>VisibleOpen</p></details>
                <details open="false"><summary>FalseValueSummary</summary><p>VisibleFalse</p></details>
                <details><p>HiddenNoSummary</p></details>
                <details open><p>VisibleNoSummary</p></details>
                """));
        String t = l.text();
        assertTrue(t.contains("ClosedSummary") && t.contains("OpenSummary"), t);
        assertTrue(t.contains("VisibleOpen") && t.contains("VisibleFalse") && t.contains("VisibleNoSummary"), t);
        assertFalse(t.contains("HiddenClosed") || t.contains("HiddenNoSummary"), t);
        // a details with no summary shows the browser's default summary text
        long defaults = t.lines().filter(line -> line.contains("Details")).count();
        assertEquals(2, defaults, t);
        // disclosure markers: right-pointing when closed, down-pointing when open
        assertTrue(t.lines().anyMatch(line -> line.contains("►") && line.contains("ClosedSummary")), t);
        assertTrue(t.lines().anyMatch(line -> line.contains("▼") && line.contains("OpenSummary")), t);
        assertTrue(t.lines().anyMatch(line -> line.contains("▼") && line.contains("FalseValueSummary")), t);
        // the marker stands to the left of the summary text
        assertTrue(word(l, "ClosedSummary").left() > word(l, "VisibleOpen").left() + 4, l.words().toString());
    }

    @Test
    void aLateSummaryIsHoistedAndOnlyTheFirstSummaryIsTheSummary() throws IOException {
        Laid closed = lay("late-closed.html", page("""
                <details><p>BeforeClosed</p><summary>LateClosedSummary</summary><p>AfterClosed</p></details>
                <details><summary>FirstOnly</summary><summary>SecondHidden</summary><p>HiddenPair</p></details>
                """));
        assertTrue(closed.text().contains("LateClosedSummary"), closed.text());
        assertFalse(closed.text().contains("BeforeClosed") || closed.text().contains("AfterClosed")
                || closed.text().contains("SecondHidden") || closed.text().contains("HiddenPair"), closed.text());

        Laid open = lay("late-open.html", page("""
                <details open><p>BeforeOpen</p><summary>LateOpenSummary</summary><p>AfterOpen</p></details>
                <details open><summary>OpenFirst</summary><summary>OpenSecond</summary><p>VisiblePair</p></details>
                """));
        String t = open.text();
        assertTrue(t.contains("LateOpenSummary") && t.contains("BeforeOpen") && t.contains("AfterOpen"), t);
        assertTrue(word(open, "LateOpenSummary").top() < word(open, "BeforeOpen").top(), open.words().toString());
        assertTrue(t.contains("OpenFirst") && t.contains("OpenSecond") && t.contains("VisiblePair"), t);
        // only the first summary carries the marker
        assertEquals(2, t.lines().filter(line -> line.contains("▼")).count(), t);
        assertTrue(word(open, "OpenSecond").left() < word(open, "OpenFirst").left() - 4, open.words().toString());
    }

    @Test
    void summaryMarkersFollowDisplayAndListStyle() throws IOException {
        Laid hidden = lay("summary-hidden.html", page("""
                <details><summary style="display:none">HiddenSummary</summary><p>HiddenBody</p></details>
                <details open><summary style="display:none">HiddenOpenSummary</summary><p>ShownBody</p></details>
                <summary>OrphanSummary</summary>
                """));
        String t = hidden.text();
        assertFalse(t.contains("HiddenSummary") || t.contains("HiddenBody") || t.contains("HiddenOpenSummary"), t);
        assertTrue(t.contains("ShownBody") && t.contains("OrphanSummary"), t);
        assertFalse(t.contains("►") || t.contains("▼"), "no marker without a visible summary: " + t);

        Laid plain = lay("summary-plain.html", page("""
                <details><summary style="list-style:none">PlainClosed</summary><p>HiddenPlain</p></details>
                <details open><summary style="list-style-type:none">PlainOpen</summary><p>ShownPlain</p></details>
                <details open><summary style="display:inline">InlineSummary</summary><p>ShownInline</p></details>
                """));
        String p = plain.text();
        assertTrue(p.contains("PlainClosed") && p.contains("PlainOpen")
                && p.contains("InlineSummary") && p.contains("ShownPlain"), p);
        assertFalse(p.contains("HiddenPlain"), p);
        assertFalse(p.contains("►") || p.contains("▼"), "list-style:none and inline summaries have no marker: " + p);
    }

    @Test
    void nestedClosedDetailsInsideOpenDetailsStaysClosed() throws IOException {
        Laid l = lay("nested.html", page("""
                <details open><summary>OuterOpen</summary>
                <details><summary>InnerClosed</summary><p>HiddenInner</p></details>
                <p>OuterShown</p></details>
                """));
        assertTrue(l.text().contains("OuterOpen") && l.text().contains("InnerClosed")
                && l.text().contains("OuterShown"), l.text());
        assertFalse(l.text().contains("HiddenInner"), l.text());
        assertTrue(l.text().lines().anyMatch(line -> line.contains("▼") && line.contains("OuterOpen")), l.text());
        assertTrue(l.text().lines().anyMatch(line -> line.contains("►") && line.contains("InnerClosed")), l.text());
    }

    @Test
    void aStyledFieldsetPutsItsLegendOnTheTopBorder() throws IOException {
        Laid l = lay("fieldset-styled.html", page("""
                <fieldset style="border:2px solid #000;padding:10px">
                <legend>StyledLegend</legend><p>InsideStyled</p></fieldset>
                """));
        assertTrue(l.text().contains("StyledLegend") && l.text().contains("InsideStyled"), l.text());
        Word legend = word(l, "StyledLegend");
        Word inside = word(l, "InsideStyled");
        assertTrue(legend.top() < inside.top(), l.words().toString());
        assertTrue(brokenTopBorder(l, legend, 200), "top border breaks around the legend");
        // the content sits inside the border, below the legend line
        assertTrue(inside.left() > legend.left() - 4, l.words().toString());
    }

    @Test
    void aDefaultFieldsetHasABorderAndItsLegendOnIt() throws IOException {
        Laid l = lay("fieldset-default.html", page("""
                <fieldset><legend>DefaultLegend</legend><p>InsideDefault</p></fieldset>
                <fieldset style="border:2px solid #000;padding:10px"><p>NoLegendHere</p></fieldset>
                """));
        assertTrue(l.text().contains("DefaultLegend") && l.text().contains("InsideDefault")
                && l.text().contains("NoLegendHere"), l.text());
        Word legend = word(l, "DefaultLegend");
        assertTrue(legend.top() < word(l, "InsideDefault").top(), l.words().toString());
        assertTrue(brokenTopBorder(l, legend, 240), "the default fieldset border breaks around its legend");
        // a fieldset with no legend keeps a continuous top border above its content
        Word plain = word(l, "NoLegendHere");
        assertTrue(continuousTopBorder(l, plain), "no-legend fieldset keeps its top border whole");
    }

    @Test
    void aLateLegendIsHoistedToTheBorderAndLaterLegendsStayInside() throws IOException {
        Laid l = lay("fieldset-legends.html", page("""
                <fieldset style="border:2px solid #000;padding:10px">
                <p>BeforeLegend</p><legend>LateLegend</legend><p>AfterLegend</p></fieldset>
                <fieldset style="border:2px solid #000;padding:10px">
                <legend>FirstLegend</legend><p>MidCopy</p><legend>SecondLegend</legend><p>AfterSecond</p></fieldset>
                """));
        String t = l.text();
        for (String s : new String[] {"LateLegend", "BeforeLegend", "AfterLegend", "FirstLegend", "MidCopy",
                "SecondLegend", "AfterSecond"}) {
            assertTrue(t.contains(s), s + " missing from " + t);
        }
        assertTrue(word(l, "LateLegend").top() < word(l, "BeforeLegend").top(), l.words().toString());
        assertTrue(brokenTopBorder(l, word(l, "LateLegend"), 200), "late legend sits on the border");
        assertTrue(brokenTopBorder(l, word(l, "FirstLegend"), 200), "first legend sits on the border");
        // the second legend is ordinary content below the first line of the box
        assertTrue(word(l, "SecondLegend").top() > word(l, "MidCopy").top(), l.words().toString());
    }

    // A row just above the legend glyphs: border ink to the left and right of the legend, none under its text.
    // Thin borders print as light gray, so the limit is a channel ceiling rather than a shade.
    private static boolean brokenTopBorder(Laid laid, Word legend, int limit) {
        BufferedImage img = laid.first();
        int y0 = Math.max(0, Math.round(legend.top()) - 16);
        int y1 = Math.max(y0, Math.round(legend.top()) - 1);
        for (int y = y0; y <= y1; y++) {
            int left = dark(img, y, (int) legend.left() - 40, (int) legend.left() - 2, limit);
            int right = dark(img, y, (int) legend.right() + 2, (int) legend.right() + 40, limit);
            int under = dark(img, y, (int) legend.left() + 1, (int) legend.right() - 1, limit);
            if (left >= 4 && right >= 4 && under == 0) {
                return true;
            }
        }
        return false;
    }

    private static boolean continuousTopBorder(Laid laid, Word inside) {
        BufferedImage img = laid.first();
        int y0 = Math.max(0, Math.round(inside.top()) - 40);
        int y1 = Math.max(y0, Math.round(inside.top()) - 5);
        for (int y = y0; y <= y1; y++) {
            if (dark(img, y, (int) inside.left() - 30, (int) inside.left() + 80, 200) >= 40) {
                return true;
            }
        }
        return false;
    }

    private static int dark(BufferedImage img, int y, int x0, int x1, int limit) {
        int n = 0;
        for (int x = Math.max(0, x0); x <= Math.min(img.getWidth() - 1, x1); x++) {
            int rgb = img.getRGB(x, y) & 0xFFFFFF;
            int r = rgb >> 16 & 0xFF;
            int g = rgb >> 8 & 0xFF;
            int b = rgb & 0xFF;
            if (Math.max(r, Math.max(g, b)) < limit) {
                n++;
            }
        }
        return n;
    }
}

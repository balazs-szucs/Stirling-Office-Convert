package stirling.software.officeconvert.layout;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.PdfToText;
import stirling.software.officeconvert.extract.FontInfo;
import stirling.software.officeconvert.extract.Glyph;

class DenseLineGroupingTest {

    private static final FontInfo FONT = FontInfo.DEFAULT;

    private static float place(List<Glyph> out, String text, float x, float baseline, float size) {
        float scale = size / 10f;
        for (char c : text.toCharArray()) {
            float w = (c == ' ' ? 2.5f : 5f) * scale;
            out.add(new Glyph(String.valueOf(c), x, w, baseline, size, size * 0.75f, size * 0.25f,
                    FONT, 0, out.size(), 2.5f * scale, false, false));
            x += w;
        }
        return x;
    }

    private static Word word(String text, float x, float baseline, float size) {
        List<Glyph> glyphs = new ArrayList<>();
        float scale = size / 10f;
        for (int i = 0; i < text.length(); i++) {
            glyphs.add(new Glyph(String.valueOf(text.charAt(i)), x + i * 5f * scale, 5f * scale, baseline, size,
                    size * 0.75f, size * 0.25f, FONT, 0, glyphs.size(), 2.5f * scale, false, false));
        }
        return new Word(glyphs);
    }

    @Test
    void denseOneColumnKeepsLineAndWordGrouping() {
        List<Glyph> glyphs = new ArrayList<>();
        List<String> expected = new ArrayList<>();
        for (int i = 69; i >= 0; i--) {
            String text = String.format("L%02d the quick brown fox jumps over lazy dog", i);
            expected.add(0, text);
            place(glyphs, text, 72, 100 + i * 13.5f, 10);
        }
        assertTrue(glyphs.size() >= 2000, "dense page glyph count " + glyphs.size());

        List<Line> lines = LineBuilder.build(glyphs);

        assertEquals(70, lines.size());
        assertEquals(expected, lines.stream().map(Line::text).toList());
        assertEquals(List.of("L00", "the", "quick", "brown", "fox", "jumps", "over", "lazy", "dog"),
                lines.getFirst().words.stream().map(w -> w.text).toList());
    }

    @Test
    void denseTwoColumnsSplitAtTheGutter() {
        List<Glyph> glyphs = new ArrayList<>();
        List<String> left = new ArrayList<>();
        List<String> right = new ArrayList<>();
        for (int i = 0; i < 50; i++) {
            String l = String.format("Left%02d alpha beta gamma delta", i);
            String r = String.format("Right%02d one two three four five", i);
            left.add(l);
            right.add(r);
            place(glyphs, r, 320, 100 + i * 13.5f, 10);
            place(glyphs, l, 72, 100 + i * 13.5f, 10);
        }
        assertTrue(glyphs.size() >= 2000, "dense page glyph count " + glyphs.size());

        List<Line> segments = LineBuilder.build(glyphs);

        assertEquals(100, segments.size());
        for (int i = 0; i < 50; i++) {
            assertEquals(left.get(i), segments.get(2 * i).text(), "left segment " + i);
            assertEquals(right.get(i), segments.get(2 * i + 1).text(), "right segment " + i);
        }
        List<Line> joined = LineGroups.joinRows(new ArrayList<>(segments.subList(0, 100)));
        assertEquals(50, joined.size());
    }

    @Test
    void mixedSizesOnOneBaselineStayInOneLine() {
        List<Glyph> glyphs = new ArrayList<>();
        List<String> rows = new ArrayList<>();
        for (int i = 0; i < 30; i++) {
            float b = 100 + i * 15;
            String row = String.format("row%02d Normal words here BIG small end", i);
            rows.add(row);
            float x = place(glyphs, String.format("row%02d Normal words here ", i), 72, b, 10);
            x = place(glyphs, "BIG", x + 0.5f, b, 13);
            place(glyphs, " small end", x + 0.5f, b + 1f, 8);
        }

        List<Line> lines = LineBuilder.build(glyphs);

        assertEquals(30, lines.size());
        for (int i = 0; i < 30; i++) {
            assertEquals(rows.get(i).replace(" ", ""), lines.get(i).text().replace(" ", ""), "row " + i);
            assertEquals(100 + i * 15, lines.get(i).baseline, 2f, "baseline " + i);
        }
    }

    @Test
    void raisedSmallGlyphStillJoinsItsLine() {
        List<Glyph> glyphs = new ArrayList<>();
        place(glyphs, "E=mc", 72, 100, 10);
        place(glyphs, "2", 92, 96, 6);
        place(glyphs, " is famous", 95, 100, 10);

        List<Line> lines = LineBuilder.build(glyphs);

        assertEquals(1, lines.size());
        assertEquals("E=mc2 is famous", lines.getFirst().text());
        Glyph two = glyphs.stream().filter(g -> g.text.equals("2")).findFirst().orElseThrow();
        assertEquals(1, two.vertAlign);
    }

    @Test
    void rotatedGlyphsFormTheirOwnBlock() {
        String text = "margin note here";
        List<Glyph> glyphs = new ArrayList<>();
        float baseline = 700;
        for (char c : text.toCharArray()) {
            float w = c == ' ' ? 2.5f : 5f;
            Glyph g = new Glyph(String.valueOf(c), 100, w, baseline, 10, 7.5f, 2.5f,
                    FONT, 0, glyphs.size(), 2.5f, false, false);
            g.vertAlign = 90;
            glyphs.add(g);
            baseline -= w;
        }

        List<RotatedText.Block> blocks = RotatedText.blocks(glyphs, 612, 792);

        assertEquals(1, blocks.size());
        assertEquals(90, blocks.getFirst().direction());
        assertEquals(text, blocks.getFirst().text());
    }

    @Test
    void alignedTabsStayTabsOnlyWhenThreeLinesAlign() {
        List<Line> lines = tabular(40);
        for (Line l : LineGroups.alignedTabs(lines)) {
            assertEquals("Item one\tBlue red gold pink\tGray cyan lime navy", l.text());
        }

        List<Line> two = tabular(2);
        for (Line l : LineGroups.alignedTabs(two)) {
            assertEquals("Item one Blue red gold pink Gray cyan lime navy", l.text());
        }
    }

    private static List<Line> tabular(int rows) {
        List<Line> lines = new ArrayList<>();
        for (int row = 0; row < rows; row++) {
            float b = 100 + row * 14;
            lines.add(LineGroups.fromWords(List.of(
                    word("Item", 72, b, 10), word("one", 94.5f, b, 10), word("Blue", 122, b, 10),
                    word("red", 144.5f, b, 10), word("gold", 162, b, 10), word("pink", 184.5f, b, 10),
                    word("Gray", 217, b, 10), word("cyan", 239.5f, b, 10), word("lime", 262, b, 10),
                    word("navy", 284.5f, b, 10))));
        }
        return lines;
    }

    @Test
    void longParagraphKeepsOneDraftPitchAndMeasure() {
        List<Line> lines = longLines(120);

        List<ParaDraft> drafts = new ParagraphBuilder(new DocStats()).build(lines, 72, 540);

        assertEquals(1, drafts.size());
        assertEquals(120, drafts.getFirst().lines.size());
        assertEquals(13.5f, drafts.getFirst().pitch, 0.001f);

        List<Line> roomLines = longLines(120);
        LineRoom room = new LineRoom(roomLines, 72, 540, List.of());
        assertEquals(roomLines.getFirst().right, room.wrap(roomLines.getFirst()), 0f);
    }

    private static List<Line> longLines(int n) {
        String text = "the quick brown fox jumps over the lazy dog and runs through the forest "
                .repeat(4).substring(0, 95);
        List<Glyph> glyphs = new ArrayList<>();
        float[] pitches = {11f, 13.5f, 16f, 12f, 15f, 13f, 14.5f, 12.5f};
        float y = 60;
        for (int i = 0; i < n; i++) {
            place(glyphs, text, 72, y, 10);
            y += pitches[i % pitches.length];
        }
        return LineGroups.joinRows(new ArrayList<>(LineBuilder.build(glyphs)));
    }

    @Test
    void lineRoomMeasurePicksTheCrowdedEdge() {
        List<Glyph> glyphs = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            glyphs.add(single(i, 560));
        }
        for (int i = 5; i < 8; i++) {
            glyphs.add(single(i, 600));
        }
        List<Line> lines = LineBuilder.build(glyphs);
        assertEquals(8, lines.size());

        LineRoom room = new LineRoom(lines, 72, 540, List.of());

        assertEquals(560f, room.wrap(lines.getFirst()), 0f);
    }

    private static Glyph single(int i, float right) {
        return new Glyph("x", 72, right - 72, 100 + i * 14, 10, 7.5f, 2.5f,
                FONT, 0, i, 2.5f, false, false);
    }

    @Test
    void sentenceSpaceVerdictsAreUnchanged() {
        Line wide = sentenceLine(12f);
        assertTrue(wide.sentenceSpace(1), "wide gap after a full stop is a sentence space");
        assertFalse(wide.sentenceSpace(2), "no full stop before word, no sentence space");

        Line narrow = sentenceLine(2.5f);
        assertFalse(narrow.sentenceSpace(1), "ordinary gap after a full stop stays ordinary");
    }

    private static Line sentenceLine(float gapAfterStop) {
        List<Glyph> glyphs = new ArrayList<>();
        place(glyphs, "Done.", 72, 100, 10);
        place(glyphs, "Next word here", 97 + gapAfterStop, 100, 10);
        return LineBuilder.join(LineBuilder.build(glyphs));
    }

    @Test
    void scriptWordsJoinTheirHostLines() {
        List<Word> words = new ArrayList<>();
        for (int row = 0; row < 3; row++) {
            float b = 100 + row * 14;
            words.add(word("base", 72, b, 10));
            words.add(word("word", 100, b, 10));
            Word script = word("2", 125, b - 4, 7);
            for (Glyph g : script.glyphs) {
                g.vertAlign = 1;
            }
            words.add(script);
            words.add(word("more", 140, b, 10));
        }

        List<Line> lines = LineGroups.linesOf(words);

        assertEquals(3, lines.size());
        for (Line l : lines) {
            assertEquals("base word 2 more", l.text());
        }
    }

    @TempDir Path dir;

    @Test
    void trioPdfConvertsToTheLockedText() throws Exception {
        Path pdf = dir.resolve("input.pdf");
        try (InputStream in = getClass().getResourceAsStream("/synth/line-grouping/input.pdf")) {
            assertTrue(in != null, "trio input.pdf on the classpath");
            Files.copy(in, pdf);
        }
        Path txt = dir.resolve("output.txt");
        PdfToText.convert(pdf, txt, stirling.software.officeconvert.PdfToDocx.Options.defaults());

        String expected;
        try (InputStream in = getClass().getResourceAsStream("/synth/line-grouping/output.txt")) {
            assertTrue(in != null, "trio output.txt on the classpath");
            expected = new String(in.readAllBytes(), StandardCharsets.UTF_8).replace("\r\n", "\n");
        }
        String actual = Files.readString(txt).replace("\r\n", "\n");

        assertTrue(actual.startsWith("ROTATED margin note token"), "rotated control first");
        assertEquals(expected, actual);
    }
}

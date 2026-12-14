package stirling.software.officeconvert.layout;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import stirling.software.officeconvert.extract.FontInfo;
import stirling.software.officeconvert.extract.Glyph;

class LineBuilderTest {

    private static final float ADVANCE = 5f;
    private static final float SPACE = 2.5f;

    private static void place(List<Glyph> out, String text, float x, float baseline, float size) {
        float scale = size / 10f;
        for (char c : text.toCharArray()) {
            float w = (c == ' ' ? SPACE : ADVANCE) * scale;
            out.add(new Glyph(String.valueOf(c), x, w, baseline, size, size * 0.75f, size * 0.25f,
                    FontInfo.DEFAULT, 0, out.size(), SPACE * scale, false, false));
            x += w;
        }
    }

    @Test
    void groupsGlyphsIntoWordsAndLines() {
        List<Glyph> glyphs = new ArrayList<>();
        place(glyphs, "second line", 72, 114, 10);
        place(glyphs, "Hello world", 72, 100, 10);

        List<Line> lines = LineBuilder.build(glyphs);

        assertEquals(2, lines.size());
        assertEquals("Hello world", lines.get(0).text());
        assertEquals("second line", lines.get(1).text());
        assertEquals(SPACE, lines.get(0).drawnSpace, 0.01f);
    }

    @Test
    void splitsAtAGutter() {
        List<Glyph> glyphs = new ArrayList<>();
        place(glyphs, "Left column", 72, 100, 10);
        place(glyphs, "Right column", 320, 100, 10);

        List<Line> lines = LineBuilder.build(glyphs);

        assertEquals(2, lines.size());
        assertEquals("Left column", lines.get(0).text());
        assertEquals(320, lines.get(1).x, 0.01f);
    }

    @Test
    void keepsDotLeadersInOneLine() {
        List<Glyph> glyphs = new ArrayList<>();
        place(glyphs, "Introduction", 72, 100, 10);
        place(glyphs, "..........", 160, 100, 10);
        place(glyphs, "7", 260, 100, 10);

        List<Line> lines = LineBuilder.build(glyphs);

        assertEquals(1, lines.size());
        assertTrue(lines.get(0).text().startsWith("Introduction"));
        assertTrue(lines.get(0).text().endsWith("7"));
    }

    @Test
    void splitsLeaderDotsGluedToTheirWords() {
        List<Glyph> glyphs = new ArrayList<>();
        place(glyphs, "Estimate..........8", 72, 100, 10);

        Line line = LineBuilder.join(LineBuilder.build(glyphs));

        assertEquals(List.of("Estimate", "8"), line.words.stream().map(w -> w.text).toList());
        assertEquals(Line.LEADER, line.gaps[1]);
        assertEquals('.', line.leaders[1]);
    }

    @Test
    void keepsDotsGluedInsideProseAsProse() {
        for (String prose : List.of("she paused....then went on", "and so.....it ends here", "Wait.....what 12 more")) {
            List<Glyph> glyphs = new ArrayList<>();
            place(glyphs, prose, 72, 100, 10);

            Line line = LineBuilder.join(LineBuilder.build(glyphs));

            assertEquals(prose, line.text(), prose);
            for (byte gap : line.gaps) {
                assertTrue(gap != Line.LEADER && gap != Line.TAB, prose);
            }
        }
    }

    @Test
    void splitsGluedLeadersThatRunToAPageNumber() {
        for (String entry : List.of("Scope....12", "Scope.... 12", "Annex B....iv", "Long fill-in.............. here")) {
            List<Glyph> glyphs = new ArrayList<>();
            place(glyphs, entry, 72, 100, 10);

            Line line = LineBuilder.join(LineBuilder.build(glyphs));

            assertEquals(Line.LEADER, line.gaps[line.words.size() - 1], entry);
        }
    }

    @Test
    void keepsTrailingDotsOnTheirWord() {
        List<Glyph> glyphs = new ArrayList<>();
        place(glyphs, "Loading....", 72, 100, 10);

        Line line = LineBuilder.join(LineBuilder.build(glyphs));

        assertEquals(List.of("Loading...."), line.words.stream().map(w -> w.text).toList());
    }

    private static void placeTracked(List<Glyph> out, String text, float x, float baseline, float tracking) {
        for (char c : text.toCharArray()) {
            float w = c == ' ' ? SPACE : ADVANCE;
            out.add(new Glyph(String.valueOf(c), x, w, baseline, 10, 7.5f, 2.5f, FontInfo.DEFAULT, 0, out.size(), SPACE,
                    false, false));
            x += w + tracking;
        }
    }

    @Test
    void keepsWordsWholeInLetterSpacedText() {
        List<Glyph> glyphs = new ArrayList<>();
        placeTracked(glyphs, "Our wedding will be outdoors", 72, 100, 2f);

        List<Line> lines = LineBuilder.build(glyphs);

        assertEquals(1, lines.size());
        assertEquals("Our wedding will be outdoors", lines.get(0).text());
    }

    private static Glyph glyph(List<Glyph> out, String text, float x, float width, float baseline, float size,
            boolean italic) {
        Glyph g = new Glyph(text, x, width, baseline, size, size * 0.75f, size * 0.25f,
                FontInfo.DEFAULT, 0, out.size(), SPACE * size / 10f, false, italic);
        out.add(g);
        return g;
    }

    @Test
    void stackedSubAndSupShareTheHostLine() {
        // TeX stacks sub and sup in one column beside the base glyph.
        List<Glyph> glyphs = new ArrayList<>();
        place(glyphs, "x", 72, 100, 10);
        place(glyphs, "2", 78, 95.5f, 7);
        place(glyphs, "i", 78, 103, 7);
        place(glyphs, " + y", 84, 100, 10);

        List<Line> lines = LineBuilder.build(glyphs);

        assertEquals(1, lines.size(), "both scripts stay on the host line");
        assertEquals("x 2i + y", lines.get(0).text());
        assertEquals(1, glyphs.get(1).vertAlign);
        assertEquals(-1, glyphs.get(2).vertAlign);
    }

    @Test
    void stackedSubFirstKeepsContentOrderAtSameColumn() {
        List<Glyph> glyphs = new ArrayList<>();
        place(glyphs, "x", 72, 100, 10);
        place(glyphs, "i", 78, 103, 7);
        place(glyphs, "2", 78, 95.5f, 7);
        place(glyphs, " + y", 84, 100, 10);

        List<Line> lines = LineBuilder.build(glyphs);

        assertEquals(1, lines.size());
        assertEquals("x i2 + y", lines.get(0).text());
    }

    @Test
    void nestedScriptStaysOnTheLine() {
        List<Glyph> glyphs = new ArrayList<>();
        place(glyphs, "e", 72, 100, 10);
        place(glyphs, "x+1", 78, 96, 7);
        place(glyphs, "2", 90, 93.5f, 5);
        place(glyphs, " = 5", 94, 100, 10);

        List<Line> lines = LineBuilder.build(glyphs);

        assertEquals(1, lines.size(), "scriptscript stays with its parent script");
        assertEquals(1, glyphs.get(4).vertAlign);
    }

    @Test
    void primeStaysWithItsBaseGlyph() {
        List<Glyph> glyphs = new ArrayList<>();
        place(glyphs, "x", 72, 100, 10);
        place(glyphs, "'", 78, 95, 10);
        place(glyphs, " + y", 84, 100, 10);

        List<Line> lines = LineBuilder.build(glyphs);

        assertEquals(1, lines.size());
        assertEquals("x' + y", lines.get(0).text());
        assertEquals(1, glyphs.get(1).vertAlign);
    }

    @Test
    void fractionRowsStaySeparateLines() {
        List<Glyph> glyphs = new ArrayList<>();
        place(glyphs, "y =", 72, 100, 10);
        place(glyphs, "a+b", 104, 91, 7);
        place(glyphs, "c+d", 104, 111, 7);
        place(glyphs, "+ z", 92, 100, 10);

        List<Line> lines = LineBuilder.build(glyphs);

        assertEquals(3, lines.size(), "numerator, main line, denominator");
        assertEquals("a+b", lines.get(0).text());
        assertEquals("c+d", lines.get(2).text());
    }

    @Test
    void italicCorrectionKernDoesNotSplitTheWord() {
        List<Glyph> glyphs = new ArrayList<>();
        glyph(glyphs, "f", 72, 2.8f, 100, 10, true);
        glyph(glyphs, "(x)", 76.3f, 2f, 100, 10, false);

        List<Line> lines = LineBuilder.build(glyphs);

        assertEquals(1, lines.size());
        assertEquals("f(x)", lines.get(0).text());
    }

    @Test
    void uprightKernAtWordSpaceSizeStillSplits() {
        List<Glyph> glyphs = new ArrayList<>();
        glyph(glyphs, "f", 72, 2.8f, 100, 10, false);
        glyph(glyphs, "(x)", 76.3f, 2f, 100, 10, false);

        List<Line> lines = LineBuilder.build(glyphs);

        assertEquals("f (x)", lines.get(0).text());
    }

    @Test
    void marksRaisedSmallGlyphsAsSuperscript() {
        List<Glyph> glyphs = new ArrayList<>();
        place(glyphs, "E=mc", 72, 100, 10);
        place(glyphs, "2", 92, 96, 6);
        place(glyphs, " is famous", 95, 100, 10);

        List<Line> lines = LineBuilder.build(glyphs);

        assertEquals(1, lines.size());
        Glyph two = glyphs.stream().filter(g -> g.text.equals("2")).findFirst().orElseThrow();
        assertEquals(1, two.vertAlign);
    }
}

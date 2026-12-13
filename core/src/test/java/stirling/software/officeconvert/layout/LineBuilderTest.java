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

    private static void placeChunks(List<Glyph> out, float baseline, float size, float gap, String... chunks) {
        float scale = size / 10f;
        float x = 72;
        for (int ci = 0; ci < chunks.length; ci++) {
            for (char c : chunks[ci].toCharArray()) {
                float w = ADVANCE * scale;
                out.add(new Glyph(String.valueOf(c), x, w, baseline, size, size * 0.75f, size * 0.25f,
                        FontInfo.DEFAULT, 0, out.size(), SPACE * scale, false, false));
                x += w;
            }
            if (ci + 1 < chunks.length) {
                x += gap;
            }
        }
    }

    private static List<String> wordTexts(String baselineText, List<Glyph> glyphs) {
        List<Line> lines = LineBuilder.build(glyphs);
        assertEquals(1, lines.size(), baselineText);
        return lines.getFirst().words.stream().map(w -> w.text).toList();
    }

    @Test
    void japaneseChunkGapsDoNotSplitWords() {
        // Kanji/kana run boundaries carry font-switch gaps (2pt at 10pt) with no space glyph:
        // justification spacing between CJK glyphs is not a word space.
        List<Glyph> glyphs = new ArrayList<>();
        placeChunks(glyphs, 100, 10, 2f, "東京", "は", "日本", "の", "首都", "です");

        assertEquals(List.of("東京は日本の首都です"), wordTexts("ja chunks", glyphs));
    }

    @Test
    void shortChineseWithGapsBetweenGlyphsStaysOneWord() {
        // Six glyphs: tracking detection (which needs 8+) cannot rescue this row, so the split
        // decision must come from the CJK rule itself, not from uniform-gap tracking.
        List<Glyph> glyphs = new ArrayList<>();
        placeChunks(glyphs, 100, 10, 2f, "中", "文", "文", "本", "示", "例");

        assertEquals(List.of("中文文本示例"), wordTexts("short zh", glyphs));
    }

    @Test
    void gapBeforeCjkSplitsButTightLatinStaysGlued() {
        List<Glyph> gapped = new ArrayList<>();
        placeChunks(gapped, 100, 10, 2f, "hello", "世界世界");
        assertEquals(List.of("hello", "世界世界"), wordTexts("latin gap han", gapped));

        List<Glyph> tight = new ArrayList<>();
        placeChunks(tight, 100, 10, 0f, "hello世界world");
        assertEquals(List.of("hello世界world"), wordTexts("tight mixed", tight));
    }

    @Test
    void gapAfterCjkNeedsALargeGap() {
        List<Glyph> small = new ArrayList<>();
        placeChunks(small, 100, 10, 2f, "世界世界", "hello");
        assertEquals(List.of("世界世界hello"), wordTexts("han small gap latin", small));

        List<Glyph> large = new ArrayList<>();
        placeChunks(large, 100, 10, 5f, "世界世界", "hello");
        assertEquals(List.of("世界世界", "hello"), wordTexts("han large gap latin", large));
    }

    @Test
    void digitAndLatinGapsBeforeHangulSplit() {
        List<Glyph> digit = new ArrayList<>();
        placeChunks(digit, 100, 10, 2f, "2026", "년東京");
        assertEquals(List.of("2026", "년東京"), wordTexts("digit gap han", digit));

        List<Glyph> latin = new ArrayList<>();
        placeChunks(latin, 100, 10, 2f, "hello", "모든인간은");
        assertEquals(List.of("hello", "모든인간은"), wordTexts("latin gap hangul", latin));
    }

    @Test
    void koreanWordGapStillSplits() {
        // Korean is spaced: a gap between Hangul words is a word boundary (unlike Han/kana gaps).
        List<Glyph> glyphs = new ArrayList<>();
        placeChunks(glyphs, 100, 10, 2f, "모든", "인간은");

        assertEquals(List.of("모든", "인간은"), wordTexts("ko words", glyphs));
    }

    @Test
    void cjkPunctuationStaysGluedAcrossGaps() {
        List<Glyph> glyphs = new ArrayList<>();
        placeChunks(glyphs, 100, 10, 2f, "東京", "。", "日本");

        assertEquals(List.of("東京。日本"), wordTexts("cjk punct", glyphs));
    }

    @Test
    void explicitSpaceBetweenCjkGlyphsStillSplits() {
        List<Glyph> glyphs = new ArrayList<>();
        place(glyphs, "日 本 語", 72, 100, 10);

        assertEquals(List.of("日", "本", "語"), wordTexts("spaced cjk", glyphs));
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

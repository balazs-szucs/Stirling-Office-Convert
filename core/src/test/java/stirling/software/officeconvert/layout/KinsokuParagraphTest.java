package stirling.software.officeconvert.layout;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import stirling.software.officeconvert.extract.FontInfo;
import stirling.software.officeconvert.extract.Glyph;

/**
 * Extract side of kinsoku: a wrapped line whose first breakable unit is two glyphs wide (because
 * the second glyph may not start a line, or the first may not end one) must stay in the paragraph
 * when only that unit decides whether it fits on the previous line.
 */
class KinsokuParagraphTest {

    private static final FontInfo FONT = new FontInfo("SimSun", false, false, false, false, false, "SimSun",
            false);

    private static List<Glyph> glyphs(float baseline, String text, float advance, List<Glyph> out) {
        float x = 72;
        for (char c : text.toCharArray()) {
            out.add(new Glyph(String.valueOf(c), x, advance, baseline, 10, 8.8f, 1.2f, FONT, 0, out.size(), 3f,
                    false, false));
            x += advance;
        }
        return out;
    }

    // Three full lines at the 152 right edge, then a short line ending at 142: the following line
    // joins the paragraph only if its first unit is taken as the two glyphs it cannot be split
    // between (one glyph of it would fit after 142, the pair would not).
    private static List<ParaDraft> build(String lastLine, float lastAdvance) {
        List<Glyph> glyphs = new ArrayList<>();
        float y = 100;
        for (int i = 0; i < 3; i++) {
            glyphs(y, "ああああああああ", 10, glyphs);
            y += 12;
        }
        glyphs(y, "あああああああ", 10, glyphs);
        y += 12;
        glyphs(y, lastLine, lastAdvance, glyphs);
        List<Line> lines = LineBuilder.build(glyphs);
        assertEquals(5, lines.size());
        return new ParagraphBuilder(new DocStats()).build(lines, 72, 152);
    }

    @Test
    void aLineStartingWithSmallKanaStaysWhenOnlyThePairWouldNotFit() {
        List<ParaDraft> paras = build("あっああああああああ", 8);
        assertEquals(1, paras.size(), () -> "paragraphs: " + paras);
        assertEquals(5, paras.getFirst().lines.size());
    }

    @Test
    void aLineStartingWithProlongedSoundMarkStaysWhenOnlyThePairWouldNotFit() {
        List<ParaDraft> paras = build("あーああああああああ", 8);
        assertEquals(1, paras.size(), () -> "paragraphs: " + paras);
    }

    @Test
    void aLineStartingWithOpeningBracketStaysWhenOnlyThePairWouldNotFit() {
        List<ParaDraft> paras = build("「ああああああああああ", 7);
        assertEquals(1, paras.size(), () -> "paragraphs: " + paras);
    }

    @Test
    void aLineStartingWithClosingPunctuationStaysAsBefore() {
        List<ParaDraft> paras = build("あ。あああああああああ", 7);
        assertEquals(1, paras.size(), () -> "paragraphs: " + paras);
    }

    // JIS X 4051 classes the first pass omitted from the core mirror table.
    @Test
    void aLineStartingWithSmallKeOrVerticalIterationMarkStays() {
        assertEquals(1, build("あゖああああああああ", 8).size());
        assertEquals(1, build("あ〻ああああああああ", 8).size());
    }

    @Test
    void aLineStartingWithWaveDashStays() {
        assertEquals(1, build("あ〜ああああああああ", 8).size());
    }

    @Test
    void aLineStartingWithVerticalOpeningBracketStays() {
        assertEquals(1, build("\uFE35ああああああああああ", 7).size());
    }
}

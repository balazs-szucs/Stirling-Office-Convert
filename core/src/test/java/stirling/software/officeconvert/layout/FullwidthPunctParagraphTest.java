package stirling.software.officeconvert.layout;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import stirling.software.officeconvert.extract.FontInfo;
import stirling.software.officeconvert.extract.Glyph;

/**
 * Extract side of full-width punctuation at line edges: a hanging 、。！？：；・ー (full- or half-width)
 * is excluded from a line's right edge, and counts as the second glyph of an unbreakable leading
 * unit. Glyph form is never converted: the punct glyphs keep their own codepoints and widths here.
 */
class FullwidthPunctParagraphTest {

    private static final FontInfo FONT = new FontInfo("Hiragino Sans", false, false, false, false, false,
            "Hiragino Sans", false);

    private static List<Glyph> glyphs(float baseline, String text, float advance, List<Glyph> out) {
        float x = 72;
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            out.add(new Glyph(new String(Character.toChars(cp)), x, advance, baseline, 10, 8.8f, 1.2f, FONT, 0,
                    out.size(), 3f, false, false));
            x += advance;
            i += Character.charCount(cp);
        }
        return out;
    }

    private static Line line(String text, float advance) {
        List<Glyph> glyphs = new ArrayList<>();
        glyphs(100, text, advance, glyphs);
        List<Line> lines = LineBuilder.build(glyphs);
        assertEquals(1, lines.size());
        return lines.getFirst();
    }

    @Test
    void hangingFullwidthPunctuationIsExcludedFromTheRightEdge() {
        String puncts = "、。！？：；・ー，．";
        for (int i = 0; i < puncts.length(); i++) {
            char punct = puncts.charAt(i);
            Line line = line("ああああああああああ" + punct, 10);
            assertEquals(line.right - 10, ParagraphMeasure.textRight(line), 0.01f,
                    () -> "right edge includes hanging " + punct);
        }
    }

    @Test
    void hangingHalfwidthPunctuationIsExcludedFromTheRightEdge() {
        String puncts = "｡､･ｰ";
        for (int i = 0; i < puncts.length(); i++) {
            char punct = puncts.charAt(i);
            Line line = line("ああああああああああ" + punct, 10);
            assertEquals(line.right - 10, ParagraphMeasure.textRight(line), 0.01f,
                    () -> "right edge includes hanging halfwidth " + punct);
        }
    }

    @Test
    void ordinaryKanaAtTheEdgeStaysInTheRightEdge() {
        Line line = line("あああああああああああ", 10);
        assertEquals(line.right, ParagraphMeasure.textRight(line), 0.01f);
    }

    // Three full lines at the 152 right edge, then a short line ending at 142: the following line
    // joins the paragraph only if its first unit is taken as the two glyphs it cannot be split
    // between (one glyph of it would fit after 142, the pair would not).
    private static List<ParaDraft> build(String lastLine) {
        List<Glyph> glyphs = new ArrayList<>();
        float y = 100;
        for (int i = 0; i < 3; i++) {
            glyphs(y, "ああああああああ", 10, glyphs);
            y += 12;
        }
        glyphs(y, "あああああああ", 10, glyphs);
        y += 12;
        glyphs(y, lastLine, 8, glyphs);
        List<Line> lines = LineBuilder.build(glyphs);
        assertEquals(5, lines.size());
        return new ParagraphBuilder(new DocStats()).build(lines, 72, 152);
    }

    @Test
    void aLineWhoseSecondGlyphIsAMiddleDotStaysWhenOnlyThePairWouldNotFit() {
        assertEquals(1, build("あ・ああああああああ").size());
    }

    @Test
    void aLineWhoseSecondGlyphIsTheProlongedMarkStaysWhenOnlyThePairWouldNotFit() {
        assertEquals(1, build("あーああああああああ").size());
    }

    @Test
    void aLineWhoseSecondGlyphIsHalfwidthFullStopStaysWhenOnlyThePairWouldNotFit() {
        assertEquals(1, build("あ｡ああああああああ").size());
    }
}

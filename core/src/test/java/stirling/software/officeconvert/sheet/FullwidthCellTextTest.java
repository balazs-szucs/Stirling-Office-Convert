package stirling.software.officeconvert.sheet;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import stirling.software.officeconvert.extract.FontInfo;
import stirling.software.officeconvert.extract.Glyph;
import stirling.software.officeconvert.layout.Line;
import stirling.software.officeconvert.layout.ParaDraft;
import stirling.software.officeconvert.layout.Word;

/**
 * Wrapped cell text joins lines without inserting a space between CJK glyphs, half-width kana and
 * punctuation (U+FF61..U+FF9F) are CJK text too, so a wrap between them must not gain a space.
 */
class FullwidthCellTextTest {

    private static final FontInfo FONT = new FontInfo("Hiragino Sans", false, false, false, false, false,
            "Hiragino Sans", false);

    private static Line line(float baseline, String text, float advance) {
        List<Glyph> glyphs = new ArrayList<>();
        float x = 72;
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            glyphs.add(new Glyph(new String(Character.toChars(cp)), x, advance, baseline, 10, 8.8f, 1.2f, FONT, 0,
                    glyphs.size(), 3f, false, false));
            x += advance;
            i += Character.charCount(cp);
        }
        return new Line(List.of(new Word(glyphs)), new byte[1]);
    }

    private static String joined(String first, String second) {
        ParaDraft para = new ParaDraft(72, 400);
        para.lines.add(line(100, first, 10));
        para.lines.add(line(112, second, 10));
        return CellText.of(List.of(para), false).text();
    }

    @Test
    void aWrapBetweenHalfwidthKanaGainsNoSpace() {
        assertEquals("ｱｲｳｴｵ", joined("ｱｲ", "ｳｴｵ"));
    }

    @Test
    void aWrapAfterHalfwidthPunctuationGainsNoSpace() {
        assertEquals("ｶｷｸ｡ｻｼ", joined("ｶｷｸ｡", "ｻｼ"));
        assertEquals("あいう｡え", joined("あいう｡", "え"));
    }

    @Test
    void aWrapBetweenFullwidthGlyphsGainsNoSpaceAsBefore() {
        assertEquals("あいうえお", joined("あいう", "えお"));
    }
}

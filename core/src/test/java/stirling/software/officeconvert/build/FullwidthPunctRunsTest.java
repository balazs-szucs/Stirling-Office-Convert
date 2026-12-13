package stirling.software.officeconvert.build;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import stirling.software.officeconvert.extract.FontInfo;
import stirling.software.officeconvert.extract.Glyph;
import stirling.software.officeconvert.layout.Line;
import stirling.software.officeconvert.layout.Word;

/**
 * The DOCX overflow-punctuation decision on the extract side: a paragraph whose wrapped lines hang
 * full-width (or half-width) punctuation at the edge did overflow punctuation in the source, so it
 * must not be marked "no hanging punctuation". ASCII , . already counted; 、。 were the only
 * full-width forms counted before.
 */
class FullwidthPunctRunsTest {

    private static final FontInfo FONT = new FontInfo("Hiragino Sans", false, false, false, false, false,
            "Hiragino Sans", false);

    private static Line line(float baseline, String text) {
        List<Glyph> glyphs = new ArrayList<>();
        float x = 72;
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            glyphs.add(new Glyph(new String(Character.toChars(cp)), x, 10, baseline, 10, 8.8f, 1.2f, FONT, 0,
                    glyphs.size(), 3f, false, false));
            x += 10;
            i += Character.charCount(cp);
        }
        return new Line(List.of(new Word(glyphs)), new byte[1]);
    }

    private static boolean hung(String punct) {
        return RunBuilder.keepsPunctuationIn(List.of(line(100, "あああ" + punct), line(112, "あああ")));
    }

    @Test
    void fullwidthPunctuationAtALineEndCountsAsHanging() {
        String puncts = "、。！？：；・ー，．｡､･ｰ";
        for (int i = 0; i < puncts.length(); i++) {
            String punct = puncts.substring(i, i + 1);
            assertFalse(hung(punct), () -> punct + " at a line end was not recognised as hanging");
        }
    }

    @Test
    void asciiCommaAndFullStopStillCountAsHanging() {
        assertFalse(hung(","));
        assertFalse(hung("."));
    }

    @Test
    void ordinaryKanaAtALineEndDoesNotCountAsHanging() {
        assertTrue(hung("あ"));
    }
}

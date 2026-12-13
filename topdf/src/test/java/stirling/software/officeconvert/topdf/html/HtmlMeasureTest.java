package stirling.software.officeconvert.topdf.html;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

import stirling.software.officeconvert.model.RunStyle;

/** The HTML width heuristics must not charge a whole letter for a combining mark. */
class HtmlMeasureTest {

    private static final RunStyle STYLE = new RunStyle("Noto Serif Tibetan", 20, false, false, false, false, 0, 0, 0,
            false, 0, 100, false, -1, 0);

    @Test
    void combiningMarksAddNoAdvance() {
        String base = "\u0F40";
        String stack = "\u0F40\u0FB1\u0F72"; // KA + subjoined YA + vowel I: one syllable, one advance
        assertEquals(0, Measure.advance('\u0FB1', STYLE), 0.01f, "a subjoined consonant is a mark");
        assertEquals(0, Measure.advance('\u0F72', STYLE), 0.01f, "a vowel sign is a mark");
        assertEquals(Glyphs.estimate(base, 20), Glyphs.estimate(stack, 20), 0.01f,
                "a stack estimates as its base letter alone");
        assertEquals(Glyphs.word(base, 20, false), Glyphs.word(stack, 20, false), 0.01f,
                "a stack word estimates as its base letter alone");
    }
}

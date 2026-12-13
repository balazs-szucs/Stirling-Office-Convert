package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

/**
 * Shaping-cluster geometry the PDF-level synth cannot draw: a reph glyph is small and sits over the following
 * consonant, so its content-stream place (after the consonant) is not its reading place (before it).
 */
class ClustersTest {

    private static Glyph glyph(String text, float x, float width, int seq) {
        return new Glyph(text, x, width, 100, 12, 9, 3, FontInfo.DEFAULT, 0, seq, 3, false, false);
    }

    private static String joinedText(List<Glyph> glyphs) {
        return Clusters.join(glyphs).stream().map(g -> g.text).collect(Collectors.joining());
    }

    @Test
    void aRephGlyphOverItsConsonantReadsBeforeIt() {
        List<Glyph> glyphs =
                List.of(glyph("\u0915", 100, 8, 0), glyph("\u0930\u094D", 103, 3, 1));
        assertEquals("\u0930\u094D\u0915", joinedText(glyphs));
    }

    @Test
    void aTibetanHalantaStaysWithItsConsonant() {
        List<Glyph> glyphs =
                List.of(glyph("\u0F40", 100, 8, 0), glyph("\u0F84", 104, 2, 1), glyph("\u0F40", 108, 8, 2));
        assertEquals("\u0F40\u0F84\u0F40", joinedText(glyphs));
    }

    @Test
    void aMongolianVowelSeparatorStaysBetweenItsLetters() {
        List<Glyph> glyphs =
                List.of(glyph("\u182E", 100, 8, 0), glyph("\u180E", 108, 2, 1), glyph("\u1820", 110, 8, 2));
        assertEquals("\u182E\u180E\u1820", joinedText(glyphs));
    }

    @Test
    void aSpacingVowelSignStaysAfterItsConsonant() {
        List<Glyph> glyphs = List.of(glyph("\u0915", 100, 8, 0), glyph("\u093E", 108, 6, 1));
        assertEquals("\u0915\u093E", joinedText(glyphs));
    }
}

package stirling.software.officeconvert.layout;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import stirling.software.officeconvert.extract.FontInfo;
import stirling.software.officeconvert.extract.Glyph;
import stirling.software.officeconvert.extract.PageGraphics.Rule;

class FootnotesTest {

    private static final FontInfo TIMES = new FontInfo("Times New Roman", false, false, true, false, false,
            "NimbusRomNo9L-Regu", true);

    private static final float SEPARATOR = 626f;

    private static Word word(String text, float x, float baseline, float size, int vertAlign) {
        List<Glyph> glyphs = new ArrayList<>();
        for (char c : text.toCharArray()) {
            Glyph g = new Glyph(String.valueOf(c), x, size * 0.5f, baseline, size, size * 0.7f, size * 0.2f, TIMES, 0,
                    0, size * 0.25f, false, false);
            g.vertAlign = vertAlign;
            glyphs.add(g);
            x += size * 0.5f;
        }
        return new Word(glyphs);
    }

    private static Line line(Word... words) {
        return new Line(List.of(words), new byte[words.length]);
    }

    // One body line carrying a raised "1", and one note line under the separator at the given baseline.
    private static Footnotes.Found detect(float colRight, float ruleEnd, float noteBaseline) {
        Line body = line(word("Body", 72, 600, 11, 0), word("text", 100, 600, 11, 0),
                word("1", 130, 596, 8, 1));
        Line note = line(word("1", 72, noteBaseline, 8, 0), word("Footnote", 80, noteBaseline, 8, 0),
                word("alpha", 116, noteBaseline, 8, 0));
        List<Line> flow = new ArrayList<>(List.of(body, note));
        List<Rule> rules = new ArrayList<>(List.of(new Rule(true, SEPARATOR, 72f, ruleEnd, 0.6f, 0)));
        return Footnotes.detect(flow, rules, 72f, colRight, 792f, 11f);
    }

    private static void assertOneNote(Footnotes.Found found) {
        assertNotNull(found);
        assertEquals(1, found.notes().size());
        assertEquals("1", found.notes().get(0).marker());
        assertEquals(1, found.notes().get(0).reference().size());
        assertEquals("1", found.notes().get(0).reference().getFirst().text);
        assertEquals("Footnote alpha", found.notes().get(0).lines().getFirst().text());
    }

    @Test
    void aSeparatorWiderThanHalfTheMeasuredTextWidthIsStillFound() {
        // The measured width (266pt, from the longest line) is narrower than the column on a page of
        // short lines, so a 150pt separator is over half of it without spanning the text width.
        assertOneNote(detect(338f, 222f, SEPARATOR + 6f + 5.6f));
    }

    @Test
    void aFirstNoteLineFurtherBelowTheSeparatorIsStillFound() {
        // The gap from the separator is the page style's, not the note's line spacing: the note's top
        // sits 12pt (1.5x its 8pt size) below the rule.
        assertOneNote(detect(454f, 222f, SEPARATOR + 12f + 5.6f));
    }

    @Test
    void aRuleSpanningTheWholeTextWidthIsNotAFootnoteSeparator() {
        assertNull(detect(338f, 338f, SEPARATOR + 6f + 5.6f));
    }
}

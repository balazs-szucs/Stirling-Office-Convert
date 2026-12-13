package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * VerticalText.lift pitch window for TJ-adjusted wmode-1 columns.
 * Normal pitch is 1em (DW2 -1000); TJ numbers adjust it by -tj/1000 em,
 * so tight columns pitch below 0.8em and loose ones above 1.6em.
 */
class VerticalTextTest {

    private static final FontInfo FONT =
            new FontInfo("FakeV", false, false, false, false, false, "FakeV", false);
    private static int seq;

    @Test
    void plainPitchColumnLifts() {
        assertEquals(List.of("人", "人", "生", "自"), lifted(column(20f, 20f, 20f)));
    }

    @Test
    void tightPitchFromNegativeTjLifts() {
        // TJ -250 between glyphs: pitch (1000 - 250) thousandths = 0.75em.
        assertEquals(List.of("人", "人", "生", "自"), lifted(column(15f, 15f, 15f)));
    }

    @Test
    void loosePitchFromPositiveTjLifts() {
        // TJ +1000 between glyphs: pitch 2em.
        assertEquals(List.of("人", "人", "生", "自"), lifted(column(40f, 40f, 40f)));
    }

    @Test
    void singleWideGapInsideColumnStaysOneColumn() {
        assertEquals(List.of("人", "人", "生", "自"), lifted(column(20f, 40f, 20f)));
    }

    @Test
    void spaceGlyphPitchingWithTheColumnStaysInIt() {
        List<Glyph> glyphs = new ArrayList<>(List.of(
                glyph("人", 390f, 20f, 160f), glyph(" ", 390f, 20f, 180f),
                glyph("生", 390f, 20f, 200f), glyph("自", 390f, 20f, 220f)));
        List<Glyph> rotated = new ArrayList<>();
        VerticalText.lift(glyphs, rotated);
        assertEquals(List.of("人", " ", "生", "自"), texts(rotated));
        assertTrue(glyphs.isEmpty(), "whole column lifts, space included");
    }

    @Test
    void centredMixedWidthsLiftOnCentreAlignment() {
        // Wmode-1 position vectors centre glyphs: the half-width glyph's
        // left edge sits 5pt right, both centres at x=400.
        List<Glyph> glyphs = new ArrayList<>(List.of(
                glyph("人", 390f, 20f, 160f), glyph("人", 390f, 20f, 180f),
                glyph("生", 395f, 10f, 200f), glyph("自", 390f, 20f, 220f)));
        List<Glyph> rotated = new ArrayList<>();
        VerticalText.lift(glyphs, rotated);
        assertEquals(List.of("人", "人", "生", "自"), texts(rotated));
    }

    @Test
    void horizontalIdeographsDoNotLift() {
        List<Glyph> glyphs = new ArrayList<>(List.of(
                glyph("人", 100f, 20f, 160f), glyph("人", 120f, 20f, 160f),
                glyph("生", 140f, 20f, 160f), glyph("自", 160f, 20f, 160f)));
        List<Glyph> rotated = new ArrayList<>();
        VerticalText.lift(glyphs, rotated);
        assertTrue(rotated.isEmpty());
        assertEquals(4, glyphs.size());
    }

    @Test
    void pitchesOutsideTheWindowDoNotLift() {
        // 0.4em pitch (glyphs stacked on top of each other) and 3em pitch
        // (separate labels, not a column) stay unlifted.
        assertTrue(lifted(column(8f, 8f, 8f)).isEmpty());
        assertTrue(lifted(column(60f, 60f, 60f)).isEmpty());
    }

    @Test
    void twoGlyphColumnAloneDoesNotLift() {
        assertTrue(lifted(column(20f)).isEmpty());
    }

    /** Lifted texts for a column at x=390, width 20, size 20, pitched by the given steps. */
    private static List<String> lifted(List<Glyph> glyphs) {
        List<Glyph> work = new ArrayList<>(glyphs);
        List<Glyph> rotated = new ArrayList<>();
        VerticalText.lift(work, rotated);
        for (Glyph g : rotated) {
            assertEquals(270, g.vertAlign);
            assertTrue(g.upright);
        }
        return texts(rotated);
    }

    private static List<Glyph> column(float... steps) {
        String[] texts = {"人", "人", "生", "自"};
        List<Glyph> glyphs = new ArrayList<>();
        float baseline = 160f;
        glyphs.add(glyph(texts[0], 390f, 20f, baseline));
        for (int i = 0; i < steps.length; i++) {
            baseline += steps[i];
            glyphs.add(glyph(texts[i + 1], 390f, 20f, baseline));
        }
        return glyphs;
    }

    private static Glyph glyph(String text, float x, float width, float baseline) {
        return new Glyph(text, x, width, baseline, 20f, 17.6f, 2.4f, FONT, 0, seq++, 8f, false, false);
    }

    private static List<String> texts(List<Glyph> glyphs) {
        List<String> out = new ArrayList<>(glyphs.size());
        for (Glyph g : glyphs) {
            out.add(g.text);
        }
        return out;
    }
}

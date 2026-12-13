package stirling.software.officeconvert.layout;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import stirling.software.officeconvert.extract.FontInfo;
import stirling.software.officeconvert.extract.Glyph;
import stirling.software.officeconvert.extract.PageData;
import stirling.software.officeconvert.extract.PageGraphics;

/**
 * A document whose only line is display-sized is a title, not body text.
 * Its sole size wins the body-size mode, so it used to compare equal to itself
 * and never reach heading level 1.
 */
class TitleOnlyHeadingTest {

    private static final FontInfo TIMES = new FontInfo("Times New Roman", false, false, true, false, false, "NimbusRomNo9L-Regu", true);

    private float baseline;

    private void line(List<Glyph> out, String text, float size, boolean bold) {
        baseline += size * 1.5f;
        float x = 72;
        for (char c : text.toCharArray()) {
            out.add(new Glyph(String.valueOf(c), x, size * 0.5f, baseline, size, size * 0.7f, size * 0.2f, TIMES, 0,
                    out.size(), size * 0.25f, bold, false));
            x += size * 0.5f;
        }
    }

    private DocStats statsOf(Object... specs) throws Exception {
        DocStats stats = new DocStats();
        List<Glyph> glyphs = new ArrayList<>();
        baseline = 0;
        for (int i = 0; i < specs.length; i += 3) {
            line(glyphs, (String) specs[i], (Float) specs[i + 1], (Boolean) specs[i + 2]);
        }
        PageData data = new PageData(0, 612, 792, 0, glyphs, List.of(), List.of(),
                new PageGraphics(List.of(), List.of(), List.of(), List.of()), List.of());
        stats.add(data, LineBuilder.build(glyphs));
        stats.finish(1);
        return stats;
    }

    @Test
    void aLoneDisplayLineIsAHeading() throws Exception {
        DocStats stats = statsOf("Quarterly Report", 28f, true);
        assertEquals(1, stats.headingLevel(28f, true));
    }

    @Test
    void aLoneRegularDisplayLineIsAHeading() throws Exception {
        DocStats stats = statsOf("Quarterly Report", 24f, false);
        assertEquals(1, stats.headingLevel(24f, false));
    }

    @Test
    void aLoneBodyLineStaysBody() throws Exception {
        DocStats stats = statsOf("Quarterly Report", 11f, false);
        assertEquals(0, stats.headingLevel(11f, false));
    }

    @Test
    void aLoneNearBodyLineStaysBody() throws Exception {
        DocStats stats = statsOf("Quarterly Report", 14f, true);
        assertEquals(0, stats.headingLevel(14f, true));
    }

    @Test
    void displayLineAboveBodyStillIsAHeading() throws Exception {
        DocStats stats = statsOf("Quarterly Report", 28f, true,
                "Body text that fills the page so the title stays rare", 11f, false,
                "Body text that fills the page so the title stays rare", 11f, false,
                "Body text that fills the page so the title stays rare", 11f, false);
        assertEquals(1, stats.headingLevel(28f, true));
    }

    @Test
    void twoDisplayLinesAreNotOneLoneTitle() throws Exception {
        DocStats stats = statsOf("Quarterly Report", 28f, true, "Annual Edition", 28f, true);
        assertEquals(0, stats.headingLevel(28f, true));
    }
}

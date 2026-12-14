package stirling.software.officeconvert.layout;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import stirling.software.officeconvert.extract.FontInfo;
import stirling.software.officeconvert.extract.Glyph;

/** Section-page detection in running lines: only counts that change block by block to each block's
 * own length are SECTIONPAGES; a merely constant number never is. */
class RunningLineSectionTest {

    private static final FontInfo TIMES = new FontInfo("Times New Roman", false, false, true, false, false,
            "NimbusRomNo9L-Regu", true);

    private static Line line(String text) {
        List<Glyph> glyphs = new ArrayList<>(text.length());
        float at = 72;
        for (int i = 0; i < text.length(); i++) {
            glyphs.add(new Glyph(String.valueOf(text.charAt(i)), at, 5f, 100, 10, 7f, 2f, TIMES, 0, glyphs.size(),
                    2.5f, false, false));
            at += 5f;
        }
        List<Word> words = new ArrayList<>();
        int from = 0;
        for (int i = 0; i <= text.length(); i++) {
            if (i == text.length() || text.charAt(i) == ' ') {
                if (i > from) {
                    words.add(new Word(new ArrayList<>(glyphs.subList(from, i))));
                }
                from = i + 1;
            }
        }
        return new Line(words, new byte[words.size()]);
    }

    private static RunningLine footer(String... perPage) {
        RunningLine rl = new RunningLine("footer", false, 100);
        for (int p = 0; p < perPage.length; p++) {
            rl.occurrences.put(p + 1, line(perPage[p]));
        }
        rl.resolveNumbers(perPage.length);
        return rl;
    }

    @Test
    void perSectionCountsAreSectionPages() {
        // Sections of 2, 3 and 4 pages; the last run is each section's own length.
        RunningLine rl = footer("1 of 9 S 2", "2 of 9 S 2", "3 of 9 S 3", "4 of 9 S 3", "5 of 9 S 3",
                "6 of 9 S 4", "7 of 9 S 4", "8 of 9 S 4", "9 of 9 S 4");
        assertEquals(3, rl.sectionPages.length);
        assertArrayEquals(new boolean[] {false, false, true}, rl.sectionPages);
        assertArrayEquals(new boolean[] {false, true, false}, rl.totalPages);
        assertEquals(0, rl.pageOffsets[0]);
    }

    @Test
    void aConstantNumberIsNotASectionCount() {
        // The same "2" on every page of six: no per-section evidence, so it stays plain text.
        RunningLine rl = footer("1 of 6 S 2", "2 of 6 S 2", "3 of 6 S 2", "4 of 6 S 2", "5 of 6 S 2",
                "6 of 6 S 2");
        assertFalse(rl.sectionPages[0] || rl.sectionPages[1] || rl.sectionPages[2], java.util.Arrays.toString(rl.sectionPages));
        assertTrue(rl.totalPages[1], "the 6 is still the document total");
    }
}

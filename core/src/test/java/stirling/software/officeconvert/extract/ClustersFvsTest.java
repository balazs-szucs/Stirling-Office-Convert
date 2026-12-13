package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * A Mongolian free variation selector joins the glyph before it in reading order, with the
 * combined width, wherever the producer parked it.
 */
class ClustersFvsTest {

    @Test
    void zeroAdvanceFvsAtNextLetterStaysWithPrevious() {
        // Shaped producers park the empty FVS glyph at the following letter's x.
        List<Glyph> out = Clusters.join(List.of(
                glyph("\u182D", 20, 10, 0),
                glyph("\u180B", 30, 1.2f, 1),
                glyph("\u1823", 30, 10, 2),
                glyph("\u182F", 40, 10, 3)));
        assertEquals(List.of("\u182D\u180B", "\u1823", "\u182F"), texts(out));
    }

    @Test
    void fullAdvanceFvsWidensItsBase() {
        // MuPDF-style producers give the FVS glyph a full advance of its own: the merged
        // glyph must cover it, or layout sees a word-sized gap after the FVS.
        List<Glyph> out = Clusters.join(List.of(
                glyph("\u182D", 0, 17, 0),
                glyph("\u180C", 17, 15, 1),
                glyph("\u1823", 32, 19, 2)));
        assertEquals(List.of("\u182D\u180C", "\u1823"), texts(out));
        assertEquals(32f, out.get(0).width, 0.01f);
        assertEquals(32f, out.get(1).x, 0.01f);
    }

    @Test
    void wordFinalFvsStays() {
        List<Glyph> out = Clusters.join(List.of(
                glyph("\u182D", 0, 17, 0),
                glyph("\u180D", 17, 0, 1)));
        assertEquals(List.of("\u182D\u180D"), texts(out));
    }

    @Test
    void fvsAfterSpaceOrAtStartIsLeftAlone() {
        List<Glyph> out = Clusters.join(List.of(
                glyph("\u180B", 0, 1, 0),
                glyph(" ", 5, 3, 1),
                glyph("\u180C", 8, 1, 2),
                glyph("\u1823", 9, 10, 3)));
        assertEquals(List.of("\u180B", " ", "\u180C", "\u1823"), texts(out));
    }

    private static List<String> texts(List<Glyph> glyphs) {
        return glyphs.stream().map(g -> g.text).toList();
    }

    private static Glyph glyph(String text, float x, float width, int seq) {
        return new Glyph(text, x, width, 100, 20, 16, 4, FontInfo.DEFAULT, 0, seq, 5, false, false);
    }
}

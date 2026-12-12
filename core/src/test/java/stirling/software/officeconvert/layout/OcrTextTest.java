package stirling.software.officeconvert.layout;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import org.junit.jupiter.api.Test;

import stirling.software.officeconvert.extract.FontInfo;
import stirling.software.officeconvert.extract.Glyph;
import stirling.software.officeconvert.extract.PageData;
import stirling.software.officeconvert.extract.PageGraphics;

class OcrTextTest {

    private static Glyph glyph(String text, float width, float size) {
        return new Glyph(text, 0, width, 100, size, size * 0.75f, size * 0.25f, FontInfo.DEFAULT, 0, 0, size * 0.25f,
                false, false);
    }

    private static Glyph at(String text, float x, float baseline, int seq) {
        float size = 12;
        return new Glyph(text, x, 8, baseline, size, size * 0.75f, size * 0.25f, FontInfo.DEFAULT, 0, seq,
                size * 0.25f, false, false);
    }

    private static PageData page(List<Glyph> glyphs, List<Glyph> hidden) {
        return new PageData(0, 612, 792, 0, glyphs, hidden, List.of(),
                new PageGraphics(List.of(), List.of(), List.of(), List.of()), List.of());
    }

    private static List<String> texts(List<Glyph> glyphs) {
        return glyphs.stream().map(g -> g.text).toList();
    }

    @Test
    void dropsMisreadVerticalMarks() {
        List<Glyph> kept = OcrText.glyphs(List.of(glyph("a", 5, 10), glyph("N", 2, 479), glyph(" ", 0.5f, 10)));

        assertEquals(List.of("a", " "), kept.stream().map(g -> g.text).toList());
    }

    @Test
    void invisibleOnlyLineBesideVisibleTextSurvives() {
        List<Glyph> visible = List.of(at("S", 0, 100, 0), at("h", 10, 100, 1));
        List<Glyph> hidden = List.of(at("O", 0, 130, 2), at("c", 10, 130, 3), at(" ", 20, 130, 4),
                at("r", 30, 130, 5));

        assertEquals(List.of(" ", "O", "S", "c", "h", "r"), sortedTexts(OcrText.pageGlyphs(page(visible, hidden))));
    }

    @Test
    void coveredInvisibleTwinIsNotDuplicated() {
        List<Glyph> visible = List.of(at("S", 0, 100, 0), at("h", 10, 100, 1));
        List<Glyph> hidden = List.of(at("S", 0, 100, 2), at("h", 10, 100, 3));

        assertEquals(List.of("S", "h"), texts(OcrText.pageGlyphs(page(visible, hidden))));
    }

    @Test
    void hiddenOnlyPageStillUsesTheInvisibleLayer() {
        List<Glyph> hidden = List.of(at("O", 0, 130, 0), at("c", 10, 130, 1));

        assertEquals(List.of("O", "c"), texts(OcrText.pageGlyphs(page(List.of(), hidden))));
    }

    private static List<String> sortedTexts(List<Glyph> glyphs) {
        return glyphs.stream().map(g -> g.text).sorted().toList();
    }
}

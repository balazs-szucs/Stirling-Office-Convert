package stirling.software.officeconvert.layout;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.junit.jupiter.api.Test;

import stirling.software.officeconvert.extract.FontInfo;
import stirling.software.officeconvert.extract.Glyph;
import stirling.software.officeconvert.extract.PageReader;

/**
 * TJ kerning/tracking reconstruction in the SOC word model. PDFBox advances the
 * text matrix by each TJ number, so SOC glyphs carry advance widths and the TJ
 * adjustment appears exactly as the gap between successive glyph boxes: positive
 * numbers tighten (negative gaps), negative numbers spread. Integration uses the
 * synth trio under synth/tj-kerning-soc/; unit cases place advance glyphs directly.
 */
class TjKerningSynthTest {

    // ---------- integration: synth trio ----------

    @Test
    void synthTjKerningPdfExtractsExpectedPlainText() throws Exception {
        byte[] pdf = resource("/synth/tj-kerning-soc/input.pdf");
        String expected = new String(resource("/synth/tj-kerning-soc/output.txt"), StandardCharsets.UTF_8)
                .stripTrailing().replace("\r\n", "\n");
        List<Glyph> glyphs = new ArrayList<>();
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            new PageReader(doc).read(0, 0, false, page -> glyphs.addAll(page.glyphs()));
        }
        List<String> lines = new ArrayList<>();
        for (Line line : LineGroups.joinRows(new ArrayList<>(LineBuilder.build(glyphs)))) {
            lines.add(line.text());
        }
        assertEquals(expected, String.join("\n", lines).replace("\r\n", "\n"));
    }

    private static byte[] resource(String path) throws Exception {
        try (InputStream in = TjKerningSynthTest.class.getResourceAsStream(path)) {
            assertNotNull(in, path + " missing from test resources");
            return in.readAllBytes();
        }
    }

    // ---------- unit: TJ advance-gap word model ----------

    @Test
    void positiveTjKerningTightensInsideOneWord() {
        // Positive TJ numbers move the next glyph into the previous advance box.
        List<Glyph> glyphs = new ArrayList<>();
        place(glyphs, "AVance", 72, 100, 10, 0, new int[] {150, 80, 60, 40, 50});
        assertEquals(List.of("AVance"), words(glyphs));
    }

    @Test
    void smallNegativeTjInsideWordStaysOneWord() {
        for (int tj : new int[] {-50, -120, -200}) {
            List<Glyph> glyphs = new ArrayList<>();
            place(glyphs, "Hello", 72, 100, 10, tj);
            assertEquals(List.of("Hello"), words(glyphs), "TJ " + tj);
        }
    }

    @Test
    void tjWordGapsBreakWords() {
        for (int tj : new int[] {-180, -250, -300, -450}) {
            List<Glyph> glyphs = new ArrayList<>();
            float x = place(glyphs, "Hello", 72, 100, 10, 0);
            place(glyphs, "world", x + gapPt(tj, 10), -1, 10, 0);
            assertEquals(List.of("Hello", "world"), words(glyphs), "TJ " + tj);
        }
    }

    @Test
    void trackedWordTooShortForRowTrackingStaysOneWord() {
        List<Glyph> spaced = new ArrayList<>();
        place(spaced, "SPACED", 72, 100, 10, -400);
        assertEquals(List.of("SPACED"), words(spaced));

        // Tc-style tracking: a constant advance gap after every glyph, also on short words.
        for (float tc : new float[] {2f, 4f, 6f}) {
            List<Glyph> tracked = new ArrayList<>();
            placeTracked(tracked, tc == 4f ? "Spread" : "Tracked", tc);
            assertEquals(1, words(tracked).size(), "Tc " + tc + " -> " + words(tracked));
        }
    }

    @Test
    void trackedRunThenNormalWordBreaksAtTheWordGap() {
        List<Glyph> glyphs = new ArrayList<>();
        float x = place(glyphs, "SPACED", 72, 100, 10, -400);
        place(glyphs, "out", x + gapPt(-300, 10), -1, 10, 0);
        assertEquals(List.of("SPACED", "out"), words(glyphs));
    }

    @Test
    void normalWordThenTrackedRunBreaksBeforeTheRun() {
        List<Glyph> glyphs = new ArrayList<>();
        float x = place(glyphs, "out", 72, 100, 10, 0);
        place(glyphs, "SPACED", x + gapPt(-400, 10), -1, 10, -400);
        assertEquals(List.of("out", "SPACED"), words(glyphs));
    }

    @Test
    void singleCharacterTokensAndLeaderDotsStaySeparate() {
        // Uniform wide gaps between symbols are token breaks, not tracking: only
        // letter/digit glyphs glue under the neighbour rule.
        List<Glyph> tokens = new ArrayList<>();
        place(tokens, "×2=", 72, 100, 10, -400);
        assertEquals(List.of("×", "2", "="), words(tokens));

        List<Glyph> dots = new ArrayList<>();
        place(dots, "......", 72, 100, 10, -400);
        assertEquals(List.of(".", ".", ".", ".", ".", "."), words(dots));
    }

    @Test
    void realSpacesAlwaysBreakEvenBetweenTrackedLetters() {
        List<Glyph> glyphs = new ArrayList<>();
        float x = 72;
        for (char c : "SPACED".toCharArray()) {
            if (!glyphs.isEmpty()) {
                glyphs.add(spaceGlyph(x, 10));
                x += spaceWidth(10) + 4f;
            }
            glyphs.add(glyph(c, x, 10));
            x += glyphWidth(10) + 4f;
        }
        assertEquals(List.of("S", "P", "A", "C", "E", "D"), words(glyphs));
    }

    @Test
    void tjThresholdsScaleWithFontSize() {
        // The same TJ numbers are the same em gaps at every size: -120 stays inside the
        // word and -300 breaks it, from 8pt to 20pt.
        for (float size : new float[] {8f, 12f, 20f}) {
            List<Glyph> inside = new ArrayList<>();
            place(inside, "Hello", 72, 100, size, -120);
            assertEquals(List.of("Hello"), words(inside), size + "pt intra-word");

            List<Glyph> between = new ArrayList<>();
            float x = place(between, "Hello", 72, 100, size, 0);
            place(between, "world", x + gapPt(-300, size), -1, size, 0);
            assertEquals(List.of("Hello", "world"), words(between), size + "pt word gap");
        }
    }

    @Test
    void justifiedTjWordGapsStayOnOneLine() {
        List<Glyph> glyphs = new ArrayList<>();
        float x = 72;
        for (String word : new String[] {"just", "one", "minute", "please"}) {
            x = place(glyphs, word, x, 100, 12, 0) + gapPt(-600, 12);
        }
        List<Line> lines = LineBuilder.build(glyphs);
        assertEquals(1, lines.size());
        assertEquals("just one minute please", lines.get(0).text());
    }

    @Test
    void wideJustifiedGapsJoinBackToOneRow() {
        // Past the segment threshold a wide justified gap looks like a gutter in
        // LineBuilder.build, but joining the row puts the words back with spaces.
        List<Glyph> glyphs = new ArrayList<>();
        float x = 72;
        for (String word : new String[] {"very", "wide", "gaps"}) {
            x = place(glyphs, word, x, 100, 12, 0) + gapPt(-1200, 12);
        }
        List<Line> lines = LineGroups.joinRows(new ArrayList<>(LineBuilder.build(glyphs)));
        assertEquals(1, lines.size());
        assertEquals("very wide gaps", lines.get(0).text());
    }

    // ---------- helpers ----------

    private static float glyphWidth(float size) {
        return 5f * size / 10f;
    }

    private static float spaceWidth(float size) {
        return 2.5f * size / 10f;
    }

    /** TJ numbers are thousandths of an em; negative spreads, so the advance gap is -tj/1000 em. */
    private static float gapPt(int tj, float size) {
        return -tj / 1000f * size;
    }

    private static Glyph glyph(char c, float x, float size) {
        return new Glyph(String.valueOf(c), x, glyphWidth(size), 100, size, size * 0.75f, size * 0.25f,
                FontInfo.DEFAULT, 0, 0, spaceWidth(size), false, false);
    }

    private static Glyph spaceGlyph(float x, float size) {
        return new Glyph(" ", x, spaceWidth(size), 100, size, size * 0.75f, size * 0.25f,
                FontInfo.DEFAULT, 0, 0, spaceWidth(size), false, false);
    }

    /** Places one word with a constant TJ adjustment between glyphs (no space glyphs); returns x past the last glyph. */
    private static float place(List<Glyph> out, String text, float x, float baseline, float size, int tj) {
        return place(out, text, x, baseline, size, tj, null);
    }

    private static float place(List<Glyph> out, String text, float x, float baseline, float size, int tj,
            int[] between) {
        float cx = x;
        for (int i = 0; i < text.length(); i++) {
            if (i > 0) {
                cx += gapPt(between != null ? between[i - 1] : tj, size);
            }
            Glyph g = glyph(text.charAt(i), cx, size);
            out.add(new Glyph(g.text, g.x, g.width, baseline < 0 ? 100 : baseline, g.size, g.ascent, g.descent,
                    g.font, g.rgb, out.size(), g.spaceWidth, false, false));
            cx += glyphWidth(size);
        }
        return cx;
    }

    /** Tc-style tracking: constant advance gap after every glyph of a short word at 12pt. */
    private static void placeTracked(List<Glyph> out, String text, float tc) {
        float x = 72;
        for (char c : text.toCharArray()) {
            out.add(new Glyph(String.valueOf(c), x, glyphWidth(12), 100, 12, 9f, 3f,
                    FontInfo.DEFAULT, 0, out.size(), spaceWidth(12), false, false));
            x += glyphWidth(12) + tc;
        }
    }

    private static List<String> words(List<Glyph> glyphs) {
        List<String> out = new ArrayList<>();
        for (Line line : LineGroups.joinRows(new ArrayList<>(LineBuilder.build(glyphs)))) {
            for (Word word : line.words) {
                out.add(word.text);
            }
        }
        return out;
    }
}

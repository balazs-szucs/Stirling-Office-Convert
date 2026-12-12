package stirling.software.officeconvert.layout;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import stirling.software.officeconvert.extract.FontInfo;
import stirling.software.officeconvert.extract.Glyph;
import stirling.software.officeconvert.extract.PageData;
import stirling.software.officeconvert.extract.PageGraphics;

class OcrTextTest {

    private static final String VISIBLE = "Invoice total is due Friday";
    private static final String GARBAGE =
            "FlTEgarbageOCRjunktextZZZZZZZZZZZZxx Xqzzwvkjqwzxvbnmrtyplkgjhfdszxcwvkjqwzx "
                    + "ZZZZqqqqxxxxvvvvccccbnmmjjkkhhggffddssaa FlTEgarbageOCRjunktextZZZZZZZZZZZZxx";
    private static final String COHERENT =
            "The invoice total is due on Friday and payment should be made before the end of "
                    + "the week please remit the full amount to the accounts department office today";
    private static final String MEDIOCRE =
            "The invioce tratl is duu on Frday and paymnt shoudl be made befoe the end of "
                    + "the weeek pleaze remit teh full amont to the acconuts dipartment offce todey";
    private static final String CODES =
            "INV2452026 REF9988 XQZZ PIN7766 ACCT0091 INV2452026 REF9988 XQZZ PIN7766 ACCT0091";

    private static Glyph glyph(String text, float width, float size) {
        return new Glyph(text, 0, width, 100, size, size * 0.75f, size * 0.25f, FontInfo.DEFAULT, 0, 0, size * 0.25f,
                false, false);
    }

    @Test
    void dropsMisreadVerticalMarks() {
        List<Glyph> kept = OcrText.glyphs(List.of(glyph("a", 5, 10), glyph("N", 2, 479), glyph(" ", 0.5f, 10)));

        assertEquals(List.of("a", " "), kept.stream().map(g -> g.text).toList());
    }

    @Test
    void confidenceSeparatesGarbageFromCoherentAndMediocre() {
        assertTrue(OcrText.confidence(text(GARBAGE, 72, 700)) < 0.30, "garbage");
        assertTrue(OcrText.confidence(text(COHERENT, 72, 700)) > 0.70, "coherent");
        assertTrue(OcrText.confidence(text(MEDIOCRE, 72, 700)) > 0.70, "mediocre misspellings still keep");
        assertTrue(OcrText.confidence(text(VISIBLE, 72, 700)) > 0.80, "visible");
    }

    @Test
    void confidenceIsNeutralForCodesShortAndNonLatinSamples() {
        assertEquals(0.55, OcrText.confidence(text(CODES, 72, 700)), 0.001);
        assertEquals(0.55, OcrText.confidence(text("FlTE", 72, 700)), 0.001);
        assertEquals(0.55, OcrText.confidence(text("請求書の合計金額は金曜日です", 72, 700)), 0.001);
    }

    @Test
    void garbageDominatingCoveringVisibleIsDroppedNotCovering() {
        PageData page = page(text(VISIBLE, 72, 720), text(GARBAGE, 72, 720));

        assertTrue(OcrText.dominates(page));
        String out = joined(OcrText.pageGlyphs(page));
        assertEquals(VISIBLE, out);
    }

    @Test
    void coherentDominatingHiddenIsKept() {
        PageData page = page(text(VISIBLE, 72, 720), text(COHERENT, 72, 660));

        String out = joined(OcrText.pageGlyphs(page));
        assertTrue(out.contains("The invoice total is due on Friday and payment"), out);
        assertTrue(out.contains(VISIBLE), out);
    }

    @Test
    void codishDominatingHiddenIsKept() {
        PageData page = page(text(VISIBLE, 72, 720), text(CODES + " " + CODES, 72, 660));

        assertTrue(joined(OcrText.pageGlyphs(page)).contains("INV2452026"), joined(OcrText.pageGlyphs(page)));
    }

    @Test
    void duplicatedHiddenLayerIsEmittedOnce() {
        List<Glyph> hidden = new ArrayList<>(text(COHERENT, 72, 660));
        hidden.addAll(text(COHERENT, 72, 660));
        PageData page = page(List.of(), hidden);

        assertEquals(COHERENT, joined(OcrText.pageGlyphs(page)));
    }

    @Test
    void hiddenOnlyGarbageIsKeptWhenNoVisibleAlternativeExists() {
        PageData page = page(List.of(), text(GARBAGE, 72, 700));

        assertEquals(GARBAGE, joined(OcrText.pageGlyphs(page)));
    }

    @Test
    void nonDominatingHiddenStaysOutOfVisibleText() {
        PageData page = page(text(VISIBLE, 72, 720), text(GARBAGE.substring(0, 10), 72, 660));

        String out = joined(OcrText.pageGlyphs(page));
        assertEquals(VISIBLE, out);
        assertFalse(out.contains("FlTEgarbage"), out);
    }

    private static List<Glyph> text(String s, float x, float baseline) {
        List<Glyph> out = new ArrayList<>(s.length());
        for (int i = 0; i < s.length(); i++) {
            String ch = s.substring(i, i + 1);
            boolean space = ch.equals(" ");
            out.add(new Glyph(
                    ch,
                    x + i * 6f,
                    space ? 3f : 6f,
                    baseline,
                    10,
                    7.5f,
                    2.5f,
                    FontInfo.DEFAULT,
                    0,
                    i,
                    2.5f,
                    false,
                    false));
        }
        return out;
    }

    private static PageData page(List<Glyph> visible, List<Glyph> hidden) {
        return new PageData(
                0,
                612,
                792,
                0,
                visible,
                hidden,
                List.of(),
                new PageGraphics(List.of(), List.of(), List.of(), List.of()),
                List.of());
    }

    private static String joined(List<Glyph> glyphs) {
        StringBuilder out = new StringBuilder();
        for (Glyph g : glyphs) {
            out.append(g.text);
        }
        return out.toString();
    }
}

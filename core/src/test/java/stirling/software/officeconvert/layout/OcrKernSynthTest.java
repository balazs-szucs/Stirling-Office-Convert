package stirling.software.officeconvert.layout;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.PdfToDocx;
import stirling.software.officeconvert.PdfToText;
import stirling.software.officeconvert.extract.FontInfo;
import stirling.software.officeconvert.extract.Glyph;

/**
 * Kerning/spacing reconstruction for OCR-layer glyphs. OCR text is
 * TJ-less: glyphs (or whole words) arrive at Tm/Td positions only, so word
 * breaks are decided purely from geometry in {@link LineBuilder}. The synth
 * trio under {@code synth/ocr-kern/} pins the shapes; the unit cases build
 * the same geometry directly. See the trio README for probe findings.
 */
class OcrKernSynthTest {

    @TempDir Path dir;

    // ---------- integration: synth trio (visible scan + Tr 3 OCR layer) ----------

    @Test
    void synthOcrKernPdfExtractsExpectedText() throws Exception {
        Path pdf = dir.resolve("input.pdf");
        try (InputStream in = OcrKernSynthTest.class.getResourceAsStream("/synth/ocr-kern/input.pdf")) {
            assertNotNull(in, "synth/ocr-kern/input.pdf missing from test resources");
            Files.write(pdf, in.readAllBytes());
        }
        String expected;
        try (InputStream in = OcrKernSynthTest.class.getResourceAsStream("/synth/ocr-kern/output.txt")) {
            assertNotNull(in, "synth/ocr-kern/output.txt missing from test resources");
            expected = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }

        Path txt = dir.resolve("out.txt");
        PdfToText.convert(pdf, txt, PdfToDocx.Options.defaults());
        String text = Files.readString(txt, StandardCharsets.UTF_8);

        assertEquals(normalised(expected), normalised(text), text);
        // The short tracked lines below used to shred into single letters.
        assertFalse(normalised(text).contains("J a n e"), text);
        assertFalse(normalised(text).contains("J o h n"), text);
        assertFalse(normalised(text).contains("A n n a"), text);
    }

    // ---------- unit: TJ-less positioned glyphs ----------

    @Test
    void shortLooseTrackedLineStaysWhole() {
        // Per-glyph Tm OCR: uniform 4pt steps past the advance, 7 glyphs. The
        // old >= 8 glyph guard disabled tracking here and shredded the line.
        assertEquals(List.of("Jane", "Doe"), words(tracked("Jane Doe", 4f, false)));
        assertEquals(List.of("Anna", "Lee"), words(tracked("Anna Lee", 6f, false)));
        assertEquals(List.of("Go", "there"), words(tracked("Go there", 2f, false)));
    }

    @Test
    void shortTrackedLineWithRealSpacesStaysWhole() {
        // Tc-style OCR: real space glyphs, but every intra-word gap is the Tc
        // tracking (4pt), far above the plain word-gap threshold.
        assertEquals(List.of("John", "Smith"), words(tracked("John Smith", 4f, true)));
    }

    @Test
    void shortUntrackedLineStillSplits() {
        assertEquals(List.of("Peter", "Pan"), words(tracked("Peter Pan", 0f, false)));
        assertEquals(List.of("Jane", "Doe"), words(tracked("Jane Doe", 0f, false)));
    }

    @Test
    void singleLettersWithRealSpacesStillSplit() {
        // The smallest short-row gap is the space width here; tracking must not
        // merge letters that real space glyphs separate.
        assertEquals(List.of("a", "b", "c", "d"), words(tracked("a b c d", 0f, true)));
    }

    @Test
    void shortRowOfShortWordsDoesNotMerge() {
        // "3 of 9" positioned per word: gaps are [word, 0, word]. Taking the
        // lower-third gap as tracking would merge the row into one word; the
        // smallest gap is zero, so tracking stays off and the words split.
        List<Glyph> glyphs = new ArrayList<>();
        glyphs.add(glyph("3", 72f, 6.67f));
        glyphs.add(glyph("o", 82.01f, 6.67f));
        glyphs.add(glyph("f", 88.68f, 4f));
        glyphs.add(glyph("9", 96.02f, 6.67f));

        assertEquals(List.of("3", "of", "9"), words(glyphs));
    }

    @Test
    void stretchedWordsStillSplitAtBboxGaps() {
        // Per-word Tm with Tz 250: advances (and widths) scale by 2.5, intra-word
        // gaps stay zero and word gaps are the 4pt bbox gaps between words.
        List<Glyph> glyphs = new ArrayList<>();
        float x = 72f;
        for (String word : List.of("Stretched", "OCR", "words")) {
            for (char c : word.toCharArray()) {
                glyphs.add(glyph(String.valueOf(c), x, ADVANCE * 2.5f));
                x += ADVANCE * 2.5f;
            }
            x += 4f;
        }

        assertEquals(List.of("Stretched", "OCR", "words"), words(glyphs));
    }

    @Test
    void tightTrackingShortLineStillSplitsAtWords() {
        assertEquals(List.of("Hi", "there"), words(tracked("Hi there", 1f, false)));
    }

    // ---------- helpers ----------

    private static final float SIZE = 12f;
    private static final float ADVANCE = 6.67f;
    private static final float SPACE = 3.34f;

    private static Glyph glyph(String text, float x, float width) {
        return new Glyph(text, x, width, 100, SIZE, SIZE * 0.75f, SIZE * 0.25f, FontInfo.DEFAULT, 0, 0, SPACE,
                false, false);
    }

    /**
     * TJ-less positioned glyphs: every glyph at its own x, stepped by advance
     * plus {@code tracking}; a word boundary steps one extra space width.
     * With {@code realSpaces} a space glyph is placed at each boundary too
     * (Tc-style strings), which also widens the boundary step by its advance.
     */
    private static List<Glyph> tracked(String line, float tracking, boolean realSpaces) {
        List<Glyph> glyphs = new ArrayList<>();
        float x = 72f;
        for (char c : line.toCharArray()) {
            if (c == ' ') {
                if (realSpaces) {
                    glyphs.add(glyph(" ", x, SPACE));
                    x += SPACE + tracking;
                } else {
                    x += SPACE;
                }
                continue;
            }
            glyphs.add(glyph(String.valueOf(c), x, ADVANCE));
            x += ADVANCE + tracking;
        }
        return glyphs;
    }

    private static List<String> words(List<Glyph> glyphs) {
        List<String> out = new ArrayList<>();
        for (Line line : LineBuilder.build(glyphs)) {
            for (Word word : line.words) {
                out.add(word.text);
            }
        }
        return out;
    }

    private static String normalised(String s) {
        return s.replaceAll("\\s+", " ").strip();
    }
}

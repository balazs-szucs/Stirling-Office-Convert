package stirling.software.officeconvert.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.zip.ZipFile;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.PdfToDocx;
import stirling.software.officeconvert.PdfToText;
import stirling.software.officeconvert.model.ScriptWidths;

// Font width memoisation must be value-identical to direct computation:
// repeated runs, size changes and subset/embedded fonts all keep the
// pre-cache float results exactly.
class WidthCacheTest {

    @TempDir Path dir;

    private static final String SENTENCE = "The quick brown fox jumps over the lazy dog 0123456789";

    private static final String[][] COMBOS = {
        {"Arial", "false", "false"}, {"Arial", "true", "false"}, {"Arial", "false", "true"}, {"Arial", "true", "true"},
        {"Times New Roman", "false", "false"}, {"Times New Roman", "true", "true"},
        {"Courier New", "false", "false"}, {"Courier New", "true", "false"},
    };

    private static boolean bool(String s) {
        return Boolean.parseBoolean(s);
    }

    private static Standard14Fonts.FontName afmFont(String family, boolean bold, boolean italic) {
        return switch (family) {
            case "Times New Roman" -> bold
                    ? italic ? Standard14Fonts.FontName.TIMES_BOLD_ITALIC : Standard14Fonts.FontName.TIMES_BOLD
                    : italic ? Standard14Fonts.FontName.TIMES_ITALIC : Standard14Fonts.FontName.TIMES_ROMAN;
            case "Arial" -> bold
                    ? italic ? Standard14Fonts.FontName.HELVETICA_BOLD_OBLIQUE : Standard14Fonts.FontName.HELVETICA_BOLD
                    : italic ? Standard14Fonts.FontName.HELVETICA_OBLIQUE : Standard14Fonts.FontName.HELVETICA;
            default -> bold
                    ? italic ? Standard14Fonts.FontName.COURIER_BOLD_OBLIQUE : Standard14Fonts.FontName.COURIER_BOLD
                    : italic ? Standard14Fonts.FontName.COURIER_OBLIQUE : Standard14Fonts.FontName.COURIER;
        };
    }

    @Test
    void repeatedRunsKeepDirectValues() throws Exception {
        for (String[] combo : COMBOS) {
            String family = combo[0];
            boolean bold = bool(combo[1]);
            boolean italic = bool(combo[2]);
            float size = 12.5f;
            float direct = new PDType1Font(afmFont(family, bold, italic)).getStringWidth(SENTENCE) / 1000f * size;
            float first = SubstituteMetrics.width(SENTENCE, family, bold, italic, size);
            float second = SubstituteMetrics.width(SENTENCE, family, bold, italic, size);
            assertEquals(direct, first, 0.0f, family + " bold=" + bold + " italic=" + italic);
            assertEquals(first, second, 0.0f, "repeated call is identical for " + family);
        }
    }

    @Test
    void sizeChangesScaleTheSameSum() {
        float at10 = SubstituteMetrics.width(SENTENCE, "Arial", false, false, 10f);
        float at20 = SubstituteMetrics.width(SENTENCE, "Arial", false, false, 20f);
        assertEquals(at10 * 2f, at20, 0.0f);
        float at125 = SubstituteMetrics.width(SENTENCE, "Times New Roman", true, false, 12.5f);
        float at25 = SubstituteMetrics.width(SENTENCE, "Times New Roman", true, false, 25f);
        assertEquals(at125 * 2f, at25, 0.0f);
        // ArabicWidths caches the summed advance; size applies after the lookup.
        String word = "\u0645\u0631\u062d\u0628\u0627";
        float a10 = ArabicWidths.width(word, false, 10f);
        float a20 = ArabicWidths.width(word, false, 20f);
        assertEquals(a10 * 2f, a20, 0.0f);
        assertEquals(a10, ArabicWidths.width(word, false, 10f), 0.0f);
    }

    @Test
    void extraTableCharsStayIdentical() {
        // Greek letters have no AFM width in the stand-ins; the extra table
        // supplies them. Multi-char (string cache) and single-char (char
        // cache) routes must agree.
        String greek = "\u03b1\u03b2\u03b3\u03b4 \u03b5\u03b6\u03b7\u03b8\u03b9\u03ba";
        float whole = SubstituteMetrics.width(greek, "Arial", false, false, 1000f);
        float wholeAgain = SubstituteMetrics.width(greek, "Arial", false, false, 1000f);
        assertEquals(whole, wholeAgain, 0.0f);
        assertTrue(whole > 0 && !Float.isNaN(whole), "greek width from the extra table: " + whole);
        float perChar = 0;
        for (int i = 0; i < greek.length(); i++) {
            perChar += SubstituteMetrics.width(String.valueOf(greek.charAt(i)), "Arial", false, false, 1000f);
        }
        assertEquals(perChar, whole, Math.max(1e-3f, Math.abs(whole) * 1e-4f));
    }

    @Test
    void sameTextInDifferentFamiliesAndStylesKeepsItsOwnWidths() {
        // The substitute cache is keyed by name+family+style: querying in one order and then in
        // reverse must return each combination's own width, never another combination's entry.
        String greek = "\u03b1\u03b2\u03b3\u03b4 \u03b5\u03b6\u03b7\u03b8\u03b9\u03ba";
        String[][] combos = {
            {"Arial", "false", "false"}, {"Arial", "true", "false"},
            {"Arial", "false", "true"}, {"Arial", "true", "true"},
            {"Times New Roman", "false", "false"}, {"Times New Roman", "true", "true"},
        };
        Map<String, Float> first = new java.util.HashMap<>();
        for (String[] combo : combos) {
            float w = SubstituteMetrics.width(greek, combo[0], bool(combo[1]), bool(combo[2]), 1000f);
            assertTrue(w > 0 && !Float.isNaN(w), combo[0] + " bold=" + combo[1] + " italic=" + combo[2]);
            first.put(combo[0] + combo[1] + combo[2], w);
        }
        for (int i = combos.length - 1; i >= 0; i--) {
            String[] combo = combos[i];
            assertEquals(first.get(combo[0] + combo[1] + combo[2]),
                    SubstituteMetrics.width(greek, combo[0], bool(combo[1]), bool(combo[2]), 1000f), 0.0f,
                    combo[0] + " bold=" + combo[1] + " italic=" + combo[2]);
        }
        assertTrue(Float.compare(first.get("Arialfalsefalse"), first.get("Arialtruefalse")) != 0,
                "regular and bold Arial widths differ for this text");
    }

    @Test
    void narrowKeepsArialScale() {
        float arial = SubstituteMetrics.width(SENTENCE, "Arial", true, false, 11f);
        float narrow = SubstituteMetrics.width(SENTENCE, "Arial Narrow", true, false, 11f);
        assertEquals(arial * 0.82f, narrow, 0.0f);
    }

    @Test
    void scriptWidthsRepeatedRunsIdentical() {
        String text = "\u0939\u093f\u0928\u094d\u0926\u0940 \u092d\u093e\u0937\u093e";
        float first = ScriptWidths.width(text, Character.UnicodeScript.DEVANAGARI, false);
        float second = ScriptWidths.width(text, Character.UnicodeScript.DEVANAGARI, false);
        assertEquals(first, second, 0.0f);
        assertTrue(first > 0 && !Float.isNaN(first), "devanagari width: " + first);
    }

    @Test
    void stringCachesAreBounded() throws Exception {
        for (int i = 0; i < 9000; i++) {
            SubstituteMetrics.width("distinctcacheentry" + i, "Arial", false, false, 10f);
        }
        Field fontsField = SubstituteMetrics.class.getDeclaredField("FONTS");
        fontsField.setAccessible(true);
        Map<?, ?> fonts = (Map<?, ?>) fontsField.get(null);
        Object metrics = fonts.entrySet().stream()
                .filter(e -> String.valueOf(e.getKey()).toLowerCase(java.util.Locale.ROOT).startsWith("helvetica"))
                .map(Map.Entry::getValue).findFirst().orElse(null);
        assertNotNull(metrics, "helvetica metrics present");
        Field stringsField = metrics.getClass().getDeclaredField("strings");
        stringsField.setAccessible(true);
        Map<?, ?> strings = (Map<?, ?>) stringsField.get(metrics);
        assertTrue(strings.size() <= 8192, "string cache bound holds, size=" + strings.size());
    }

    @Test
    void subsetFontDocConvertsIdenticallyTwice() throws Exception {
        Path pdf = dir.resolve("subset.pdf");
        String line = "Repeated subset runs with repeated words 0123456789";
        try (PDDocument doc = new PDDocument()) {
            PDFont t0;
            try (InputStream ttf = PDDocument.class.getResourceAsStream(
                    "/org/apache/pdfbox/resources/ttf/LiberationSans-Regular.ttf")) {
                t0 = PDType0Font.load(doc, ttf);
            }
            PDPage page = new PDPage(PDRectangle.LETTER);
            doc.addPage(page);
            float[] sizes = {8.5f, 10.5f, 12f, 18f};
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                float y = 750;
                for (int i = 0; i < 30; i++, y -= 15) {
                    cs.beginText();
                    cs.setFont(t0, sizes[i % 4]);
                    cs.newLineAtOffset(72, y);
                    cs.showText(line);
                    cs.endText();
                }
            }
            doc.save(pdf.toFile());
        }
        String xml1 = convertToXml(pdf, "one.docx");
        String xml2 = convertToXml(pdf, "two.docx");
        assertEquals(xml1, xml2, "embedded-font conversion is identical across runs");
        assertTrue(xml1.contains("Repeated subset runs"), "the repeated text is read");
        Path txt = dir.resolve("subset.txt");
        PdfToText.convert(pdf, txt, PdfToDocx.Options.defaults());
        assertTrue(Files.readString(txt).contains(line), "extraction carries the repeated line");
    }

    @Test
    void trioFixtureExtractsIdentically() throws Exception {
        Path pdf = dir.resolve("width-cache-input.pdf");
        Path txt = dir.resolve("width-cache-output.txt");
        try (InputStream in = getClass().getResourceAsStream("/synth/width-cache/input.pdf")) {
            assertNotNull(in, "trio input.pdf on the test classpath");
            Files.copy(in, pdf);
        }
        String expected;
        try (InputStream in = getClass().getResourceAsStream("/synth/width-cache/output.txt")) {
            assertNotNull(in, "trio output.txt on the test classpath");
            expected = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        PdfToText.convert(pdf, txt, PdfToDocx.Options.defaults());
        assertEquals(expected, Files.readString(txt), "dense repeated-run extraction is unchanged");
    }

    private String convertToXml(Path pdf, String name) throws IOException {
        Path docx = dir.resolve(name);
        PdfToDocx.convert(pdf, docx, PdfToDocx.Options.defaults());
        try (ZipFile zip = new ZipFile(docx.toFile())) {
            return new String(zip.getInputStream(zip.getEntry("word/document.xml")).readAllBytes(),
                    StandardCharsets.UTF_8);
        }
    }
}

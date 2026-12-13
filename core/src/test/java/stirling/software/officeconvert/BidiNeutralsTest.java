package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.junit.jupiter.api.Test;

import stirling.software.officeconvert.WorldPdfs.Text;

class BidiNeutralsTest {

    private record Case(String logical, boolean rtl) {}

    private static final String HEBREW_1 = "\u05E9\u05DC\u05D5\u05DD";

    private static final String HEBREW_2 = "\u05E2\u05D5\u05DC\u05DD";

    private static final String ARABIC_1 = "\u0645\u0631\u062D\u0628\u0627";

    private static final String ARABIC_2 = "\u0628\u0627\u0644\u0639\u0627\u0644\u0645";

    // Neutral and weak characters between scripts: spaces, brackets, punctuation and numbers around
    // Hebrew, Arabic and Latin runs. Each line is laid out in the visual order the bidi algorithm gives
    // it (WorldPdfs) and must come back in logical order.
    private static final List<Case> CASES = List.of(
            new Case(HEBREW_1 + " 123", true),
            new Case("123 " + HEBREW_1, true),
            new Case(HEBREW_1 + " 123 " + HEBREW_2, true),
            new Case(HEBREW_1 + " 12.5% " + HEBREW_2, true),
            new Case("\u05DE\u05D7\u05D9\u05E8 50% \u05D4\u05D5\u05D0", true),
            new Case(HEBREW_1 + " 1,234.56 " + HEBREW_2, true),
            new Case("\u05D8\u05DC\u05E4\u05D5\u05DF +972-3-555", true),
            new Case(HEBREW_1 + " " + HEBREW_2 + ".", true),
            new Case("(" + HEBREW_1 + " " + HEBREW_2, true),
            new Case(ARABIC_1 + " (abc) " + ARABIC_2, true),
            new Case(ARABIC_1 + " (\u0645\u062B\u0627\u0644) " + ARABIC_2, true),
            new Case(ARABIC_1 + " \u0661\u0662\u0663 " + ARABIC_2, true),
            new Case("\u0631\u0642\u0645:12345", true),
            new Case("\u0631\u0642\u0645" + "123abc", true),
            new Case("abc (" + HEBREW_1 + ") def", false),
            // A left aligned line whose Hebrew word has more glyphs than the Latin before it: the Unicode
            // algorithm reads it left to right because the paragraph does, not because Hebrew is shorter
            new Case("abc: " + HEBREW_1, false),
            new Case("abc 1-30 " + HEBREW_1, false));

    @Test
    void neutralsBetweenScriptsComeBackInLogicalOrder() throws Exception {
        List<String> wrong = new java.util.ArrayList<>();
        for (Case c : CASES) {
            // Filler lines above and below set the column frame the case line is aligned in: a lone
            // short line on a page would define the frame itself and alignment could not be read from it
            String filler = c.rtl() ? "\u05D4\u05D5\u05D0\u05D9\u05DC \u05D5\u05D4\u05DB\u05E8\u05D4 \u05D1\u05DB\u05D1\u05D5\u05D3 \u05D4\u05D8\u05D1\u05E2 \u05D0\u05E9\u05E8 \u05DC\u05DB\u05DC"
                    : "The quick brown fox jumps over the lazy dog repeatedly and then rests";
            byte[] pdf = WorldPdfs.mapped(List.of(Text.line(filler, c.rtl(), 60).at(40, 9, 530),
                    Text.line(c.logical(), c.rtl(), 100).at(40, 9, 530),
                    Text.line(filler, c.rtl(), 140).at(40, 9, 530)));
            List<String> got;
            try (PDDocument doc = Loader.loadPDF(pdf)) {
                got = lines(PdfToText.text(doc, PdfToDocx.Options.defaults()));
            }
            if (!got.contains(c.logical())) {
                wrong.add("rtl=" + c.rtl() + " want=" + c.logical() + " got=" + got);
            }
        }
        assertEquals(List.of(), wrong);
    }

    @Test
    void synthTrioReadsBackInLogicalOrder() throws Exception {
        byte[] pdf;
        String want;
        try (InputStream in = getClass().getResourceAsStream("/synth/bidi-neutrals/input.pdf")) {
            assertNotNull(in, "synth/bidi-neutrals/input.pdf");
            pdf = in.readAllBytes();
        }
        try (InputStream in = getClass().getResourceAsStream("/synth/bidi-neutrals/output.txt")) {
            assertNotNull(in, "synth/bidi-neutrals/output.txt");
            want = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            assertEquals(lines(want), lines(PdfToText.text(doc, PdfToDocx.Options.defaults())));
        }
    }

    private static List<String> lines(String text) {
        return text.lines().map(String::strip).filter(l -> !l.isEmpty()).toList();
    }
}

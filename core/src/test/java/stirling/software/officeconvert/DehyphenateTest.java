package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;

import stirling.software.officeconvert.layout.DocStats;

class DehyphenateTest {

    private static String convert(String... lines) throws IOException {
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage();
            doc.addPage(page);
            PDType1Font font = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                float y = 700;
                for (String line : lines) {
                    cs.beginText();
                    cs.setFont(font, 11);
                    cs.newLineAtOffset(72, y);
                    cs.showText(line);
                    cs.endText();
                    y -= 14;
                }
            }
            return PdfToText.text(doc, PdfToDocx.Options.defaults());
        }
    }

    @Test
    void softBreakHyphensAreDropped() throws IOException {
        String text = convert(
                "We watched the junior team begin develop-",
                "ing the new reporting tool for every",
                "single department during the spring term.");
        assertTrue(text.contains("developing"), text);
        assertFalse(text.contains("develop-ing"), text);
    }

    @Test
    void softHyphenCharactersAreDropped() throws IOException {
        String text = convert(
                "We watched the junior team begin develop\u00AD",
                "ing the new reporting tool for every",
                "single department during the spring term.");
        assertTrue(text.contains("developing"), text);
        assertFalse(text.contains("develop\u00ADing"), text);
    }

    @Test
    void attestedCompoundHyphensAreKept() throws IOException {
        String text = convert(
                "The well-known author wrote a well-",
                "known book about the history of the",
                "small coastal town where she grew up.");
        assertTrue(text.contains("well-known book"), text);
        assertFalse(text.contains("wellknown"), text);
    }

    @Test
    void multiPartCompoundHyphensAreKept() throws IOException {
        String text = convert(
                "They opened a fine state-of-the-",
                "art facility beside the river last",
                "Monday morning for the new students.");
        assertTrue(text.contains("state-of-the-art"), text);
    }

    @Test
    void doubleTrailingHyphensCollapseToNothing() throws IOException {
        String text = convert(
                "She typed the hyphen--",
                "ated form into the old record book",
                "and waited for the clerk to nod.");
        assertTrue(text.contains("hyphenated"), text);
        assertFalse(text.contains("hyphen--"), text);
        assertFalse(text.contains("hyphen-ated"), text);
    }

    @Test
    void leadingHyphenArtefactsCollapse() throws IOException {
        String text = convert(
                "She typed the hyphen-",
                "-ated form into the old record book",
                "and waited for the clerk to nod.");
        assertTrue(text.contains("hyphenated"), text);
        assertFalse(text.contains("hyphen--"), text);
        assertFalse(text.contains("hyphen-ated"), text);
    }

    @Test
    void uppercaseAndDigitBreaksKeepOneHyphen() throws IOException {
        String city = convert(
                "He moved to New-",
                "York in the spring and stayed in",
                "a small flat near the station.");
        assertTrue(city.contains("New-York"), city);
        String range = convert(
                "The report covers 2020-",
                "21 sales across every region of",
                "the country during that year.");
        assertTrue(range.contains("2020-21"), range);
    }

    @Test
    void plainWrapsStillJoinWithASpace() throws IOException {
        String text = convert(
                "The quick brown fox jumps over",
                "the lazy dog beside the river bank",
                "every single morning without fail.");
        assertTrue(text.contains("fox jumps over the lazy"), text);
    }

    @Test
    void hyphenRunsAreStrippedBeforeTheCompoundCheck() {
        DocStats stats = new DocStats();
        assertFalse(stats.keepsHyphen("she typed the hyphen--", "ated form"));
        assertFalse(stats.keepsHyphen("she typed the hyphen-", "-ated form"));
        assertTrue(stats.keepsHyphen("a fine state-of-the--", "art facility"));
        assertFalse(stats.keepsHyphen("sequence trans-", "duction models"));
    }

    @Test
    void synthTrioMatchesGoldenText() throws IOException {
        String expected;
        try (InputStream in = getClass().getResourceAsStream("/synth/dehyphenate/output.txt")) {
            assertTrue(in != null, "synth/dehyphenate/output.txt missing");
            expected = new String(in.readAllBytes(), StandardCharsets.UTF_8).strip();
        }
        String actual;
        try (InputStream in = getClass().getResourceAsStream("/synth/dehyphenate/input.pdf");
                PDDocument doc = Loader.loadPDF(in.readAllBytes())) {
            actual = PdfToText.text(doc, PdfToDocx.Options.defaults()).strip();
        }
        assertEquals(expected, actual);
    }
}

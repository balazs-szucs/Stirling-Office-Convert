package stirling.software.officeconvert.topdf.html;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Element;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.topdf.OfficeToPdf;

/** hyphens:auto is per run: only English runs hyphenate (the bundled patterns are
 * English only), and the language that decides it is the run's own lang/xml:lang. */
class HyphensLangTest {

    @TempDir
    Path dir;

    private record Pdf(int pages, List<String> pageTexts) {
        String text() {
            return String.join("\n", pageTexts);
        }
    }

    private Pdf convert(String name, String html) throws IOException {
        Path in = dir.resolve(name + ".html");
        Files.writeString(in, html, StandardCharsets.UTF_8);
        Path out = dir.resolve(name + ".pdf");
        OfficeToPdf.convert(in, out, OfficeToPdf.Options.defaults());
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            PDFTextStripper strip = new PDFTextStripper();
            List<String> texts = new ArrayList<>();
            for (int i = 1; i <= doc.getNumberOfPages(); i++) {
                strip.setStartPage(i);
                strip.setEndPage(i);
                texts.add(strip.getText(doc));
            }
            return new Pdf(doc.getNumberOfPages(), texts);
        }
    }

    private static final String WORDS = "International organisations communicate responsibilities "
            + "internationally, characteristically comprehensive administrative documentation ";

    private static final String CSS = "<style>p{width:150pt;hyphens:auto}</style>";

    private static boolean hyphenated(String text) {
        return text.matches("(?s).*[a-z]-\\R.*");
    }

    // Fixture trio: en hyphenates, fr does not (no French patterns are bundled, so
    // the English points must not be applied), and no language does not either.
    @Test
    void langEnHyphenatesLangFrAndNoLangDoNot() throws IOException {
        String en = convert("hf12-en", "<html lang=en><head>" + CSS + "</head><body><p>" + WORDS.repeat(12)
                + "</p></body></html>").text();
        String fr = convert("hf12-fr", "<html lang=fr><head>" + CSS + "</head><body><p>" + WORDS.repeat(12)
                + "</p></body></html>").text();
        String none = convert("hf12-none", "<html><head>" + CSS + "</head><body><p>" + WORDS.repeat(12)
                + "</p></body></html>").text();
        assertTrue(hyphenated(en), en);
        assertFalse(hyphenated(fr), fr);
        assertFalse(hyphenated(none), none);
    }

    @Test
    void xmlLangReachesRunsLikeLang() throws IOException {
        String en = convert("hf12-xml-en", "<html xml:lang=\"en-GB\"><head>" + CSS
                + "</head><body><p>" + WORDS.repeat(12) + "</p></body></html>").text();
        String frPara = convert("hf12-xml-fr", "<html lang=en><head>" + CSS
                + "</head><body><p xml:lang=\"fr\">" + WORDS.repeat(12) + "</p></body></html>").text();
        assertTrue(hyphenated(en), en);
        assertFalse(hyphenated(frPara), frPara);
    }

    // A French span inside an English paragraph: the paragraph hyphenates, but the
    // span's words must wrap whole, not split at English points. The filler is short
    // words only, so any hyphenated line end would come from the span.
    @Test
    void aNonEnglishSpanInsideAnEnglishParagraphIsNotSplit() throws IOException {
        StringBuilder body = new StringBuilder();
        String[] filler = {"the cat sat", "on a mat and", "the dog ran to", "a big red barn",
                "and the sun came up", "over the quiet green hills", "before the long cold night", "came down"};
        for (int i = 0; i < filler.length; i++) {
            body.append(filler[i]).append(" <span lang=fr>responsibilities responsabilit\u00e9s</span> ");
        }
        body.append("the cat sat on a mat and the dog ran to a big red barn at dawn ");
        String text = convert("hf12-mixed-fr", "<html lang=en><head>" + CSS
                + "</head><body><p>" + body + "</p></body></html>").text();
        assertTrue(text.contains("responsibilities"), text);
        assertFalse(hyphenated(text), text);
    }

    // The converse: an English span inside a French paragraph still hyphenates.
    // Before lang reached runs, the paragraph-level decision (French, so suppress)
    // stopped the whole paragraph, English span included.
    @Test
    void anEnglishSpanInsideANonEnglishParagraphStillHyphenates() throws IOException {
        String filler = "le chat est sur le tapis et le chien court dans le jardin ";
        String span = "<span lang=en>" + WORDS.repeat(3) + "</span> ";
        String text = convert("hf12-mixed-en", "<html lang=fr><head>" + CSS
                + "</head><body><p>" + (filler + span).repeat(4) + "</p></body></html>").text();
        assertTrue(hyphenated(text), text);
    }

    @Test
    void presentationReadsLangAndXmlLang() {
        Element fr = Jsoup.parse("<html><body><p lang=fr>x</p></body></html>").selectFirst("p");
        Map<String, String> out = new HashMap<>();
        Presentation.apply(fr, out);
        assertEquals("fr", out.get(Presentation.LANG));

        Element gb = Jsoup.parse("<html xml:lang=\"en-GB\"><body><p>x</p></body></html>").selectFirst("html");
        out = new HashMap<>();
        Presentation.apply(gb, out);
        assertEquals("en-GB", out.get(Presentation.LANG));
    }

    @Test
    void lookCarriesLangOntoRunsAndInheritsIt() {
        Look root = new Look();
        Map<String, String> fr = new HashMap<>(Map.of(Presentation.LANG, "FR", "hyphens", "auto"));
        Look french = root.child(fr, 400, false);
        assertEquals("fr", french.lang);
        assertEquals("fr", french.run().lang());
        assertFalse(french.hyphenates());
        // a child naming no language inherits its parent's
        assertEquals("fr", french.child(Map.of(), 400, true).run().lang());

        Look english = root.child(Map.of(Presentation.LANG, "en", "hyphens", "auto"), 400, false);
        assertEquals("en", english.run().lang());
        assertTrue(english.hyphenates());
        // a child element's own lang replaces the inherited one for its runs
        Look span = english.child(fr, 400, true);
        assertEquals("fr", span.run().lang());
        assertFalse(span.hyphenates());
        // no language anywhere: the run carries none, and nothing hyphenates
        assertEquals(null, root.child(Map.of("hyphens", "auto"), 400, false).run().lang());
    }
}

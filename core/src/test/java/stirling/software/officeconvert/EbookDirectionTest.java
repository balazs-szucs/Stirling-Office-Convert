package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.junit.jupiter.api.Test;

import stirling.software.officeconvert.WorldPdfs.Text;

class EbookDirectionTest {

    private static final List<String> HEBREW = List.of(
            "הגרסה החדשה של המדריך",
            "סעיף ראשון מסביר את השלבים",
            "השתמשו בקובץ כדי לפתוח אותו");

    private static byte[] convert(String language, OfficeConvert.Format format) throws IOException {
        byte[] pdf = WorldPdfs.mapped(List.of(Text.line(HEBREW.get(0), true, 100), Text.line(HEBREW.get(1), true, 140),
                Text.line(HEBREW.get(2), true, 180)));
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            doc.getDocumentCatalog().setLanguage(language);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            OfficeConvert.convert(doc, out, format, OfficeConvert.Settings.defaults());
            return out.toByteArray();
        }
    }

    private static Map<String, String> parts(byte[] epub) throws IOException {
        Map<String, String> out = new HashMap<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(epub))) {
            for (ZipEntry e; (e = zip.getNextEntry()) != null; ) {
                out.put(e.getName(), new String(zip.readAllBytes(), StandardCharsets.UTF_8));
            }
        }
        return out;
    }

    @Test
    void rightToLeftBooksKeepTheirLanguageDirectionAndLogicalText() throws IOException {
        Map<String, String> parts = parts(convert("he-IL", OfficeConvert.Format.EPUB));
        String opf = parts.get("OEBPS/content.opf");
        assertTrue(opf.contains("<dc:language>he-IL</dc:language>"), opf);
        assertTrue(opf.contains("<spine toc=\"ncx\" page-progression-direction=\"rtl\">"), opf);
        String chapter = parts.get("OEBPS/text/ch1.xhtml");
        assertTrue(chapter.contains("lang=\"he-IL\" xml:lang=\"he-IL\""), chapter);
        assertTrue(chapter.contains("dir=\"rtl\""), chapter);
        String text = chapter.replaceAll("<[^>]*>", "");
        for (String line : HEBREW) {
            for (String word : line.split(" ")) {
                assertTrue(text.contains(word), word);
            }
        }
    }

    @Test
    void aLeftToRightDocumentLanguageGivesWayToTheScriptOfRightToLeftText() throws IOException {
        String opf = parts(convert("en-US", OfficeConvert.Format.EPUB)).get("OEBPS/content.opf");
        assertTrue(opf.contains("<dc:language>he</dc:language>"), opf);
    }

    @Test
    void anUnknownLanguageIsUndetermined() throws IOException {
        byte[] pdf = WorldPdfs.mapped(List.of(Text.line("Appendix 12345 north gate record.", false, 100)));
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            doc.getDocumentCatalog().setLanguage("not a language!");
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            OfficeConvert.convert(doc, out, OfficeConvert.Format.EPUB, OfficeConvert.Settings.defaults());
            Map<String, String> parts = parts(out.toByteArray());
            String opf = parts.get("OEBPS/content.opf");
            assertTrue(opf.contains("<dc:language>und</dc:language>"), opf);
            assertTrue(opf.contains("<spine toc=\"ncx\">"), opf);
            assertFalse(parts.get("OEBPS/text/ch1.xhtml").contains("xml:lang"));
        }
    }

    private static final List<String> GERMAN = List.of(
            "Alle Menschen sind frei und gleich an Würde und Rechten geboren.",
            "Sie sind mit Vernunft und Gewissen begabt und sollen einander",
            "im Geist der Brüderlichkeit begegnen. Jeder hat Anspruch auf",
            "die verkündeten Rechte und Freiheiten ohne Unterscheidung.");

    private static final List<String> FRENCH = List.of(
            "Tous les êtres humains naissent libres et égaux en dignité et en droits.",
            "Ils sont doués de raison et de conscience et doivent agir",
            "les uns envers les autres dans un esprit de fraternité.",
            "Chaque individu peut se prévaloir de tous les droits");

    private static final List<String> CHINESE = List.of(
            "所有人人生而自由，在尊严和权利上一律平等。",
            "他们赋有理性和良心，并应以兄弟关系的精神相对待。",
            "任何人不得加以酷刑，或施以残忍的待遇。");

    private static final List<String> ARABIC = List.of(
            "يولد جميع الناس أحراراً متساوين في الكرامة والحقوق",
            "وقد وُهبوا عقلاً وضميراً وعليهم أن يعاملوا بعضهم بعضاً",
            "بروح الإخاء. لا يجوز إخضاع أي إنسان للتعذيب");

    private static List<Text> lines(List<String> sample, boolean rtl) {
        List<Text> lines = new java.util.ArrayList<>();
        for (int i = 0; i < sample.size(); i++) {
            lines.add(Text.line(sample.get(i), rtl, 100 + 30 * i).at(72, 9, 520));
        }
        return lines;
    }

    private static String languageOf(Map<String, String> parts) {
        Matcher m = Pattern.compile("<dc:language>([^<]*)</dc:language>").matcher(parts.get("OEBPS/content.opf"));
        assertTrue(m.find(), parts.get("OEBPS/content.opf"));
        return m.group(1);
    }

    private static String epubLanguage(List<String> sample, boolean rtl, String language) throws IOException {
        byte[] pdf = WorldPdfs.mapped(lines(sample, rtl));
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            if (language != null) {
                doc.getDocumentCatalog().setLanguage(language);
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            OfficeConvert.convert(doc, out, OfficeConvert.Format.EPUB, OfficeConvert.Settings.defaults());
            return languageOf(parts(out.toByteArray()));
        }
    }

    @Test
    void aMissingLanguageIsDetectedFromTheText() throws IOException {
        assertEquals("de-DE", epubLanguage(GERMAN, false, null));
        assertEquals("fr-FR", epubLanguage(FRENCH, false, null));
        assertEquals("zh-CN", epubLanguage(CHINESE, false, null));
        assertEquals("ar", epubLanguage(ARABIC, true, null));
    }

    @Test
    void aWrongLanguageGivesWayToTheDetectedOne() throws IOException {
        assertEquals("de-DE", epubLanguage(GERMAN, false, "en-US"));
        assertEquals("fr-FR", epubLanguage(FRENCH, false, "de-DE"));
        assertEquals("zh-CN", epubLanguage(CHINESE, false, "en-US"));
        assertEquals("ar", epubLanguage(ARABIC, true, "en-US"));
    }

    @Test
    void aDeclaredRegionIsKeptWhenThePrimaryLanguageAgrees() throws IOException {
        assertEquals("de-AT", epubLanguage(GERMAN, false, "de-AT"));
        assertEquals("zh-TW", epubLanguage(CHINESE, false, "zh-TW"));
    }

    @Test
    void hanCharactersAloneDoNotTakeTheLanguageFromJapanese() throws IOException {
        assertEquals("ja", epubLanguage(CHINESE, false, "ja"));
    }

    @Test
    void aLanguageOutsideTheWordListsIsNotGuessed() throws IOException {
        List<String> swedish = List.of(
                "Alla människor är födda fria och lika i värde och rättigheter.",
                "De har utrustats med förnuft och samvete och bör handla",
                "gentemot varandra i en anda av broderskap.");
        assertEquals("sv-SE", epubLanguage(swedish, false, "sv-SE"));
        assertEquals("und", epubLanguage(swedish, false, null));
    }

    @Test
    void aMissingGermanLanguageIsDetectedForKindleBooks() throws IOException {
        byte[] pdf = WorldPdfs.mapped(lines(GERMAN, false));
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            OfficeConvert.convert(doc, out, OfficeConvert.Format.AZW3, OfficeConvert.Settings.defaults());
            assertEquals("de-DE", exth(out.toByteArray()).get(524));
        }
    }

    @Test
    void theSynthFixtureNamesTheDetectedLanguage() throws IOException {
        byte[] input;
        try (InputStream in = getClass().getResourceAsStream("/synth/langdetect/input.pdf")) {
            assertTrue(in != null, "synth langdetect input.pdf");
            input = in.readAllBytes();
        }
        String expected;
        try (InputStream in = getClass().getResourceAsStream("/synth/langdetect/output.epub")) {
            assertTrue(in != null, "synth langdetect output.epub");
            expected = languageOf(parts(in.readAllBytes()));
        }
        assertEquals("zh-CN", expected);
        try (PDDocument doc = Loader.loadPDF(input)) {
            assertEquals("en-US", doc.getDocumentCatalog().getLanguage());
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            OfficeConvert.convert(doc, out, OfficeConvert.Format.EPUB, OfficeConvert.Settings.defaults());
            assertEquals(expected, languageOf(parts(out.toByteArray())));
        }
    }

    @Test
    void kindleBooksNameTheLanguageAndPageDirection() throws IOException {
        byte[] book = convert("he-IL", OfficeConvert.Format.AZW3);
        Map<Integer, String> exth = exth(book);
        assertEquals("he-IL", exth.get(524));
        assertEquals("rtl", exth.get(527));
    }

    private static long u32(byte[] b, int i) {
        return (long) (b[i] & 0xFF) << 24 | (b[i + 1] & 0xFF) << 16 | (b[i + 2] & 0xFF) << 8 | (b[i + 3] & 0xFF);
    }

    private static Map<Integer, String> exth(byte[] book) {
        int r0 = (int) u32(book, 78);
        int at = r0 + 16 + (int) u32(book, r0 + 20);
        assertEquals("EXTH", new String(book, at, 4, StandardCharsets.US_ASCII));
        Map<Integer, String> out = new HashMap<>();
        long count = u32(book, at + 8);
        int p = at + 12;
        for (int i = 0; i < count; i++) {
            int type = (int) u32(book, p);
            int size = (int) u32(book, p + 4);
            out.put(type, new String(book, p + 8, size - 8, StandardCharsets.UTF_8));
            p += size;
        }
        return out;
    }
}

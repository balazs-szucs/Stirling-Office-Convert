package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.junit.jupiter.api.Test;

import stirling.software.officeconvert.WorldPdfs.Text;
import stirling.software.officeconvert.model.Scripts;
import stirling.software.officeconvert.sink.Timestamps;

/**
 * The script census counts a whole run text, and the per-text Profile built from it counts the
 * same text again for language voting. Writers ask for a run's fonts and languages back to back
 * (PPTX TextXml, ODT OdtProps, RTF RtfBody, ODP OdpText), so both counts are shared through one
 * bounded cache keyed by the exact text. These tests pin the counters, the identical results for
 * non-western text, and the writers' output on a mixed-script synth document.
 */
class ScriptCensusCacheTest {

    private static final String LATIN = "Hello world, this is a plain Latin test run with some words.";
    private static final String GREEK = "\u0393\u03B5\u03B9\u03AC \u03C3\u03B1\u03C2 \u03BA\u03CC\u03C3\u03BC\u03B5 "
            + "\u03B1\u03C5\u03C4\u03CC \u03B5\u03AF\u03BD\u03B1\u03B9 \u03B5\u03BB\u03BB\u03B7\u03BD\u03B9\u03BA\u03CC";
    private static final String CJK = "\u4F60\u597D\u4E16\u754C\u8FD9\u662F\u4E2D\u6587\u6587\u672C\u7528\u4E8E\u6D4B\u8BD5"
            + "\u3053\u3093\u306B\u3061\u306F\u4E16\u754C";
    private static final String ARABIC = "\u0645\u0631\u062D\u0628\u0627 \u0628\u0627\u0644\u0639\u0627\u0644\u0645 "
            + "\u0647\u0630\u0627 \u0646\u0635 \u0639\u0631\u0628\u064A \u0644\u0644\u0627\u062E\u062A\u0628\u0627\u0631";

    @Test
    void fontsAndLanguagesShareOneCensusAndOneOwnProfilePerText() {
        String text = (GREEK + " ").repeat(3) + UUID.randomUUID();
        Scripts.Profile profile = new Scripts.Profile();
        profile.add(LATIN);
        long misses = Scripts.censusCacheMisses();
        long hits = Scripts.censusCacheHits();
        long ownBuilds = Scripts.censusOwnBuilds();
        Scripts.Fonts fonts = Scripts.fonts("Arial", text, profile);
        Scripts.Languages languages = Scripts.languages(text, profile);
        assertEquals("el-GR", languages.primary(), languages.toString());
        assertEquals(misses + 1, Scripts.censusCacheMisses(), "first look counts the census once");
        assertEquals(ownBuilds + 1, Scripts.censusOwnBuilds(), "languages builds the voting profile once");
        assertEquals(fonts, Scripts.fonts("Arial", text, profile));
        assertEquals(languages, Scripts.languages(text, profile));
        assertEquals(misses + 1, Scripts.censusCacheMisses(), "repeat looks do not recount the census");
        assertTrue(Scripts.censusCacheHits() >= hits + 3, "fonts then languages, twice, all shared");
        assertEquals(ownBuilds + 1, Scripts.censusOwnBuilds(), "the voting profile is built once per text");
    }

    @Test
    void mixedScriptRunsKeepTheirFontsAndLanguagesInEveryWriter() throws Exception {
        byte[] pdf = synthPdf();
        Map<String, byte[]> pptx = partsBytes(convert(pdf, OfficeConvert.Format.PPTX));
        String slide = new String(pptx.get("ppt/slides/slide1.xml"), StandardCharsets.UTF_8);
        assertTrue(slide.contains("lang=\"el-GR\""), slide);
        assertTrue(slide.contains("lang=\"ja-JP\""), slide);
        assertTrue(slide.contains("<a:ea typeface=\"MS Gothic\"/>"), slide);
        assertTrue(slide.contains("lang=\"ar-SA\""), slide);
        assertTrue(slide.contains("<a:rtl/>"), slide);

        Map<String, byte[]> odt = partsBytes(convert(pdf, OfficeConvert.Format.ODT));
        String odtAll = new String(odt.get("content.xml"), StandardCharsets.UTF_8)
                + new String(odt.get("styles.xml"), StandardCharsets.UTF_8);
        assertTrue(odtAll.contains("fo:language=\"el\""), odtAll);
        assertTrue(odtAll.contains("style:font-name-asian=\"MS Gothic\""), odtAll);

        String rtf = new String(convert(pdf, OfficeConvert.Format.RTF), StandardCharsets.US_ASCII);
        assertTrue(rtf.contains("\\adeflang1025"), "Arabic is the document complex language");
        assertTrue(rtf.contains("\\deflangfe1041"), "Japanese is the document east Asian language");
        assertTrue(rtf.contains("\\lang1032"), "Greek runs carry their language");
        assertTrue(rtf.contains("MS Gothic;"), "CJK runs carry their font");

        Map<String, byte[]> epub = partsBytes(convert(pdf, OfficeConvert.Format.EPUB));
        String chapter = new String(epub.get("OEBPS/text/ch1.xhtml"), StandardCharsets.UTF_8);
        for (String line : List.of(LATIN, GREEK, CJK, ARABIC)) {
            assertTrue(chapter.contains(line), "EPUB carries every script run unchanged");
        }

        // A second conversion runs entirely on the shared cache and must not change a byte.
        assertPartsEqual(pptx, partsBytes(convert(pdf, OfficeConvert.Format.PPTX)));
        assertPartsEqual(odt, partsBytes(convert(pdf, OfficeConvert.Format.ODT)));
        assertEquals(rtf, new String(convert(pdf, OfficeConvert.Format.RTF), StandardCharsets.US_ASCII));
    }

    @Test
    void longTextTailStillDecidesTheCensus() {
        String prefix = "Hello world. ".repeat(200);
        String cjk = prefix + "\u4F60\u597D\u4E16\u754C\u8FD9\u662F\u4E2D\u6587\u6587\u672C\u7528\u4E8E\u6D4B\u8BD5".repeat(200);
        String arabic = prefix + ARABIC.repeat(100);
        assertTrue(cjk.length() > 5000 && arabic.length() > 5000);
        Scripts.Fonts cjkFonts = Scripts.fonts("Georgia", cjk, null);
        Scripts.Fonts arabicFonts = Scripts.fonts("Georgia", arabic, null);
        assertEquals("SimSun", cjkFonts.eastAsian(), cjkFonts.toString());
        assertEquals("Georgia", arabicFonts.eastAsian(), arabicFonts.toString());
        assertEquals("Times New Roman", arabicFonts.complex(), arabicFonts.toString());
        assertEquals("zh-CN", Scripts.languages(cjk, null).eastAsian());
        assertEquals("ar-SA", Scripts.languages(arabic, null).complex());
        assertEquals(cjkFonts, Scripts.fonts("Georgia", cjk, null));
        assertEquals(arabicFonts, Scripts.fonts("Georgia", arabic, null));
    }

    @Test
    void cacheIsBoundedAndOverLongTextsAreCountedFreshEachTime() {
        for (int i = 0; i < 1100; i++) {
            Scripts.fonts("Arial", ARABIC + " " + i, null);
        }
        assertTrue(Scripts.censusCacheSize() <= 1024, "cache holds " + Scripts.censusCacheSize());

        String overLong = "Hello world. ".repeat(800)
                + "\u4F60\u597D\u4E16\u754C\u8FD9\u662F\u4E2D\u6587\u6587\u672C\u7528\u4E8E\u6D4B\u8BD5";
        long hits = Scripts.censusCacheHits();
        Scripts.Fonts fonts = Scripts.fonts("Georgia", overLong, null);
        assertEquals("SimSun", fonts.eastAsian(), fonts.toString());
        assertEquals(fonts, Scripts.fonts("Georgia", overLong, null));
        assertEquals(hits, Scripts.censusCacheHits(), "over-long texts are not held in the cache");
    }

    @Test
    void fixtureTrioConvertsToTheSameEpubParts() throws Exception {
        byte[] pdf = resource("/synth/script-census/input.pdf");
        byte[] expected = resource("/synth/script-census/output.epub");
        String old = System.getProperty(Timestamps.PROPERTY);
        System.setProperty(Timestamps.PROPERTY, "1700000000");
        try {
            assertPartsEqual(partsBytes(expected), partsBytes(convert(pdf, OfficeConvert.Format.EPUB)));
        } finally {
            if (old == null) {
                System.clearProperty(Timestamps.PROPERTY);
            } else {
                System.setProperty(Timestamps.PROPERTY, old);
            }
        }
    }

    private static byte[] synthPdf() throws Exception {
        List<Text> lines = new ArrayList<>();
        String[] scripts = {LATIN, GREEK, CJK, ARABIC};
        boolean[] rtl = {false, false, false, true};
        for (int rep = 0; rep < 2; rep++) {
            for (int s = 0; s < scripts.length; s++) {
                lines.add(Text.line(scripts[s], rtl[s], 100 + lines.size() * 20).at(72, 11, 468));
            }
        }
        return WorldPdfs.mapped(lines);
    }

    private static byte[] convert(byte[] pdf, OfficeConvert.Format format) throws Exception {
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            OfficeConvert.convert(doc, out, format, OfficeConvert.Settings.defaults());
            return out.toByteArray();
        }
    }

    private static byte[] resource(String name) throws IOException {
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            ScriptCensusCacheTest.class.getResourceAsStream(name).transferTo(out);
            return out.toByteArray();
        }
    }

    private static Map<String, byte[]> partsBytes(byte[] zip) throws IOException {
        Map<String, byte[]> parts = new TreeMap<>();
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(zip))) {
            for (ZipEntry e = in.getNextEntry(); e != null; e = in.getNextEntry()) {
                parts.put(e.getName(), in.readAllBytes());
            }
        }
        return parts;
    }

    private static void assertPartsEqual(Map<String, byte[]> expected, Map<String, byte[]> actual) {
        assertEquals(expected.keySet(), actual.keySet());
        for (Map.Entry<String, byte[]> part : expected.entrySet()) {
            assertArrayEquals(part.getValue(), actual.get(part.getKey()), part.getKey());
        }
    }
}

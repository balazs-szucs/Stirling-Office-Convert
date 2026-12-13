package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.junit.jupiter.api.Test;

/**
 * Mongolian free variation selectors (U+180B-U+180D) must reach TXT, DOCX and EPUB at the
 * position they were read: after the letter they select, never as a space, never after the
 * following letter, never split off their word.
 */
class MongolianFvsTest {

    private static final String PLAIN = "\u182E\u1823\u1829\u182D\u1823\u182F";
    private static final String FVS1_MID = "\u182E\u1823\u1829\u182D\u180B\u1823\u182F";
    private static final String FVS2_MID = "\u182E\u1823\u1829\u182D\u180C\u1823\u182F";
    private static final String FVS3_MID = "\u182E\u1823\u1829\u182D\u180D\u1823\u182F";
    private static final String FVS1_FINAL = "\u182E\u1823\u1829\u182D\u180B";
    private static final String FVS2_FINAL = "\u1827\u1823\u1829\u182D\u180C";
    private static final String TWO_WORDS = FVS1_MID + " " + FVS2_MID;
    private static final String OTHER_LETTER = "\u182E\u1823\u1829\u182F\u180B\u1823";

    private static final String[] WORDS = {PLAIN, FVS1_MID, FVS2_MID, FVS3_MID, FVS1_FINAL, FVS2_FINAL,
            TWO_WORDS, OTHER_LETTER};

    @Test
    void mappedGlyphsKeepFvsInEveryOutput() throws Exception {
        List<WorldPdfs.Text> joined = lines(false);
        assertAllRoutes("mapped joined", WorldPdfs.mapped(joined));
        assertAllRoutes("mapped separate", WorldPdfs.mapped(lines(true)));
    }

    @Test
    void shapedGlyphsKeepFvsInEveryOutput() throws Exception {
        Path font = mongolianFont();
        assumeTrue(font != null, "no Mongolian font installed");
        List<WorldPdfs.Text> shaped = new ArrayList<>();
        String[] shapedWords = {PLAIN, FVS1_MID, FVS2_MID, FVS3_MID, FVS1_FINAL, TWO_WORDS};
        for (int i = 0; i < shapedWords.length; i++) {
            shaped.add(WorldPdfs.Text.line(shapedWords[i], false, 100 + 30 * i));
        }
        for (WorldPdfs.Mode mode : WorldPdfs.Mode.values()) {
            assertAllRoutes("shaped " + mode, WorldPdfs.shaped(font, null, mode, shaped), shapedWords);
        }
    }

    @Test
    void trioPdfExtractsExactly() throws Exception {
        byte[] pdf;
        String expected;
        try (InputStream in = MongolianFvsTest.class.getResourceAsStream("/synth/mongolian-fvs/input.pdf")) {
            assertNotNull(in, "trio input.pdf");
            pdf = in.readAllBytes();
        }
        try (InputStream in = MongolianFvsTest.class.getResourceAsStream("/synth/mongolian-fvs/output.txt")) {
            assertNotNull(in, "trio output.txt");
            expected = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        String text;
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            text = PdfToText.text(doc, PdfToDocx.Options.defaults());
        }
        assertEquals(expected, text);
        assertTrue(text.contains(FVS1_MID) && text.contains(FVS2_MID) && text.contains(FVS3_MID),
                text);
        assertTrue(!text.contains("\t"), "FVS word split by a tab: " + text);
    }

    private static List<WorldPdfs.Text> lines(boolean separate) {
        List<WorldPdfs.Text> out = new ArrayList<>();
        for (int i = 0; i < WORDS.length; i++) {
            WorldPdfs.Text line = WorldPdfs.Text.line(WORDS[i], false, 100 + 30 * i);
            out.add(separate ? line.withMarks() : line);
        }
        return out;
    }

    private static Path mongolianFont() {
        Path font = WorldPdfs.covering(PLAIN, "NotoSansMongolian-Regular.ttf", "Mongolian Baiti.ttf");
        if (font != null) {
            return font;
        }
        Path supplemental = Path.of("/System/Library/Fonts/Supplemental/NotoSansMongolian-Regular.ttf");
        return Files.isRegularFile(supplemental) ? supplemental : null;
    }

    private static void assertAllRoutes(String label, byte[] pdf) throws Exception {
        assertAllRoutes(label, pdf, WORDS);
    }

    private static void assertAllRoutes(String label, byte[] pdf, String[] words) throws Exception {
        String text;
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            text = PdfToText.text(doc, PdfToDocx.Options.defaults());
        }
        for (String word : words) {
            assertTrue(text.contains(word), label + " TXT missing " + codes(word) + " in: " + text);
        }
        ByteArrayOutputStream docx = new ByteArrayOutputStream();
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            PdfToDocx.convert(doc, docx, PdfToDocx.Options.defaults());
        }
        String document = unzip(docx.toByteArray()).getOrDefault("word/document.xml", "");
        for (String word : words) {
            assertTrue(document.contains(word), label + " DOCX missing " + codes(word));
        }
        ByteArrayOutputStream epub = new ByteArrayOutputStream();
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            PdfToEpub.convert(doc, epub, PdfToDocx.Options.defaults());
        }
        String xhtml = unzip(epub.toByteArray()).values().stream()
                .reduce("", (a, b) -> a + b);
        for (String word : words) {
            assertTrue(xhtml.contains(word), label + " EPUB missing " + codes(word));
        }
    }

    private static String codes(String word) {
        StringBuilder sb = new StringBuilder();
        word.codePoints().forEach(cp -> sb.append(String.format("U+%04X ", cp)));
        return sb.toString().strip();
    }

    static Map<String, String> unzip(byte[] bytes) throws IOException {
        Map<String, String> out = new LinkedHashMap<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(bytes))) {
            for (ZipEntry e; (e = zip.getNextEntry()) != null; ) {
                out.put(e.getName(), new String(zip.readAllBytes(), StandardCharsets.UTF_8));
            }
        }
        return out;
    }
}

package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.junit.jupiter.api.Test;

import stirling.software.officeconvert.WorldPdfs.Text;

/** Mongolian/Tibetan/Indic shaping clusters drawn as separate glyphs (the hard case for extract). */
class ShapingClustersTest {

    // Logical (reading-order) lines the synth PDF must yield.
    private static final List<String> EXPECTED =
            List.of(
                    "\u0915\u094D\u0937\u093F", // क्षि : pre-base i-sign + conjunct
                    "\u0930\u094D\u0915", // र्क : reph first
                    "\u0915\u093E \u0915\u0940", // का की : spacing vowel signs
                    "\u0915\u093C\u0902", // क़ं : nukta + anusvara
                    "\u0F40\u0F90\u0F72", // ཀྐི : subjoined stack + vowel
                    "\u0F40\u0F84\u0F40", // ཀ྄ཀ : halanta stack
                    "\u0F40\u0F71 \u0F40\u0F7C", // ཀཱ ཀོ
                    "\u0F60\u0F42\u0FB2\u0F7C\u0F0B\u0F56", // འགྲོ་བ
                    "\u182E\u1829\u1820\u182C\u1823\u1821\u182C", // ᠮᠣᠩᠭᠣᠯ
                    "\u182E\u180B\u1822\u180C\u1820", // Mongolian FVS selectors
                    "\u182E\u180E\u1820"); // Mongolian vowel separator

    private static List<Text> lines() {
        List<Text> texts = new ArrayList<>();
        float y = 100;
        // Visual glyph order, as a producer that draws one glyph per code point emits it.
        for (List<String> visual : visuals()) {
            texts.add(Text.glyphs(visual, false, y));
            y += 30;
        }
        return texts;
    }

    private static List<List<String>> visuals() {
        return List.of(
                List.of("\u093F", "\u0915", "\u094D", "\u0937"),
                List.of("\u0930", "\u094D", "\u0915"),
                List.of("\u0915", "\u093E", " ", "\u0915", "\u0940"),
                List.of("\u0915", "\u093C", "\u0902"),
                List.of("\u0F40", "\u0F90", "\u0F72"),
                List.of("\u0F40", "\u0F84", "\u0F40"),
                List.of("\u0F40", "\u0F71", " ", "\u0F40", "\u0F7C"),
                List.of("\u0F60", "\u0F42", "\u0FB2", "\u0F7C", "\u0F0B", "\u0F56"),
                List.of("\u182E", "\u1829", "\u1820", "\u182C", "\u1823", "\u1821", "\u182C"),
                List.of("\u182E", "\u180B", "\u1822", "\u180C", "\u1820"),
                List.of("\u182E", "\u180E", "\u1820"));
    }

    @Test
    void separateGlyphClustersExtractInLogicalOrder() throws Exception {
        byte[] pdf = WorldPdfs.mapped(lines());
        Path dump = Path.of("build/fd531-shaping-clusters-input.pdf");
        Files.createDirectories(dump.getParent());
        Files.write(dump, pdf);
        assertEquals(EXPECTED, linesOf(text(pdf)).stream().map(ShapingClustersTest::nfc).toList());
        String body = parts(convert(pdf, OfficeConvert.Format.DOCX)).get("word/document.xml");
        for (String line : EXPECTED) {
            assertTrue(body.contains(nfc(line)), "DOCX body missing " + nfc(line) + " in " + body);
        }
    }

    @Test
    void synthTrioExtractsToItsExpectedText() throws Exception {
        byte[] pdf;
        try (InputStream in = getClass().getResourceAsStream("/synth/shaping-clusters/input.pdf")) {
            assertNotNull(in, "synth trio input.pdf");
            pdf = in.readAllBytes();
        }
        List<String> want;
        try (InputStream in = getClass().getResourceAsStream("/synth/shaping-clusters/output.txt")) {
            assertNotNull(in, "synth trio output.txt");
            want = new String(in.readAllBytes(), StandardCharsets.UTF_8).lines().map(String::strip).filter(s -> !s.isEmpty())
                    .map(ShapingClustersTest::nfc).toList();
        }
        assertEquals(want, linesOf(text(pdf)).stream().map(ShapingClustersTest::nfc).toList());
    }

    private static String nfc(String s) {
        return Normalizer.normalize(s, Normalizer.Form.NFC);
    }

    private static List<String> linesOf(String text) {
        return text.lines().map(String::strip).filter(l -> !l.isEmpty()).toList();
    }

    private static String text(byte[] pdf) throws Exception {
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            return PdfToText.text(doc, PdfToDocx.Options.defaults());
        }
    }

    private static byte[] convert(byte[] pdf, OfficeConvert.Format format) throws Exception {
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            OfficeConvert.convert(doc, out, format, OfficeConvert.Settings.defaults());
            return out.toByteArray();
        }
    }

    private static Map<String, String> parts(byte[] zip) throws Exception {
        Map<String, String> parts = new HashMap<>();
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(zip))) {
            for (ZipEntry e = in.getNextEntry(); e != null; e = in.getNextEntry()) {
                parts.put(e.getName(), new String(in.readAllBytes(), StandardCharsets.UTF_8));
            }
        }
        return parts;
    }
}

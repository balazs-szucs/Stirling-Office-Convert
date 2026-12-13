package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.junit.jupiter.api.Test;

import stirling.software.officeconvert.WorldPdfs.Text;

class HangulNormExtractionTest {

    private static final String NFC = "\uC11C\uC6B8 \uD55C\uAD6D \uD55C\uAE00";

    private static String nfd(String s) {
        return Normalizer.normalize(s, Normalizer.Form.NFD);
    }

    private static String text(byte[] pdf) throws Exception {
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            return PdfToText.text(doc, PdfToDocx.Options.defaults());
        }
    }

    private static byte[] convert(byte[] pdf, OfficeConvert.Format format) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            OfficeConvert.convert(doc, out, format, OfficeConvert.Settings.defaults());
        }
        return out.toByteArray();
    }

    private static Map<String, String> parts(byte[] zip) throws Exception {
        Map<String, String> map = new LinkedHashMap<>();
        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(zip))) {
            for (ZipEntry e = zis.getNextEntry(); e != null; e = zis.getNextEntry()) {
                map.put(e.getName(), new String(zis.readAllBytes(), StandardCharsets.UTF_8));
            }
        }
        return map;
    }

    private static List<String> lines(String t) {
        return t.lines().map(String::trim).filter(l -> !l.isEmpty()).toList();
    }

    @Test
    void nfdJamoExtractAsSyllablesInTextDocxAndEpub() throws Exception {
        String mixed = "\uC11C" + nfd("\uC6B8");
        List<Text> texts = new ArrayList<>();
        texts.add(Text.line(NFC, false, 100).at(72, 12, 468));
        texts.add(Text.line(nfd(NFC), false, 140).at(72, 12, 468));
        texts.add(Text.line(mixed, false, 180).at(72, 12, 468));
        texts.add(Text.line("\uAC00\u11A8", false, 220).at(72, 12, 468));
        texts.add(Text.line("\u1100 \u1161\u11AB \u1100\u1161", false, 260).at(72, 12, 468));
        byte[] pdf = WorldPdfs.mapped(texts);

        assertEquals(List.of(NFC, NFC, "\uC11C\uC6B8", "\uAC01", "\u1100 \u1161\u11AB \uAC00"), lines(text(pdf)));

        String body = parts(convert(pdf, OfficeConvert.Format.DOCX)).get("word/document.xml");
        assertTrue(body.contains(NFC), body);
        assertFalse(body.contains(nfd("\uC11C\uC6B8")), body);

        String xhtml = parts(convert(pdf, OfficeConvert.Format.EPUB)).values().stream()
                .filter(v -> v.contains("</html>"))
                .findFirst()
                .orElseThrow();
        assertTrue(xhtml.contains(NFC), xhtml);
        assertFalse(xhtml.contains(nfd("\uC11C\uC6B8")), xhtml);
    }

    @Test
    void trioRoundTrips() throws Exception {
        Path dir = Path.of("src/test/resources/synth/hangul-norm");
        if (!Files.exists(dir.resolve("input.pdf"))) {
            dir = Path.of("core/src/test/resources/synth/hangul-norm");
        }
        byte[] pdf = Files.readAllBytes(dir.resolve("input.pdf"));
        String expected = Files.readString(dir.resolve("output.txt"), StandardCharsets.UTF_8);
        assertNotNull(expected);
        assertEquals(expected, text(pdf));
    }
}

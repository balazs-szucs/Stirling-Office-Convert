package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.junit.jupiter.api.Test;

import stirling.software.officeconvert.WorldPdfs.Text;

/**
 * CJK compatibility ideographs (U+F900, FAFF) are duplicate encodings of unified
 * ideographs, so extracted DOCX/EPUB/TXT text carries the unified form a reader
 * searches for. Enclosed alphanumerics are distinct characters and stay as drawn.
 */
class CjkCompatTest {

    private static final String COMPAT = "\uF900\uF96F\uFA30";
    private static final String UNIFIED = "\u8C48\u8AAA\u4FAE";
    private static final String ENCLOSED = "\u2460\u2474\u24B6";

    private static byte[] pdf() throws Exception {
        return WorldPdfs.mapped(List.of(
                Text.line("COMPAT " + COMPAT, false, 100),
                Text.line("ENCLOSED " + ENCLOSED, false, 140),
                Text.line("MIX \uFB00\uF900", false, 180)));
    }

    @Test
    void compatIdeographsComeOutUnifiedAndEnclosedStayDrawnInTextDocxAndEpub() throws Exception {
        byte[] pdf = pdf();
        String text;
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            text = PdfToText.text(doc, PdfToDocx.Options.defaults());
        }
        String docx = parts(convert(pdf, OfficeConvert.Format.DOCX)).get("word/document.xml");
        String epub = String.join("", parts(convert(pdf, OfficeConvert.Format.EPUB)).values());
        for (String out : List.of(text, docx, epub)) {
            assertTrue(out.contains(UNIFIED), out);
            assertFalse(out.contains(COMPAT), out);
            assertTrue(out.contains(ENCLOSED), out);
            assertTrue(out.contains("ff\u8C48"), out);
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

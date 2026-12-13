package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
 * Chinese (unspaced script) segmentation across TXT/DOCX/EPUB. WorldPdfs.mapped draws no
 * glyph for a space unit: it only advances the pen, so a space in the mapped text is a gap with no
 * space glyph - the shape produced by PDFs that position each run at an absolute x. Tight Chinese
 * stays one continuous string in every output (no dictionary segmentation, matching MuPDF stext);
 * gap-only boundaries inside Chinese must not become per-character words either.
 */
class ZhSegmentationTest {

    private static final String TIGHT =
            "人人生而自由在尊严和权利上一律平等他们赋有理性和良心";

    @Test
    void tightChineseStaysContinuousInTextDocxAndEpub() throws Exception {
        byte[] pdf = WorldPdfs.mapped(List.of(Text.line(TIGHT, false, 100)));
        assertEquals(List.of(TIGHT), lines(text(pdf)));
        assertTrue(body(pdf).contains(TIGHT), body(pdf));
        assertTrue(book(pdf).contains(TIGHT), book(pdf));
    }

    @Test
    void shortChineseWithGapsBetweenGlyphsStaysGluedInTextDocxAndEpub() throws Exception {
        // A mapped space between every glyph is a 3.3pt gap with no space glyph; six glyphs are
        // too few for the tracking rescue, so this fails if CJK gaps split words.
        byte[] pdf = WorldPdfs.mapped(List.of(Text.line("中 文 文 本 示 例", false, 100)));
        assertEquals(List.of("中文文本示例"), lines(text(pdf)));
        assertTrue(body(pdf).contains("中文文本示例"), body(pdf));
        assertTrue(book(pdf).contains("中文文本示例"), book(pdf));
    }

    @Test
    void chineseChunkGapsStayGluedInTextAndDocx() throws Exception {
        byte[] pdf = WorldPdfs.mapped(
                List.of(Text.line("人生 而自由 在尊严 和权利 上一律 平等", false, 100)));
        String glued = "人生而自由在尊严和权利上一律平等";
        assertEquals(List.of(glued), lines(text(pdf)));
        assertTrue(body(pdf).contains(glued), body(pdf));
        assertTrue(book(pdf).contains(glued), book(pdf));
    }

    @Test
    void tightChineseWithPunctuationStaysContinuous() throws Exception {
        String line = "尊严和权利上一律平等。他们赋有理性和良心。";
        byte[] pdf = WorldPdfs.mapped(List.of(Text.line(line, false, 100)));
        assertEquals(List.of(line), lines(text(pdf)));
        assertTrue(body(pdf).contains(line), body(pdf));
    }

    private static List<String> lines(String text) {
        return text.lines().map(String::strip).filter(l -> !l.isEmpty()).toList();
    }

    private static String text(byte[] pdf) throws Exception {
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            return PdfToText.text(doc, PdfToDocx.Options.defaults());
        }
    }

    private static String body(byte[] pdf) throws Exception {
        return parts(convert(pdf, OfficeConvert.Format.DOCX))
                .getOrDefault("word/document.xml", "").replaceAll("<[^>]+>", "");
    }

    private static String book(byte[] pdf) throws Exception {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> e : parts(convert(pdf, OfficeConvert.Format.EPUB)).entrySet()) {
            if (e.getKey().endsWith(".xhtml")) {
                sb.append(e.getValue().replaceAll("<[^>]+>", "")).append('\n');
            }
        }
        return sb.toString();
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

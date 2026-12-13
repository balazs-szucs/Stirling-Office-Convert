package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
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
 * CJK word segmentation. WorldPdfs.mapped draws no glyph for a space unit: it only advances
 * the pen, so a space in the mapped text is a gap with no space glyph - the shape produced by PDFs
 * that position each run at an absolute x. Gaps in these tests are therefore gap-only boundaries.
 */
class CjkSegmentationTest {

    @Test
    void japaneseChunkGapsStayGluedInTextDocxAndEpub() throws Exception {
        // Font-switch gaps between kanji/kana chunks must not become word spaces.
        String glued = "東京は日本の首都です";
        byte[] pdf = WorldPdfs.mapped(List.of(Text.line("東京は 日本の 首都です", false, 100)));
        assertTrue(text(pdf).contains(glued), text(pdf));
        assertTrue(body(pdf, OfficeConvert.Format.DOCX).contains(glued), body(pdf, OfficeConvert.Format.DOCX));
        assertTrue(book(pdf).contains(glued), book(pdf));
    }

    @Test
    void shortChineseWithGapsBetweenGlyphsStaysGlued() throws Exception {
        // A mapped space between every glyph is a 3.3pt gap; six glyphs are too few for the
        // tracking rescue, so this fails if CJK gaps split words.
        byte[] pdf = WorldPdfs.mapped(List.of(Text.line("中 文 文 本 示 例", false, 100)));
        assertEquals(List.of("中文文本示例"), lines(text(pdf)));
        assertTrue(body(pdf, OfficeConvert.Format.DOCX).contains("中文文本示例"));
    }

    @Test
    void gapBeforeHanSplitsTightMixedStaysGlued() throws Exception {
        assertEquals(List.of("hello 世界世界"),
                lines(text(WorldPdfs.mapped(List.of(Text.line("hello 世界世界", false, 100))))));
        assertEquals(List.of("2026 年東京オリンピック"),
                lines(text(WorldPdfs.mapped(List.of(Text.line("2026 年東京オリンピック", false, 100))))));
        assertEquals(List.of("hello世界world"), lines(text(WorldPdfs.mapped(List.of(Text.line("hello世界world", false, 100))))));
    }

    @Test
    void koreanSpacedWordsStillSplit() throws Exception {
        String line = "모든 인간은 자유롭다";
        assertEquals(List.of(line), lines(text(WorldPdfs.mapped(List.of(Text.line(line, false, 100))))));
    }

    @Test
    void synthTrioMatchesExpectedTextInAllOutputs() throws Exception {
        byte[] pdf;
        String expected;
        try (InputStream in = getClass().getResourceAsStream("/synth/cjk-segment/input.pdf")) {
            assertTrue(in != null, "synth input.pdf on the test classpath");
            pdf = in.readAllBytes();
        }
        try (InputStream in = getClass().getResourceAsStream("/synth/cjk-segment/output.txt")) {
            assertTrue(in != null, "synth output.txt on the test classpath");
            expected = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        List<String> want = expected.lines().map(String::strip).filter(l -> !l.isEmpty()).toList();
        assertEquals(want, lines(text(pdf)));
        String docx = body(pdf, OfficeConvert.Format.DOCX);
        String epub = book(pdf);
        for (String line : want) {
            assertTrue(docx.contains(line), "docx missing: " + line);
            assertTrue(epub.contains(line), "epub missing: " + line);
        }
    }

    private static List<String> lines(String text) {
        return text.lines().map(String::strip).filter(l -> !l.isEmpty()).toList();
    }

    private static String text(byte[] pdf) throws Exception {
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            return PdfToText.text(doc, PdfToDocx.Options.defaults());
        }
    }

    private static String body(byte[] pdf, OfficeConvert.Format format) throws Exception {
        return parts(convert(pdf, format)).getOrDefault("word/document.xml", "").replaceAll("<[^>]+>", "");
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

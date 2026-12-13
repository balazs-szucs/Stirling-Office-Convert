package stirling.software.officeconvert.topdf.html;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.topdf.OfficeToPdf;
import stirling.software.officeconvert.topdf.font.FontSet;
import stirling.software.officeconvert.topdf.testing.PostScriptFonts;

/**
 * The HTML path (HTML laid out to a DOCX package, then rendered) takes the same per-codepoint
 * fallback as DOCX: a traditional-only character under a JhengHei font stack must not draw from
 * the SC trap face, and a simplified-only one must not draw from the TC trap face.
 */
class HtmlSctcFallbackTest {

    @TempDir
    Path dir;

    private static int[] latin() {
        List<Integer> cps = new ArrayList<>();
        cps.add((int) ' ');
        for (char c = 'A'; c <= 'Z'; c++) {
            cps.add((int) c);
        }
        cps.add(0x4E00);
        return cps.stream().mapToInt(Integer::intValue).toArray();
    }

    private static int[] plus(int... extra) {
        int[] base = latin();
        int[] out = new int[base.length + extra.length];
        System.arraycopy(base, 0, out, 0, base.length);
        System.arraycopy(extra, 0, out, base.length, extra.length);
        return out;
    }

    private static String fontOf(List<TextPosition> pos, String unicode, int occurrence) {
        int seen = 0;
        for (TextPosition p : pos) {
            if (unicode.equals(p.getUnicode())) {
                if (seen == occurrence) {
                    return p.getFont().getName();
                }
                seen++;
            }
        }
        return null;
    }

    @Test
    void mixedScTcHtmlKeepsEachCharacterInItsOwnVariant() throws Exception {
        Path fonts = Files.createDirectories(dir.resolve("fonts"));
        int[] all = plus(0x9AD4, 0x8FD9, 0x4F53);
        Files.write(fonts.resolve("JhengHei.otf"), PostScriptFonts.font("Microsoft JhengHei", 400, false, latin()));
        Files.write(fonts.resolve("YaHei.otf"), PostScriptFonts.font("Microsoft YaHei", 400, false, latin()));
        Files.write(fonts.resolve("NotoSansSC.otf"), PostScriptFonts.font("Noto Sans SC", 400, false, all));
        Files.write(fonts.resolve("NotoSansTC.otf"), PostScriptFonts.font("Noto Sans TC", 400, false, all));
        String html = "<html lang=\"zh-TW\"><body>"
                + "<p style=\"font-family:'Microsoft JhengHei'\">A\u9AD4\u8FD9</p>"
                + "<p style=\"font-family:'Microsoft YaHei'\">A\u4F53\u9AD4</p>"
                + "</body></html>";
        Path in = Files.writeString(dir.resolve("sctc.html"), html, StandardCharsets.UTF_8);
        Path out = dir.resolve("sctc.pdf");
        OfficeToPdf.Options options = OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2))
                .fonts(FontSet.builder().directories(List.of(fonts)).systemFonts(false).build());
        OfficeToPdf.convert(in, out, options);
        List<TextPosition> pos = new ArrayList<>();
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            new PDFTextStripper() {
                @Override
                protected void processTextPosition(TextPosition p) {
                    pos.add(p);
                }
            }.getText(doc);
        }
        StringBuilder text = new StringBuilder();
        for (TextPosition p : pos) {
            text.append(p.getUnicode());
        }
        assertTrue(text.toString().contains("A\u9AD4\u8FD9"), "TC line text preserved: " + text);
        assertTrue(text.toString().contains("A\u4F53\u9AD4"), "SC line text preserved: " + text);
        assertTrue(fontOf(pos, "\u9AD4", 0).contains("NotoSansTC"),
                "U+9AD4 under JhengHei drew " + fontOf(pos, "\u9AD4", 0));
        assertTrue(fontOf(pos, "\u8FD9", 0).contains("NotoSansSC"),
                "U+8FD9 under JhengHei drew " + fontOf(pos, "\u8FD9", 0));
        assertTrue(fontOf(pos, "\u4F53", 0).contains("NotoSansSC"),
                "U+4F53 under YaHei drew " + fontOf(pos, "\u4F53", 0));
        assertTrue(fontOf(pos, "\u9AD4", 1).contains("NotoSansTC"),
                "U+9AD4 under YaHei drew " + fontOf(pos, "\u9AD4", 1));
    }
}

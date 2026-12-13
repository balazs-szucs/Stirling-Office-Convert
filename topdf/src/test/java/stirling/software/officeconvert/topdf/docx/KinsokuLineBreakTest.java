package stirling.software.officeconvert.topdf.docx;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.topdf.OfficeToPdf;

/**
 * Kinsoku shori: closing punctuation, small kana, the prolonged sound mark and their kin may not
 * start a line, and opening punctuation may not end one. The prohibited-initial set mirrors the
 * strict Japanese tailoring probed against Chrome (line-break:strict) and LibreOffice at narrow
 * widths; characters both oracles allow at a line start (U+FE51, U+FF66, U+3031) stay breakable.
 */
class KinsokuLineBreakTest {

    @TempDir
    Path dir;

    // Must never be the first character of a wrapped line.
    private static final String NO_LINE_START = "、。！？：；）」』】〛〕〗〉》｝］・ーっゃゅょゎァィゥェォヵヶ"
            + "｡､｣ｰｧｨｩｪｫｬｭｮｯ･ﾞﾟㇰㇿ﹐﹒‥›";

    // Must never be the last character of a wrapped line.
    private static final String NO_LINE_END = "「『【〚〔〖〘〈《（［｛｟｢‹«";

    private record Placed(String text, int page, float x, float y) {}

    private static boolean breakBefore(String text, int index) {
        return Breaks.compute(text)[index];
    }

    private static void assertNoBreakBefore(String pair) {
        assertFalse(breakBefore(pair, 1), () -> "break before " + pair.charAt(1) + " in " + pair);
    }

    private static void assertBreakAfter(String pair) {
        // Index 1 is the second character of a two-character probe string.
        assertTrue(breakBefore(pair, 1), () -> "no break before " + pair.charAt(1) + " in " + pair);
    }

    @Test
    void closingPunctuationSmallKanaAndProlongedMarkNeverStartALine() {
        String[] pairs = {
            "あ。", "あ、", "あ！", "あ？", "あ：", "あ;", "あ）", "あ」", "あ』", "あ〛", "あ〕", "あ〗",
            "あ〉", "あ》", "あ｝", "あ］", "あ・", "あー", "あっ", "あゃ", "あゅ", "あょ", "あゎ",
            "あァ", "あィ", "あゥ", "あェ", "あォ", "あヵ", "あヶ", "あ｡", "あ､", "あ｣", "あｰ",
            "あｧ", "あｨ", "あｩ", "あｪ", "あｫ", "あｬ", "あｭ", "あｮ", "あｯ", "あ･", "あﾞ", "あﾟ",
            "あㇰ", "あㇿ", "あ﹐", "あ﹒", "あ‥", "あ›",
        };
        for (String pair : pairs) {
            assertNoBreakBefore(pair);
        }
        // Ordinary kana and ideographs still break between characters.
        assertBreakAfter("あい");
        assertBreakAfter("あ漢");
        assertBreakAfter("漢あ");
    }

    @Test
    void openingPunctuationNeverEndsALine() {
        String[] pairs = {"「あ", "『あ", "【あ", "〚あ", "〔あ", "〖あ", "〘あ", "〈あ", "《あ", "（あ", "［あ",
            "｛あ", "｟あ", "｢あ", "‹あ", "«あ"};
        for (String pair : pairs) {
            assertNoBreakBefore(pair);
        }
    }

    @Test
    void oraclesAllowAHalfSpaceBeforeNonStartersButNotAnIdeographicSpace() {
        // UAX #14 LB18 (break after spaces) precedes the non-starter rule, and both Chrome and
        // LibreOffice wrap after an ASCII space before 。, っ or ー. An ideographic space is an
        // ideograph, not SP: no break before a non-starter follows it.
        assertFalse(Breaks.compute("あ　。")[2]);
        assertFalse(Breaks.compute("あ　っ")[2]);
        assertFalse(Breaks.compute("あ　ー")[2]);
        assertTrue(Breaks.compute("あ　い")[2]);
        assertTrue(Breaks.compute("あ い")[2]);
    }

    @Test
    void charactersBothOraclesAllowAtAStartStayBreakable() {
        assertBreakAfter("あ﹑"); // U+FE51 small ideographic comma
        assertBreakAfter("あｦ"); // U+FF66 halfwidth wo
        assertBreakAfter("あ〱"); // U+3031 vertical iteration mark
        assertBreakAfter("あ·"); // U+00B7 middle dot
    }

    private static List<String> linesOf(Path pdf) throws IOException {
        List<Placed> placed = new ArrayList<>();
        try (PDDocument doc = Loader.loadPDF(Files.readAllBytes(pdf))) {
            PDFTextStripper stripper = new PDFTextStripper() {
                @Override
                protected void writeString(String text, List<TextPosition> positions) {
                    for (TextPosition p : positions) {
                        // Keep U+3000: an ideographic space at a line start is not a non-starter,
                        // and dropping it would make the following 。 look like the line start.
                        if (!p.getUnicode().isBlank() || p.getUnicode().contains("\u3000")) {
                            placed.add(new Placed(p.getUnicode(), getCurrentPageNo(), p.getXDirAdj(),
                                    p.getYDirAdj()));
                        }
                    }
                }
            };
            stripper.setSortByPosition(true);
            stripper.getText(doc);
        }
        placed.sort(Comparator.comparingInt(Placed::page).thenComparing(Placed::y).thenComparing(Placed::x));
        List<String> lines = new ArrayList<>();
        float lineY = Float.NaN;
        int page = -1;
        StringBuilder current = new StringBuilder();
        for (Placed p : placed) {
            if (p.page() != page || Math.abs(p.y() - lineY) > 3) {
                if (!current.isEmpty()) {
                    lines.add(current.toString());
                }
                current.setLength(0);
                page = p.page();
                lineY = p.y();
            }
            current.append(p.text());
        }
        if (!current.isEmpty()) {
            lines.add(current.toString());
        }
        return lines;
    }

    private static void assertKinsokuLines(List<String> lines) {
        String all = String.join("", lines);
        assumeTrue(all.contains("あ") && lines.size() > 2, () -> "CJK glyphs missing: " + lines);
        for (String line : lines) {
            assertFalse(NO_LINE_START.indexOf(line.charAt(0)) >= 0,
                    () -> "line starts with a non-starter: " + line + " in " + lines);
            assertFalse(NO_LINE_END.indexOf(line.charAt(line.length() - 1)) >= 0,
                    () -> "line ends with opening punctuation: " + line + " in " + lines);
        }
    }

    @Test
    void htmlParagraphsAtNarrowWidthsKeepNonStartersOffLineStarts() throws IOException {
        Path in = dir.resolve("kinsoku.html");
        try (InputStream resource = getClass().getResourceAsStream("/synth/kinsoku/input.html")) {
            assumeTrue(resource != null, "synth/kinsoku/input.html missing");
            Files.copy(resource, in);
        }
        Path out = dir.resolve("kinsoku.pdf");
        OfficeToPdf.convert(in, out, OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        List<String> lines = linesOf(out);
        assertKinsokuLines(lines);
        // The unbreakable pair overflows a 30px line whole instead of stranding 。 or っ.
        assertTrue(lines.contains("あ。"), () -> "no overflowing あ。 line: " + lines);
        assertTrue(lines.contains("あっ"), () -> "no overflowing あっ line: " + lines);
        assertTrue(lines.contains("「あ"), () -> "no overflowing 「あ line: " + lines);
    }

    @Test
    void committedSynthOutputKeepsNonStartersOffLineStarts() throws IOException {
        Path out = dir.resolve("output.pdf");
        try (InputStream resource = getClass().getResourceAsStream("/synth/kinsoku/output.pdf")) {
            assumeTrue(resource != null, "synth/kinsoku/output.pdf missing");
            Files.copy(resource, out);
        }
        assertKinsokuLines(linesOf(out));
    }

    @Test
    void docxParagraphsAtNarrowWidthsKeepNonStartersOffLineStarts() throws IOException {
        String section = "<w:sectPr><w:pgSz w:w=\"2880\" w:h=\"15840\"/><w:pgMar w:top=\"720\""
                + " w:right=\"360\" w:bottom=\"720\" w:left=\"360\" w:header=\"360\" w:footer=\"360\"/>"
                + "</w:sectPr>";
        String style = "<w:rPr><w:rFonts w:ascii=\"Hiragino Sans\" w:hAnsi=\"Hiragino Sans\""
                + " w:eastAsia=\"Hiragino Sans\"/><w:sz w:val=\"36\"/></w:rPr>";
        StringBuilder body = new StringBuilder();
        String[] texts = {
            "ああああああ\uFF70あああ", // halfwidth prolonged sound mark
            "ああああああ\uFF6Fあああ", // halfwidth small tu
            "ああああああ\u31F0あああ", // small katakana extension
            "あああああ「ああああ", // opening corner bracket
            "がっこうがっこうがっこう",
        };
        for (String text : texts) {
            body.append("<w:p><w:r>").append(style).append("<w:t xml:space=\"preserve\">").append(text)
                    .append("</w:t></w:r></w:p>");
        }
        DocxDoc.Rendered rendered = DocxDoc.render(dir, "kinsoku-docx",
                new DocxDoc().section(section).body(body.toString()).bytes());
        List<String> lines = linesOf(rendered.pdf());
        assertKinsokuLines(lines);
    }
}

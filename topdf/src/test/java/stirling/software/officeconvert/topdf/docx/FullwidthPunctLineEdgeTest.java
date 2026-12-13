package stirling.software.officeconvert.topdf.docx;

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
 * Full-width punctuation (、。！？：；・ー and their half-width kin ｡､･ｰ) keeps its form and hangs at a
 * justified line edge when only its own width overflows. Forms are never converted to ASCII:
 * full-width stays full-width, half-width stays half-width, ASCII stays ASCII. Kinsoku (which
 * characters may start a line) is the lane; this lane is glyph form, width and line-edge
 * compression.
 */
class FullwidthPunctLineEdgeTest {

    @TempDir
    Path dir;

    // Full-width forms that overflow a 5.5em measure by half an em in the synth: they hang past it.
    private static final String HANGING_FULLWIDTH = "、。！？：；・ー，．";

    private static final String HANGING_HALFWIDTH = "｡､･ｰ";

    private record Placed(String text, int page, float x, float y, float w) {}

    private record LineText(String text, float x0, float right) {}

    private static List<LineText> linesOf(Path pdf) throws IOException {
        List<Placed> placed = new ArrayList<>();
        try (PDDocument doc = Loader.loadPDF(Files.readAllBytes(pdf))) {
            PDFTextStripper stripper = new PDFTextStripper() {
                @Override
                protected void writeString(String text, List<TextPosition> positions) {
                    for (TextPosition p : positions) {
                        if (!p.getUnicode().isBlank() || p.getUnicode().contains("\u3000")) {
                            placed.add(new Placed(p.getUnicode(), getCurrentPageNo(), p.getXDirAdj(),
                                    p.getYDirAdj(), p.getWidthDirAdj()));
                        }
                    }
                }
            };
            stripper.setSortByPosition(true);
            stripper.getText(doc);
        }
        placed.sort(Comparator.comparingInt(Placed::page).thenComparing(Placed::y).thenComparing(Placed::x));
        List<LineText> lines = new ArrayList<>();
        int page = -1;
        float lineY = Float.NaN;
        float x0 = 0;
        float right = 0;
        StringBuilder current = new StringBuilder();
        for (Placed p : placed) {
            if (p.page() != page || Math.abs(p.y() - lineY) > 3) {
                if (!current.isEmpty()) {
                    lines.add(new LineText(current.toString(), x0, right));
                }
                current.setLength(0);
                page = p.page();
                lineY = p.y();
                x0 = p.x();
                right = 0;
            }
            current.append(p.text());
            right = Math.max(right, p.x() + p.w());
        }
        if (!current.isEmpty()) {
            lines.add(new LineText(current.toString(), x0, right));
        }
        return lines;
    }

    private static void assertHanging(List<LineText> lines, String puncts, float minWidth) {
        String all = lines.stream().map(LineText::text).reduce("", String::concat);
        assumeTrue(all.contains("あ"), () -> "CJK glyphs missing: " + lines);
        for (int i = 0; i < puncts.length(); i++) {
            char p = puncts.charAt(i);
            String want = "あああああ" + p;
            boolean found = lines.stream().anyMatch(l -> l.text().equals(want) && l.right() - l.x0() >= minWidth);
            assertTrue(found, () -> "no hanging line for " + p + " (" + want + "): " + lines);
        }
    }

    private static void assertPreserved(List<LineText> lines) {
        String all = lines.stream().map(LineText::text).reduce("", String::concat);
        assumeTrue(all.contains("あ"), () -> "CJK glyphs missing: " + lines);
        String[] forms = {
            "あいうえお、かきくけこ。さしすせそ！たちつてと？なにぬねの：はひふへほ；まみむめも・やゆよらーわをん",
            "ｱｲｳｴｵ､ｶｷｸｹｺ｡ｻｼｽｾｿ･ﾀﾁﾂﾃﾄｰﾅﾆﾇﾈﾉ",
            "ABC、DEF。GHI！JKL？MNO：PQR；STU・VWXーYZ，．",
            "ABC,DEF.GHI!JKL?MNO:PQR;STU・VWXーYZ,.",
            "時刻は１２：３４；合計は３，４５０円です！本当ですか？はい・いいえー、わかりました。",
        };
        for (String form : forms) {
            assertTrue(all.contains(form), () -> "form not preserved: " + form + " in " + all);
        }
    }

    @Test
    void htmlFullwidthPunctuationHangsAtTheMeasureAndKeepsItsForm() throws IOException {
        Path in = dir.resolve("fullwidth-punct.html");
        try (InputStream resource = getClass().getResourceAsStream("/synth/fullwidth-punct/input.html")) {
            assumeTrue(resource != null, "synth/fullwidth-punct/input.html missing");
            Files.copy(resource, in);
        }
        Path out = dir.resolve("fullwidth-punct.pdf");
        OfficeToPdf.convert(in, out, OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        List<LineText> lines = linesOf(out);
        // 110px measure = 5.5em at 20px; a hanging full-width line is 6em wide (90pt at 15pt font).
        assertHanging(lines, HANGING_FULLWIDTH, 85f);
        assertHanging(lines, HANGING_HALFWIDTH, 80f);
        assertPreserved(lines);
    }

    @Test
    void committedSynthOutputHangsFullwidthPunctuation() throws IOException {
        Path out = dir.resolve("output.pdf");
        try (InputStream resource = getClass().getResourceAsStream("/synth/fullwidth-punct/output.pdf")) {
            assumeTrue(resource != null, "synth/fullwidth-punct/output.pdf missing");
            Files.copy(resource, out);
        }
        List<LineText> lines = linesOf(out);
        assertHanging(lines, HANGING_FULLWIDTH, 85f);
        assertPreserved(lines);
    }

    @Test
    void docxJustifiedFullwidthPunctuationHangsAtTheMeasure() throws IOException {
        String section = "<w:sectPr><w:pgSz w:w=\"2880\" w:h=\"15840\"/><w:pgMar w:top=\"720\""
                + " w:right=\"360\" w:bottom=\"720\" w:left=\"360\" w:header=\"360\" w:footer=\"360\"/></w:sectPr>";
        String style = "<w:rPr><w:rFonts w:ascii=\"Hiragino Sans\" w:hAnsi=\"Hiragino Sans\""
                + " w:eastAsia=\"Hiragino Sans\"/><w:sz w:val=\"36\"/></w:rPr>";
        String ppr = "<w:pPr><w:jc w:val=\"both\"/><w:spacing w:after=\"240\"/></w:pPr>";
        StringBuilder body = new StringBuilder();
        // 6em measure (108pt at 18pt): six kana fill it, the sixth kana plus punctuation
        // overflows by exactly the punctuation width, so a hanging form stays on the line.
        for (int i = 0; i < HANGING_FULLWIDTH.length(); i++) {
            String text = "ああああああ" + HANGING_FULLWIDTH.charAt(i) + "ああああああああああああ";
            body.append("<w:p>").append(ppr).append("<w:r>").append(style)
                    .append("<w:t xml:space=\"preserve\">").append(text).append("</w:t></w:r></w:p>");
        }
        body.append("<w:p>").append(ppr).append("<w:r>").append(style)
                .append("<w:t xml:space=\"preserve\">あいうえお、かきくけこ。さしすせそ！たちつてと？</w:t></w:r></w:p>");
        DocxDoc.Rendered rendered = DocxDoc.render(dir, "fullwidth-docx",
                new DocxDoc().section(section).body(body.toString()).bytes());
        List<LineText> lines = linesOf(rendered.pdf());
        String all = lines.stream().map(LineText::text).reduce("", String::concat);
        assumeTrue(all.contains("あ"), () -> "CJK glyphs missing: " + lines);
        for (int i = 0; i < HANGING_FULLWIDTH.length(); i++) {
            char p = HANGING_FULLWIDTH.charAt(i);
            String want = "ああああああ" + p;
            boolean found = lines.stream().anyMatch(l -> l.text().equals(want) && l.right() - l.x0() >= 106f);
            assertTrue(found, () -> "no hanging DOCX line for " + p + ": " + lines);
        }
        assertTrue(all.contains("あいうえお、かきくけこ。さしすせそ！たちつてと？"),
                () -> "DOCX form not preserved: " + all);
    }
}

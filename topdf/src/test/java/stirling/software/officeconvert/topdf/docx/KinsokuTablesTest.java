package stirling.software.officeconvert.topdf.docx;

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
 * Kinsoku table completeness: the JIS X 4051 character classes omitted (strict-only
 * Japanese non-starters, hyphen class, dividing punctuation, closing double prime, combining
 * kana voiced marks, inseparable lower half, and the small/vertical presentation forms), probed
 * against Chrome line-break strict/normal/loose. Characters Chrome allows at a line head under
 * every mode (U+FF5E, U+2014, U+3033, U+FE30) stay breakable.
 */
class KinsokuTablesTest {

    @TempDir
    Path dir;

    // JIS X 4051 additions: must never start a line, and must never end one for the openings.
    private static final int[] ADDED_NON_STARTERS = {0x3095, 0x3096, 0x303B, 0x301E, 0x203C, 0x2047, 0x2048, 0x2049, 0xFE54, 0xFE55, 0xFE56, 0xFE57, 0xFE5A, 0xFE5C, 0xFE5E, 0xFE10, 0xFE11, 0xFE12, 0xFE13, 0xFE14, 0xFE15, 0xFE16, 0xFE18, 0xFE19, 0xFE36, 0xFE38, 0xFE3A, 0xFE3C, 0xFE3E, 0xFE40, 0xFE42, 0xFE44, 0xFE48, 0x2010, 0x2013, 0x30A0, 0x301C, 0x3035, 0x3099, 0x309A};
    private static final int[] ADDED_OPENINGS = {0xFE17, 0xFE35, 0xFE37, 0xFE39, 0xFE3B, 0xFE3D, 0xFE3F, 0xFE41, 0xFE43, 0xFE47, 0xFE59, 0xFE5B, 0xFE5D};

    private static final String NO_LINE_START = "、。！？：；）」』】〛〕〗〉》｝］・ーっゃゅょゎァィゥェォヵヶ"
            + "｡､｣ｰｧｨｩｪｫｬｭｮｯ･ﾞﾟㇰㇿ﹐﹒‥›ゕゖ〻〞‼⁇⁈⁉﹔﹕﹖﹗﹚﹜﹞︐︑︒︓︔︕︖︘︙︶︸︺︼︾﹀﹂﹄﹈‐–゠〜〵";
    private static final String NO_LINE_END = "「『【〚〔〖〘〈《（［｛｟｢‹«︗︵︷︹︻︽︿﹁﹃﹇﹙﹛﹝";

    private record Placed(String text, int page, float x, float y) {}

    @Test
    void addedNonStartersNeverStartALine() {
        for (int cp : ADDED_NON_STARTERS) {
            String pair = "\u3042" + Character.toString(cp);
            assertFalse(Breaks.compute(pair)[1], () -> "break before U+" + Integer.toHexString(cp));
        }
        assertTrue(Breaks.compute("\u3042\u3044")[1]);
    }

    @Test
    void addedOpeningsNeverEndALine() {
        for (int cp : ADDED_OPENINGS) {
            String pair = Character.toString(cp) + "\u3042";
            assertFalse(Breaks.compute(pair)[1], () -> "break after U+" + Integer.toHexString(cp));
        }
    }

    @Test
    void chromeAllowsTheseAtAHeadSoTheyStayBreakable() {
        // U+FF5E fullwidth tilde, U+2014 em dash, U+3033 vertical repeat upper half and
        // U+FE30 vertical two-dot leader were all allowed at a line head by Chrome strict,
        // normal and loose, so none of them joins the non-starter table.
        assertTrue(Breaks.compute("\u3042\uFF5E")[1]);
        assertTrue(Breaks.compute("\u3042\u2014")[1]);
        assertTrue(Breaks.compute("\u3042\u3033")[1]);
        assertTrue(Breaks.compute("\u3042\uFE30")[1]);
    }

    private static List<String> linesOf(Path pdf) throws IOException {
        List<Placed> placed = new ArrayList<>();
        try (PDDocument doc = Loader.loadPDF(Files.readAllBytes(pdf))) {
            PDFTextStripper stripper = new PDFTextStripper() {
                @Override
                protected void writeString(String text, List<TextPosition> positions) {
                    for (TextPosition p : positions) {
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
        assumeTrue(all.contains("\u3042") && lines.size() > 2, () -> "CJK glyphs missing: " + lines);
        for (String line : lines) {
            assertFalse(NO_LINE_START.indexOf(line.charAt(0)) >= 0,
                    () -> "line starts with a non-starter: " + line + " in " + lines);
            assertFalse(NO_LINE_END.indexOf(line.charAt(line.length() - 1)) >= 0,
                    () -> "line ends with opening punctuation: " + line + " in " + lines);
        }
    }

    @Test
    void htmlParagraphsAtNarrowWidthsKeepAddedNonStartersOffLineStarts() throws IOException {
        Path in = dir.resolve("kinsoku-tables.html");
        try (InputStream resource = getClass().getResourceAsStream("/synth/kinsoku-tables/input.html")) {
            assumeTrue(resource != null, "synth/kinsoku-tables/input.html missing");
            Files.copy(resource, in);
        }
        Path out = dir.resolve("kinsoku-tables.pdf");
        OfficeToPdf.convert(in, out, OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        List<String> lines = linesOf(out);
        assertKinsokuLines(lines);
        assertTrue(lines.contains("\u3042\u3095"), () -> "no overflowing \u3042\u3095 line: " + lines);
        assertTrue(lines.contains("\u3042\u301C"), () -> "no overflowing \u3042\u301C line: " + lines);
        assertTrue(lines.contains("\uFE41\u3042"), () -> "no overflowing \uFE41\u3042 line: " + lines);
    }

    @Test
    void committedSynthOutputKeepsAddedNonStartersOffLineStarts() throws IOException {
        Path out = dir.resolve("output.pdf");
        try (InputStream resource = getClass().getResourceAsStream("/synth/kinsoku-tables/output.pdf")) {
            assumeTrue(resource != null, "synth/kinsoku-tables/output.pdf missing");
            Files.copy(resource, out);
        }
        assertKinsokuLines(linesOf(out));
    }
}

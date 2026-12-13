package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;

import stirling.software.officeconvert.WorldPdfs.Text;

// (C31+C33): PDF text extraction must return logical order, not the
// visual order glyphs are drawn in, for right-to-left runs; and two-column pages
// must read column-major (all of the first column, then the second), not
// row-interleaved, where a clear gutter makes the columns confident.
class RtlLogicalOrderTest {

    private static final String ARABIC_1 = "\u0645\u0631\u062D\u0628\u0627 \u0628\u0627\u0644\u0639\u0627\u0644\u0645\u060C \u0647\u0630\u0627 \u0646\u0635 \u062A\u062C\u0631\u064A\u0628\u064A";
    private static final String ARABIC_2 = "\u0645\u062B\u0627\u0644 \u0631\u0642\u0645 123 \u0648\u0647\u0630\u0627 \u0645\u062B\u0627\u0644 \u0622\u062E\u0631 \u0644\u0644\u0646\u0635";
    private static final String ARABIC_SHORT = "\u0646\u0635 \u0642\u0635\u064A\u0631";

    private static final String[] LEFT_SHORT = {
        "\u0645\u0631\u062D\u0628\u0627 \u0628\u0627\u0644\u0639\u0627\u0644\u0645",
        "\u0647\u0630\u0627 \u0646\u0635 \u062A\u062C\u0631\u064A\u0628\u064A",
        "\u0645\u062B\u0627\u0644 \u0622\u062E\u0631 \u0647\u0646\u0627",
        "\u0646\u0635 \u0642\u0635\u064A\u0631 \u062C\u062F\u0627",
        "\u0622\u062E\u0631 \u0633\u0637\u0631 \u0641\u064A \u0627\u0644\u0639\u0645\u0648\u062F"
    };

    private static final String[] RIGHT_SHORT = {
        "\u0633\u0637\u0631 \u0623\u0648\u0644 \u0641\u064A \u0627\u0644\u064A\u0645\u064A\u0646",
        "\u0647\u0630\u0627 \u0633\u0637\u0631 \u062B\u0627\u0646",
        "\u062B\u0627\u0644\u062B \u0647\u0646\u0627 \u0623\u064A\u0636\u0627",
        "\u0631\u0627\u0628\u0639 \u0627\u0644\u0633\u0637\u0648\u0631 \u0647\u0646\u0627",
        "\u062E\u0627\u0645\u0633 \u0648\u0622\u062E\u0631 \u0633\u0637\u0631"
    };

    @Test
    void rtlParagraphLinesComeOutInLogicalOrder() throws Exception {
        // Glyphs are drawn in visual order (see WorldPdfs.visual); extraction must reverse them back.
        byte[] pdf = WorldPdfs.mapped(List.of(Text.line(ARABIC_1, true, 100), Text.line(ARABIC_2, true, 160),
                Text.line(ARABIC_SHORT, true, 220)));
        assertEquals(List.of(ARABIC_1, ARABIC_2, ARABIC_SHORT), lines(text(pdf)));
    }

    @Test
    void rtlMixedLineComesOutInLogicalOrder() throws Exception {
        String mixed = "\u0645\u0631\u062D\u0628\u0627 \u0628\u0627\u0644\u0639\u0627\u0644\u0645\u060C \u0647\u0630\u0627 \u0646\u0635 \u0645\u062B\u0627\u0644 \u0631\u0642\u0645 123 \u0648 Windows 10.";
        byte[] pdf = WorldPdfs.mapped(List.of(Text.line(mixed, true, 100).at(40, 9, 530)));
        assertEquals(List.of(mixed), lines(text(pdf)));
    }

    @Test
    void twoColumnMediumLinesReadColumnMajor() throws Exception {
        List<Text> texts = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            texts.add(Text.line("Left column line " + (i + 1) + " here", false, 100 + 20 * i).at(72, 12, 220));
            texts.add(Text.line("Right column line " + (i + 1) + " now", false, 100 + 20 * i).at(320, 12, 220));
        }
        String text = text(WorldPdfs.mapped(texts));
        int left4 = text.indexOf("Left column line 4");
        int right1 = text.indexOf("Right column line 1");
        assertTrue(left4 > 0 && right1 > left4, text);
        assertTrue(text.indexOf("Left column line 1") < left4 && text.indexOf("Right column line 5") > right1, text);
    }

    @Test
    void rtlTwoColumnShortLinesReadColumnMajorInLogicalOrder() throws Exception {
        String text = text(WorldPdfs.mapped(trioColumns()));
        int at = -1;
        for (String line : LEFT_SHORT) {
            int next = text.indexOf(line);
            assertTrue(next > at, "left column out of order at " + line + " in " + text);
            at = next;
        }
        for (String line : RIGHT_SHORT) {
            int next = text.indexOf(line);
            assertTrue(next > at, "right column out of order at " + line + " in " + text);
            at = next;
        }
    }

    @Test
    void borderlessTableStaysRowMajor() throws Exception {
        // Short cells in two columns on shared rows are a table, not prose columns: rows stay intact.
        String[][] cells = {{"Name", "Score"}, {"Anna", "91"}, {"Ben", "84"}, {"Cleo", "77"}, {"Dan", "69"},
            {"Ema", "88"}};
        List<Text> texts = new ArrayList<>();
        for (int i = 0; i < cells.length; i++) {
            texts.add(Text.line(cells[i][0], false, 100 + 20 * i).at(72, 12, 220));
            texts.add(Text.line(cells[i][1], false, 100 + 20 * i).at(320, 12, 220));
        }
        assertEquals(List.of("Name\tScore", "Anna\t91", "Ben\t84", "Cleo\t77", "Dan\t69", "Ema\t88"),
                lines(text(WorldPdfs.mapped(texts))));
    }

    @Test
    void synthTrioMatchesExpectedText() throws Exception {
        byte[] pdf;
        try (InputStream in = getClass().getResourceAsStream("/synth/rtl-logical/input.pdf")) {
            assertNotNull(in, "synth input.pdf is committed with this test");
            pdf = in.readAllBytes();
        }
        String expected;
        try (InputStream in = getClass().getResourceAsStream("/synth/rtl-logical/output.txt")) {
            assertNotNull(in, "synth output.txt is committed with this test");
            expected = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        try (InputStream in = getClass().getResourceAsStream("/synth/rtl-logical/README.txt")) {
            assertNotNull(in, "synth README.txt is committed with this test");
        }
        assertEquals(lines(expected), lines(text(pdf)));
    }

    // Regenerates the committed synth trio (core/src/test/resources/synth/rtl-logical) when FD441_REGEN=1.
    @Test
    void regenerateSynthFixture() throws Exception {
        assumeTrue("1".equals(System.getenv("FD441_REGEN")));
        Path out = Path.of("src/test/resources/synth/rtl-logical");
        Files.createDirectories(out);
        Path input = out.resolve("input.pdf");
        Files.write(input, trioPdf());
        try (PDDocument doc = Loader.loadPDF(input.toFile())) {
            String text = PdfToText.text(doc, PdfToDocx.Options.defaults());
            Files.writeString(out.resolve("output.txt"), String.join("\n", lines(text)) + "\n", StandardCharsets.UTF_8);
        }
    }

    // The trio PDF has one page per phenomenon: an RTL paragraph, a two-column LTR
    // block, and a two-column RTL block. Separate pages keep each block out of the
    // next block's column band.
    private static byte[] trioPdf() throws Exception {
        List<Text> rtlPara = List.of(Text.line(ARABIC_1, true, 100), Text.line(ARABIC_2, true, 160),
                Text.line(ARABIC_SHORT, true, 220));
        List<Text> ltrColumns = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            ltrColumns.add(Text.line("Left column line " + (i + 1) + " here", false, 100 + 20 * i).at(72, 12, 220));
            ltrColumns.add(Text.line("Right column line " + (i + 1) + " now", false, 100 + 20 * i).at(320, 12, 220));
        }
        return mappedPages(List.of(rtlPara, ltrColumns, trioColumns()));
    }

    // WorldPdfs.mapped for several pages sharing one stand-in font and ToUnicode map
    // (merging single-page PDFs would not reliably carry the map across).
    private static byte[] mappedPages(List<List<Text>> pages) throws Exception {
        PDType1Font font = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
        Map<String, Integer> codes = new HashMap<>();
        Map<Integer, String> uni = new TreeMap<>();
        try (PDDocument doc = new PDDocument()) {
            PDResources res = new PDResources();
            COSName f1 = res.add(font);
            float pageHeight = PDRectangle.LETTER.getHeight();
            for (List<Text> texts : pages) {
                PDPage page = new PDPage(PDRectangle.LETTER);
                doc.addPage(page);
                page.setResources(res);
                StringBuilder cs = new StringBuilder();
                for (Text t : texts) {
                    List<String> units = WorldPdfs.visual(t.text(), t.rtl(), false);
                    float total = 0;
                    for (String u : units) {
                        total += advance(font, codes, u, t.size());
                    }
                    float x = t.rtl() ? t.x() + t.width() - total : t.x();
                    cs.append("BT \n");
                    for (String u : units) {
                        int code = code(codes, u);
                        uni.put(code, u);
                        float w = advance(font, codes, u, t.size());
                        if (u.equals(" ")) {
                            x += w;
                            continue;
                        }
                        cs.append("/").append(f1.getName()).append(' ').append(t.size()).append(" Tf 1 0 0 1 ")
                                .append(x).append(' ').append(pageHeight - t.y()).append(" Tm <")
                                .append(String.format("%02X", code)).append("> Tj \n");
                        x += w;
                    }
                    cs.append("ET \n");
                }
                PDStream content = new PDStream(doc);
                try (OutputStream os = content.createOutputStream()) {
                    os.write(cs.toString().getBytes(StandardCharsets.US_ASCII));
                }
                page.setContents(content);
            }
            COSStream cmap = doc.getDocument().createCOSStream();
            StringBuilder sb = new StringBuilder("/CIDInit /ProcSet findresource begin 12 dict begin begincmap\n")
                    .append("/CMapName /Adobe-Identity-UCS def /CMapType 2 def\n")
                    .append("1 begincodespacerange <00> <FF> endcodespacerange\n");
            sb.append(uni.size()).append(" beginbfchar\n");
            for (Map.Entry<Integer, String> e : uni.entrySet()) {
                sb.append(String.format("<%02X> <", e.getKey()));
                for (int i = 0; i < e.getValue().length(); i++) {
                    sb.append(String.format("%04X", (int) e.getValue().charAt(i)));
                }
                sb.append(">\n");
            }
            sb.append("endbfchar\nendcmap CMapName currentdict /CMap defineresource pop end end\n");
            try (OutputStream os = cmap.createOutputStream(COSName.FLATE_DECODE)) {
                os.write(sb.toString().getBytes(StandardCharsets.US_ASCII));
            }
            font.getCOSObject().setItem(COSName.TO_UNICODE, cmap);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            doc.save(out);
            return out.toByteArray();
        }
    }

    private static final String MARK_CODES = "|!li'j.,:;ftI[]/`r";

    private static final String OTHER_CODES = otherCodes();

    private static String otherCodes() {
        StringBuilder sb = new StringBuilder();
        for (char c = 0x22; c < 0x7F; c++) {
            if (MARK_CODES.indexOf(c) < 0) {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    private static boolean markUnit(String u) {
        if (u.isEmpty()) {
            return false;
        }
        for (int i = 0; i < u.length(); ) {
            int cp = u.codePointAt(i);
            int type = Character.getType(cp);
            if (type != Character.NON_SPACING_MARK && type != Character.ENCLOSING_MARK
                    && type != Character.FORMAT) {
                return false;
            }
            i += Character.charCount(cp);
        }
        return true;
    }

    private static int code(Map<String, Integer> codes, String unit) {
        Integer known = codes.get(unit);
        if (known != null) {
            return known;
        }
        String pool = markUnit(unit) ? MARK_CODES : OTHER_CODES;
        for (int i = 0; i < pool.length(); i++) {
            int c = pool.charAt(i);
            if (!codes.containsValue(c)) {
                codes.put(unit, c);
                return c;
            }
        }
        throw new IllegalArgumentException("too many distinct characters");
    }

    private static float advance(PDType1Font font, Map<String, Integer> codes, String unit, float size)
            throws IOException {
        if (unit.equals(" ")) {
            return size * 0.278f;
        }
        return font.getWidth(code(codes, unit)) / 1000f * size;
    }

    private static List<Text> trioColumns() {
        List<Text> texts = new ArrayList<>();
        for (int i = 0; i < LEFT_SHORT.length; i++) {
            texts.add(Text.line(LEFT_SHORT[i], true, 100 + 20 * i).at(72, 12, 220));
            texts.add(Text.line(RIGHT_SHORT[i], true, 100 + 20 * i).at(320, 12, 220));
        }
        return texts;
    }

    private static List<String> lines(String text) {
        return text.lines().map(String::strip).filter(l -> !l.isEmpty()).toList();
    }

    private static String text(byte[] pdf) throws Exception {
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            return PdfToText.text(doc, PdfToDocx.Options.defaults());
        }
    }
}

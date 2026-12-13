package stirling.software.officeconvert.rtf;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

import stirling.software.officeconvert.build.DocSink;
import stirling.software.officeconvert.model.Inline;
import stirling.software.officeconvert.model.Numbering;
import stirling.software.officeconvert.model.Paragraph;
import stirling.software.officeconvert.model.RunStyle;
import stirling.software.officeconvert.model.Section;
import stirling.software.officeconvert.model.StyleSheet;
import stirling.software.officeconvert.model.Table;

// The RTF writer registers fonts and colours in first-seen order and renders each table
// once, in finish(). Character properties are built once per distinct run style (and, for
// non-western text, per distinct script outcome) and then reused, so these tests pin the
// observable contract of that caching: identical indices, identical bytes, one emission
// per run.
class RtfFontTablesTest {

    private static final RunStyle NORMAL =
            new RunStyle("Arial", 11, false, false, false, false, 0, -1, 0, false);

    private interface DocWriter {
        void write(DocSink sink) throws IOException;
    }

    private static String convert(DocWriter writer) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (RtfWriter w = new RtfWriter(out)) {
            writer.write(w);
        }
        // The info group carries the creation minute; normalise it away so two
        // conversions of the same document can be compared byte for byte.
        return out.toString(StandardCharsets.US_ASCII).replaceAll("\\{\\\\creatim[^}]*\\}", "{CREATIM}");
    }

    private static Section section() {
        Section s = new Section();
        s.pageWidth = 612;
        s.pageHeight = 792;
        s.marginTop = s.marginBottom = s.marginLeft = s.marginRight = 72;
        s.headerDistance = s.footerDistance = 36;
        return s;
    }

    private static RunStyle run(String font, float size, boolean bold, int rgb, int highlight) {
        return new RunStyle(font, size, bold, false, false, false, rgb, highlight, 0, false);
    }

    private static Paragraph para(Inline... inlines) {
        Paragraph p = new Paragraph();
        p.inlines.addAll(List.of(inlines));
        return p;
    }

    private static Inline.Text text(String text, RunStyle style) {
        return new Inline.Text(text, style, null, -1);
    }

    private static List<String> fontNames(String rtf) {
        String table = rtf.substring(rtf.indexOf("{\\fonttbl"), rtf.indexOf("{\\colortbl;"));
        List<String> names = new ArrayList<>();
        Matcher m = Pattern.compile("\\{\\\\f(\\d+)\\\\[^}]*? ([^;]+);\\}").matcher(table);
        int expect = 0;
        while (m.find()) {
            assertEquals(expect++, Integer.parseInt(m.group(1)), "font indices are sequential from 0");
            names.add(m.group(2));
        }
        return names;
    }

    private static List<String> colourEntries(String rtf) {
        String table = rtf.substring(rtf.indexOf("{\\colortbl;"));
        table = table.substring(0, table.indexOf('}') + 1);
        List<String> entries = new ArrayList<>();
        for (String e : table.split(";")) {
            String colour = e.replace("{\\colortbl", "").replace("}", "").trim();
            if (!colour.isEmpty()) {
                entries.add(colour);
            }
        }
        return entries;
    }

    private static int count(String haystack, String needle) {
        int n = 0;
        for (int i = haystack.indexOf(needle); i >= 0; i = haystack.indexOf(needle, i + 1)) {
            n++;
        }
        return n;
    }

    private static void assertBalanced(String rtf) {
        int depth = 0;
        for (int i = 0; i < rtf.length(); i++) {
            char c = rtf.charAt(i);
            if (c == '\\') {
                i++;
            } else if (c == '{') {
                depth++;
            } else if (c == '}') {
                depth--;
                assertTrue(depth >= 0, "closed a group never opened at " + i);
            }
        }
        assertEquals(0, depth);
    }

    @Test
    void fontsAndColoursAreIndexedInFirstSeenOrder() throws IOException {
        String rtf = convert(sink -> {
            StyleSheet styles = new StyleSheet(NORMAL);
            sink.begin(styles, null);
            Paragraph first = para(
                    text("one ", run("Times New Roman", 12, true, 0xC00000, 0xFFFF00)),
                    text("two ", run("Courier New", 10, false, 0x0000FF, -1)),
                    text("three ", run("Arial", 11, false, 0xC00000, -1)));
            first.shading = 0xD9D9D9;
            first.borderBottom = 1;
            first.borderBottomRgb = 0x00B050;
            sink.block(first);
            sink.block(para(
                    text("four ", run("MS Gothic", 11, false, 0x00B050, 0x00B050)),
                    text("five ", NORMAL),
                    text("one again ", run("Times New Roman", 12, true, 0xC00000, 0xFFFF00))));
            sink.finish(section(), null, new Numbering(), styles, "t", "a");
        });
        assertBalanced(rtf);
        assertTrue(rtf.contains("{\\fonttbl{\\f0\\fswiss\\fcharset0\\fprq2 Arial;}"
                + "{\\f1\\froman\\fcharset0\\fprq2 Times New Roman;}"
                + "{\\f2\\fmodern\\fcharset0\\fprq1 Courier New;}"
                + "{\\f3\\fswiss\\fcharset128\\fprq2 MS Gothic;}}"), rtf.substring(0, 800));
        // Paragraph shading lands first, then the bottom border, then run and highlight
        // colours in run order; repeats reuse their first index.
        assertTrue(rtf.contains("{\\colortbl;\\red217\\green217\\blue217;\\red0\\green176\\blue80;"
                + "\\red192\\green0\\blue0;\\red255\\green255\\blue0;\\red0\\green0\\blue255;}"));
        assertEquals(List.of("\\red217\\green217\\blue217", "\\red0\\green176\\blue80", "\\red192\\green0\\blue0",
                "\\red255\\green255\\blue0", "\\red0\\green0\\blue255"), colourEntries(rtf));
        // The repeated style keeps the exact properties of its first use.
        String props = "{\\rtlch\\fcs1\\af1\\afs24\\ab\\ltrch\\fcs0\\f1\\fs24\\b"
                + "\\cf3\\chshdng0\\chcfpat0\\chcbpat4\\hich\\af1\\dbch\\af1\\loch\\f1 ";
        assertEquals(2, count(rtf, props + "one"), "first and repeated run share one property string");
        assertTrue(rtf.contains(props + "one again }"));
    }

    @Test
    void scriptFallbackFontsKeepTheirFirstSeenIndexWhenStylesRepeat() throws IOException {
        RunStyle redArial = run("Arial", 11, false, 0x111111, -1);
        String rtf = convert(sink -> {
            StyleSheet styles = new StyleSheet(NORMAL);
            sink.begin(styles, null);
            sink.block(para(text("中文 test ", redArial)));
            sink.block(para(text("plain ", run("Verdana", 11, false, 0x222222, -1))));
            sink.block(para(text("中文 again ", run("Arial", 11, false, 0x111111, -1))));
            sink.block(para(text("שלום world ", redArial)));
            sink.finish(section(), null, new Numbering(), styles, "t", "a");
        });
        assertBalanced(rtf);
        // The east-asian fallback for Arial is registered by the first CJK run, before
        // Verdana, and the repeated CJK run does not move it.
        assertEquals(List.of("Arial", "Microsoft YaHei", "Verdana"), fontNames(rtf));
        assertTrue(rtf.contains("\\hich\\af0\\dbch\\af1\\loch\\f0"), "CJK run uses the fallback slot 1");
        assertTrue(rtf.contains("\\langfe2052"), "CJK run keeps its language");
        assertTrue(rtf.contains("\\rtlch"), "Hebrew segment is right-to-left");
        assertTrue(rtf.contains("\\alang1037"), "Hebrew segment keeps its language");
        assertEquals(List.of("\\red17\\green17\\blue17", "\\red34\\green34\\blue34"), colourEntries(rtf));
    }

    private static final String[] FONTS = {
        "Arial", "Times New Roman", "Courier New", "Georgia", "Verdana", "Tahoma", "Calibri", "Cambria",
        "Consolas", "Book Antiqua", "Century Gothic", "MS Gothic", "SimSun", "Malgun Gothic", "Symbol",
        "Wingdings", "ZapfDingbats", "FontAlpha", "FontBeta", "FontGamma", "FontDelta", "FontEpsilon",
        "FontZeta", "FontEta"
    };

    private static String synthetic() throws IOException {
        return convert(sink -> {
            StyleSheet styles = new StyleSheet(NORMAL);
            styles.use("SheetOnly", run("Palatino Linotype", 13, true, 0x010203, -1));
            sink.begin(styles, null);
            int runIndex = 0;
            for (int p = 0; p < 120; p++) {
                Paragraph para = new Paragraph();
                if (p % 17 == 0) {
                    para.shading = 0x102030 + (p % 16) * 0x101;
                }
                if (p % 23 == 0) {
                    para.borderBottom = 0.75f;
                    para.borderBottomRgb = 0x445566;
                }
                for (int r = 0; r < 8; r++) {
                    int i = runIndex++;
                    int rgb = ((i * 37) % 251 + 1) << 16 | ((i * 53) % 251 + 1) << 8 | (i * 91) % 251 + 1;
                    RunStyle s = new RunStyle(FONTS[i % FONTS.length], 9 + i % 4, i % 3 == 0, i % 5 == 0,
                            i % 7 == 0, false, rgb, i % 11 == 0 ? 0xFFFF00 : -1, 0, false);
                    para.inlines.add(text("w" + i + " word ", s));
                }
                sink.block(para);
            }
            Table table = new Table();
            table.columnWidths.addAll(List.of(100f, 120f, 140f));
            Table.Border line = new Table.Border(0.5f, 0x332211);
            for (int row = 0; row < 4; row++) {
                Table.Row tr = new Table.Row();
                tr.height = 14;
                for (int col = 0; col < 3; col++) {
                    Table.Cell cell = new Table.Cell();
                    cell.top = cell.bottom = cell.left = cell.right = line;
                    cell.shading = 0xAABBCC;
                    cell.paragraphs.add(para(
                            text("cell " + row + col + " ", run("CellOnly", 11, false, 0x445566, -1)),
                            text("side ", run(FONTS[(row * 3 + col) % FONTS.length], 10, false, 0x778899, -1))));
                    tr.cells.add(cell);
                }
                table.rows.add(tr);
            }
            sink.block(table);
            sink.finish(section(), null, new Numbering(), styles, "t", "a");
        });
    }

    @Test
    void manyFontsColoursAndTablesEmitEachRunOnceWithStableIndices() throws IOException {
        String rtf = synthetic();
        assertBalanced(rtf);
        List<String> expected = new ArrayList<>(List.of(FONTS));
        expected.add("CellOnly");
        expected.add("Palatino Linotype");
        assertEquals(expected, fontNames(rtf),
                "body fonts in first-seen order, then the table-only font, then the stylesheet-only font");
        assertTrue(rtf.contains("{\\f14\\ftech\\fcharset2\\fprq2 Symbol;}"));
        assertTrue(rtf.contains("{\\f11\\fswiss\\fcharset128\\fprq2 MS Gothic;}"));
        assertTrue(rtf.contains("{\\f12\\fswiss\\fcharset134\\fprq2 SimSun;}"));
        assertTrue(rtf.contains("{\\f13\\fswiss\\fcharset129\\fprq2 Malgun Gothic;}"));
        assertTrue(rtf.contains("{\\f2\\fmodern\\fcharset0\\fprq1 Courier New;}"));
        List<String> colours = colourEntries(rtf);
        assertEquals(colours.size(), new HashSet<>(colours).size(), "no colour is registered twice");
        assertTrue(colours.size() > 100, "colour variety, got " + colours.size());
        for (String c : colours) {
            assertTrue(c.matches("\\\\red\\d+\\\\green\\d+\\\\blue\\d+"), c);
        }
        // Every colour index referenced anywhere (runs, shading, borders, cells) is in range.
        Set<Integer> referenced = new HashSet<>();
        Matcher m = Pattern.compile("\\\\(?:cf|cbpat|clcbpat|brdrcf)(\\d+)").matcher(rtf);
        while (m.find()) {
            referenced.add(Integer.parseInt(m.group(1)));
        }
        assertTrue(referenced.stream().allMatch(i -> i >= 1 && i <= colours.size()),
                "colour indices within the table: " + referenced);
        Matcher fonts = Pattern.compile("\\\\f(\\d+)").matcher(rtf);
        while (fonts.find()) {
            int idx = Integer.parseInt(fonts.group(1));
            assertTrue(idx >= 0 && idx < expected.size(), "font index in range: " + idx);
        }
        // 960 body runs and 24 table-cell runs, each emitted as one property group.
        assertEquals(984, count(rtf, "{\\rtlch"));
        assertEquals(rtf, synthetic(), "the same document converts to identical bytes");
    }
}

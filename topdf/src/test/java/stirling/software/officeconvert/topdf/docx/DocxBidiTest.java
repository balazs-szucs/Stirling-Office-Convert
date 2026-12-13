package stirling.software.officeconvert.topdf.docx;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.file.Path;
import java.text.Bidi;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.font.PDCIDFontType2;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.topdf.font.FontFace;
import stirling.software.officeconvert.topdf.font.FontLibrary;

class DocxBidiTest {

    @TempDir
    Path dir;

    private record Glyph(String text, float x, float right, float y) {}

    private record PlacedBracket(String unicode, float x, float y, int code, PDType0Font font) {}

    private static String rtlParagraph(String jc, String text) {
        String align = jc == null ? "" : "<w:jc w:val=\"" + jc + "\"/>";
        return "<w:p><w:pPr><w:bidi/>" + align + "</w:pPr><w:r><w:rPr><w:rFonts w:cs=\"Arial\"/><w:rtl/></w:rPr>"
                + "<w:t xml:space=\"preserve\">" + DocxDoc.escape(text) + "</w:t></w:r></w:p>";
    }

    private List<Glyph> glyphs(String name, String body) throws IOException {
        return glyphs(new DocxDoc().body(body), name);
    }

    private List<Glyph> glyphs(DocxDoc doc, String name) throws IOException {
        DocxDoc.Rendered r = DocxDoc.render(dir, name, doc.bytes());
        List<Glyph> out = new ArrayList<>();
        try (PDDocument d = r.open()) {
            PDFTextStripper s = new PDFTextStripper() {
                @Override
                protected void writeString(String text, List<TextPosition> positions) {
                    for (TextPosition p : positions) {
                        out.add(new Glyph(p.getUnicode(), p.getXDirAdj(), p.getXDirAdj() + p.getWidthDirAdj(),
                                p.getYDirAdj()));
                    }
                }
            };
            s.getText(d);
        }
        return out;
    }

    private static float x(List<Glyph> glyphs, String text) {
        for (Glyph g : glyphs) {
            if (g.text().equals(text)) {
                return g.x();
            }
        }
        throw new AssertionError("no glyph " + text + " in " + glyphs);
    }

    @Test
    void digitsInsideRightToLeftRunsKeepTheirOrder() throws IOException {
        List<Glyph> g = glyphs("digits", rtlParagraph(null, "\u05E0\u05D5\u05DC\u05D3 \u05D1-1948 \u05D1\u05D9\u05E8\u05D5"
                + "\u05E9\u05DC\u05D9\u05DD"));
        assertTrue(x(g, "1") < x(g, "9") && x(g, "9") < x(g, "4") && x(g, "4") < x(g, "8"), g.toString());
        assertTrue(x(g, "\u05E0") > x(g, "8"), g.toString());
    }

    @Test
    void arabicNumberAfterAColonStaysLeftToRight() throws IOException {
        List<Glyph> g = glyphs("colon", rtlParagraph(null, "\u0631\u0642\u0645:12345"));
        assertTrue(x(g, "1") < x(g, "2") && x(g, "2") < x(g, "3") && x(g, "3") < x(g, "4") && x(g, "4") < x(g, "5"),
                g.toString());
        assertTrue(x(g, "5") < x(g, ":"), g.toString());
    }

    @Test
    void horizontallyScaledArabicIsDrawnLeftToRightWithItsLigaturesTextReversed() throws IOException {
        String word = "\u0627\u0644\u0633\u0644\u0627\u0645";
        String body = "<w:p><w:pPr><w:bidi/></w:pPr><w:r><w:rPr><w:rtl/><w:w w:val=\"50\"/></w:rPr><w:t>" + word
                + "</w:t></w:r></w:p><w:p><w:pPr><w:bidi/></w:pPr><w:r><w:rPr><w:rtl/></w:rPr><w:t>" + word
                + "</w:t></w:r></w:p>";
        DocxDoc.Rendered r = DocxDoc.render(dir, "scaledarabic", new DocxDoc().body(body).bytes());
        Map<Integer, List<TextPosition>> lines = new TreeMap<>();
        String extracted;
        try (PDDocument d = r.open()) {
            new PDFTextStripper() {
                @Override
                protected void processTextPosition(TextPosition text) {
                    if (!text.getUnicode().isBlank()) {
                        lines.computeIfAbsent(Math.round(text.getYDirAdj()), k -> new ArrayList<>()).add(text);
                    }
                }
            }.getText(d);
            PDFTextStripper sorted = new PDFTextStripper();
            sorted.setSortByPosition(true);
            extracted = sorted.getText(d).strip();
        }
        assertEquals(2, lines.size(), lines.keySet().toString());
        List<List<TextPosition>> drawn = new ArrayList<>(lines.values());
        List<TextPosition> scaled = drawn.get(0);
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < scaled.size(); i++) {
            text.append(scaled.get(i).getUnicode());
            if (i > 0) {
                assertTrue(scaled.get(i).getXDirAdj() > scaled.get(i - 1).getXDirAdj(), "left to right: " + scaled);
            }
        }
        assertEquals(word, text.reverse().toString());
        assertEquals(List.of(word, word), extracted.lines().map(String::strip).toList());
    }

    @Test
    void horizontallyScaledArabicWithLigaturesAndSpacesExtractsInOrderSortedOrNot() throws IOException {
        String line = "\u0627\u0644\u0633\u0644\u0627\u0645 \u0639\u0644\u064A\u0643\u0645 \u0644\u0627";
        String body = "<w:p><w:pPr><w:bidi/></w:pPr><w:r><w:rPr><w:rtl/><w:w w:val=\"50\"/></w:rPr><w:t>" + line
                + "</w:t></w:r></w:p>";
        DocxDoc.Rendered r = DocxDoc.render(dir, "scaledline", new DocxDoc().body(body).bytes());
        try (PDDocument d = r.open()) {
            PDFTextStripper sorted = new PDFTextStripper();
            sorted.setSortByPosition(true);
            assertEquals(line, sorted.getText(d).strip());
            assertEquals(line, new PDFTextStripper().getText(d).strip());
        }
    }

    @Test
    void horizontallyScaledHebrewKeepsItsReadingOrder() throws IOException {
        String word = "\u05E9\u05DC\u05D5\u05DD";
        String body = "<w:p><w:pPr><w:bidi/></w:pPr><w:r><w:rPr><w:rtl/><w:w w:val=\"50\"/></w:rPr><w:t>" + word
                + "</w:t></w:r></w:p>";
        DocxDoc.Rendered r = DocxDoc.render(dir, "scaledhebrew", new DocxDoc().body(body).bytes());
        List<TextPosition> drawn = new ArrayList<>();
        try (PDDocument d = r.open()) {
            new PDFTextStripper() {
                @Override
                protected void processTextPosition(TextPosition text) {
                    if (!text.getUnicode().isBlank()) {
                        drawn.add(text);
                    }
                }
            }.getText(d);
        }
        assertEquals(word.length(), drawn.size(), drawn.toString());
        for (int i = 1; i < drawn.size(); i++) {
            assertTrue(drawn.get(i).getXDirAdj() < drawn.get(i - 1).getXDirAdj(), "right to left: " + drawn);
            assertEquals(String.valueOf(word.charAt(i)), drawn.get(i).getUnicode());
        }
    }

    @Test
    void justifiedRightToLeftLinesEndAtTheRightMargin() throws IOException {
        String sentence = "\u05DB\u05DC \u05D1\u05E0\u05D9 \u05D0\u05D3\u05DD \u05E0\u05D5\u05DC\u05D3\u05D5 "
                + "\u05D1\u05E0\u05D9 \u05D7\u05D5\u05E8\u05D9\u05DF \u05D5\u05E9\u05D5\u05D5\u05D9\u05DD ";
        List<Glyph> g = glyphs("justified", rtlParagraph("both", sentence.repeat(9) + "\u05E1\u05D5\u05E3"));
        Map<Integer, Float> ends = new TreeMap<>();
        for (Glyph glyph : g) {
            if (!glyph.text().isBlank()) {
                ends.merge(Math.round(glyph.y()), glyph.right(), Math::max);
            }
        }
        assertTrue(ends.size() >= 2, ends.toString());
        for (float end : ends.values()) {
            assertEquals(540, end, 1.5f, ends.toString());
        }
    }

    @Test
    void chartTextInOtherScriptsFallsBackAndReadsInOrder() throws IOException {
        String title = "\u9500\u552E\u989D \u0627\u0644\u0645\u0628\u064A\u0639\u0627\u062A";
        String chart = DocxDoc.chartXml(title, "\u7CFB\u5217\u4E00", "\u5317\u4EAC", "\u0627\u0644\u0642\u0627\u0647\u0631\u0629");
        DocxDoc doc = new DocxDoc().chart("chart1.xml", "rIdChart", chart)
                .body("<w:p>" + DocxDoc.chartRun("rIdChart") + "</w:p>");
        String text = DocxDoc.render(dir, "chart", doc.bytes()).text();
        assertTrue(text.contains("\u9500\u552E\u989D") && text.contains("\u5317\u4EAC"), text);
        // PDFBox reverses a right-to-left word drawn from its right end, and reads one drawn left to right, as a
        // stand-in that draws Arabic at another width does, in order
        String arabic = "\u0627\u0644\u0645\u0628\u064A\u0639\u0627\u062A";
        assertTrue(text.contains(arabic) || text.contains(new StringBuilder(arabic).reverse()), text);
    }

    @Test
    void theStartIndentOfARightToLeftParagraphIsOnTheRight() throws IOException {
        String body = "<w:p><w:pPr><w:bidi/><w:ind w:left=\"1440\"/></w:pPr><w:r><w:rPr><w:rtl/></w:rPr><w:t>\u05E9\u05DC\u05D5\u05DD</w:t>"
                + "</w:r></w:p>";
        List<Glyph> g = glyphs("indent", body);
        float right = 0;
        for (Glyph glyph : g) {
            right = Math.max(right, glyph.right());
        }
        assertEquals(540 - 72, right, 1.5f, g.toString());
    }

    @Test
    void theThemeScriptFontServesComplexScriptRunsInTheirLanguage() throws IOException {
        assumeTrue(FontLibrary.system().exact("Times New Roman", false, false) != null, "no Times New Roman here");
        String theme = "<a:theme xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" name=\"T\">"
                + "<a:themeElements><a:fontScheme name=\"F\"><a:majorFont><a:latin typeface=\"Calibri\"/>"
                + "<a:ea typeface=\"\"/><a:cs typeface=\"\"/></a:majorFont><a:minorFont><a:latin typeface=\"Calibri\"/>"
                + "<a:ea typeface=\"\"/><a:cs typeface=\"\"/><a:font script=\"Arab\" typeface=\"Times New Roman\"/>"
                + "</a:minorFont></a:fontScheme></a:themeElements></a:theme>";
        String body = "<w:p><w:pPr><w:bidi/></w:pPr><w:r><w:rPr><w:rFonts w:cstheme=\"minorBidi\"/><w:rtl/>"
                + "<w:lang w:bidi=\"ar-SA\"/></w:rPr><w:t>\u0645\u0631\u062D\u0628\u0627\u0020\u0628\u0627\u0644\u0639\u0627\u0644\u0645</w:t></w:r></w:p>";
        DocxDoc doc = new DocxDoc().part("theme/theme1.xml", "theme",
                "application/vnd.openxmlformats-officedocument.theme+xml", theme).body(body);
        DocxDoc.Rendered r = DocxDoc.render(dir, "theme", doc.bytes());
        List<String> fonts = new ArrayList<>();
        try (PDDocument d = r.open()) {
            new PDFTextStripper() {
                @Override
                protected void writeString(String text, List<TextPosition> positions) {
                    positions.forEach(p -> fonts.add(p.getFont().getName()));
                }
            }.getText(d);
        }
        assertTrue(!fonts.isEmpty() && fonts.stream().allMatch(f -> f.contains("TimesNewRoman")), fonts.toString());
    }

    @Test
    void latinTextSetInTheBidiThemeFontTakesTheDocumentsBidiScriptFont() throws IOException {
        String theme = "<a:theme xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" name=\"T\">"
                + "<a:themeElements><a:fontScheme name=\"F\"><a:majorFont><a:latin typeface=\"Liberation Sans\"/>"
                + "<a:ea typeface=\"\"/><a:cs typeface=\"\"/></a:majorFont><a:minorFont><a:latin"
                + " typeface=\"Liberation Sans\"/><a:ea typeface=\"\"/><a:cs typeface=\"\"/><a:font script=\"Arab\""
                + " typeface=\"Courier New\"/></a:minorFont></a:fontScheme></a:themeElements></a:theme>";
        String settings = "<w:settings " + DocxDoc.NS + "><w:themeFontLang w:val=\"en-GB\" w:bidi=\"ar-SA\"/>"
                + "</w:settings>";
        String body = "<w:p><w:r><w:rPr><w:rFonts w:asciiTheme=\"minorBidi\" w:hAnsiTheme=\"minorBidi\"/>"
                + "<w:sz w:val=\"20\"/></w:rPr><w:t>iiiiiiiiii X</w:t></w:r></w:p>";
        DocxDoc doc = new DocxDoc().part("theme/theme1.xml", "theme",
                "application/vnd.openxmlformats-officedocument.theme+xml", theme)
                .part("settings.xml", "settings", "application/vnd.openxmlformats-officedocument.wordprocessingml"
                        + ".settings+xml", settings).body(body);
        List<Glyph> g = glyphs(doc, "bidithemelatin");
        assertEquals(66, x(g, "X") - 72, 1, "eleven Courier advances: " + g);
    }

    @Test
    void spacesInARightToLeftRunTakeTheComplexScriptFont() throws IOException {
        String body = "<w:p><w:pPr><w:bidi/></w:pPr><w:r><w:rPr><w:rFonts w:ascii=\"Liberation Sans\""
                + " w:hAnsi=\"Liberation Sans\" w:cs=\"Courier New\"/><w:rtl/><w:sz w:val=\"20\"/><w:szCs w:val=\"20\"/>"
                + "</w:rPr><w:t>1 2 3 4 5 6 7 8 9</w:t></w:r></w:p>";
        List<Glyph> g = glyphs("rtlspaces", body);
        float span = Math.abs(x(g, "9") - x(g, "1"));
        assertEquals(96, span, 2, "eight Courier digits and eight Courier spaces: " + g);
    }

    @Test
    void spacesBetweenArabicWordsDrawnByAStandInStillTakeTheRunsOwnFont() throws IOException {
        String body = "<w:p><w:pPr><w:bidi/></w:pPr><w:r><w:rPr><w:rFonts w:cs=\"Liberation Sans\"/><w:rtl/></w:rPr>"
                + "<w:t>\u0645\u0631\u062D\u0628\u0627 \u0645\u0631\u062D\u0628\u0627 X</w:t></w:r></w:p>";
        DocxDoc.Rendered r = DocxDoc.render(dir, "rtlstandin", new DocxDoc().body(body).bytes());
        java.util.Map<String, String> fonts = new java.util.HashMap<>();
        try (PDDocument d = r.open()) {
            new PDFTextStripper() {
                @Override
                protected void writeString(String text, List<TextPosition> positions) {
                    positions.forEach(p -> fonts.putIfAbsent(p.getUnicode(), p.getFont().getName()));
                }
            }.getText(d);
        }
        assertEquals(fonts.get("X"), fonts.get(" "), fonts.toString());
    }

    @Test
    void aSymbolBulletOnARightToLeftParagraphMarkIsDrawnFromTheSymbolFont() throws IOException {
        assertEquals(labelFont("ltrbullet", ""), labelFont("rtlbullet", "<w:rtl/>"));
    }

    private String labelFont(String name, String rtl) throws IOException {
        String numbering = "<w:abstractNum w:abstractNumId=\"0\"><w:lvl w:ilvl=\"0\"><w:start w:val=\"1\"/>"
                + "<w:numFmt w:val=\"bullet\"/><w:lvlText w:val=\"\uF0B7\"/><w:lvlJc w:val=\"left\"/><w:rPr>"
                + "<w:rFonts w:ascii=\"Symbol\" w:hAnsi=\"Symbol\" w:hint=\"default\"/></w:rPr></w:lvl>"
                + "</w:abstractNum><w:num w:numId=\"1\"><w:abstractNumId w:val=\"0\"/></w:num>";
        String body = "<w:p><w:pPr><w:bidi/><w:numPr><w:ilvl w:val=\"0\"/><w:numId w:val=\"1\"/></w:numPr><w:rPr>"
                + "<w:rFonts w:cs=\"Calibri\"/>" + rtl + "</w:rPr></w:pPr><w:r><w:rPr><w:rFonts w:cs=\"Calibri\"/>"
                + "<w:rtl/></w:rPr><w:t>\u0627\u0644\u0645\u0631\u0641\u0642</w:t></w:r></w:p>";
        DocxDoc.Rendered r = DocxDoc.render(dir, name, new DocxDoc().numbering(numbering).body(body).bytes());
        List<String> fonts = new ArrayList<>();
        try (PDDocument d = r.open()) {
            PDFTextStripper s = new PDFTextStripper() {
                @Override
                protected void writeString(String text, List<TextPosition> positions) {
                    for (TextPosition p : positions) {
                        if (p.getUnicode().charAt(0) < 0x0600 || p.getUnicode().charAt(0) > 0x06FF) {
                            fonts.add(p.getFont().getName().replaceAll("^[A-Z]{6}\\+", ""));
                        }
                    }
                }
            };
            s.getText(d);
        }
        assertEquals(1, fonts.size(), fonts.toString());
        return fonts.get(0);
    }

    private record NeutralCase(String logical, boolean rtl) {}

    // Spaces, brackets, punctuation and numbers between Hebrew, Arabic and Latin runs, set in a
    // right-to-left or a left-to-right paragraph: the glyphs must stand in the visual order the
    // Unicode algorithm gives the logical text. Extracted text keeps the logical character of each
    // glyph, so brackets are compared by position here and by glyph shape in the next test.
    @Test
    void neutralsBetweenScriptsTakeTheirVisualOrder() throws IOException {
        String hebrew1 = "\u05E9\u05DC\u05D5\u05DD";
        String hebrew2 = "\u05E2\u05D5\u05DC\u05DD";
        String arabic1 = "\u0645\u0631\u062D\u0628\u0627";
        String arabic2 = "\u0628\u0627\u0644\u0639\u0627\u0644\u0645";
        List<NeutralCase> cases = List.of(
                new NeutralCase(hebrew1 + " 123", true),
                new NeutralCase(hebrew1 + " 123 " + hebrew2, true),
                new NeutralCase(hebrew1 + " 12.5% " + hebrew2, true),
                new NeutralCase("\u05DE\u05D7\u05D9\u05E8 50% \u05D4\u05D5\u05D0", true),
                new NeutralCase(hebrew1 + " 1,234.56 " + hebrew2, true),
                new NeutralCase("\u05D8\u05DC\u05E4\u05D5\u05DF +972-3-555", true),
                new NeutralCase(hebrew1 + " " + hebrew2 + ".", true),
                new NeutralCase("(" + hebrew1 + " " + hebrew2, true),
                new NeutralCase(hebrew1 + " (abc) " + hebrew2, true),
                new NeutralCase(hebrew1 + " (123) " + hebrew2, true),
                new NeutralCase(arabic1 + " (abc) " + arabic2, true),
                new NeutralCase(arabic1 + " (\u0645\u062B\u0627\u0644) " + arabic2, true),
                new NeutralCase(arabic1 + " \u0661\u0662\u0663 " + arabic2, true),
                new NeutralCase("\u0631\u0642\u0645:12345", true),
                new NeutralCase("abc (" + hebrew1 + ") def", false),
                new NeutralCase("abc: " + hebrew1, false),
                new NeutralCase("abc " + hebrew1 + " 456 def", false));
        List<String> wrong = new ArrayList<>();
        for (NeutralCase c : cases) {
            String body = c.rtl() ? rtlParagraph(null, c.logical())
                    : "<w:p><w:r><w:rPr><w:rFonts w:ascii=\"Arial\" w:hAnsi=\"Arial\"/></w:rPr>"
                            + "<w:t xml:space=\"preserve\">" + DocxDoc.escape(c.logical()) + "</w:t></w:r></w:p>";
            List<Glyph> glyphs = glyphs("neutrals", body);
            glyphs.sort(Comparator.comparingDouble(Glyph::x));
            StringBuilder got = new StringBuilder();
            for (Glyph g : glyphs) {
                if (!g.text().isBlank()) {
                    got.append(g.text());
                }
            }
            String want = visualOrder(c.logical(), c.rtl());
            if (!want.contentEquals(got)) {
                wrong.add("rtl=" + c.rtl() + " logical=" + c.logical() + " want=" + want + " got=" + got);
            }
        }
        assertEquals(List.of(), wrong);
    }

    private static String visualOrder(String text, boolean rtl) {
        Bidi bidi = new Bidi(text, rtl ? Bidi.DIRECTION_RIGHT_TO_LEFT : Bidi.DIRECTION_LEFT_TO_RIGHT);
        int n = text.length();
        byte[] levels = new byte[n];
        Integer[] order = new Integer[n];
        for (int i = 0; i < n; i++) {
            levels[i] = (byte) bidi.getLevelAt(i);
            order[i] = i;
        }
        Bidi.reorderVisually(levels, 0, order, 0, n);
        StringBuilder out = new StringBuilder();
        for (int i : order) {
            if (text.charAt(i) != ' ') {
                out.append(text.charAt(i));
            }
        }
        return out.toString();
    }

    @Test
    void bracketsAtOddLevelsAreDrawnMirrored() throws IOException {
        FontFace face = FontLibrary.system().find("Arial", false, false);
        assumeTrue(face != null && face.shapeable() && face.covers('(') && face.covers(')'), "no shapeable Arial here");
        String rtl = rtlParagraph(null, "\u05E9\u05DC\u05D5\u05DD (abc) \u05E2\u05D5\u05DC\u05DD");
        String ltr = "<w:p><w:r><w:rPr><w:rFonts w:ascii=\"Arial\" w:hAnsi=\"Arial\"/></w:rPr>"
                + "<w:t>(abc)</w:t></w:r></w:p>";
        DocxDoc.Rendered r = DocxDoc.render(dir, "bracketmirror", new DocxDoc().body(rtl + ltr).bytes());
        List<PlacedBracket> brackets = new ArrayList<>();
        try (PDDocument d = r.open()) {
            new PDFTextStripper() {
                @Override
                protected void writeString(String text, List<TextPosition> positions) {
                    for (TextPosition p : positions) {
                        if (p.getUnicode().equals("(") || p.getUnicode().equals(")")) {
                            brackets.add(new PlacedBracket(p.getUnicode(), p.getXDirAdj(), p.getYDirAdj(),
                                    p.getCharacterCodes()[0], (PDType0Font) p.getFont()));
                        }
                    }
                }
            }.getText(d);
        }
        assertEquals(4, brackets.size(), brackets.toString());
        brackets.sort(Comparator.comparingDouble(PlacedBracket::y).thenComparingDouble(PlacedBracket::x));
        List<PlacedBracket> rtlBrackets = new ArrayList<>(brackets.subList(0, 2));
        List<PlacedBracket> ltrBrackets = new ArrayList<>(brackets.subList(2, 4));
        rtlBrackets.sort(Comparator.comparingDouble(PlacedBracket::x));
        ltrBrackets.sort(Comparator.comparingDouble(PlacedBracket::x));
        assertEquals("(", ltrBrackets.get(0).unicode());
        assertEquals(")", ltrBrackets.get(1).unicode());
        // The bracket drawn left of abc in the right-to-left line is the logical closing bracket; at an
        // odd level it takes the opening bracket's glyph, and the other way round on its right. The
        // left-to-right line below sets the same font's unmirrored glyphs for comparison.
        assertEquals(")", rtlBrackets.get(0).unicode());
        assertEquals(gid(ltrBrackets.get(0)), gid(rtlBrackets.get(0)), brackets.toString());
        assertEquals("(", rtlBrackets.get(1).unicode());
        assertEquals(gid(ltrBrackets.get(1)), gid(rtlBrackets.get(1)), brackets.toString());
    }

    private static int gid(PlacedBracket p) throws IOException {
        return ((PDCIDFontType2) p.font().getDescendantFont()).codeToGID(p.code());
    }
}

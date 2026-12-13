package stirling.software.officeconvert.topdf.docx;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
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

class DocxThemeFontsTest {

    @TempDir
    Path dir;

    private record Glyph(String text, float x, float y, String font) {}

    private static XEl xml(String s) throws IOException {
        return XTree.parse(new ByteArrayInputStream(("<root " + DocxDoc.NS + ">" + s + "</root>")
                .getBytes(StandardCharsets.UTF_8)));
    }

    private static Theme theme(String majorEa, String majorCs, String minorEa, String minorCs) throws IOException {
        String t = "<a:theme xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" name=\"T\">"
                + "<a:themeElements><a:fontScheme name=\"F\">"
                + "<a:majorFont><a:latin typeface=\"MajorLatin\"/><a:ea typeface=\"" + majorEa + "\"/>"
                + "<a:cs typeface=\"" + majorCs + "\"/>"
                + "<a:font script=\"Hans\" typeface=\"MajorHans\"/><a:font script=\"Jpan\" typeface=\"MajorJpan\"/>"
                + "<a:font script=\"Hang\" typeface=\"MajorHang\"/><a:font script=\"Arab\" typeface=\"MajorArab\"/>"
                + "<a:font script=\"Hebr\" typeface=\"MajorHebr\"/></a:majorFont>"
                + "<a:minorFont><a:latin typeface=\"MinorLatin\"/><a:ea typeface=\"" + minorEa + "\"/>"
                + "<a:cs typeface=\"" + minorCs + "\"/>"
                + "<a:font script=\"Hans\" typeface=\"MinorHans\"/><a:font script=\"Jpan\" typeface=\"MinorJpan\"/>"
                + "<a:font script=\"Hang\" typeface=\"MinorHang\"/><a:font script=\"Arab\" typeface=\"MinorArab\"/>"
                + "<a:font script=\"Hebr\" typeface=\"MinorHebr\"/></a:minorFont>"
                + "</a:fontScheme></a:themeElements></a:theme>";
        return new Theme(xml(t).child("a:theme"));
    }

    private static final String RENDER_THEME = "<a:theme xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\""
            + " name=\"T\"><a:themeElements><a:fontScheme name=\"F\">"
            + "<a:majorFont><a:latin typeface=\"Courier New\"/><a:ea typeface=\"Courier New\"/>"
            + "<a:cs typeface=\"Courier New\"/></a:majorFont>"
            + "<a:minorFont><a:latin typeface=\"Liberation Sans\"/><a:ea typeface=\"Liberation Sans\"/>"
            + "<a:cs typeface=\"Liberation Sans\"/></a:minorFont>"
            + "</a:fontScheme></a:themeElements></a:theme>";

    private DocxDoc themed(String body) {
        return new DocxDoc().part("theme/theme1.xml", "theme",
                "application/vnd.openxmlformats-officedocument.theme+xml", RENDER_THEME).body(body);
    }

    private List<Glyph> glyphs(byte[] docx, String name) throws IOException {
        DocxDoc.Rendered r = DocxDoc.render(dir, name, docx);
        return glyphs(r);
    }

    private List<Glyph> glyphs(DocxDoc.Rendered r) throws IOException {
        List<Glyph> out = new ArrayList<>();
        try (PDDocument d = r.open()) {
            new PDFTextStripper() {
                @Override
                protected void writeString(String text, List<TextPosition> positions) {
                    for (TextPosition p : positions) {
                        out.add(new Glyph(p.getUnicode(), p.getXDirAdj(), p.getYDirAdj(),
                                p.getFont() == null ? "" : p.getFont().getName()));
                    }
                }
            }.getText(d);
        }
        return out;
    }

    // x of the marker letter minus x of the first i/é on the same line: the run of equal advances before it.
    // A marker letter also occurs inside line labels, so take the marker glyph that follows its lead glyphs.
    private static float span(List<Glyph> glyphs, String marker, String lead) {
        for (Glyph g : glyphs) {
            if (!g.text().equals(marker)) {
                continue;
            }
            float first = Float.MAX_VALUE;
            for (Glyph o : glyphs) {
                if (Math.abs(o.y() - g.y()) < 2 && o.text().equals(lead)) {
                    first = Math.min(first, o.x());
                }
            }
            if (first != Float.MAX_VALUE && g.x() > first) {
                return g.x() - first;
            }
        }
        return -1;
    }

    private static float digitSpan(List<Glyph> glyphs, String from, String to) {
        float fy = -1;
        float fx = 0;
        for (Glyph g : glyphs) {
            if (g.text().equals(from)) {
                fy = g.y();
                fx = g.x();
                break;
            }
        }
        float tx = 0;
        for (Glyph g : glyphs) {
            if (Math.abs(g.y() - fy) < 2 && g.text().equals(to)) {
                tx = g.x();
                break;
            }
        }
        return Math.abs(tx - fx);
    }

    @Test
    void wordThemeNamesResolveToTheirOwnSlot() throws IOException {
        Theme t = theme("MajorEA", "MajorCS", "MinorEA", "MinorCS");
        assertEquals("MajorLatin", t.font("majorHAnsi"));
        assertEquals("MajorLatin", t.font("majorAscii"));
        assertEquals("MinorLatin", t.font("minorHAnsi"));
        assertEquals("MinorLatin", t.font("minorAscii"));
        assertEquals("MajorEA", t.font("majorEastAsia"));
        assertEquals("MinorEA", t.font("minorEastAsia"));
        assertEquals("MajorCS", t.font("majorBidi"));
        assertEquals("MinorCS", t.font("minorBidi"));
        assertEquals("MajorLatin", t.font("MajorHAnsi"));
    }

    @Test
    void drawingMlThemeNamesResolveToTheirOwnSlot() throws IOException {
        Theme t = theme("MajorEA", "MajorCS", "MinorEA", "MinorCS");
        assertEquals("MajorLatin", t.font("+mj-lt"));
        assertEquals("MinorLatin", t.font("+mn-lt"));
        assertEquals("MajorEA", t.font("+mj-ea"));
        assertEquals("MinorEA", t.font("+mn-ea"));
        assertEquals("MajorCS", t.font("+mj-cs"));
        assertEquals("MinorCS", t.font("+mn-cs"));
        assertNull(t.font("Calibri"));
        assertNull(t.font(""));
    }

    @Test
    void emptyEaAndCsSlotsFallBackToTheScriptFontForTheLanguage() throws IOException {
        Theme t = theme("", "", "", "");
        assertEquals("MajorJpan", t.font("majorEastAsia", "ja-JP"));
        assertEquals("MinorHans", t.font("minorEastAsia", "zh-CN"));
        assertEquals("MinorHans", t.font("minorEastAsia", "zh-Hans-CN"));
        assertEquals("MajorHang", t.font("majorEastAsia", "ko-KR"));
        assertEquals("MinorArab", t.font("minorBidi", "ar-SA"));
        assertEquals("MajorHebr", t.font("majorBidi", "he-IL"));
        assertNull(t.font("minorBidi", "en-US"));
        assertEquals("MajorLatin", t.font("majorHAnsi", "ar-SA"));
    }

    @Test
    void plainFontSlotsHoldingThemeNamesResolveThroughTheTheme() throws IOException {
        Theme t = theme("MajorEA", "MajorCS", "MinorEA", "MinorCS");
        Fonts fonts = new Fonts(null, t, "en-US");
        RunProps rp = new RunProps();
        rp.ascii = "+mj-lt";
        rp.hAnsi = "+mj-lt";
        assertEquals("MajorLatin", fonts.family(rp, Fonts.Slot.ASCII));
        assertEquals("MajorLatin", fonts.family(rp, Fonts.Slot.HANSI));
        rp.ascii = "Calibri";
        assertEquals("Calibri", fonts.family(rp, Fonts.Slot.ASCII));
        rp.ascii = "Major Mono Display";
        assertEquals("Major Mono Display", fonts.family(rp, Fonts.Slot.ASCII));
        RunProps ea = new RunProps();
        ea.eastAsia = "+mn-ea";
        assertEquals("MinorEA", fonts.family(ea, Fonts.Slot.EAST_ASIA));
        RunProps cs = new RunProps();
        cs.cs = "majorBidi";
        cs.bidiLang = "ar-SA";
        assertEquals("MajorCS", fonts.family(cs, Fonts.Slot.COMPLEX));
        RunProps themed = new RunProps();
        themed.asciiTheme = "minorHAnsi";
        themed.ascii = "Courier New";
        assertEquals("MinorLatin", fonts.family(themed, Fonts.Slot.ASCII));
    }

    @Test
    void runLanguageDrivesTheScriptFontWhenTheSlotItselfIsUnset() throws IOException {
        Theme t = theme("", "", "", "");
        Fonts fonts = new Fonts(null, t, null);
        RunProps ea = new RunProps();
        ea.eastAsiaTheme = "minorEastAsia";
        ea.lang = "zh-CN";
        assertEquals("MinorHans", fonts.family(ea, Fonts.Slot.EAST_ASIA));
        RunProps cs = new RunProps();
        cs.csTheme = "minorBidi";
        cs.lang = "ar-SA";
        assertEquals("MinorArab", fonts.family(cs, Fonts.Slot.COMPLEX));
    }

    @Test
    void drawingMlRunPropsTakeTheComplexScriptFont() throws IOException {
        RunProps rp = new RunProps();
        XEl rPr = xml("<a:rPr lang=\"ar-SA\" rtl=\"1\"><a:latin typeface=\"+mj-lt\"/>"
                + "<a:ea typeface=\"+mn-ea\"/><a:cs typeface=\"Courier New\"/></a:rPr>").child("a:rPr");
        ShapeParagraphs.runProps(rPr, rp, Theme.DEFAULT);
        assertEquals("majorHAnsi", rp.asciiTheme);
        assertEquals("minorEastAsia", rp.eastAsiaTheme);
        assertEquals("Courier New", rp.cs);
        assertEquals(Boolean.TRUE, rp.rtl);
        assertEquals("ar-SA", rp.bidiLang);
        RunProps themed = new RunProps();
        XEl themedCs = xml("<a:rPr><a:cs typeface=\"+mj-cs\"/></a:rPr>").child("a:rPr");
        ShapeParagraphs.runProps(themedCs, themed, Theme.DEFAULT);
        assertEquals("majorBidi", themed.csTheme);
        assertNull(themed.cs);
    }

    @Test
    void directAndStyledThemeRunsTakeTheirThemeFonts() throws IOException {
        String styles = "<w:docDefaults><w:rPrDefault><w:rPr><w:rFonts w:asciiTheme=\"minorHAnsi\""
                + " w:hAnsiTheme=\"minorHAnsi\"/><w:sz w:val=\"20\"/></w:rPr></w:rPrDefault></w:docDefaults>"
                + "<w:style w:type=\"paragraph\" w:default=\"1\" w:styleId=\"Normal\"><w:name w:val=\"Normal\"/>"
                + "<w:rPr><w:rFonts w:asciiTheme=\"minorHAnsi\" w:hAnsiTheme=\"minorHAnsi\"/></w:rPr></w:style>"
                + "<w:style w:type=\"paragraph\" w:styleId=\"HeadMaj\"><w:name w:val=\"HeadMaj\"/>"
                + "<w:basedOn w:val=\"Normal\"/><w:rPr><w:rFonts w:asciiTheme=\"majorHAnsi\""
                + " w:hAnsiTheme=\"majorHAnsi\"/></w:rPr></w:style>"
                + "<w:style w:type=\"character\" w:styleId=\"CharMaj\"><w:name w:val=\"CharMaj\"/>"
                + "<w:rPr><w:rFonts w:asciiTheme=\"majorHAnsi\" w:hAnsiTheme=\"majorHAnsi\"/></w:rPr></w:style>";
        String i = "iiiiiiiiii ";
        String body = "<w:p><w:r><w:rPr><w:rFonts w:asciiTheme=\"majorHAnsi\" w:hAnsiTheme=\"majorHAnsi\"/>"
                + "<w:sz w:val=\"20\"/></w:rPr><w:t>" + i + "A</w:t></w:r></w:p>"
                + "<w:p><w:r><w:rPr><w:rFonts w:asciiTheme=\"minorHAnsi\" w:hAnsiTheme=\"minorHAnsi\"/>"
                + "<w:sz w:val=\"20\"/></w:rPr><w:t>" + i + "B</w:t></w:r></w:p>"
                + "<w:p><w:pPr><w:pStyle w:val=\"HeadMaj\"/></w:pPr><w:r><w:rPr><w:sz w:val=\"20\"/></w:rPr>"
                + "<w:t>" + i + "C</w:t></w:r></w:p>"
                + "<w:p><w:pPr><w:pStyle w:val=\"Normal\"/></w:pPr><w:r><w:rPr><w:rStyle w:val=\"CharMaj\"/>"
                + "<w:sz w:val=\"20\"/></w:rPr><w:t>" + i + "D</w:t></w:r></w:p>"
                + "<w:p><w:r><w:rPr><w:rFonts w:ascii=\"+mj-lt\" w:hAnsi=\"+mj-lt\"/><w:sz w:val=\"20\"/></w:rPr>"
                + "<w:t>" + i + "E</w:t></w:r></w:p>";
        List<Glyph> g = glyphs(themed(body).styles(styles).bytes(), "direct");
        // ten Courier i advances and a space at 10pt: 66pt; Liberation Sans i and space are far narrower
        assertEquals(66, span(g, "A", "i"), 1.5, glyphsText(g));
        assertTrue(span(g, "B", "i") < 45, glyphsText(g));
        assertEquals(66, span(g, "C", "i"), 1.5, glyphsText(g));
        assertEquals(66, span(g, "D", "i"), 1.5, glyphsText(g));
        assertEquals(66, span(g, "E", "i"), 1.5, glyphsText(g));
    }

    @Test
    void eastAsiaAndComplexThemeSlotsTakeTheirThemeFonts() throws IOException {
        String e = "\u00E9".repeat(10);
        String body = "<w:p><w:r><w:rPr><w:rFonts w:hint=\"eastAsia\" w:eastAsiaTheme=\"majorEastAsia\""
                + " w:eastAsia=\"Liberation Sans\" w:ascii=\"Liberation Sans\" w:hAnsi=\"Liberation Sans\"/>"
                + "<w:sz w:val=\"20\"/></w:rPr><w:t>" + e + " F</w:t></w:r></w:p>"
                + "<w:p><w:r><w:rPr><w:rFonts w:hint=\"eastAsia\" w:eastAsiaTheme=\"minorEastAsia\""
                + " w:eastAsia=\"Courier New\" w:ascii=\"Courier New\" w:hAnsi=\"Courier New\"/>"
                + "<w:sz w:val=\"20\"/></w:rPr><w:t>" + e + " G</w:t></w:r></w:p>";
        List<Glyph> g = glyphs(themed(body).bytes(), "ea");
        assertEquals(66, span(g, "F", "\u00E9"), 1.5, glyphsText(g));
        assertTrue(span(g, "G", "\u00E9") < 64, glyphsText(g));
        String csBody = "<w:p><w:pPr><w:bidi/></w:pPr><w:r><w:rPr><w:rFonts w:cstheme=\"majorBidi\""
                + " w:ascii=\"Liberation Sans\"/><w:rtl/><w:sz w:val=\"20\"/><w:szCs w:val=\"20\"/>"
                + "<w:lang w:bidi=\"ar-SA\"/></w:rPr><w:t>1 2 3 4 5</w:t></w:r></w:p>"
                + "<w:p><w:pPr><w:bidi/></w:pPr><w:r><w:rPr><w:rFonts w:csTheme=\"minorBidi\""
                + " w:ascii=\"Courier New\"/><w:rtl/><w:sz w:val=\"20\"/><w:szCs w:val=\"20\"/>"
                + "<w:lang w:bidi=\"ar-SA\"/></w:rPr><w:t>1 2 3 4 5</w:t></w:r></w:p>";
        List<Glyph> c = glyphs(themed(csBody).bytes(), "cs");
        assertEquals(48, digitSpan(c, "1", "5"), 2, glyphsText(c));
        // second line: find its digits by looking past the first line in reading order
        List<Glyph> second = new ArrayList<>();
        boolean seen = false;
        for (Glyph gl : c) {
            if (gl.text().equals("1")) {
                if (seen) {
                    second.add(gl);
                }
                seen = true;
            }
        }
        assertTrue(!second.isEmpty(), glyphsText(c));
        float lineY = second.get(0).y();
        float last = 0;
        for (Glyph gl : c) {
            if (Math.abs(gl.y() - lineY) < 2 && gl.text().equals("5")) {
                last = gl.x();
                break;
            }
        }
        float minorSpan = Math.abs(last - second.get(0).x());
        assertTrue(minorSpan < 44, glyphsText(c) + " minor span " + minorSpan);
    }

    @Test
    void synthThemeFontsDocumentRendersToTheMappedFaces() throws IOException {
        byte[] docx;
        try (InputStream in = getClass().getResourceAsStream("/synth/theme-fonts/input.docx")) {
            assertTrue(in != null, "synth/theme-fonts/input.docx missing");
            docx = in.readAllBytes();
        }
        Path pdfIn = dir.resolve("synth.docx");
        Path pdfOut = dir.resolve("synth.pdf");
        Files.write(pdfIn, docx);
        OfficeToPdf.convert(pdfIn, pdfOut, OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        List<Glyph> g = new ArrayList<>();
        String text;
        try (PDDocument d = Loader.loadPDF(Files.readAllBytes(pdfOut))) {
            text = new PDFTextStripper().getText(d);
            new PDFTextStripper() {
                @Override
                protected void writeString(String t, List<TextPosition> positions) {
                    for (TextPosition p : positions) {
                        g.add(new Glyph(p.getUnicode(), p.getXDirAdj(), p.getYDirAdj(),
                                p.getFont() == null ? "" : p.getFont().getName()));
                    }
                }
            }.getText(d);
        }
        assertTrue(text.contains("MAJORLATIN"), text);
        assertTrue(text.contains("\u65E5\u672C\u8A9E"), text);
        String arabic = "\u0645\u0631\u062D\u0628\u0627";
        assertTrue(text.contains(arabic) || text.contains(new StringBuilder(arabic).reverse().toString()), text);
        // each latin marker span from its first i: Courier lines 66pt, Liberation Sans lines far narrower
        assertEquals(66, span(g, "A", "i"), 2, glyphsText(g));
        assertTrue(span(g, "B", "i") < 48, glyphsText(g));
        assertEquals(66, span(g, "C", "i"), 2, glyphsText(g));
        assertTrue(span(g, "D", "i") < 48, glyphsText(g));
        assertEquals(66, span(g, "E", "i"), 2, glyphsText(g));
        assertEquals(66, span(g, "F", "i"), 2, glyphsText(g));
        assertTrue(span(g, "G", "i") < 48, glyphsText(g));
        assertEquals(66, span(g, "H", "i"), 2, glyphsText(g));
        assertEquals(66, span(g, "I", "\u00E9"), 2, glyphsText(g));
        assertTrue(span(g, "J", "\u00E9") < 64, glyphsText(g));
    }

    private static String glyphsText(List<Glyph> g) {
        StringBuilder sb = new StringBuilder();
        for (Glyph gl : g) {
            sb.append(gl.text()).append('@').append(Math.round(gl.x())).append(',').append(Math.round(gl.y()))
                    .append('/');
        }
        return sb.toString();
    }
}

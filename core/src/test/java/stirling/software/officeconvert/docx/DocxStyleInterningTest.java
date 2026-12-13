package stirling.software.officeconvert.docx;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.junit.jupiter.api.Test;

import stirling.software.officeconvert.PdfToDocx;
import stirling.software.officeconvert.json.JsonModel;
import stirling.software.officeconvert.model.Inline;
import stirling.software.officeconvert.model.Numbering;
import stirling.software.officeconvert.model.Paragraph;
import stirling.software.officeconvert.model.RunStyle;
import stirling.software.officeconvert.model.StyleSheet;

class DocxStyleInterningTest {

    private static final RunStyle BODY = new RunStyle("Arial", 11, false, false, false, false, 0, -1, 0, false);

    private static List<RunStyle> fiveStyles() {
        return List.of(
                new RunStyle("Times New Roman", 11, false, false, false, false, 0, -1, 0, false),
                new RunStyle("Arial", 11, true, false, false, false, 0xFF0000, -1, 0, false),
                new RunStyle("Arial", 14, false, true, true, false, 0, -1, 0, false),
                new RunStyle("Courier New", 12, false, false, false, true, 0x0000FF, -1, 0, false, 0f, 100, true),
                new RunStyle("Arial", 11, false, false, false, false, 0, 0xFFFF00, 1, false, 2f, 120, false));
    }

    private static final List<String> FIVE_FRAGMENTS = List.of(
            "<w:rFonts w:ascii=\"Times New Roman\" w:hAnsi=\"Times New Roman\" w:eastAsia=\"Times New Roman\""
                    + " w:cs=\"Times New Roman\"/>",
            "<w:b/><w:bCs/><w:color w:val=\"FF0000\"/>",
            "<w:i/><w:iCs/><w:sz w:val=\"28\"/><w:szCs w:val=\"28\"/><w:u w:val=\"single\"/>",
            "<w:rFonts w:ascii=\"Courier New\" w:hAnsi=\"Courier New\" w:eastAsia=\"Courier New\""
                    + " w:cs=\"Courier New\"/><w:smallCaps/><w:strike/><w:color w:val=\"0000FF\"/>"
                    + "<w:sz w:val=\"24\"/><w:szCs w:val=\"24\"/>",
            "<w:spacing w:val=\"40\"/><w:w w:val=\"120\"/>"
                    + "<w:shd w:val=\"clear\" w:color=\"auto\" w:fill=\"FFFF00\"/>"
                    + "<w:vertAlign w:val=\"superscript\"/>");

    private static int count(String s, String sub) {
        int n = 0;
        for (int i = s.indexOf(sub); i >= 0; i = s.indexOf(sub, i + 1)) {
            n++;
        }
        return n;
    }

    private static String part(byte[] zip, String name) throws Exception {
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(zip))) {
            for (ZipEntry e; (e = in.getNextEntry()) != null;) {
                if (e.getName().equals(name)) {
                    return new String(in.readAllBytes(), StandardCharsets.UTF_8);
                }
            }
        }
        throw new AssertionError(name + " missing");
    }

    private static List<String> styleIds(String stylesXml) {
        List<String> ids = new ArrayList<>();
        Matcher m = Pattern.compile("w:styleId=\"([^\"]+)\"").matcher(stylesXml);
        while (m.find()) {
            ids.add(m.group(1));
        }
        return ids;
    }

    @Test
    void repeatedRunStylesShareOneInternedFragmentEach() {
        PartContext ctx = new PartContext();
        RunXml runs = new RunXml(ctx);
        StringBuilder sb = new StringBuilder();
        for (int rep = 0; rep < 20; rep++) {
            for (RunStyle style : fiveStyles()) {
                sb.setLength(0);
                runs.textRun(sb, "run alpha ", style, BODY);
            }
        }
        assertEquals(5, runs.internedCount());
        assertEquals(FIVE_FRAGMENTS, runs.internedFragments());
    }

    @Test
    void repeatedRunStylesEmitIdenticalDocumentAndStylesBytes() throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        StyleSheet sheet = new StyleSheet(BODY);
        try (DocxWriter w = new DocxWriter(out)) {
            w.begin(sheet, null);
            for (int p = 0; p < 20; p++) {
                Paragraph para = new Paragraph();
                for (RunStyle style : fiveStyles()) {
                    para.inlines.add(new Inline.Text("run alpha ", style, null, -1));
                }
                w.block(para);
            }
            w.finish(JsonModel.defaultPage(), null, new Numbering(), sheet, "Interned", "Tester");
        }
        String doc = part(out.toByteArray(), "word/document.xml");
        String styles = part(out.toByteArray(), "word/styles.xml");
        for (String inner : FIVE_FRAGMENTS) {
            assertEquals(20, count(doc, "<w:rPr>" + inner + "</w:rPr>"), inner);
        }
        Set<String> distinct = new LinkedHashSet<>();
        Matcher m = Pattern.compile("<w:rPr>.*?</w:rPr>").matcher(doc);
        while (m.find()) {
            distinct.add(m.group());
        }
        assertEquals(5, distinct.size());
        // Paragraph style definitions are the four defaults only: run
        // formatting never creates a styles.xml definition per occurrence.
        assertEquals(List.of("Normal", "DefaultParagraphFont", "TableNormal", "NoList"), styleIds(styles));
    }

    @Test
    void nearMissStylesAndBasesStayDistinct() {
        PartContext ctx = new PartContext();
        RunXml runs = new RunXml(ctx);
        StringBuilder sb = new StringBuilder();
        RunStyle bold = new RunStyle("Arial", 11, true, false, false, false, 0, -1, 0, false);
        RunStyle boldRed1 = new RunStyle("Arial", 11, true, false, false, false, 0x000001, -1, 0, false);
        RunStyle bold12 = new RunStyle("Arial", 12, true, false, false, false, 0, -1, 0, false);
        RunStyle italic = new RunStyle("Arial", 11, false, true, false, false, 0, -1, 0, false);
        runs.textRun(sb, "x ", bold, BODY);
        runs.textRun(sb, "x ", bold, BODY);
        assertEquals(1, runs.internedCount());
        sb.setLength(0);
        runs.textRun(sb, "x ", boldRed1, BODY);
        assertEquals(2, runs.internedCount());
        assertEquals("<w:b/><w:bCs/><w:color w:val=\"000001\"/>", runs.internedFragments().get(1));
        sb.setLength(0);
        runs.textRun(sb, "x ", bold12, BODY);
        assertEquals(3, runs.internedCount());
        sb.setLength(0);
        runs.textRun(sb, "x ", italic, BODY);
        assertEquals(4, runs.internedCount());
        // Same run style against a different base is a different signature:
        // the size delta against the base must be emitted.
        RunStyle biggerBase = BODY.withSize(14);
        sb.setLength(0);
        runs.textRun(sb, "x ", bold, biggerBase);
        assertEquals(5, runs.internedCount());
        assertEquals("<w:b/><w:bCs/><w:sz w:val=\"22\"/><w:szCs w:val=\"22\"/>",
                runs.internedFragments().get(4));
        // A style equal to its base serialises to nothing, once.
        sb.setLength(0);
        runs.textRun(sb, "plain ", BODY, BODY);
        assertEquals(6, runs.internedCount());
        assertEquals("", runs.internedFragments().get(5));
        assertTrue(!sb.toString().contains("<w:rPr>"), sb.toString());
    }

    @Test
    void textScriptAndDirectionArePartOfTheSignature() {
        PartContext ctx = new PartContext();
        RunXml runs = new RunXml(ctx);
        StringBuilder sb = new StringBuilder();
        runs.textRun(sb, "plain ", BODY, BODY);
        assertEquals(1, runs.internedCount());
        sb.setLength(0);
        runs.textRun(sb, "中文字符", BODY, BODY);
        assertEquals(2, runs.internedCount());
        String cjk = runs.internedFragments().get(1);
        assertTrue(cjk.contains("w:hint=\"eastAsia\""), cjk);
        assertTrue(cjk.contains("w:eastAsia=\"zh-CN\""), cjk);
        sb.setLength(0);
        runs.textRun(sb, "سلام", BODY, BODY);
        assertEquals(3, runs.internedCount());
        assertEquals("<w:rtl/>", runs.internedFragments().get(2));
        assertTrue(sb.toString().contains("<w:rPr><w:rtl/></w:rPr>"), sb.toString());
    }

    @Test
    void fieldRunsShareTheInternedFragment() {
        PartContext ctx = new PartContext();
        RunXml runs = new RunXml(ctx);
        RunStyle bold = new RunStyle("Arial", 11, true, false, false, false, 0, -1, 0, false);
        StringBuilder sb = new StringBuilder();
        runs.field(sb, "PAGE", bold, BODY);
        runs.field(sb, "PAGE", bold, BODY);
        assertEquals(1, runs.internedCount());
        assertEquals(10, count(sb.toString(), "<w:rPr><w:b/><w:bCs/></w:rPr>"));
    }

    @Test
    void paragraphStylesStaySingleDefinitions() throws Exception {
        StyleSheet sheet = new StyleSheet(BODY);
        RunStyle heading = new RunStyle("Arial", 18, true, false, false, false, 0, -1, 0, false);
        StyleSheet.Style first = sheet.use("Heading1", heading);
        assertSame(first, sheet.use("Heading1", heading));
        sheet.use("Title", new RunStyle("Arial", 26, false, false, false, false, 0, -1, 0, false));

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (DocxWriter w = new DocxWriter(out)) {
            w.begin(sheet, null);
            for (int i = 0; i < 3; i++) {
                Paragraph h = new Paragraph();
                h.style = "Heading1";
                h.inlines.add(new Inline.Text("Heading ", heading, null, -1));
                w.block(h);
            }
            for (int i = 0; i < 2; i++) {
                Paragraph t = new Paragraph();
                t.style = "Title";
                t.inlines.add(new Inline.Text("Title ", BODY, null, -1));
                w.block(t);
            }
            w.finish(JsonModel.defaultPage(), null, new Numbering(), sheet, "Paras", "Tester");
        }
        String doc = part(out.toByteArray(), "word/document.xml");
        String styles = part(out.toByteArray(), "word/styles.xml");
        List<String> ids = styleIds(styles);
        assertEquals(ids.size(), new LinkedHashSet<>(ids).size(), styles);
        assertEquals(1, count(styles, "w:styleId=\"Heading1\""));
        assertEquals(1, count(styles, "w:styleId=\"Title\""));
        assertEquals(6, count(styles, "<w:style "));
        assertEquals(3, count(doc, "<w:pStyle w:val=\"Heading1\"/>"));
        assertEquals(2, count(doc, "<w:pStyle w:val=\"Title\"/>"));
    }

    @Test
    void synthFixtureRoundTripsByteIdentically() throws Exception {
        byte[] pdf = resource("/synth/docx-styles/input.pdf");
        byte[] expected = resource("/synth/docx-styles/output.docx");
        byte[] actual;
        try (PDDocument doc = Loader.loadPDF(pdf);
                ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PdfToDocx.convert(doc, out, PdfToDocx.Options.defaults());
            actual = out.toByteArray();
        }
        String actualDoc = part(actual, "word/document.xml");
        String actualStyles = part(actual, "word/styles.xml");
        assertEquals(part(expected, "word/document.xml"), actualDoc);
        assertEquals(part(expected, "word/styles.xml"), actualStyles);
        List<String> ids = styleIds(actualStyles);
        assertEquals(ids.size(), new LinkedHashSet<>(ids).size(), actualStyles);
        assertEquals(List.of("Normal", "DefaultParagraphFont", "TableNormal", "NoList"), ids);
        assertTrue(actualDoc.contains("Alpha"), actualDoc.substring(0, Math.min(400, actualDoc.length())));
        assertTrue(actualDoc.contains("<w:rPr>"));
    }

    private static byte[] resource(String path) throws Exception {
        try (var in = DocxStyleInterningTest.class.getResourceAsStream(path)) {
            assertNotNull(in, path);
            return in.readAllBytes();
        }
    }
}

package stirling.software.officeconvert.html;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.junit.jupiter.api.Test;

import stirling.software.officeconvert.Pictures;
import stirling.software.officeconvert.model.Inline;
import stirling.software.officeconvert.model.Numbering;
import stirling.software.officeconvert.model.Paragraph;
import stirling.software.officeconvert.model.RunStyle;
import stirling.software.officeconvert.model.StyleSheet;

class FormulaHtmlTest {

    private static final String SUBSUP = "<m:sSubSup><m:e><m:r><m:t>x</m:t></m:r></m:e><m:sub><m:r><m:t>i</m:t></m:r></m:sub>"
            + "<m:sup><m:r><m:t>2</m:t></m:r></m:sup></m:sSubSup>";
    private static final String FRAC = "<m:f><m:num><m:r><m:t>a+b</m:t></m:r></m:num><m:den><m:r><m:t>c+d</m:t></m:r></m:den></m:f>";

    private static Paragraph paragraph(String math, String... glyphs) {
        RunStyle style = HtmlWriterTest.TEXT.withMath(math);
        Paragraph p = new Paragraph();
        p.inlines.add(new Inline.Text("Mean ", HtmlWriterTest.TEXT, null, -1));
        for (int i = 0; i < glyphs.length; i++) {
            RunStyle g = i == 0 ? style : style.withVertAlign(i == glyphs.length - 1 ? 1 : -1);
            p.inlines.add(new Inline.Text(glyphs[i], g, null, -1));
        }
        p.inlines.add(new Inline.Text(" here", HtmlWriterTest.TEXT, null, -1));
        return p;
    }

    private static String html(Paragraph p) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (HtmlWriter w = new HtmlWriter(out, Pictures.COMPACT)) {
            StyleSheet styles = new StyleSheet(HtmlWriterTest.TEXT);
            w.begin(styles, null);
            w.block(p);
            w.finish(HtmlWriterTest.page(1), null, new Numbering(), styles, "t", null);
        }
        return out.toString(StandardCharsets.UTF_8);
    }

    @Test
    void aFormulaIsOneMathElementInPlaceOfItsRuns() throws IOException {
        String html = html(paragraph(SUBSUP, "x", "i", "2"));
        assertEquals(1, html.split("<math ", -1).length - 1, html);
        assertTrue(html.contains("<msubsup><mrow><mi>x</mi></mrow><mrow><mi>i</mi></mrow><mrow><mn>2</mn></mrow></msubsup>"), html);
        assertTrue(html.indexOf("Mean") < html.indexOf("<math ") && html.indexOf("</math>") < html.indexOf("here"), html);
        assertFalse(html.contains("<sub>") || html.contains("<sup>"), html);
        assertTrue(html.contains("alttext=\"xi2\""), html);
    }

    @Test
    void fractionRunsBecomeMfrac() throws IOException {
        String html = html(paragraph(FRAC, "a", "+", "b", "c", "+", "d"));
        assertTrue(html.contains("<mfrac>"), html);
        assertEquals(1, html.split("<math ", -1).length - 1, html);
    }

    @Test
    void theSpaceAfterAFormulaIsKept() throws IOException {
        String sub = "<m:sSub><m:e><m:r><m:t>x</m:t></m:r></m:e><m:sub><m:r><m:t>i</m:t></m:r></m:sub></m:sSub>";
        RunStyle style = HtmlWriterTest.TEXT.withMath(sub);
        Paragraph p = new Paragraph();
        p.inlines.add(new Inline.Text("Mean ", HtmlWriterTest.TEXT, null, -1));
        p.inlines.add(new Inline.Text("x", style, null, -1));
        p.inlines.add(new Inline.Text("i ", style.withVertAlign(-1), null, -1));
        p.inlines.add(new Inline.Text("here", HtmlWriterTest.TEXT, null, -1));
        String html = html(p);
        assertTrue(html.contains("</math> here"), html);
    }

    @Test
    void unreadableOmmlKeepsThePlainRuns() throws IOException {
        RunStyle style = HtmlWriterTest.TEXT.withMath("<m:sSubSup><m:e>");
        Paragraph p = new Paragraph();
        p.inlines.add(new Inline.Text("Mean ", HtmlWriterTest.TEXT, null, -1));
        p.inlines.add(new Inline.Text("x", style, null, -1));
        p.inlines.add(new Inline.Text("i", style.withVertAlign(-1), null, -1));
        p.inlines.add(new Inline.Text(" here", HtmlWriterTest.TEXT, null, -1));
        String html = html(p);
        assertFalse(html.contains("<math"), html);
        assertTrue(html.contains("Mean "), html);
        assertTrue(html.contains("<sub>i</sub>") || html.contains(">i<"), html);
    }

    @Test
    void epubChapterCarriesWellFormedMathMl() throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (EpubWriter w = new EpubWriter(out, Pictures.COMPACT)) {
            StyleSheet styles = new StyleSheet(HtmlWriterTest.TEXT);
            w.begin(styles, null);
            w.block(paragraph(FRAC, "a", "+", "b", "c", "+", "d"));
            w.finish(HtmlWriterTest.page(1), null, new Numbering(), styles, "t", null);
        }
        String chapter = null;
        String opf = null;
        try (ZipInputStream z = new ZipInputStream(new ByteArrayInputStream(out.toByteArray()))) {
            for (ZipEntry e; (e = z.getNextEntry()) != null; ) {
                if (e.getName().endsWith(".xhtml")) {
                    String text = new String(z.readAllBytes(), StandardCharsets.UTF_8);
                    if (text.contains("<math")) {
                        chapter = text;
                    }
                }
                if (e.getName().endsWith("content.opf")) {
                    opf = new String(z.readAllBytes(), StandardCharsets.UTF_8);
                }
            }
        }
        assertTrue(chapter != null, "no XHTML chapter contained MathML");
        assertTrue(chapter.contains("<math xmlns=\"http://www.w3.org/1998/Math/MathML\""), chapter);
        assertTrue(chapter.contains("<mfrac>"), chapter);
        assertNotNull(opf, "content.opf missing");
        assertTrue(opf.contains("properties=\"mathml\""), opf);
    }

    @Test
    void epubWithoutMathMlKeepsPlainRunsAndNoManifestProperty() throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (EpubWriter w = new EpubWriter(out, Pictures.COMPACT, EpubWriter.Book.NONE, false)) {
            StyleSheet styles = new StyleSheet(HtmlWriterTest.TEXT);
            w.begin(styles, null);
            w.block(paragraph(FRAC, "a", "+", "b", "c", "+", "d"));
            w.finish(HtmlWriterTest.page(1), null, new Numbering(), styles, "t", null);
        }
        String all = "";
        try (ZipInputStream z = new ZipInputStream(new ByteArrayInputStream(out.toByteArray()))) {
            for (ZipEntry e; (e = z.getNextEntry()) != null; ) {
                all += new String(z.readAllBytes(), StandardCharsets.UTF_8);
            }
        }
        assertFalse(all.contains("<math"), all);
        assertFalse(all.contains("properties=\"mathml\""), all);
        assertTrue(all.contains("Mean") && all.contains("here"), all);
    }
}

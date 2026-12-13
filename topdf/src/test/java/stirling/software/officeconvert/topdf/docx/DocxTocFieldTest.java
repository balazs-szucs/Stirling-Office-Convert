package stirling.software.officeconvert.topdf.docx;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * A Word table of contents is a TOC field whose result spans several paragraphs: each entry is a
 * hyperlink holding the heading text, a tab to a right-aligned dot-leader stop, and a PAGEREF field
 * whose cached result is the page number. There is no field-update engine, and Word refreshes the
 * field on open, so the converter renders the cached result exactly as stored, stale numbers and
 * all, just as a reader that does not update fields shows the last-saved result. Recomputing page
 * numbers would need a second layout pass after pagination is known (and iterating, since the
 * entries themselves paginate), which the single-pass renderer does not do.
 */
final class DocxTocFieldTest {

    @TempDir
    Path dir;

    private static String run(String inner) {
        return "<w:r>" + inner + "</w:r>";
    }

    private static String run(String inner, String rPr) {
        return "<w:r>" + rPr + inner + "</w:r>";
    }

    private static String textRun(String text) {
        return run("<w:t xml:space=\"preserve\">" + text + "</w:t>");
    }

    private static String textRun(String text, String styleId) {
        return run("<w:t xml:space=\"preserve\">" + text + "</w:t>",
                "<w:rPr><w:rStyle w:val=\"" + styleId + "\"/></w:rPr>");
    }

    private static String fld(String type) {
        return run("<w:fldChar w:fldCharType=\"" + type + "\"/>");
    }

    private static String instr(String code) {
        return run("<w:instrText xml:space=\"preserve\"> " + code + " </w:instrText>");
    }

    private static String pageref(String bookmark, String cached) {
        return fld("begin") + instr("PAGEREF " + bookmark + " \\h") + fld("separate") + textRun(cached)
                + fld("end");
    }

    private static String tocEntry(String style, String title, String bookmark, String cached, boolean first,
            boolean last) {
        String inner = (first ? fld("begin") + instr("TOC \\o \"1-2\" \\h \\z \\u") + fld("separate") : "")
                + "<w:hyperlink w:anchor=\"" + bookmark + "\" w:history=\"1\">" + textRun(title, "Hyperlink")
                + run("<w:tab/>") + pageref(bookmark, cached) + "</w:hyperlink>" + (last ? fld("end") : "");
        return "<w:p><w:pPr><w:pStyle w:val=\"" + style + "\"/></w:pPr>" + inner + "</w:p>";
    }

    private static String heading(String style, String title, String bookmark, boolean pageBreakAfter) {
        String out = "<w:p><w:pPr><w:pStyle w:val=\"" + style + "\"/></w:pPr>"
                + "<w:bookmarkStart w:id=\"1\" w:name=\"" + bookmark + "\"/>" + textRun(title)
                + "<w:bookmarkEnd w:id=\"1\"/></w:p>"
                + "<w:p><w:r><w:t>Filler body text for this chapter.</w:t></w:r></w:p>";
        return pageBreakAfter ? out + "<w:p><w:r><w:br w:type=\"page\"/></w:r></w:p>" : out;
    }

    private static String styles() {
        String tabs = "<w:tabs><w:tab w:val=\"right\" w:leader=\"dot\" w:pos=\"9000\"/></w:tabs>";
        return "<w:style w:type=\"paragraph\" w:default=\"1\" w:styleId=\"Normal\">"
                + "<w:name w:val=\"Normal\"/></w:style>"
                + "<w:style w:type=\"paragraph\" w:styleId=\"Heading1\"><w:name w:val=\"heading 1\"/>"
                + "<w:basedOn w:val=\"Normal\"/><w:next w:val=\"Normal\"/><w:pPr><w:keepNext/>"
                + "<w:outlineLvl w:val=\"0\"/><w:spacing w:before=\"240\" w:after=\"120\"/></w:pPr>"
                + "<w:rPr><w:b/><w:sz w:val=\"32\"/></w:rPr></w:style>"
                + "<w:style w:type=\"paragraph\" w:styleId=\"Heading2\"><w:name w:val=\"heading 2\"/>"
                + "<w:basedOn w:val=\"Normal\"/><w:next w:val=\"Normal\"/><w:pPr><w:keepNext/>"
                + "<w:outlineLvl w:val=\"1\"/><w:spacing w:before=\"200\" w:after=\"100\"/></w:pPr>"
                + "<w:rPr><w:b/><w:sz w:val=\"26\"/></w:rPr></w:style>"
                + "<w:style w:type=\"paragraph\" w:styleId=\"TOC1\"><w:name w:val=\"toc 1\"/>"
                + "<w:basedOn w:val=\"Normal\"/><w:pPr><w:spacing w:after=\"60\"/>" + tabs
                + "</w:pPr></w:style>"
                + "<w:style w:type=\"paragraph\" w:styleId=\"TOC2\"><w:name w:val=\"toc 2\"/>"
                + "<w:basedOn w:val=\"Normal\"/><w:pPr><w:spacing w:after=\"60\"/>"
                + "<w:ind w:left=\"360\"/>" + tabs + "</w:pPr></w:style>"
                + "<w:style w:type=\"character\" w:styleId=\"Hyperlink\"><w:name w:val=\"Hyperlink\"/>"
                + "<w:rPr><w:color w:val=\"0563C1\"/><w:u w:val=\"single\"/></w:rPr></w:style>";
    }

    private static String complexBody() {
        return "<w:p><w:pPr><w:pStyle w:val=\"Heading1\"/></w:pPr><w:r><w:t>Contents</w:t></w:r></w:p>"
                + tocEntry("TOC1", "Alpha Chapter", "_TocAlpha", "99", true, false)
                + tocEntry("TOC2", "Beta Section", "_TocBeta", "77", false, false)
                + tocEntry("TOC1", "Gamma Chapter", "_TocGamma", "42", false, true)
                + heading("Heading1", "Alpha Chapter", "_TocAlpha", true)
                + heading("Heading2", "Beta Section", "_TocBeta", true)
                + heading("Heading1", "Gamma Chapter", "_TocGamma", false);
    }

    @Test
    void complexTocFieldRendersItsCachedEntriesVerbatim() throws IOException {
        String body = complexBody();
        DocxDoc.Rendered rendered = DocxDoc.render(dir, "toc-complex",
                new DocxDoc().styles(styles()).body(body).bytes());
        String text = rendered.text();
        String flat = text.replaceAll("\\s+", " ");
        // Headings and their stale cached page numbers, as stored in the field result
        assertTrue(flat.contains("Alpha Chapter") && flat.contains("99"), text);
        assertTrue(flat.contains("Beta Section") && flat.contains("77"), text);
        assertTrue(flat.contains("Gamma Chapter") && flat.contains("42"), text);
        // The field code itself never shows
        assertFalse(text.contains("PAGEREF"), text);
        assertFalse(text.contains("TOC \\o"), text);
        // Dot leaders fill the tab between entry text and page number
        assertTrue(text.contains("......"), text);
        // Page numbers sit at the right tab stop, far right on the page
        List<DocxDoc.Word> words = rendered.words();
        DocxDoc.Word number = null;
        for (DocxDoc.Word w : words) {
            if (w.text().equals("99") && w.page() == 1) {
                number = w;
            }
        }
        assertTrue(number != null && number.x() > 400, String.valueOf(words));
    }

    @Test
    void simpleTocFieldRendersItsCachedEntriesVerbatim() throws IOException {
        String body = "<w:p><w:pPr><w:pStyle w:val=\"TOC1\"/></w:pPr>"
                + "<w:fldSimple w:instr=\" TOC \\o &quot;1-2&quot; \\h \">" + textRun("Alpha Chapter", "Hyperlink")
                + run("<w:tab/>") + textRun("99") + "</w:fldSimple></w:p>"
                + "<w:p><w:pPr><w:pStyle w:val=\"TOC2\"/></w:pPr>"
                + "<w:fldSimple w:instr=\" TOC \\o &quot;1-2&quot; \\h \">" + textRun("Beta Section", "Hyperlink")
                + run("<w:tab/>") + textRun("77") + "</w:fldSimple></w:p>"
                + heading("Heading1", "Alpha Chapter", "_TocAlpha", true)
                + heading("Heading2", "Beta Section", "_TocBeta", false);
        String text = DocxDoc.render(dir, "toc-simple", new DocxDoc().styles(styles()).body(body).bytes()).text();
        String flat = text.replaceAll("\\s+", " ");
        assertTrue(flat.contains("Alpha Chapter") && flat.contains("99"), text);
        assertTrue(flat.contains("Beta Section") && flat.contains("77"), text);
        assertTrue(text.contains("......"), text);
        assertFalse(text.contains("TOC \\o"), text);
    }

    @Test
    void sdtWrappedTocFieldRendersItsCachedEntries() throws IOException {
        String inner = tocEntry("TOC1", "Alpha Chapter", "_TocAlpha", "99", true, false)
                + tocEntry("TOC1", "Gamma Chapter", "_TocGamma", "42", false, true);
        String body = "<w:sdt><w:sdtPr><w:docPartObj><w:docPartGallery w:val=\"Table of Contents\"/>"
                + "</w:docPartObj></w:sdtPr><w:sdtContent>" + inner + "</w:sdtContent></w:sdt>"
                + heading("Heading1", "Alpha Chapter", "_TocAlpha", true)
                + heading("Heading1", "Gamma Chapter", "_TocGamma", false);
        String text = DocxDoc.render(dir, "toc-sdt", new DocxDoc().styles(styles()).body(body).bytes()).text();
        String flat = text.replaceAll("\\s+", " ");
        assertTrue(flat.contains("Alpha Chapter") && flat.contains("99"), text);
        assertTrue(flat.contains("Gamma Chapter") && flat.contains("42"), text);
        assertTrue(text.contains("......"), text);
        assertFalse(text.contains("PAGEREF"), text);
    }

    @Test
    void hyperlinkFieldEntriesAndSimplePagerefsRenderTheirCachedNumbers() throws IOException {
        String hyperlinkField = "<w:p><w:pPr><w:pStyle w:val=\"TOC1\"/></w:pPr>" + fld("begin")
                + instr("TOC \\o \"1-2\" \\h") + fld("separate") + fld("begin")
                + instr("HYPERLINK \\l \"_TocAlpha\"") + fld("separate") + textRun("Alpha Chapter")
                + run("<w:tab/>") + pageref("_TocAlpha", "99") + fld("end") + fld("end") + "</w:p>";
        String simplePageref = "<w:p><w:pPr><w:pStyle w:val=\"TOC1\"/></w:pPr>"
                + "<w:hyperlink w:anchor=\"_TocGamma\">" + textRun("Gamma Chapter") + run("<w:tab/>")
                + "<w:fldSimple w:instr=\" PAGEREF _TocGamma \\h \">" + textRun("42") + "</w:fldSimple>"
                + "</w:hyperlink></w:p>";
        String body = hyperlinkField + simplePageref
                + heading("Heading1", "Alpha Chapter", "_TocAlpha", true)
                + heading("Heading1", "Gamma Chapter", "_TocGamma", false);
        String text = DocxDoc.render(dir, "toc-fields", new DocxDoc().styles(styles()).body(body).bytes()).text();
        String flat = text.replaceAll("\\s+", " ");
        assertTrue(flat.contains("Alpha Chapter") && flat.contains("99"), text);
        assertTrue(flat.contains("Gamma Chapter") && flat.contains("42"), text);
        assertTrue(text.contains("......"), text);
        assertFalse(text.contains("HYPERLINK"), text);
        assertFalse(text.contains("PAGEREF"), text);
    }

    @Test
    void compactRunsCarryingFieldCharsRenderTheirCachedEntries() throws IOException {
        String compact = run("<w:fldChar w:fldCharType=\"begin\"/>"
                + "<w:instrText xml:space=\"preserve\"> TOC \\o \"1-2\" \\h </w:instrText>"
                + "<w:fldChar w:fldCharType=\"separate\"/>");
        String body = "<w:p><w:pPr><w:pStyle w:val=\"TOC1\"/></w:pPr>" + compact
                + "<w:hyperlink w:anchor=\"_TocAlpha\">" + textRun("Alpha Chapter") + run("<w:tab/>")
                + run("<w:fldChar w:fldCharType=\"begin\"/>"
                        + "<w:instrText xml:space=\"preserve\"> PAGEREF _TocAlpha \\h </w:instrText>"
                        + "<w:fldChar w:fldCharType=\"separate\"/>")
                + textRun("99")
                + run("<w:fldChar w:fldCharType=\"end\"/>") + "</w:hyperlink>"
                + run("<w:fldChar w:fldCharType=\"end\"/>") + "</w:p>"
                + heading("Heading1", "Alpha Chapter", "_TocAlpha", false);
        String text = DocxDoc.render(dir, "toc-compact", new DocxDoc().styles(styles()).body(body).bytes()).text();
        String flat = text.replaceAll("\\s+", " ");
        assertTrue(flat.contains("Alpha Chapter") && flat.contains("99"), text);
        assertTrue(text.contains("......"), text);
        assertFalse(text.contains("PAGEREF"), text);
    }

    @Test
    void synthTocFieldResourceRendersItsCachedEntries() throws IOException {
        byte[] docx;
        try (var in = getClass().getResourceAsStream("/synth/toc-field/input.docx")) {
            assertTrue(in != null, "synth/toc-field/input.docx missing");
            docx = in.readAllBytes();
        }
        String text = DocxDoc.render(dir, "toc-synth", docx).text();
        String flat = text.replaceAll("\\s+", " ");
        assertTrue(flat.contains("Alpha Chapter") && flat.contains("99"), text);
        assertTrue(flat.contains("Beta Section") && flat.contains("77"), text);
        assertTrue(flat.contains("Gamma Chapter") && flat.contains("42"), text);
        assertTrue(text.contains("......"), text);
        assertFalse(text.contains("PAGEREF"), text);
    }

    @Test
    void tocFieldWithoutACachedResultShowsNoEntriesAndNoFieldCode() throws IOException {
        String body = "<w:p>" + fld("begin") + instr("TOC \\o \"1-2\" \\h \\z \\u") + fld("end") + "</w:p>"
                + heading("Heading1", "Alpha Chapter", "_TocAlpha", false);
        String text = DocxDoc.render(dir, "toc-empty", new DocxDoc().styles(styles()).body(body).bytes()).text();
        // No stored result to show, and no recomputation: the heading itself still renders
        assertTrue(text.contains("Alpha Chapter"), text);
        assertFalse(text.contains("TOC \\o"), text);
        assertFalse(text.contains("PAGEREF"), text);
    }
}

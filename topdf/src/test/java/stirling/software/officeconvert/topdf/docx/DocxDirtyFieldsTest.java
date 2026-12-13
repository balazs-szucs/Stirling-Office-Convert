package stirling.software.officeconvert.topdf.docx;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Field dirtiness semantics: a field whose containing {@code w:fldChar} (begin or separate)
 * or {@code w:fldSimple} carries {@code w:dirty="true"}, or whose document settings carry
 * {@code <w:updateFields w:val="true"/>}, is stale by declaration: Word recomputes it on open.
 * The converter honours that trigger for the field types it can compute from stored document
 * properties (the DATE/TIME/AUTHOR/TITLE/DOCPROPERTY family applied through {@code FieldValues}):
 * a triggered field with a cached result shows the recomputed value, a triggered field whose value
 * cannot be computed keeps its cached result rather than going blank, and an untriggered field
 * keeps its cached result exactly as stored. The PAGE family (PAGE/NUMPAGES/SECTIONPAGES) is
 * volatile by nature and is recomputed against this document's own pagination whether or not it
 * is marked dirty, as before. Fields the converter cannot compute (TOC, PAGEREF, HYPERLINK
 * targets, IF, EQ with a result, AUTONUM with a result, and similar) keep their cached result
 * even when dirty or when updateFields is set; recomputing them would need pagination or an
 * evaluation engine this single-pass renderer does not have.
 */
final class DocxDirtyFieldsTest {

    @TempDir
    Path dir;

    private static String fldChar(String type, boolean dirty) {
        return "<w:r><w:fldChar w:fldCharType=\"" + type + "\"" + (dirty ? " w:dirty=\"true\"" : "")
                + "/></w:r>";
    }

    private static String instr(String code) {
        return "<w:r><w:instrText xml:space=\"preserve\"> " + code + " </w:instrText></w:r>";
    }

    private static String resultRun(String text) {
        return "<w:r><w:t xml:space=\"preserve\">" + text + "</w:t></w:r>";
    }

    private static String complex(String label, String instr, String cached, boolean dirty,
            boolean dirtySeparate) {
        return "<w:p>" + resultRun(label + " ")
                + "<w:r><w:fldChar w:fldCharType=\"begin\"" + (dirty ? " w:dirty=\"true\"" : "")
                + "/></w:r>"
                + instr(instr)
                + "<w:r><w:fldChar w:fldCharType=\"separate\"" + (dirtySeparate ? " w:dirty=\"true\"" : "")
                + "/></w:r>"
                + resultRun(cached) + fldChar("end", false) + "</w:p>";
    }

    private static String simple(String label, String instr, String cached, boolean dirty) {
        return "<w:p>" + resultRun(label + " ") + "<w:fldSimple w:instr=\" " + instr + " \""
                + (dirty ? " w:dirty=\"true\"" : "") + ">" + resultRun(cached)
                + "</w:fldSimple></w:p>";
    }

    private static void coreProps(DocxDoc doc) {
        doc.zip().put("docProps/core.xml",
                "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                        + "<cp:coreProperties xmlns:cp=\"http://schemas.openxmlformats.org/package/2006/metadata/core-properties\""
                        + " xmlns:dc=\"http://purl.org/dc/elements/1.1/\" xmlns:dcterms=\"http://purl.org/dc/terms/\""
                        + " xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\"><dc:title>Quarterly plan</dc:title>"
                        + "<dc:creator>Ann Example</dc:creator><dcterms:created xsi:type=\"dcterms:W3CDTF\">2020-01-02T03:04:05Z"
                        + "</dcterms:created><dcterms:modified xsi:type=\"dcterms:W3CDTF\">2021-03-04T13:05:00Z</dcterms:modified>"
                        + "</cp:coreProperties>");
    }

    private static DocxDoc settingsDoc(String updateFieldsVal) {
        DocxDoc doc = new DocxDoc();
        if (updateFieldsVal != null) {
            doc.part("settings.xml", "settings",
                    "application/vnd.openxmlformats-officedocument.wordprocessingml.settings+xml",
                    "<w:settings " + DocxDoc.NS + "><w:updateFields w:val=\"" + updateFieldsVal
                            + "\"/></w:settings>");
        }
        coreProps(doc);
        return doc;
    }

    private static String flat(String text) {
        return text.replaceAll("\\s+", " ");
    }

    @Test
    void dirtyFieldsRefreshCleanFieldsKeepTheirCachedResult() throws IOException {
        String body = complex("cleanDate", "DATE \\@ \"yyyy-MM-dd\"", "STALECLEANDATE", false, false)
                + complex("dirtyDate", "DATE \\@ \"yyyy-MM-dd\"", "STALEDIRTYDATE", true, false)
                + complex("dirtySep", "DATE \\@ \"yyyy\"", "STALEDIRTYSEP", false, true)
                + simple("cleanAuthor", "AUTHOR", "STALECLEANAUTHOR", false)
                + simple("dirtyAuthor", "AUTHOR", "STALEDIRTYAUTHOR", true)
                + simple("dirtyMissing", "DOCPROPERTY &quot;NoSuchProp&quot;", "KEEPMISSINGCACHED", true)
                + complex("cleanPage", "PAGE", "98", false, false)
                + simple("cleanPages", "NUMPAGES", "97", false)
                + "<w:p><w:bookmarkStart w:id=\"1\" w:name=\"_Target\"/>" + resultRun("Target heading")
                + "<w:bookmarkEnd w:id=\"1\"/></w:p>"
                + complex("dirtyPageref", "PAGEREF _Target \\h", "99", true, false);
        String text = flat(DocxDoc.render(dir, "dirty", settingsDoc(null).body(body).bytes()).text());

        // Untriggered stored fields keep the cached result word for word
        assertTrue(text.contains("cleanDate STALECLEANDATE"), text);
        assertTrue(text.contains("cleanAuthor STALECLEANAUTHOR"), text);
        // Dirty stored fields are recomputed from the stored properties (modified 2021-03-04, creator Ann Example)
        assertTrue(text.contains("dirtyDate 2021-03-04"), text);
        assertFalse(text.contains("STALEDIRTYDATE"), text);
        // Dirtiness on the separate fldChar counts too
        assertTrue(text.contains("dirtySep 2021"), text);
        assertFalse(text.contains("STALEDIRTYSEP"), text);
        assertTrue(text.contains("dirtyAuthor Ann Example"), text);
        assertFalse(text.contains("STALEDIRTYAUTHOR"), text);
        // A dirty field with no computable value keeps its cached result instead of vanishing
        assertTrue(text.contains("dirtyMissing KEEPMISSINGCACHED"), text);
        // PAGE/NUMPAGES are volatile: recomputed against this pagination even when clean
        assertTrue(text.contains("cleanPage 1"), text);
        assertFalse(text.contains("98"), text);
        assertTrue(text.contains("cleanPages 1"), text);
        assertFalse(text.contains("97"), text);
        // PAGEREF cannot be computed here: its cached result stands even when dirty
        assertTrue(text.contains("dirtyPageref 99"), text);
    }

    @Test
    void updateFieldsSettingRefreshesCleanStoredFields() throws IOException {
        String body = complex("updDate", "DATE \\@ \"yyyy-MM-dd\"", "STALEUPDATEFIELD", false, false)
                + simple("updTitle", "TITLE", "STALETITLE", false)
                + "<w:p><w:bookmarkStart w:id=\"1\" w:name=\"_Target\"/>" + resultRun("Target heading")
                + "<w:bookmarkEnd w:id=\"1\"/></w:p>"
                + complex("updPageref", "PAGEREF _Target \\h", "99", false, false);
        String text = flat(DocxDoc.render(dir, "updatefields",
                settingsDoc("true").body(body).bytes()).text());
        assertTrue(text.contains("updDate 2021-03-04"), text);
        assertFalse(text.contains("STALEUPDATEFIELD"), text);
        assertTrue(text.contains("updTitle Quarterly plan"), text);
        assertFalse(text.contains("STALETITLE"), text);
        // updateFields does not invent values for fields the converter cannot compute
        assertTrue(text.contains("updPageref 99"), text);
    }

    @Test
    void updateFieldsOffKeepsCachedResults() throws IOException {
        String body = simple("offAuthor", "AUTHOR", "STALEOFFAUTHOR", false)
                + complex("offDate", "DATE \\@ \"yyyy\"", "STALEOFFDATE", false, false);
        String text = flat(DocxDoc.render(dir, "updateoff",
                settingsDoc("false").body(body).bytes()).text());
        assertTrue(text.contains("offAuthor STALEOFFAUTHOR"), text);
        assertTrue(text.contains("offDate STALEOFFDATE"), text);
    }

    @Test
    void dirtyDateInAHeaderRefreshesToo() throws IOException {
        String header = "<w:p>" + resultRun("HDRclean ")
                + "<w:fldSimple w:instr=\" DATE \\@ &quot;yyyy&quot; \">"
                + resultRun("1998") + "</w:fldSimple>" + resultRun(" HDRdirty ")
                + "<w:fldSimple w:instr=\" DATE \\@ &quot;yyyy&quot; \" w:dirty=\"true\">"
                + resultRun("1999") + "</w:fldSimple></w:p>";
        String sect = "<w:sectPr><w:headerReference w:type=\"default\" r:id=\"rIdheader1xml\"/>"
                + "<w:pgSz w:w=\"12240\" w:h=\"15840\"/><w:pgMar w:top=\"1440\" w:right=\"1440\" w:bottom=\"1440\""
                + " w:left=\"1440\" w:header=\"720\" w:footer=\"720\" w:gutter=\"0\"/></w:sectPr>";
        DocxDoc doc = settingsDoc(null).header("header1.xml", header).body(DocxDoc.p("Body"))
                .section(sect);
        String text = flat(DocxDoc.render(dir, "dirty-header", doc.bytes()).text());
        assertTrue(text.contains("HDRclean 1998"), text);
        assertTrue(text.contains("HDRdirty 2021"), text);
        assertFalse(text.contains("1999"), text);
    }

    @Test
    void synthDirtyFieldsResource() throws IOException {
        byte[] docx;
        try (var in = getClass().getResourceAsStream("/synth/dirty-fields/input.docx")) {
            assertTrue(in != null, "synth/dirty-fields/input.docx missing");
            docx = in.readAllBytes();
        }
        String text = flat(DocxDoc.render(dir, "dirty-synth", docx).text());
        assertTrue(text.contains("cleanDate STALECLEANDATE"), text);
        assertTrue(text.contains("dirtyDate 2021-03-04"), text);
        assertFalse(text.contains("STALEDIRTYDATE"), text);
        assertTrue(text.contains("dirtyAuthor Ann Example"), text);
        assertTrue(text.contains("cleanPage 1"), text);
        assertTrue(text.contains("dirtyPageref 99"), text);
    }
}

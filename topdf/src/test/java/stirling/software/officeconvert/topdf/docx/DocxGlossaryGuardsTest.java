package stirling.software.officeconvert.topdf.docx;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.topdf.testing.Fixtures;

// The glossary part holds building blocks (Quick Parts, autotext) for later insertion: it is not part of the
// document body, and parts under glossary/ must never supply the main document's definitions or its headers.
// A subdocument's content lives in a separate file: a w:subDoc reference must be warned about, never resolved
// to a same-named part inside this package.
class DocxGlossaryGuardsTest {

    @TempDir
    Path dir;

    private static String stylesXml(String sz) {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?><w:styles " + DocxDoc.NS + ">"
                + "<w:docDefaults><w:rPrDefault><w:rPr><w:sz w:val=\"" + sz + "\"/><w:szCs w:val=\"" + sz
                + "\"/></w:rPr></w:rPrDefault></w:docDefaults>"
                + "<w:style w:type=\"paragraph\" w:default=\"1\" w:styleId=\"Normal\"><w:name w:val=\"Normal\"/>"
                + "<w:rPr><w:sz w:val=\"" + sz + "\"/></w:rPr></w:style></w:styles>";
    }

    private static final String STYLES_CT =
            "application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml";

    private static String glossaryDocumentXml() {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?><w:document " + DocxDoc.NS
                + "><w:body><w:p><w:r><w:t>GLOSSARYSECRET</w:t></w:r></w:p></w:body></w:document>";
    }

    private static String styledP(String text) {
        return "<w:p><w:pPr><w:pStyle w:val=\"Normal\"/></w:pPr><w:r><w:t>" + text + "</w:t></w:r></w:p>";
    }

    // Document styles at 12pt (sz 24); glossary styles at 36pt (sz 72), referenced only from the glossary part
    private DocxDoc withGlossary() {
        DocxDoc doc = new DocxDoc();
        doc.zip().put("word/styles.xml", stylesXml("24"));
        doc.zip().override("/word/styles.xml", STYLES_CT);
        doc.zip().put("word/glossary/styles.xml", stylesXml("72"));
        doc.zip().override("/word/glossary/styles.xml", STYLES_CT);
        doc.zip().put("word/glossary/document.xml", glossaryDocumentXml());
        doc.zip().override("/word/glossary/document.xml",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document.glossary+xml");
        doc.zip().relationship("/word/glossary/document.xml", "rIdGStyles", Fixtures.REL + "styles", "styles.xml",
                false);
        return doc;
    }

    private void mainRels(DocxDoc doc, String rels) {
        doc.zip().put("word/_rels/document.xml.rels",
                "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                        + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                        + rels + "</Relationships>");
    }

    private static String rel(String id, String type, String target) {
        return "<Relationship Id=\"" + id + "\" Type=\"" + Fixtures.REL + type + "\" Target=\"" + target + "\"/>";
    }

    private static boolean warned(DocxDoc.Rendered r, String needle) {
        return r.result().warnings().stream().anyMatch(w -> w.contains(needle));
    }

    private static float fontSize(Path pdf, String token) throws IOException {
        float[] found = {0};
        try (PDDocument d = Loader.loadPDF(pdf.toFile())) {
            new PDFTextStripper() {
                @Override
                protected void writeString(String text, List<TextPosition> positions) {
                    for (TextPosition p : positions) {
                        if (token.contains(p.getUnicode())) {
                            found[0] = p.getFontSize();
                        }
                    }
                }
            }.getText(d);
        }
        return found[0];
    }

    @Test
    void aCanonicalGlossaryNeitherStylesNorShowsInTheDocument() throws IOException {
        DocxDoc doc = withGlossary();
        doc.zip().relationship("/word/document.xml", "rIdMainStyles", Fixtures.REL + "styles", "styles.xml", false);
        doc.zip().relationship("/word/document.xml", "rIdGloss", Fixtures.REL + "glossaryDocument",
                "glossary/document.xml", false);
        DocxDoc.Rendered r = DocxDoc.render(dir, "canonical", doc.body(styledP("MAINBODY")).bytes());
        assertEquals(12f, fontSize(r.pdf(), "MAINBODY"), 0.5f);
        assertFalse(r.text().contains("GLOSSARYSECRET"), r.text());
        assertFalse(r.result().truncated(), r.result().warnings().toString());
        assertTrue(r.result().warnings().isEmpty(), r.result().warnings().toString());
    }

    @Test
    void glossaryStylesNamedFirstDoNotOverrideDocumentStyles() throws IOException {
        DocxDoc doc = withGlossary();
        mainRels(doc, rel("rIdG", "styles", "glossary/styles.xml") + rel("rIdS", "styles", "styles.xml")
                + rel("rIdGloss", "glossaryDocument", "glossary/document.xml"));
        DocxDoc.Rendered r = DocxDoc.render(dir, "glossfirst", doc.body(styledP("MAINBODY")).bytes());
        assertEquals(12f, fontSize(r.pdf(), "MAINBODY"), 0.5f);
        assertFalse(r.text().contains("GLOSSARYSECRET"), r.text());
        assertTrue(warned(r, "glossary part named as the document's styles"), r.result().warnings().toString());
        assertTrue(r.result().truncated());
    }

    @Test
    void glossaryStylesAloneDoNotBecomeDocumentStyles() throws IOException {
        DocxDoc doc = withGlossary();
        mainRels(doc, rel("rIdG", "styles", "glossary/styles.xml"));
        DocxDoc.Rendered r = DocxDoc.render(dir, "glossonly", doc.body(styledP("MAINBODY")).bytes());
        // the converter's own default size, not the glossary's 36pt
        assertEquals(10f, fontSize(r.pdf(), "MAINBODY"), 0.5f);
        assertTrue(warned(r, "glossary part named as the document's styles"), r.result().warnings().toString());
        assertTrue(r.result().truncated());
    }

    @Test
    void aGlossaryPartNamedAsAHeaderIsNotShown() throws IOException {
        DocxDoc doc = withGlossary();
        doc.zip().put("word/glossary/document.xml", "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<w:hdr " + DocxDoc.NS + "><w:p><w:r><w:t>GLOSSARYSECRET</w:t></w:r></w:p></w:hdr>");
        doc.zip().relationship("/word/document.xml", "rIdHdrGloss", Fixtures.REL + "header",
                "glossary/document.xml", false);
        String sect = "<w:sectPr><w:headerReference w:type=\"default\" r:id=\"rIdHdrGloss\"/>"
                + "<w:pgSz w:w=\"12240\" w:h=\"15840\"/><w:pgMar w:top=\"1440\" w:right=\"1440\""
                + " w:bottom=\"1440\" w:left=\"1440\" w:header=\"720\" w:footer=\"720\" w:gutter=\"0\"/></w:sectPr>";
        DocxDoc.Rendered r = DocxDoc.render(dir, "glossheader", doc.body(DocxDoc.p("BODYONLY")).section(sect).bytes());
        assertTrue(r.text().contains("BODYONLY"), r.text());
        assertFalse(r.text().contains("GLOSSARYSECRET"), r.text());
        assertTrue(warned(r, "glossary part was not shown"), r.result().warnings().toString());
        assertTrue(r.result().truncated());
    }

    @Test
    void anExternalSubdocumentIsWarnedAndNeverInlined() throws IOException {
        DocxDoc doc = new DocxDoc();
        doc.zip().put("word/subdoc.xml", "<?xml version=\"1.0\"?><w:document " + DocxDoc.NS
                + "><w:body><w:p><w:r><w:t>WRONGFILE</w:t></w:r></w:p></w:body></w:document>");
        doc.relationship("rIdSub", Fixtures.REL + "subDocument", "file:///evil/sub.docx", true);
        String body = DocxDoc.p("BEFORE") + "<w:p><w:subDoc r:id=\"rIdSub\"/></w:p>" + DocxDoc.p("AFTER");
        DocxDoc.Rendered r = DocxDoc.render(dir, "subext", doc.body(body).bytes());
        assertTrue(r.text().contains("BEFORE") && r.text().contains("AFTER"), r.text());
        assertFalse(r.text().contains("WRONGFILE"), r.text());
        assertTrue(warned(r, "A subdocument was not shown"), r.result().warnings().toString());
        assertTrue(r.result().truncated());
    }

    @Test
    void anInternalSubdocumentPartIsNotInlinedEither() throws IOException {
        DocxDoc doc = new DocxDoc();
        doc.zip().put("word/subdoc.xml", "<?xml version=\"1.0\"?><w:document " + DocxDoc.NS
                + "><w:body><w:p><w:r><w:t>WRONGFILE</w:t></w:r></w:p></w:body></w:document>");
        doc.zip().override("/word/subdoc.xml",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml");
        doc.relationship("rIdSub", Fixtures.REL + "subDocument", "subdoc.xml", false);
        String body = DocxDoc.p("BEFORE") + "<w:p><w:subDoc r:id=\"rIdSub\"/></w:p>" + DocxDoc.p("AFTER");
        DocxDoc.Rendered r = DocxDoc.render(dir, "subint", doc.body(body).bytes());
        assertTrue(r.text().contains("BEFORE") && r.text().contains("AFTER"), r.text());
        assertFalse(r.text().contains("WRONGFILE"), r.text());
        assertTrue(warned(r, "A subdocument was not shown"), r.result().warnings().toString());
        assertTrue(r.result().truncated());
    }

    @Test
    void aSubdocumentWithoutARelationshipIsWarnedInsteadOfDroppedSilently() throws IOException {
        String body = DocxDoc.p("BEFORE") + "<w:p><w:subDoc r:id=\"rIdMissing\"/></w:p>"
                + "<w:subDoc r:id=\"rIdMissing\"/>" + DocxDoc.p("AFTER");
        DocxDoc.Rendered r = DocxDoc.render(dir, "submissing", new DocxDoc().body(body).bytes());
        assertTrue(r.text().contains("BEFORE") && r.text().contains("AFTER"), r.text());
        assertTrue(warned(r, "A subdocument was not shown"), r.result().warnings().toString());
        assertTrue(r.result().truncated());
    }

    @Test
    void aSubdocumentWhoseRelationshipIsNotASubdocumentIsWarned() throws IOException {
        DocxDoc doc = new DocxDoc();
        doc.zip().put("word/styles.xml", stylesXml("24"));
        doc.zip().override("/word/styles.xml", STYLES_CT);
        doc.zip().relationship("/word/document.xml", "rIdStyles", Fixtures.REL + "styles", "styles.xml", false);
        String body = DocxDoc.p("BEFORE") + "<w:p><w:subDoc r:id=\"rIdStyles\"/></w:p>" + DocxDoc.p("AFTER");
        DocxDoc.Rendered r = DocxDoc.render(dir, "subconfused", doc.body(body).bytes());
        assertTrue(r.text().contains("BEFORE") && r.text().contains("AFTER"), r.text());
        assertTrue(warned(r, "A subdocument was not shown"), r.result().warnings().toString());
        assertTrue(r.result().truncated());
    }
}

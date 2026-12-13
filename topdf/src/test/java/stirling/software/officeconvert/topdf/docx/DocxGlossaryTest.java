package stirling.software.officeconvert.topdf.docx;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.topdf.OfficeToPdf;
import stirling.software.officeconvert.topdf.testing.Fixtures;

class DocxGlossaryTest {

    private static final String REL = Fixtures.REL;

    @TempDir
    Path dir;

    private static String style(String id, String halfPts, String color, boolean def) {
        return "<w:style w:type=\"paragraph\" w:default=\"" + (def ? "1" : "0") + "\" w:styleId=\"" + id + "\">"
                + "<w:name w:val=\"" + id + "\"/><w:pPr/><w:rPr><w:sz w:val=\"" + halfPts + "\"/>"
                + (color == null ? "" : "<w:color w:val=\"" + color + "\"/>") + "</w:rPr></w:style>";
    }

    private static String styledP(String styleId, String text) {
        return "<w:p><w:pPr><w:pStyle w:val=\"" + styleId + "\"/></w:pPr><w:r><w:t>" + text + "</w:t></w:r></w:p>";
    }

    private static String glossaryDocument(String text) {
        return "<?xml version=\"1.0\"?><w:document " + DocxDoc.NS + "><w:body>"
                + "<w:p><w:r><w:t>" + text + "</w:t></w:r></w:p></w:body></w:document>";
    }

    private static void addGlossary(Fixtures.Zip z) {
        z.put("word/glossary/document.xml", glossaryDocument("GLOSSARYWORD"));
        z.put("word/glossary/styles.xml", "<?xml version=\"1.0\"?><w:styles " + DocxDoc.NS + ">"
                + "<w:docDefaults><w:rPrDefault><w:rPr><w:sz w:val=\"72\"/></w:rPr></w:rPrDefault></w:docDefaults>"
                + style("Normal", "72", "FF0000", true) + style("GlossaryOnly", "72", "FF0000", false)
                + "</w:styles>");
        z.override("/word/glossary/document.xml",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml");
        z.override("/word/glossary/styles.xml",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml");
        z.relationship("/word/glossary/document.xml", "rIdGStyles", REL + "styles", "styles.xml", false);
        z.relationship("/", "rIdGlossary", REL + "glossaryDocument", "word/glossary/document.xml", false);
    }

    private static float fontSizeOf(Path pdf, char ch) throws IOException {
        float[] size = {-1f};
        try (PDDocument d = Loader.loadPDF(Files.readAllBytes(pdf))) {
            PDFTextStripper s = new PDFTextStripper() {
                @Override
                protected void writeString(String text, List<TextPosition> positions) throws IOException {
                    for (TextPosition p : positions) {
                        if (size[0] < 0 && p.getUnicode().indexOf(ch) >= 0) {
                            size[0] = p.getFontSize();
                        }
                    }
                    super.writeString(text, positions);
                }
            };
            s.getText(d);
        }
        return size[0];
    }

    private static void assertSubdocumentNamedOnce(DocxDoc.Rendered r) {
        long named = r.result().warnings().stream()
                .filter(w -> w.toLowerCase(java.util.Locale.ROOT).contains("subdocument")).count();
        assertEquals(1, named, r.result().warnings().toString());
    }

    @Test
    void glossaryBuildingBlocksDoNotRenderOrRestyleTheDocument() throws Exception {
        DocxDoc doc = new DocxDoc();
        doc.styles(style("Normal", "20", null, true));
        doc.body(styledP("Normal", "MAINWORD"));
        Fixtures.Zip z = Fixtures.edit(doc.bytes());
        addGlossary(z);
        DocxDoc.Rendered r = DocxDoc.render(dir, "glossary", z.bytes());
        assertTrue(r.text().contains("MAINWORD"), r.text());
        assertFalse(r.text().contains("GLOSSARYWORD"), r.text());
        assertEquals(10f, fontSizeOf(r.pdf(), 'M'), 0.5f, r.text());
    }

    @Test
    void aStylesRelationshipIntoTheGlossaryDoesNotRestyleTheDocument() throws Exception {
        DocxDoc doc = new DocxDoc();
        doc.styles(style("Normal", "20", null, true));
        doc.body(styledP("Normal", "MAINWORD"));
        Fixtures.Zip z = Fixtures.edit(doc.bytes());
        addGlossary(z);
        // A styles relationship listed before the real one, aimed at the glossary's own styles (36pt)
        String rels = z.text("word/_rels/document.xml.rels");
        String bad = "<Relationship Id=\"rIdBadStyles\" Type=\"" + REL + "styles\""
                + " Target=\"glossary/styles.xml\"/>";
        z.put("word/_rels/document.xml.rels", rels.replaceFirst("<Relationships[^>]*>", "$0" + bad));
        DocxDoc.Rendered r = DocxDoc.render(dir, "glossary-styles", z.bytes());
        assertTrue(r.text().contains("MAINWORD"), r.text());
        assertEquals(10f, fontSizeOf(r.pdf(), 'M'), 0.5f, "glossary styles restyled the main text");
    }

    @Test
    void aGlossaryOnlyStyleDoesNotRestyleTheDocument() throws Exception {
        DocxDoc doc = new DocxDoc();
        doc.styles(style("Normal", "20", null, true));
        doc.body(styledP("GlossaryOnly", "MAINWORD"));
        Fixtures.Zip z = Fixtures.edit(doc.bytes());
        addGlossary(z);
        DocxDoc.Rendered r = DocxDoc.render(dir, "glossary-only", z.bytes());
        assertTrue(r.text().contains("MAINWORD"), r.text());
        assertEquals(10f, fontSizeOf(r.pdf(), 'M'), 0.5f, "glossary-only style was applied");
    }

    @Test
    void aPackageNamingTheGlossaryAsItsMainPartDoesNotRenderTheGlossary() throws Exception {
        DocxDoc doc = new DocxDoc();
        doc.body(DocxDoc.p("MAINWORD"));
        Fixtures.Zip z = Fixtures.edit(doc.bytes());
        addGlossary(z);
        String rels = z.text("_rels/.rels").replace("word/document.xml", "word/glossary/document.xml");
        z.put("_rels/.rels", rels);
        DocxDoc.Rendered r = DocxDoc.render(dir, "glossary-main", z.bytes());
        assertTrue(r.text().contains("MAINWORD"), r.text());
        assertFalse(r.text().contains("GLOSSARYWORD"), r.text());
    }

    @Test
    void aLinkedSubdocumentIsNamedAndLeftOut() throws Exception {
        DocxDoc doc = new DocxDoc();
        doc.relationship("rIdSub", REL + "subDocument", "\\\\server\\share\\sub.docx", true);
        doc.body(DocxDoc.p("BEFORE") + "<w:p><w:subDoc r:id=\"rIdSub\"/></w:p>" + DocxDoc.p("AFTER"));
        DocxDoc.Rendered r = DocxDoc.render(dir, "subdoc", doc.bytes());
        assertTrue(r.text().contains("BEFORE") && r.text().contains("AFTER"), r.text());
        assertTrue(r.result().warnings().stream().anyMatch(w -> w.contains("subdocuments (not loaded)")),
                r.result().warnings().toString());
        assertSubdocumentNamedOnce(r);
    }

    @Test
    void aSubdocumentWithNoRelationshipIsNamedAndLeftOut() throws Exception {
        DocxDoc doc = new DocxDoc();
        doc.body(DocxDoc.p("BEFORE") + "<w:p><w:subDoc r:id=\"rIdMissing\"/></w:p>" + DocxDoc.p("AFTER"));
        DocxDoc.Rendered r = DocxDoc.render(dir, "subdoc-missing", doc.bytes());
        assertTrue(r.text().contains("BEFORE") && r.text().contains("AFTER"), r.text());
        assertTrue(r.result().warnings().stream().anyMatch(w -> w.contains("A subdocument was left out")),
                r.result().warnings().toString());
        assertSubdocumentNamedOnce(r);
    }

    @Test
    void aSubdocumentTypedAsAHyperlinkIsNamedAndLeftOut() throws Exception {
        DocxDoc doc = new DocxDoc();
        doc.relationship("rIdSub", REL + "hyperlink", "http://example.invalid/sub.docx", true);
        doc.body(DocxDoc.p("BEFORE") + "<w:p><w:subDoc r:id=\"rIdSub\"/></w:p>" + DocxDoc.p("AFTER"));
        DocxDoc.Rendered r = DocxDoc.render(dir, "subdoc-mistyped", doc.bytes());
        assertTrue(r.text().contains("BEFORE") && r.text().contains("AFTER"), r.text());
        assertTrue(r.result().warnings().stream().anyMatch(w -> w.contains("A subdocument was left out")),
                r.result().warnings().toString());
        assertSubdocumentNamedOnce(r);
    }

    @Test
    void aBodyLevelSubdocumentWithNoRelationshipIsNamedAndLeftOut() throws Exception {
        DocxDoc doc = new DocxDoc();
        doc.body(DocxDoc.p("BEFORE") + "<w:subDoc r:id=\"rIdMissing\"/>" + DocxDoc.p("AFTER"));
        DocxDoc.Rendered r = DocxDoc.render(dir, "subdoc-body", doc.bytes());
        assertTrue(r.text().contains("BEFORE") && r.text().contains("AFTER"), r.text());
        assertTrue(r.result().warnings().stream().anyMatch(w -> w.contains("A subdocument was left out")),
                r.result().warnings().toString());
    }

    @Test
    void theSynthGlossaryFixtureConvertsAsItsOutputPdfShows() throws Exception {
        byte[] input;
        byte[] expected;
        try (InputStream in = getClass().getResourceAsStream("/synth/glossary/input.docx")) {
            assertTrue(in != null, "synth/glossary/input.docx is missing");
            input = in.readAllBytes();
        }
        try (InputStream in = getClass().getResourceAsStream("/synth/glossary/output.pdf")) {
            assertTrue(in != null, "synth/glossary/output.pdf is missing");
            expected = in.readAllBytes();
        }
        Path inPath = Fixtures.write(dir, "synth-glossary.docx", input);
        Path outPath = dir.resolve("synth-glossary.pdf");
        OfficeToPdf.Result result = OfficeToPdf.convert(inPath, outPath);
        String text = textOf(outPath);
        assertEquals(normalize(textOfBytes(expected)), normalize(text), text);
        assertTrue(text.contains("MAINWORD") && text.contains("BEFORE") && text.contains("AFTER"), text);
        assertFalse(text.contains("GLOSSARYWORD"), text);
        assertEquals(10f, fontSizeOf(outPath, 'M'), 0.5f, "glossary styles restyled the main text");
        assertTrue(result.warnings().stream().anyMatch(w -> w.contains("subdocuments (not loaded)")),
                result.warnings().toString());
        assertTrue(result.warnings().stream().anyMatch(w -> w.contains("A subdocument was left out")),
                result.warnings().toString());
    }

    private static String normalize(String s) {
        return s.replaceAll("\\s+", " ").strip();
    }

    private static String textOf(Path pdf) throws IOException {
        try (PDDocument d = Loader.loadPDF(Files.readAllBytes(pdf))) {
            return new PDFTextStripper().getText(d);
        }
    }

    private static String textOfBytes(byte[] pdf) throws IOException {
        try (PDDocument d = Loader.loadPDF(pdf)) {
            return new PDFTextStripper().getText(d);
        }
    }
}

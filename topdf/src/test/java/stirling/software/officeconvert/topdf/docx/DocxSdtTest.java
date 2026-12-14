package stirling.software.officeconvert.topdf.docx;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.topdf.OfficeToPdf;
import stirling.software.officeconvert.topdf.testing.Fixtures;

class DocxSdtTest {

    private static final String W14 = "xmlns:w14=\"http://schemas.microsoft.com/office/word/2010/wordml\"";

    private static final String STORE = "{11111111-1111-1111-1111-111111111111}";

    private static final String CHECKED = "\u2612";

    private static final String UNCHECKED = "\u2610";

    @TempDir
    Path dir;

    private static String r(String text) {
        return "<w:r><w:t xml:space=\"preserve\">" + DocxDoc.escape(text) + "</w:t></w:r>";
    }

    private static int count(String text, String token) {
        int seen = 0;
        for (int at = text.indexOf(token); at >= 0; at = text.indexOf(token, at + token.length())) {
            seen++;
        }
        return seen;
    }

    private String render(String name, byte[] docx) throws IOException {
        return DocxDoc.render(dir, name, docx).text();
    }

    private static DocxDoc boundDoc(String value, String agree) {
        DocxDoc doc = new DocxDoc();
        doc.zip().put("word/customXml/item1.xml",
                "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?><root><value>" + value
                        + "</value><agree>" + agree + "</agree></root>");
        doc.zip().put("word/customXml/itemProps1.xml",
                "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                        + "<ds:datastoreItem xmlns:ds=\"http://schemas.openxmlformats.org/office2006/customXml\" "
                        + "ds:itemID=\"" + STORE + "\"/>");
        doc.zip().override("/word/customXml/item1.xml", "application/xml");
        doc.zip().override("/word/customXml/itemProps1.xml",
                "application/vnd.openxmlformats-officedocument.customXmlProperties+xml");
        doc.relationship("rIdCustomXml1", Fixtures.REL + "customXml", "customXml/item1.xml", false);
        return doc;
    }

    private static String binding(String xpath, String store) {
        return "<w:dataBinding w:xpath=\"" + xpath + "\" w:storeItemID=\"" + store + "\"/>";
    }

    private static String inlineSdt(String pr, String runs) {
        return "<w:sdt><w:sdtPr>" + pr + "</w:sdtPr><w:sdtContent>" + runs + "</w:sdtContent></w:sdt>";
    }

    @Test
    void blockAndInlineTagsRenderTheirContentOnce() throws IOException {
        String body = "<w:sdt><w:sdtPr><w:richText/></w:sdtPr><w:sdtContent>"
                + DocxDoc.p("BLOCK-RICH-ONE") + DocxDoc.p("BLOCK-RICH-TWO") + "</w:sdtContent></w:sdt>"
                + "<w:p>" + r("BEFORE ") + inlineSdt("<w:text/>", r("INLINE-PLAIN")) + r(" AFTER") + "</w:p>"
                + "<w:sdt><w:sdtContent>" + r("BLOCK-RUNS") + "</w:sdtContent></w:sdt>"
                + "<w:p>" + r("A:") + "<w:customXml w:element=\"root\">"
                + inlineSdt("", r("CUSTOMXML-INLINE")) + "</w:customXml>" + r(":Z") + "</w:p>"
                + "<w:customXml w:element=\"root\">" + DocxDoc.p("CUSTOMXML-BLOCK") + "</w:customXml>"
                + "<w:tbl><w:tr><w:tc><w:sdt><w:sdtContent>" + DocxDoc.p("CELL-BLOCK-SDT")
                + "</w:sdtContent></w:sdt></w:tc><w:tc><w:p>" + r("CELL-INLINE-")
                + inlineSdt("", r("SDT")) + "</w:p></w:tc></w:tr></w:tbl>"
                + "<w:sdt><w:sdtContent><w:tbl><w:tr><w:tc>" + DocxDoc.p("WRAPPED-TABLE-CELL")
                + "</w:tc></w:tr></w:tbl></w:sdtContent></w:sdt>";
        String text = render("once", new DocxDoc().body(body).bytes());
        for (String token : new String[] {"BLOCK-RICH-ONE", "BLOCK-RICH-TWO", "BEFORE", "INLINE-PLAIN",
                "AFTER", "BLOCK-RUNS", "CUSTOMXML-INLINE", "CUSTOMXML-BLOCK", "CELL-BLOCK-SDT",
                "CELL-INLINE-", "WRAPPED-TABLE-CELL"}) {
            assertEquals(1, count(text, token), token + " in " + text);
        }
    }

    private static String checkbox(String checked, String state, String runs) {
        String seen = checked == null ? "" : "<w14:checked w14:val=\"" + checked + "\"/>";
        String code = state == null ? "" : "<w14:state w14:val=\"" + state + "\"/>";
        return "<w:p " + W14 + "><w:sdt><w:sdtPr><w14:checkbox>" + seen + code + "</w14:checkbox></w:sdtPr>"
                + "<w:sdtContent>" + runs + "</w:sdtContent></w:sdt></w:p>";
    }

    @Test
    void checkboxGlyphFollowsCheckedState() throws IOException {
        String body = checkbox("1", "2612", r("")) + checkbox("0", "2610", r(""))
                + checkbox("1", "2612", r(CHECKED)) + checkbox("0", "2610", r(UNCHECKED))
                + checkbox("1", "2612", r(UNCHECKED)) + checkbox(null, "2612", r(""))
                + checkbox(null, "2610", r(""))
                + "<w:sdt><w:sdtPr " + W14 + "><w14:checkbox><w14:checked w14:val=\"1\"/></w14:checkbox>"
                + "</w:sdtPr></w:sdt>";
        String text = render("checkbox", new DocxDoc().body(body).bytes());
        // Empty and mismatched tags draw the state glyph once; stored glyphs are not doubled
        assertEquals(5, count(text, CHECKED), text);
        assertEquals(3, count(text, UNCHECKED), text);
    }

    @Test
    void placeholderPromptsAreNotPrinted() throws IOException {
        String body = "<w:p>" + inlineSdt("<w:showingPlcHdr/><w:text/>", r("PLACEHOLDER-W")) + "</w:p>"
                + "<w:p " + W14 + ">" + inlineSdt("<w14:showingPlcHdr/><w:text/>", r("PLACEHOLDER-W14"))
                + "</w:p>"
                + "<w:p>" + inlineSdt("<w:showingPlText/><w:text/>", r("PLACEHOLDER-PLTEXT")) + "</w:p>"
                + "<w:sdt><w:sdtPr><w:showingPlcHdr/><w:text/></w:sdtPr><w:sdtContent>"
                + DocxDoc.p("PLACEHOLDER-BLOCK") + "</w:sdtContent></w:sdt>"
                + "<w:p>" + inlineSdt("<w:showingPlcHdr w:val=\"false\"/><w:text/>", r("REAL-TEXT")) + "</w:p>"
                // A form field written by this converter shows its placeholder as field text
                + "<w:p>" + inlineSdt("<w:tag w:val=\"pdf-form-field?kind=text&amp;placeholder=1&amp;name=mail\"/>"
                        + "<w:showingPlcHdr/><w:text/>", r("FIELD-PROMPT")) + "</w:p>";
        String text = render("placeholder", new DocxDoc().body(body).bytes());
        assertFalse(text.contains("PLACEHOLDER"), text);
        assertEquals(1, count(text, "REAL-TEXT"), text);
        assertEquals(1, count(text, "FIELD-PROMPT"), text);
    }

    @Test
    void dataBindingReadsTheCustomXmlStore() throws IOException {
        DocxDoc doc = boundDoc("BOUND-VALUE", "true");
        String body = "<w:p>" + r("B:")
                + inlineSdt(binding("/root/value", STORE) + "<w:text/>", r("STORED-VALUE")) + "</w:p>"
                + "<w:p>" + r("E:")
                + inlineSdt(binding("/root/value/text()", STORE) + "<w:text/>", r("")) + "</w:p>"
                + "<w:p>" + r("D:")
                + inlineSdt(binding("//value", STORE) + "<w:text/>", r("STORED-DESC")) + "</w:p>"
                + "<w:sdt><w:sdtPr>" + binding("/root/value", STORE) + "<w:text/></w:sdtPr><w:sdtContent>"
                + DocxDoc.p("BLOCK-STORED") + "</w:sdtContent></w:sdt>";
        String text = render("bound", doc.body(body).bytes());
        assertEquals(4, count(text, "BOUND-VALUE"), text);
        assertFalse(text.contains("STORED-VALUE"), text);
        assertFalse(text.contains("BLOCK-STORED"), text);
        assertFalse(text.contains("STORED-DESC"), text);
    }

    @Test
    void dataBindingFallsBackToStoredText() throws IOException {
        DocxDoc doc = boundDoc("BOUND-VALUE", "false");
        String body = "<w:p>" + r("M:")
                + inlineSdt(binding("/root/value", "{99999999-9999-9999-9999-999999999999}") + "<w:text/>",
                        r("STORED-ONLY"))
                + "</w:p>"
                + "<w:p>" + r("N:")
                + inlineSdt(binding("/root/missing", STORE) + "<w:text/>", r("STORED-NODE")) + "</w:p>"
                + "<w:sdt><w:sdtPr>" + binding("/root/value", "{99999999-9999-9999-9999-999999999999}")
                + "<w:text/></w:sdtPr><w:sdtContent>" + DocxDoc.p("BLOCK-CACHED")
                + "</w:sdtContent></w:sdt>"
                + "<w:p " + W14 + ">" + r("C:") + "<w:sdt><w:sdtPr>"
                + binding("/root/agree", STORE)
                + "<w14:checkbox><w14:checked w14:val=\"1\"/></w14:checkbox></w:sdtPr><w:sdtContent>"
                + r(CHECKED) + "</w:sdtContent></w:sdt></w:p>";
        String text = render("fallback", doc.body(body).bytes());
        assertEquals(1, count(text, "STORED-ONLY"), text);
        assertEquals(1, count(text, "STORED-NODE"), text);
        assertEquals(1, count(text, "BLOCK-CACHED"), text);
        assertFalse(text.contains("BOUND-VALUE"), text);
        // The bound false outranks the stored checked flag and its glyph
        assertEquals(1, count(text, UNCHECKED), text);
        assertEquals(0, count(text, CHECKED), text);
    }

    @Test
    void lockedPlaceholderTagsRenderTheirStoredText() throws IOException {
        // 55966.docx shape: contentLocked showingPlcHdr tags whose stored text is the body copy
        String lock = "<w:lock w:val=\"contentLocked\"/><w:showingPlcHdr/>";
        String body = "<w:p>" + r("BEFORE ")
                + inlineSdt(lock + "<w:placeholder><w:docPart w:val=\"DefaultPlaceholder_1\"/></w:placeholder>"
                        + "<w:text w:multiLine=\"1\"/>", r("LOCKED-INLINE")) + r(" AFTER") + "</w:p>"
                + "<w:sdt><w:sdtPr>" + lock + "<w:text w:multiLine=\"1\"/></w:sdtPr><w:sdtContent>"
                + DocxDoc.p("LOCKED-BLOCK") + "</w:sdtContent></w:sdt>";
        String text = render("locked", new DocxDoc().body(body).bytes());
        assertEquals(1, count(text, "LOCKED-INLINE"), text);
        assertEquals(1, count(text, "LOCKED-BLOCK"), text);
    }

    @Test
    void boundDateIsFormattedAndBlankBoundFallsBack() throws IOException {
        // 52449.docx shape: the store holds the raw ISO value, the tag shows it formatted
        DocxDoc doc = boundDoc("2012-01-11T00:00:00", "");
        String datePr = binding("/root/value", STORE)
                + "<w:date w:fullDate=\"2012-01-11T00:00:00Z\"><w:dateFormat w:val=\"dd-MM-yyyy\"/></w:date>";
        String body = "<w:p>" + r("D:")
                + inlineSdt(datePr, r("STORED-DATE")) + "</w:p>"
                + "<w:p>" + r("B:")
                + inlineSdt(binding("/root/agree", STORE) + "<w:text/>", r("STORED-BLANK")) + "</w:p>";
        String text = render("bounddate", doc.body(body).bytes());
        assertEquals(1, count(text, "11-01-2012"), text);
        assertFalse(text.contains("2012-01-11T00:00:00"), text);
        assertFalse(text.contains("STORED-DATE"), text);
        assertEquals(1, count(text, "STORED-BLANK"), text);
    }

    @Test
    void synthTrioAgreesWithTheConverter() throws IOException {
        byte[] input;
        try (InputStream in = getClass().getResourceAsStream("/synth/sdt-blocks/input.docx")) {
            assertTrue(in != null, "synth input.docx is missing");
            input = in.readAllBytes();
        }
        Path out = dir.resolve("trio.pdf");
        OfficeToPdf.convert(Fixtures.write(dir, "trio.docx", input), out,
                OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        String fresh;
        try (PDDocument d = Loader.loadPDF(Files.readAllBytes(out))) {
            fresh = new PDFTextStripper().getText(d);
        }
        String expected;
        try (InputStream in = getClass().getResourceAsStream("/synth/sdt-blocks/output.pdf")) {
            assertTrue(in != null, "synth output.pdf is missing");
            try (PDDocument d = Loader.loadPDF(in.readAllBytes())) {
                expected = new PDFTextStripper().getText(d);
            }
        }
        for (String token : new String[] {"BLOCK-RICH-ONE", "INLINE-PLAIN", "BOUND-VALUE"}) {
            assertEquals(1, count(fresh, token), token + " in " + fresh);
            assertEquals(count(fresh, token), count(expected, token), token + " in trio output");
        }
        assertEquals(1, count(fresh, CHECKED), fresh);
        assertEquals(1, count(fresh, UNCHECKED), fresh);
        assertFalse(fresh.contains("PLACEHOLDER"), fresh);
        assertFalse(fresh.contains("STORED-VALUE"), fresh);
    }
}

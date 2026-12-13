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

// customXml range markup beyond the plain block and run wrappers: runs sitting where blocks
// belong, the inserted-range spellings, and the moved-from and deleted ranges print nowhere
class DocxCustomXmlRangesTest {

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

    private String renderBody(String name, String body) throws IOException {
        return render(name, new DocxDoc().body(body).bytes());
    }

    private static String cx(String inner) {
        return "<w:customXml w:element=\"root\">" + inner + "</w:customXml>";
    }

    private static String tbl(String cellInner) {
        return "<w:tbl><w:tr><w:tc>" + cellInner + "</w:tc></w:tr></w:tbl>";
    }

    private static void once(String text, String... tokens) {
        for (String token : tokens) {
            assertEquals(1, count(text, token), token + " in " + text);
        }
    }

    @Test
    void blockTagsHoldParagraphsAndRunsAlike() throws IOException {
        String body = cx(DocxDoc.p("CXBLOCKP"))
                + cx(r("CXBLOCKRUNS"))
                + "<w:customXmlIns w:id=\"1\">" + DocxDoc.p("CXINSBLOCKP") + "</w:customXmlIns>"
                + "<w:ins w:id=\"2\">" + r("INSBLOCKRUNS") + "</w:ins>"
                + "<w:moveTo w:id=\"3\">" + r("MOVETOBLOCKRUNS") + "</w:moveTo>"
                + "<w:smartTag>" + r("SMARTBLOCKRUNS") + "</w:smartTag>"
                + "<w:sdt><w:sdtContent>" + r("SDTBLOCKRUNS") + "</w:sdtContent></w:sdt>"
                + cx("<w:sdt><w:sdtContent>" + DocxDoc.p("CXSDTP") + "</w:sdtContent></w:sdt>")
                + "<w:sdt><w:sdtContent>" + cx(r("SDTCXRUNS")) + "</w:sdtContent></w:sdt>"
                + cx(cx(DocxDoc.p("CXNESTP")))
                + cx(cx(r("CXNESTRUNS")))
                + cx(r("CXBOTH ") + DocxDoc.p("CXBOTHPTWO"));
        String text = renderBody("blocks", body);
        once(text, "CXBLOCKP", "CXBLOCKRUNS", "CXINSBLOCKP", "INSBLOCKRUNS", "MOVETOBLOCKRUNS",
                "SMARTBLOCKRUNS", "SDTBLOCKRUNS", "CXSDTP", "SDTCXRUNS", "CXNESTP", "CXNESTRUNS",
                "CXBOTHPTWO");
    }

    @Test
    void inlineTagsHoldTheirRunsOnce() throws IOException {
        String body = "<w:p>" + cx(r("CXINLRUN")) + "</w:p>"
                + "<w:p><w:customXmlIns w:id=\"1\">" + r("CXINSINLINE") + "</w:customXmlIns></w:p>"
                + "<w:p>" + cx(cx(r("CXNESTINLINE"))) + "</w:p>"
                + "<w:p><w:sdt><w:sdtContent>" + cx(r("SDTCXINLINE")) + "</w:sdtContent></w:sdt></w:p>"
                + "<w:p>" + cx("<w:sdt><w:sdtContent>" + r("CXSDTINLINE")
                        + "</w:sdtContent></w:sdt>") + "</w:p>"
                + "<w:p>" + cx(DocxDoc.p("CXFOLDP")) + "</w:p>";
        String text = renderBody("inline", body);
        once(text, "CXINLRUN", "CXINSINLINE", "CXNESTINLINE", "SDTCXINLINE", "CXSDTINLINE", "CXFOLDP");
    }

    @Test
    void movedFromAndDeletedRangesPrintNowhere() throws IOException {
        String body = "<w:moveFromRangeStart w:id=\"1\"/>" + DocxDoc.p("MFRBLOCKGONE")
                + "<w:moveFromRangeEnd w:id=\"1\"/>"
                + "<w:customXmlMoveFromRangeStart w:id=\"2\"/>" + DocxDoc.p("CXMFPAIRGONE")
                + "<w:customXmlMoveFromRangeEnd w:id=\"2\"/>"
                + "<w:customXmlDelRangeStart w:id=\"3\"/>" + DocxDoc.p("CXDELRANGEGONE")
                + "<w:customXmlDelRangeEnd w:id=\"3\"/>"
                + "<w:p><w:moveFromRangeStart w:id=\"4\"/>" + r("MFRINLINEGONE")
                + "<w:moveFromRangeEnd w:id=\"4\"/></w:p>"
                + "<w:p><w:customXmlMoveFromRangeStart w:id=\"5\"/>" + r("CXMFINLINEGONE")
                + "<w:customXmlMoveFromRangeEnd w:id=\"5\"/></w:p>"
                + "<w:p><w:customXmlDelRangeStart w:id=\"6\"/>" + r("CXDELINLINEGONE")
                + "<w:customXmlDelRangeEnd w:id=\"6\"/></w:p>"
                + "<w:p>" + r("KEPTBEFORE ")
                + "<w:moveFromRangeStart w:id=\"7\"/>" + r("MIDGONE") + "<w:moveFromRangeEnd w:id=\"7\"/>"
                + r(" ANDKEEPAFTER") + "</w:p>"
                + "<w:p><w:moveFromRangeStart w:id=\"8\"/>" + r("MOVEDTEXT")
                + "<w:moveFromRangeEnd w:id=\"8\"/></w:p>"
                + "<w:p><w:moveToRangeStart w:id=\"8\"/>" + r("MOVEDTEXT")
                + "<w:moveToRangeEnd w:id=\"8\"/></w:p>"
                + "<w:moveFrom w:id=\"9\">" + r("MOVEFROMWRAPGONE") + "</w:moveFrom>"
                + "<w:p><w:moveFromRange w:id=\"10\">" + r("MFRWRAPGONE") + "</w:moveFromRange></w:p>"
                + DocxDoc.p("STILLHERE");
        String text = renderBody("hidden", body);
        for (String token : new String[] {"MFRBLOCKGONE", "CXMFPAIRGONE", "CXDELRANGEGONE",
                "MFRINLINEGONE", "CXMFINLINEGONE", "CXDELINLINEGONE", "MIDGONE", "MOVEFROMWRAPGONE",
                "MFRWRAPGONE"}) {
            assertEquals(0, count(text, token), token + " in " + text);
        }
        // The moved text prints once, at its destination; the text around a hidden range stays
        once(text, "MOVEDTEXT", "KEPTBEFORE", "ANDKEEPAFTER", "STILLHERE");
    }

    @Test
    void insertedAndMovedToRangesStillPrint() throws IOException {
        String body = "<w:customXmlInsRangeStart w:id=\"1\"/>" + DocxDoc.p("CXINSRANGEBLOCK")
                + "<w:customXmlInsRangeEnd w:id=\"1\"/>"
                + "<w:moveToRangeStart w:id=\"2\"/>" + DocxDoc.p("MTPAIRBLOCK")
                + "<w:moveToRangeEnd w:id=\"2\"/>"
                + "<w:customXmlMoveToRangeStart w:id=\"3\"/>" + DocxDoc.p("CXMTBLOCK")
                + "<w:customXmlMoveToRangeEnd w:id=\"3\"/>"
                + "<w:p><w:customXmlInsRangeStart w:id=\"4\"/>" + r("CXINSRANGEINLINE")
                + "<w:customXmlInsRangeEnd w:id=\"4\"/></w:p>"
                + "<w:p><w:customXmlMoveToRangeStart w:id=\"5\"/>" + r("CXMTINLINE")
                + "<w:customXmlMoveToRangeEnd w:id=\"5\"/></w:p>";
        String text = renderBody("shown", body);
        once(text, "CXINSRANGEBLOCK", "MTPAIRBLOCK", "CXMTBLOCK", "CXINSRANGEINLINE", "CXMTINLINE");
    }

    @Test
    void unclosedHiddenRangeHidesOnlyItsParagraph() throws IOException {
        String body = "<w:p><w:moveFromRangeStart w:id=\"1\"/>" + r("UNCLOSEDGONE") + "</w:p>"
                + DocxDoc.p("NEXTPARA");
        String text = renderBody("unclosed", body);
        assertEquals(0, count(text, "UNCLOSEDGONE"), text);
        once(text, "NEXTPARA");
    }

    @Test
    void customXmlInTablesHoldsRowsCellsAndRuns() throws IOException {
        String body = tbl(cx(DocxDoc.p("CELLCXP")))
                + tbl(cx(r("CELLCXRUNS")))
                + tbl("<w:customXmlIns w:id=\"1\">" + DocxDoc.p("CELLCXINSP") + "</w:customXmlIns>")
                + tbl("<w:p><w:customXmlIns w:id=\"2\">" + r("CELLCXINSINLINE")
                        + "</w:customXmlIns></w:p>")
                + "<w:tbl>" + cx("<w:tr><w:tc>" + DocxDoc.p("ROWCXPARA") + "</w:tc></w:tr>") + "</w:tbl>"
                + "<w:tbl><w:customXmlIns w:id=\"3\"><w:tr><w:tc>" + DocxDoc.p("ROWCXINS")
                        + "</w:tc></w:tr></w:customXmlIns></w:tbl>"
                + "<w:tbl><w:tr>" + cx("<w:tc>" + DocxDoc.p("CELLWRAPCX") + "</w:tc>") + "</w:tr></w:tbl>"
                + "<w:tbl><w:smartTag><w:tr><w:tc>" + DocxDoc.p("ROWSMART")
                        + "</w:tc></w:tr></w:smartTag></w:tbl>"
                + cx(tbl(DocxDoc.p("TBLCX")))
                + "<w:tbl><w:customXmlDelRangeStart w:id=\"4\"/><w:tr><w:tc>"
                + DocxDoc.p("ROWDELGONE") + "</w:tc></w:tr><w:customXmlDelRangeEnd w:id=\"4\"/></w:tbl>"
                + "<w:tbl><w:tr><w:moveFromRangeStart w:id=\"5\"/><w:tc>" + DocxDoc.p("CELLGONE")
                + "</w:tc><w:moveFromRangeEnd w:id=\"5\"/></w:tr></w:tbl>"
                + tbl("<w:p><w:moveFromRangeStart w:id=\"6\"/>" + r("CELLINLINEGONE")
                        + "<w:moveFromRangeEnd w:id=\"6\"/></w:p>");
        String text = renderBody("tables", body);
        once(text, "CELLCXP", "CELLCXRUNS", "CELLCXINSP", "CELLCXINSINLINE", "ROWCXPARA", "ROWCXINS",
                "CELLWRAPCX", "ROWSMART", "TBLCX");
        for (String token : new String[] {"ROWDELGONE", "CELLGONE", "CELLINLINEGONE"}) {
            assertEquals(0, count(text, token), token + " in " + text);
        }
    }

    private static final String SECT = "<w:sectPr><w:pgSz w:w=\"12240\" w:h=\"15840\"/><w:pgMar w:top=\"1440\""
            + " w:right=\"1440\" w:bottom=\"1440\" w:left=\"1440\" w:header=\"720\" w:footer=\"720\" w:gutter=\"0\"/>"
            + "<w:headerReference w:type=\"default\" r:id=\"rIdheader1xml\"/>"
            + "<w:footerReference w:type=\"default\" r:id=\"rIdfooter1xml\"/></w:sectPr>";

    @Test
    void customXmlInHeadersAndFooters() throws IOException {
        DocxDoc doc = new DocxDoc().body(DocxDoc.p("BODYONE")).section(SECT)
                .header("header1.xml", cx(DocxDoc.p("HDRCXP")) + cx(r("HDRCXRUNS"))
                        + "<w:customXmlIns w:id=\"1\">" + DocxDoc.p("HDRCXINSP") + "</w:customXmlIns>"
                        + cx(cx(DocxDoc.p("HDRCXNEST")))
                        + "<w:p>" + cx(r("HDRINLINE")) + "</w:p>"
                        + tbl(DocxDoc.p("HDRTBLCX"))
                        + "<w:moveFromRangeStart w:id=\"2\"/>" + DocxDoc.p("HDRMFRGONE")
                        + "<w:moveFromRangeEnd w:id=\"2\"/>")
                .footer("footer1.xml", cx(DocxDoc.p("FTRCXP")) + cx(r("FTRCXRUNS"))
                        + "<w:p><w:customXmlIns w:id=\"3\">" + r("FTRCXINSINLINE")
                        + "</w:customXmlIns></w:p>");
        String text = render("headfoot", doc.bytes());
        once(text, "HDRCXP", "HDRCXRUNS", "HDRCXINSP", "HDRCXNEST", "HDRINLINE", "HDRTBLCX",
                "FTRCXP", "FTRCXRUNS", "FTRCXINSINLINE", "BODYONE");
        assertEquals(0, count(text, "HDRMFRGONE"), text);
    }

    @Test
    void customXmlInFootnote() throws IOException {
        String body = "<w:p>" + r("NOTEREF") + "<w:r><w:footnoteReference w:id=\"1\"/></w:r></w:p>";
        String text = render("note", new DocxDoc().body(body)
                .footnotes("<w:footnote w:id=\"1\">" + cx(DocxDoc.p("NOTECXP"))
                        + "<w:customXmlIns w:id=\"1\">" + DocxDoc.p("NOTECXINSP") + "</w:customXmlIns>"
                        + "</w:footnote>"
                        + "<w:footnote w:id=\"0\" w:type=\"separator\">" + r("SEP") + "</w:footnote>")
                .bytes());
        once(text, "NOTECXP", "NOTECXINSP");
    }

    @Test
    void synthTrioAgreesWithTheConverter() throws IOException {
        byte[] input;
        try (InputStream in = getClass().getResourceAsStream("/synth/customxml-ranges/input.docx")) {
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
        try (InputStream in = getClass().getResourceAsStream("/synth/customxml-ranges/output.pdf")) {
            assertTrue(in != null, "synth output.pdf is missing");
            try (PDDocument d = Loader.loadPDF(in.readAllBytes())) {
                expected = new PDFTextStripper().getText(d);
            }
        }
        for (String token : new String[] {"CXBLOCKP", "CXBLOCKRUNS", "CXINSBLOCKP", "MOVEDHEREBLOCK",
                "CXINLINE", "CXINSINLINE", "MOVEDHEREINLINE", "CELLCXRUNS", "ROWCXINS", "HDRCXP",
                "FTRCXP"}) {
            assertEquals(1, count(fresh, token), token + " in " + fresh);
            assertEquals(count(fresh, token), count(expected, token), token + " in trio output");
        }
        for (String token : new String[] {"MOVEDAWAYBLOCK", "MOVEDAWAYINLINE"}) {
            assertEquals(0, count(fresh, token), token + " in " + fresh);
            assertEquals(0, count(expected, token), token + " in trio output");
        }
        assertFalse(fresh.contains("PLACEHOLDER"), fresh);
    }
}

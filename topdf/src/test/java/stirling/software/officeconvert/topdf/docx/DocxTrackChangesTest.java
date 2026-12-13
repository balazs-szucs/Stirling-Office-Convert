package stirling.software.officeconvert.topdf.docx;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// Tracked changes are rendered in Word's final view: inserted and moved-to text is shown as
// normal text, deleted and moved-from text is left out, and no revision marks are drawn
class DocxTrackChangesTest {

    private static final String A = "w:author=\"A\" w:id=\"1\" w:date=\"2026-01-01T00:00:00Z\"";

    private static final String A2 = "w:author=\"A\" w:date=\"2026-01-01T00:00:00Z\"";

    private static final String SEPARATORS = "<w:footnote w:type=\"separator\" w:id=\"-1\"><w:p><w:r><w:separator/>"
            + "</w:r></w:p></w:footnote><w:footnote w:type=\"continuationSeparator\" w:id=\"0\"><w:p><w:r>"
            + "<w:continuationSeparator/></w:r></w:p></w:footnote>";

    @TempDir
    Path dir;

    private static String run(String text) {
        return "<w:r><w:t xml:space=\"preserve\">" + text + "</w:t></w:r>";
    }

    private static String delRun(String text) {
        return "<w:r><w:delText xml:space=\"preserve\">" + text + "</w:delText></w:r>";
    }

    private static String para(String inner) {
        return "<w:p>" + inner + "</w:p>";
    }

    private static void assertFinalView(String text, String[] shown, String[] hidden) {
        for (String s : shown) {
            assertTrue(text.contains(s), "missing final-view text " + s + " in: " + text);
        }
        for (String s : hidden) {
            assertFalse(text.contains(s), "deleted text leaked into final view: " + s + " in: " + text);
        }
    }

    @Test
    void insertedAndMovedToTextShownDeletedAndMovedFromHidden() throws IOException {
        String body = para(run("Alpha ")
                + "<w:ins " + A + ">" + run("INSAAA ") + "</w:ins>"
                + "<w:del " + A + ">" + delRun("DELAAA ") + "</w:del>"
                + "<w:moveTo " + A + ">" + run("TOAAAA ") + "</w:moveTo>"
                + "<w:moveFrom " + A + ">" + run("FROMAAAA ") + "</w:moveFrom>"
                + delRun("BAREDEL ")
                + run("Omega"))
                + para(run("Beta ")
                        + "<w:del " + A + ">" + run("DELWT ") + "</w:del>"
                        + "<w:moveFrom " + A + ">" + delRun("FROMDT ") + "</w:moveFrom>"
                        + run("End"));
        String text = DocxDoc.render(dir, "inline", new DocxDoc().body(body).bytes()).text();
        assertFinalView(text, new String[] {"Alpha", "INSAAA", "TOAAAA", "Omega", "Beta"},
                new String[] {"DELAAA", "FROMAAAA", "BAREDEL", "DELWT", "FROMDT"});
    }

    @Test
    void blockLevelInsertedParagraphsShownDeletedOnesHidden() throws IOException {
        String body = DocxDoc.p("KeepOne")
                + "<w:ins " + A + ">" + DocxDoc.p("BLOCKINS") + "</w:ins>"
                + "<w:del " + A + ">" + DocxDoc.p("BLOCKDEL") + "</w:del>"
                + "<w:moveTo " + A + ">" + DocxDoc.p("TOBLK") + "</w:moveTo>"
                + "<w:moveFrom " + A + ">" + DocxDoc.p("FROMBLK") + "</w:moveFrom>"
                + DocxDoc.p("KeepTwo")
                + "<w:p><w:pPr><w:rPr><w:del " + A + "/></w:rPr></w:pPr>" + run("JOINONE ") + "</w:p>"
                + DocxDoc.p("JOINTWO");
        String text = DocxDoc.render(dir, "blocks", new DocxDoc().body(body).bytes()).text();
        assertFinalView(text, new String[] {"KeepOne", "BLOCKINS", "TOBLK", "KeepTwo", "JOINONE", "JOINTWO"},
                new String[] {"BLOCKDEL", "FROMBLK"});
    }

    @Test
    void wordMoveFormsAndBareMoveRangesFollowFinalView() throws IOException {
        String inline = para(run("Alpha ")
                + "<w:moveToRangeStart w:id=\"0\" " + A2 + " w:name=\"move1\"/>"
                + "<w:moveTo " + A + ">" + run("MOVEDTO ") + "</w:moveTo>"
                + "<w:moveToRangeEnd w:id=\"0\"/>"
                + run("Mid ")
                + "<w:moveFromRangeStart w:id=\"2\" " + A2 + " w:name=\"move1\"/>"
                + "<w:moveFrom " + A + ">" + run("MOVEDFROM ") + "</w:moveFrom>"
                + "<w:moveFromRangeEnd w:id=\"2\"/>"
                + run("Omega"));
        String movedParaTo = "<w:p><w:pPr><w:rPr><w:moveTo " + A + "/></w:rPr></w:pPr>"
                + "<w:moveTo " + A + ">" + run("PARATO") + "</w:moveTo></w:p>";
        String movedParaFrom = "<w:p><w:pPr><w:rPr><w:moveFrom " + A + "/></w:rPr></w:pPr>"
                + "<w:moveFrom " + A + ">" + run("PARAFROM") + "</w:moveFrom></w:p>";
        String paras = "<w:moveToRangeStart w:id=\"0\" " + A2 + " w:name=\"m1\"/>" + movedParaTo
                + "<w:moveToRangeEnd w:id=\"0\"/>" + DocxDoc.p("KeepOne")
                + "<w:moveFromRangeStart w:id=\"2\" " + A2 + " w:name=\"m1\"/>" + movedParaFrom
                + "<w:moveFromRangeEnd w:id=\"2\"/>" + DocxDoc.p("KeepTwo");
        String bare = para(run("Alpha ")
                + "<w:moveFromRangeStart w:id=\"3\" " + A2 + " w:name=\"m\"/>"
                + run("BARERANGE ") + "<w:moveFromRangeEnd w:id=\"3\"/>" + run("Omega"))
                + "<w:moveFromRangeStart w:id=\"4\" " + A2 + " w:name=\"m\"/>"
                + DocxDoc.p("BAREBLK") + "<w:moveFromRangeEnd w:id=\"4\"/>"
                + DocxDoc.p("KeepAfter")
                + para(run("Start ") + "<w:moveFromRangeStart w:id=\"5\" " + A2 + " w:name=\"m\"/>"
                        + run("CFROMA "))
                + DocxDoc.p("CFROMB")
                + para(run("MIDEND ") + "<w:moveFromRangeEnd w:id=\"5\"/>" + run("AfterEnd"));
        assertFinalView(DocxDoc.render(dir, "wordmove", new DocxDoc().body(inline).bytes()).text(),
                new String[] {"MOVEDTO", "Alpha", "Omega"}, new String[] {"MOVEDFROM"});
        assertFinalView(DocxDoc.render(dir, "wordmovepara", new DocxDoc().body(paras).bytes()).text(),
                new String[] {"PARATO", "KeepOne", "KeepTwo"}, new String[] {"PARAFROM"});
        assertFinalView(DocxDoc.render(dir, "barerange", new DocxDoc().body(bare).bytes()).text(),
                new String[] {"Alpha", "Omega", "KeepAfter", "Start", "AfterEnd"},
                new String[] {"BARERANGE", "BAREBLK", "CFROMA", "CFROMB", "MIDEND"});
    }

    @Test
    void moveFromRangesMatchByIdAndMissingEndsFailOpen() throws IOException {
        // An end for a different id must not close the open range
        String wrongEnd = para(run("Alpha ")
                + "<w:moveFromRangeStart w:id=\"10\" " + A2 + " w:name=\"m\"/>"
                + run("HIDEWRONG ")
                + "<w:moveFromRangeEnd w:id=\"99\"/>"
                + run("STILLHIDDEN ")
                + "<w:moveFromRangeEnd w:id=\"10\"/>"
                + run("Omega"));
        assertFinalView(DocxDoc.render(dir, "wrongend", new DocxDoc().body(wrongEnd).bytes()).text(),
                new String[] {"Alpha", "Omega"}, new String[] {"HIDEWRONG", "STILLHIDDEN"});

        // Interleaved ranges: closing the outer id leaves the inner range hiding
        String interleaved = para(run("Alpha ")
                + "<w:moveFromRangeStart w:id=\"20\" " + A2 + " w:name=\"m\"/>"
                + run("HIDEOUTER ")
                + "<w:moveFromRangeStart w:id=\"21\" " + A2 + " w:name=\"m\"/>"
                + run("HIDEINNER ")
                + "<w:moveFromRangeEnd w:id=\"20\"/>"
                + run("HIDESTILL ")
                + "<w:moveFromRangeEnd w:id=\"21\"/>"
                + run("Omega"));
        assertFinalView(DocxDoc.render(dir, "interleaved", new DocxDoc().body(interleaved).bytes()).text(),
                new String[] {"Alpha", "Omega"}, new String[] {"HIDEOUTER", "HIDEINNER", "HIDESTILL"});

        // A start with no w:id fails open in the streamed body instead of hiding the rest
        String noId = para(run("Alpha ")
                + "<w:moveFromRangeStart " + A2 + " w:name=\"m\"/>"
                + run("FAILOPEN ")
                + run("Omega"));
        assertFinalView(DocxDoc.render(dir, "noidend", new DocxDoc().body(noId).bytes()).text(),
                new String[] {"Alpha", "FAILOPEN", "Omega"}, new String[] {});

        // A start whose end is nowhere in its part fails open in that part
        String sect = "<w:sectPr><w:headerReference w:type=\"default\" r:id=\"rIdheaderxml\"/>"
                + "<w:pgSz w:w=\"12240\" w:h=\"15840\"/>"
                + "<w:pgMar w:top=\"1440\" w:right=\"1440\" w:bottom=\"1440\" w:left=\"1440\""
                + " w:header=\"720\" w:footer=\"720\" w:gutter=\"0\"/></w:sectPr>";
        String header = para(run("Hdr ")
                + "<w:moveFromRangeStart w:id=\"77\" " + A2 + " w:name=\"m\"/>"
                + run("HDRFAILOPEN ")
                + run("HdrEnd"));
        String headerText = DocxDoc.render(dir, "missingend",
                new DocxDoc().header("header.xml", header).section(sect)
                        .body(DocxDoc.p("BodyText")).bytes()).text();
        assertFinalView(headerText, new String[] {"HDRFAILOPEN", "HdrEnd", "BodyText"}, new String[] {});
    }

    @Test
    void customXmlRangeMarkersDoNotHideLiveText() throws IOException {
        // A custom XML delete range revises only the markup; the text deletion inside it is the w:del
        String body = para(run("Alpha ")
                + "<w:customXmlDelRangeStart w:id=\"0\" " + A2 + "/>"
                + "<w:customXml><w:del " + A + ">" + delRun("CXDELPIECE ") + "</w:del>"
                + run("CXLI ") + "</w:customXml>"
                + "<w:customXmlDelRangeEnd w:id=\"0\"/>"
                + run("Omega"))
                + para(run("Beta ")
                        + "<w:customXmlMoveFromRangeStart w:id=\"9\" " + A2 + "/>"
                        + run("CXMOVELIVE ")
                        + "<w:customXmlMoveFromRangeEnd w:id=\"9\"/>"
                        + run("End"));
        String text = DocxDoc.render(dir, "customxmlrange", new DocxDoc().body(body).bytes()).text();
        assertFinalView(text, new String[] {"CXLI", "CXMOVELIVE"}, new String[] {"CXDELPIECE"});
    }

    @Test
    void tableRevisionsFollowFinalView() throws IOException {
        String cellInsDel = para(run("Cell ")
                + "<w:ins " + A + ">" + run("CELLINS ") + "</w:ins>"
                + "<w:del " + A + ">" + delRun("CELLDEL ") + "</w:del>"
                + run("End"));
        String table = "<w:tbl><w:tblPr/><w:tblGrid><w:gridCol w:w=\"2000\"/><w:gridCol w:w=\"2000\"/></w:tblGrid>"
                + "<w:tr><w:tc>" + cellInsDel + "</w:tc><w:tc>" + DocxDoc.p("CellKeep") + "</w:tc></w:tr>"
                + "<w:tr><w:trPr><w:del " + A + "/></w:trPr><w:tc>" + DocxDoc.p("ROWDEL") + "</w:tc>"
                + "<w:tc>" + DocxDoc.p("RowDelOther") + "</w:tc></w:tr>"
                + "<w:tr><w:trPr><w:ins " + A + "/></w:trPr><w:tc>" + DocxDoc.p("ROWINS") + "</w:tc>"
                + "<w:tc>" + DocxDoc.p("RowInsOther") + "</w:tc></w:tr>"
                + "<w:tr><w:trPr><w:moveFrom " + A + "/></w:trPr><w:tc>" + DocxDoc.p("ROWMOVEFROM")
                + "</w:tc><w:tc>" + DocxDoc.p("RowFromOther") + "</w:tc></w:tr>"
                + "<w:ins " + A + "><w:tr><w:tc>" + DocxDoc.p("INSROWWRAP") + "</w:tc>"
                + "<w:tc>" + DocxDoc.p("WrapOther") + "</w:tc></w:tr></w:ins>"
                + "<w:tr><w:tc><w:tcPr><w:cellDel " + A + "/></w:tcPr>" + DocxDoc.p("CELLDELTC")
                + "</w:tc><w:tc>" + DocxDoc.p("CellKeepTwo") + "</w:tc></w:tr>"
                + "</w:tbl>";
        String text = DocxDoc.render(dir, "tablerev", new DocxDoc().body(table + DocxDoc.p("After")).bytes()).text();
        assertFinalView(text,
                new String[] {"CELLINS", "CellKeep", "ROWINS", "INSROWWRAP", "CellKeepTwo"},
                new String[] {"CELLDEL", "ROWDEL", "ROWMOVEFROM", "CELLDELTC"});
    }

    @Test
    void headerFootnoteAndTextBoxRevisionsFollowFinalView() throws IOException {
        String sect = "<w:sectPr><w:headerReference w:type=\"default\" r:id=\"rIdheaderxml\"/>"
                + "<w:pgSz w:w=\"12240\" w:h=\"15840\"/>"
                + "<w:pgMar w:top=\"1440\" w:right=\"1440\" w:bottom=\"1440\" w:left=\"1440\""
                + " w:header=\"720\" w:footer=\"720\" w:gutter=\"0\"/></w:sectPr>";
        String headerText = para(run("Hdr ")
                + "<w:ins " + A + ">" + run("HDRINS ") + "</w:ins>"
                + "<w:del " + A + ">" + delRun("HDRDEL ") + "</w:del>"
                + run("End"));
        String headerDoc = DocxDoc.render(dir, "headerrev",
                new DocxDoc().header("header.xml", headerText).section(sect)
                        .body(DocxDoc.p("BodyText")).bytes()).text();
        assertFinalView(headerDoc, new String[] {"HDRINS", "BodyText"}, new String[] {"HDRDEL"});

        String footBody = "<w:p>" + run("MainNote ")
                + "<w:r><w:footnoteReference w:id=\"1\"/></w:r></w:p>";
        String foot = "<w:footnote w:id=\"1\">" + para(run("Foot ")
                + "<w:ins " + A + ">" + run("FOOTINS ") + "</w:ins>"
                + "<w:del " + A + ">" + delRun("FOOTDEL ") + "</w:del>"
                + run("End")) + "</w:footnote>";
        String footText = DocxDoc.render(dir, "footrev",
                new DocxDoc().body(footBody).footnotes(SEPARATORS + foot).bytes()).text();
        assertFinalView(footText, new String[] {"FOOTINS"}, new String[] {"FOOTDEL"});

        String boxPara = para(run("Box ")
                + "<w:ins " + A + ">" + run("BOXINS ") + "</w:ins>"
                + "<w:del " + A + ">" + delRun("BOXDEL ") + "</w:del>"
                + run("End"));
        String anchor = "<w:p><w:r><w:drawing><wp:anchor distT=\"0\" distB=\"0\" distL=\"0\" distR=\"0\""
                + " simplePos=\"0\" relativeHeight=\"4\" behindDoc=\"0\" locked=\"0\" layoutInCell=\"1\""
                + " allowOverlap=\"1\"><wp:simplePos x=\"0\" y=\"0\"/>"
                + "<wp:positionH relativeFrom=\"page\"><wp:posOffset>1000000</wp:posOffset></wp:positionH>"
                + "<wp:positionV relativeFrom=\"page\"><wp:posOffset>1000000</wp:posOffset></wp:positionV>"
                + "<wp:extent cx=\"2000000\" cy=\"807720\"/><wp:wrapNone/><wp:docPr id=\"11\" name=\"tb\"/>"
                + "<a:graphic><a:graphicData uri=\"http://schemas.openxmlformats.org/drawingml/2006/"
                + "wordprocessingShape\"><wps:wsp><wps:spPr><a:prstGeom prst=\"rect\"/></wps:spPr>"
                + "<wps:txbx><w:txbxContent>" + boxPara + "</w:txbxContent></wps:txbx><wps:bodyPr/></wps:wsp>"
                + "</a:graphicData></a:graphic></wp:anchor></w:drawing></w:r></w:p>";
        String boxText = DocxDoc.render(dir, "textboxrev",
                new DocxDoc().body(anchor + DocxDoc.p("BodyAfter")).bytes()).text();
        assertFinalView(boxText, new String[] {"BOXINS"}, new String[] {"BOXDEL"});
    }

    @Test
    void mathRevisionsFollowFinalView() throws IOException {
        String math = para(run("Eq ")
                + "<m:oMath xmlns:m=\"http://schemas.openxmlformats.org/officeDocument/2006/math\">"
                + "<w:ins " + A + "><m:r><m:t>MathIns</m:t></m:r></w:ins>"
                + "<w:del " + A + "><m:r><m:t>MathDel</m:t></m:r></w:del>"
                + "<w:moveFromRangeStart w:id=\"4\" " + A2 + " w:name=\"m\"/>"
                + "<m:r><m:t>MathRangeGone</m:t></m:r>"
                + "<w:moveFromRangeEnd w:id=\"4\"/>"
                + "<m:r><m:t>MathKeep</m:t></m:r></m:oMath>"
                + run(" End"));
        String text = DocxDoc.render(dir, "mathrev", new DocxDoc().body(math).bytes()).text();
        assertFinalView(text, new String[] {"MathIns", "MathKeep"},
                new String[] {"MathDel", "MathRangeGone"});
    }

    @Test
    void synthFixtureMatchesFinalView() throws IOException {
        String[] shown = {"FINALINS", "FINALMOVETO", "BLOCKINS", "KeepRange", "KeepAfterPara",
                "CellKeep", "CELLINS", "JOINONE", "JOINTWO", "Alpha", "Omega"};
        String[] hidden = {"GONEDEL", "GONEMOVEFROM", "BAREGONE", "BLOCKDEL", "RANGEDGONE",
                "BLOCKRANGED", "CELLDEL", "ROWGONE"};
        byte[] input;
        try (InputStream in = getClass().getResourceAsStream("/synth/trackchanges/input.docx")) {
            assertNotNull(in, "synth input.docx resource");
            input = in.readAllBytes();
        }
        String converted = DocxDoc.render(dir, "synth", input).text();
        assertFinalView(converted, shown, hidden);
        byte[] pdf;
        try (InputStream in = getClass().getResourceAsStream("/synth/trackchanges/output.pdf")) {
            assertNotNull(in, "synth output.pdf resource");
            pdf = in.readAllBytes();
        }
        String bundled;
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            bundled = new PDFTextStripper().getText(doc);
        }
        assertFinalView(bundled, shown, hidden);
    }
}

package stirling.software.officeconvert.topdf.docx;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// Floating text boxes: anchored DrawingML (wps:txbx and a:txBody), VML fallback shapes
// and mc:AlternateContent choice/fallback, with bodyPr insets, fill and border.
// The synth/textboxes trio holds the same document as input, this renderer's output.pdf
// and a description of the expected geometry (see its README).
class DocxTextboxTest {

    private static final String STYLES = "<w:docDefaults><w:rPrDefault><w:rPr><w:rFonts w:ascii=\"Liberation Sans\""
            + " w:hAnsi=\"Liberation Sans\"/><w:sz w:val=\"20\"/></w:rPr></w:rPrDefault><w:pPrDefault><w:pPr>"
            + "<w:spacing w:after=\"0\" w:line=\"240\" w:lineRule=\"auto\"/></w:pPr></w:pPrDefault></w:docDefaults>";

    @TempDir
    Path dir;

    private static long emu(float pt) {
        return Math.round(pt * 12700);
    }

    private static byte[] resource(String name) throws IOException {
        try (InputStream in = DocxTextboxTest.class.getResourceAsStream("/synth/textboxes/" + name)) {
            assertNotNull(in, "synth/textboxes/" + name);
            return in.readAllBytes();
        }
    }

    private static Color pixel(BufferedImage page, int x, int y) {
        return new Color(page.getRGB(x, y));
    }

    @Test
    void synthTextBoxesRenderAtTheirAnchorsWithInsetsFillAndBorder() throws IOException {
        DocxDoc.Rendered r = DocxDoc.render(dir, "synthtextboxes", resource("input.docx"));
        String text = r.text(1);
        for (String word : new String[] {"AlphaOne", "Centered", "RightEnd", "VmlAlpha", "VmlCenter", "ChoiceText",
                "TxBodyWord", "TxBodyCenter", "BodyText"}) {
            assertTrue(text.contains(word), word + " missing in: " + text);
        }
        assertFalse(text.contains("FallbackText"), "the understood Choice must win over the fallback: " + text);
        // DrawingML box at 100,100, 220x90, insets 20/10: text area x 120..300, top 110 (glyph y adds about 9.4)
        assertEquals(120, r.word("AlphaOne").x(), 1.5f, r.word("AlphaOne").toString());
        assertEquals(119.4, r.word("AlphaOne").y(), 3, r.word("AlphaOne").toString());
        assertEquals(189.4, r.word("Centered").x(), 2.5f, r.word("Centered").toString());
        assertEquals(258.9, r.word("RightEnd").x(), 2.5f, r.word("RightEnd").toString());
        assertTrue(r.word("Centered").y() > r.word("AlphaOne").y(), "paragraphs stack inside the box");
        assertTrue(r.word("RightEnd").y() > r.word("Centered").y(), "paragraphs stack inside the box");
        // VML box at 100,300, inset 20/10
        assertEquals(120, r.word("VmlAlpha").x(), 1.5f, r.word("VmlAlpha").toString());
        assertEquals(319.4, r.word("VmlAlpha").y(), 3, r.word("VmlAlpha").toString());
        assertEquals(186.4, r.word("VmlCenter").x(), 2.5f, r.word("VmlCenter").toString());
        // Choice box at 100,500, insets 15/5
        assertEquals(115, r.word("ChoiceText").x(), 1.5f, r.word("ChoiceText").toString());
        assertEquals(514.4, r.word("ChoiceText").y(), 3, r.word("ChoiceText").toString());
        // a:txBody box at 100,650, insets 20/10, second paragraph centred on the text area (centre x 210)
        assertEquals(120, r.word("TxBodyWord").x(), 1.5f, r.word("TxBodyWord").toString());
        assertEquals(669.4, r.word("TxBodyWord").y(), 3, r.word("TxBodyWord").toString());
        assertTrue(r.word("TxBodyCenter").x() > 165 && r.word("TxBodyCenter").x() < 195,
                r.word("TxBodyCenter").toString());
        assertTrue(r.word("TxBodyCenter").y() > r.word("TxBodyWord").y(), "paragraphs stack inside the box");
        try (PDDocument d = r.open()) {
            BufferedImage page = new PDFRenderer(d).renderImage(0, 1);
            assertEquals(new Color(0xFFF2CC), pixel(page, 105, 105));
            assertEquals(new Color(0xFFF2CC), pixel(page, 200, 140));
            assertEquals(new Color(0xFF0000), pixel(page, 200, 100));
            assertEquals(Color.WHITE, pixel(page, 321, 140));
            assertEquals(new Color(0xDDEBF7), pixel(page, 105, 305));
            assertEquals(new Color(0xFCE4D6), pixel(page, 105, 655));
        }
        // The shipped golden output.pdf is this renderer's output for the same input
        Path goldenFile = Files.write(dir.resolve("golden.pdf"), resource("output.pdf"));
        DocxDoc.Rendered golden = new DocxDoc.Rendered(goldenFile, null);
        assertFalse(golden.text(1).contains("FallbackText"), golden.text(1));
        for (String word : new String[] {"AlphaOne", "RightEnd", "VmlAlpha", "ChoiceText", "TxBodyWord"}) {
            assertEquals(r.word(word).x(), golden.word(word).x(), 2.5f, word);
            assertEquals(r.word(word).y(), golden.word(word).y(), 2.5f, word);
        }
    }

    private static String anchoredBox(String vert) {
        String content = DocxDoc.p("AlphaOne") + DocxDoc.p("Centered") + DocxDoc.p("RightEnd");
        return "<w:p><w:r><w:drawing><wp:anchor distT=\"0\" distB=\"0\" distL=\"0\" distR=\"0\" simplePos=\"0\""
                + " relativeHeight=\"4\" behindDoc=\"0\" locked=\"0\" layoutInCell=\"1\" allowOverlap=\"1\">"
                + "<wp:simplePos x=\"0\" y=\"0\"/><wp:positionH relativeFrom=\"page\"><wp:posOffset>" + emu(100)
                + "</wp:posOffset></wp:positionH><wp:positionV relativeFrom=\"page\"><wp:posOffset>" + emu(100)
                + "</wp:posOffset></wp:positionV><wp:extent cx=\"" + emu(200) + "\" cy=\"" + emu(80) + "\"/>"
                + "<wp:wrapNone/><wp:docPr id=\"11\" name=\"tb\"/><a:graphic><a:graphicData"
                + " uri=\"http://schemas.microsoft.com/office/word/2010/wordprocessingShape\"><wps:wsp>"
                + "<wps:cNvSpPr txBox=\"1\"/><wps:spPr><a:prstGeom prst=\"rect\"/></wps:spPr><wps:txbx><w:txbxContent>"
                + content + "</w:txbxContent></wps:txbx><wps:bodyPr lIns=\"" + emu(20) + "\" tIns=\"" + emu(10)
                + "\" rIns=\"" + emu(20) + "\" bIns=\"" + emu(10) + "\" anchor=\"" + vert
                + "\"><a:noAutofit/></wps:bodyPr></wps:wsp></a:graphicData></a:graphic></wp:anchor></w:drawing>"
                + "</w:r></w:p>";
    }

    @Test
    void bodyPrAnchorsCenterAndBottomTheirText() throws IOException {
        float top = DocxDoc.render(dir, "vanchor-t",
                new DocxDoc().styles(STYLES).body(anchoredBox("t")).bytes()).word("AlphaOne").y();
        float center = DocxDoc.render(dir, "vanchor-ctr",
                new DocxDoc().styles(STYLES).body(anchoredBox("ctr")).bytes()).word("AlphaOne").y();
        float bottom = DocxDoc.render(dir, "vanchor-b",
                new DocxDoc().styles(STYLES).body(anchoredBox("b")).bytes()).word("AlphaOne").y();
        // Text area is 60pt tall (80 - 10 - 10) and three 10pt lines take about 34.5pt
        assertEquals(12.7, center - top, 1.5f, top + " " + center + " " + bottom);
        assertEquals(25.5, bottom - top, 1.5f, top + " " + center + " " + bottom);
    }

    @Test
    void anUnsupportedChoiceFallsBackToItsVmlTextBox() throws IOException {
        String choice = anchoredBox("t").replace("AlphaOne", "UnknownChoice").replace("Centered", "UnknownChoice")
                .replace("RightEnd", "UnknownChoice");
        String fallback = "<w:pict><v:shape id=\"fb\" type=\"#_x0000_t202\" style=\"position:absolute;"
                + "margin-left:100pt;margin-top:550pt;width:220pt;height:60pt;z-index:3;"
                + "mso-position-horizontal-relative:page;mso-position-vertical-relative:page\" fillcolor=\"#DDEBF7\""
                + " stroked=\"f\"><v:textbox inset=\"20pt,10pt,20pt,10pt\"><w:txbxContent>" + DocxDoc.p("FallbackWord")
                + "</w:txbxContent></v:textbox></v:shape></w:pict>";
        String body = "<w:p xmlns:zz9=\"urn:example:zz9\"><w:r><mc:AlternateContent>"
                + "<mc:Choice Requires=\"zz9\">" + choice.substring(choice.indexOf("<w:drawing>"),
                        choice.lastIndexOf("</w:drawing>") + "</w:drawing>".length())
                + "</mc:Choice><mc:Fallback>" + fallback
                + "</mc:Fallback></mc:AlternateContent></w:r></w:p>";
        DocxDoc.Rendered r = DocxDoc.render(dir, "fallbackbox",
                new DocxDoc().styles(STYLES).body(body).bytes());
        assertEquals(120, r.word("FallbackWord").x(), 1.5f, r.word("FallbackWord").toString());
        assertEquals(569.4, r.word("FallbackWord").y(), 3, r.word("FallbackWord").toString());
        assertFalse(r.text(1).contains("UnknownChoice"), r.text(1));
    }

    @Test
    void aTextBoxUsingDrawingMlParagraphsKeepsItsInsetsAndAlignment() throws IOException {
        String txBody = "<a:txBody><a:bodyPr lIns=\"" + emu(20) + "\" tIns=\"" + emu(10) + "\" rIns=\"" + emu(20)
                + "\" bIns=\"" + emu(10) + "\" anchor=\"t\"><a:noAutofit/></a:bodyPr><a:lstStyle/>"
                + "<a:p><a:r><a:rPr lang=\"en-US\" sz=\"1000\"><a:latin typeface=\"Liberation Sans\"/></a:rPr>"
                + "<a:t>TxBodyWord</a:t></a:r></a:p>"
                + "<a:p><a:pPr algn=\"ctr\"/><a:r><a:rPr lang=\"en-US\" sz=\"1000\">"
                + "<a:latin typeface=\"Liberation Sans\"/></a:rPr><a:t>TxBodyCenter</a:t></a:r></a:p></a:txBody>";
        String body = "<w:p><w:r><w:drawing><wp:anchor distT=\"0\" distB=\"0\" distL=\"0\" distR=\"0\" simplePos=\"0\""
                + " relativeHeight=\"13\" behindDoc=\"0\" locked=\"0\" layoutInCell=\"1\" allowOverlap=\"1\">"
                + "<wp:simplePos x=\"0\" y=\"0\"/><wp:positionH relativeFrom=\"page\"><wp:posOffset>" + emu(100)
                + "</wp:posOffset></wp:positionH><wp:positionV relativeFrom=\"page\"><wp:posOffset>" + emu(450)
                + "</wp:posOffset></wp:positionV><wp:extent cx=\"" + emu(220) + "\" cy=\"" + emu(60) + "\"/>"
                + "<wp:wrapNone/><wp:docPr id=\"13\" name=\"tb13\"/><a:graphic><a:graphicData"
                + " uri=\"http://schemas.microsoft.com/office/word/2010/wordprocessingShape\"><wps:wsp>"
                + "<wps:cNvSpPr txBox=\"1\"/><wps:spPr><a:prstGeom prst=\"rect\"/><a:solidFill><a:srgbClr"
                + " val=\"FCE4D6\"/></a:solidFill></wps:spPr>" + txBody
                + "</wps:wsp></a:graphicData></a:graphic></wp:anchor></w:drawing></w:r></w:p>";
        DocxDoc.Rendered r = DocxDoc.render(dir, "txbodybox",
                new DocxDoc().styles(STYLES).body(body).bytes());
        assertEquals(120, r.word("TxBodyWord").x(), 1.5f, r.word("TxBodyWord").toString());
        assertEquals(469.4, r.word("TxBodyWord").y(), 3, r.word("TxBodyWord").toString());
        assertTrue(r.word("TxBodyCenter").x() > r.word("TxBodyWord").x() + 40, r.word("TxBodyCenter").toString());
        try (PDDocument d = r.open()) {
            assertEquals(new Color(0xFCE4D6), pixel(new PDFRenderer(d).renderImage(0, 1), 105, 455));
        }
    }
}

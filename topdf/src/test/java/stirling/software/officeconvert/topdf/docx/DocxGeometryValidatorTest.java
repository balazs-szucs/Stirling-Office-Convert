package stirling.software.officeconvert.topdf.docx;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.geom.Rectangle2D;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.topdf.OfficeToPdf;
import stirling.software.officeconvert.topdf.testing.Fixtures;

class DocxGeometryValidatorTest {

    @TempDir
    Path dir;

    private static final OfficeToPdf.Options FIXED = OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2))
            .clock(Clock.fixed(Instant.parse("2026-01-02T03:04:05Z"), ZoneOffset.UTC)).debug(true);

    private static final OfficeToPdf.Options DEBUG = OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2))
            .debug(true);

    private DocxDoc.Rendered renderDebug(String name, byte[] docx) throws IOException {
        return DocxDoc.render(dir, name, docx, DEBUG);
    }

    private static String textbox(String offX, String offY, String txt) {
        return "<w:p><w:r><mc:AlternateContent><mc:Choice Requires=\"wps\"><w:drawing><wp:anchor"
                + " simplePos=\"0\" relativeHeight=\"1\" behindDoc=\"0\" locked=\"0\" layoutInCell=\"1\""
                + " allowOverlap=\"1\"><wp:simplePos x=\"0\" y=\"0\"/><wp:positionH relativeFrom=\"page\">"
                + "<wp:posOffset>" + offX + "</wp:posOffset></wp:positionH><wp:positionV relativeFrom=\"page\">"
                + "<wp:posOffset>" + offY + "</wp:posOffset></wp:positionV><wp:extent cx=\"2540000\" cy=\"635000\"/>"
                + "<wp:wrapNone/><wp:docPr id=\"2\" name=\"tb\"/><a:graphic><a:graphicData"
                + " uri=\"http://schemas.microsoft.com/office/word/2010/wordprocessingShape\"><wps:wsp><wps:spPr>"
                + "<a:prstGeom prst=\"rect\"/><a:solidFill><a:srgbClr val=\"DDEEFF\"/></a:solidFill></wps:spPr>"
                + "<wps:txbx><w:txbxContent>" + DocxDoc.p(txt) + "</w:txbxContent></wps:txbx><wps:bodyPr/>"
                + "</wps:wsp></a:graphicData></a:graphic></wp:anchor></w:drawing></mc:Choice><mc:Fallback>"
                + "<w:t>FALLBACK</w:t></mc:Fallback></mc:AlternateContent></w:r></w:p>";
    }

    private static String picture(String behind) {
        return "<w:p><w:r><w:drawing><wp:anchor distT=\"0\" distB=\"0\" distL=\"0\" distR=\"0\""
                + " simplePos=\"0\" relativeHeight=\"5\" behindDoc=\"" + behind + "\" locked=\"0\" layoutInCell=\"1\""
                + " allowOverlap=\"1\"><wp:simplePos x=\"0\" y=\"0\"/><wp:positionH relativeFrom=\"page\">"
                + "<wp:posOffset>0</wp:posOffset></wp:positionH><wp:positionV relativeFrom=\"page\">"
                + "<wp:posOffset>0</wp:posOffset></wp:positionV><wp:extent cx=\"5080000\" cy=\"5080000\"/>"
                + "<wp:wrapNone/><wp:docPr id=\"3\" name=\"p\"/><a:graphic><a:graphicData"
                + " uri=\"http://schemas.openxmlformats.org/drawingml/2006/picture\"><pic:pic><pic:nvPicPr><pic:cNvPr"
                + " id=\"3\" name=\"p\"/><pic:cNvPicPr/></pic:nvPicPr><pic:blipFill>"
                + "<a:blip r:embed=\"rIdImg\"/><a:stretch><a:fillRect/></a:stretch></pic:blipFill><pic:spPr>"
                + "<a:prstGeom prst=\"rect\"/></pic:spPr>"
                + "</pic:pic></a:graphicData></a:graphic></wp:anchor></w:drawing></w:r></w:p>";
    }

    private static boolean geometry(OfficeToPdf.Result result, String code) {
        return result.warnings().stream().anyMatch(w -> w.startsWith(code));
    }

    private static byte[] resource(String name) throws IOException {
        try (InputStream in = DocxGeometryValidatorTest.class.getResourceAsStream("/synth/geometry-validator/" + name)) {
            if (in == null) {
                throw new IOException("missing test resource " + name);
            }
            return in.readAllBytes();
        }
    }

    @Test
    void synthTrioWarnsAndPdfIsByteIdenticalToBaseline() throws IOException {
        byte[] input = resource("input.docx");
        byte[] expected = resource("output.pdf");
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        OfficeToPdf.Result result = OfficeToPdf.convert(new ByteArrayInputStream(input),
                OfficeToPdf.Format.DOCX, out, FIXED);
        assertEquals(1, result.pages());
        assertArrayEquals(expected, out.toByteArray());
        assertTrue(geometry(result, OutputContractValidator.TEXT_OUTSIDE_PAGE), result.warnings().toString());
        assertTrue(geometry(result, OutputContractValidator.FLOAT_COVERING_TEXT), result.warnings().toString());
    }

    @Test
    void geometryWarningsAreOffByDefault() throws IOException {
        byte[] input = resource("input.docx");
        byte[] expected = resource("output.pdf");
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        OfficeToPdf.Options plain = OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2))
                .clock(Clock.fixed(Instant.parse("2026-01-02T03:04:05Z"), ZoneOffset.UTC));
        OfficeToPdf.Result result = OfficeToPdf.convert(new ByteArrayInputStream(input),
                OfficeToPdf.Format.DOCX, out, plain);
        assertArrayEquals(expected, out.toByteArray());
        assertFalse(result.warnings().stream().anyMatch(w -> w.startsWith("GEOMETRY_")),
                result.warnings().toString());
    }

    @Test
    void textOutsideThePageBoxIsWarned() throws IOException {
        DocxDoc.Rendered outside = renderDebug("outside",
                new DocxDoc().body(textbox("12700000", "2540000", "OutsideText") + DocxDoc.p("BodyTextHere")).bytes());
        assertTrue(geometry(outside.result(), OutputContractValidator.TEXT_OUTSIDE_PAGE),
                outside.result().warnings().toString());
        assertTrue(outside.words().stream().anyMatch(w -> w.text().equals("OutsideText")), outside.words().toString());

        String indent = "<w:p><w:pPr><w:ind w:left=\"-99999\" w:hanging=\"0\"/></w:pPr>"
                + "<w:r><w:t>IndentedOut</w:t></w:r></w:p>";
        DocxDoc.Rendered indented = renderDebug("indent", new DocxDoc().body(indent).bytes());
        assertTrue(geometry(indented.result(), OutputContractValidator.TEXT_OUTSIDE_PAGE),
                indented.result().warnings().toString());
    }

    @Test
    void cleanAndInsideGeometryIsNotWarned() throws IOException {
        DocxDoc.Rendered clean = renderDebug("clean",
                new DocxDoc().body(textbox("2540000", "2540000", "InsideText") + DocxDoc.p("BodyTextHere")).bytes());
        assertFalse(clean.result().warnings().stream().anyMatch(w -> w.startsWith("GEOMETRY_")),
                clean.result().warnings().toString());
        assertTrue(clean.words().stream().anyMatch(w -> w.text().equals("InsideText")), clean.words().toString());
    }

    @Test
    void frontFloatCoveringBodyTextIsWarnedButBehindFloatIsNot() throws IOException {
        byte[] png = Fixtures.png(8, 8, Color.RED);
        DocxDoc.Rendered front = renderDebug("front", new DocxDoc().media("red.png", png, "rIdImg")
                .body(picture("0") + DocxDoc.p("CoveredBodyTextHere")).bytes());
        assertTrue(geometry(front.result(), OutputContractValidator.FLOAT_COVERING_TEXT),
                front.result().warnings().toString());
        assertTrue(front.words().stream().anyMatch(w -> w.text().equals("CoveredBodyTextHere")));

        DocxDoc.Rendered behind = renderDebug("behind", new DocxDoc().media("red.png", png, "rIdImg")
                .body(picture("1") + DocxDoc.p("CoveredBodyTextHere")).bytes());
        assertFalse(geometry(behind.result(), OutputContractValidator.FLOAT_COVERING_TEXT),
                behind.result().warnings().toString());
    }

    @Test
    void negativeSizesAreWarnedDirectly() {
        SectionProps sect = new SectionProps();
        sect.pageW = 612;
        sect.pageH = 792;
        PageBox page = new PageBox(sect, 0);
        Strip strip = new Strip();
        strip.height = -3;
        strip.ops.add(new Op.Rect(0, 0, -5, 10, null, null));
        strip.ops.add(new Op.Image(null, 0, 0, 10, -2, null, 0, false, false, 1));
        page.placed.add(new Placed(strip, 10, 10, 0, 0, 0));
        page.floats.add(new PageBox.FloatBox(null, new Rectangle2D.Float(0, 0, -20, 30), List.of(), false, 0));
        List<String> warnings = new ArrayList<>();
        OutputContractValidator.validate(List.of(page), warnings::add);
        assertTrue(warnings.stream().anyMatch(w -> w.startsWith(OutputContractValidator.NEGATIVE_SIZE + " page 1: Rect")),
                warnings.toString());
        assertTrue(warnings.stream().anyMatch(w -> w.contains("Image")), warnings.toString());
        assertTrue(warnings.stream().anyMatch(w -> w.contains("line w=0.0 h=-3.0")), warnings.toString());
        assertTrue(warnings.stream().anyMatch(w -> w.contains("floating box w=-20.0 h=30.0")), warnings.toString());

        SectionProps badSect = new SectionProps();
        badSect.pageW = -1;
        badSect.pageH = 792;
        List<String> badWarnings = new ArrayList<>();
        OutputContractValidator.validate(List.of(new PageBox(badSect, 0)), badWarnings::add);
        assertTrue(badWarnings.stream().anyMatch(w -> w.contains("page w=-1.0")), badWarnings.toString());

        PageBox clean = new PageBox(sect, 0);
        Strip cleanStrip = new Strip();
        cleanStrip.height = 12;
        cleanStrip.ops.add(new Op.Rect(0, 0, 5, 10, null, null));
        clean.placed.add(new Placed(cleanStrip, 10, 10, 0, 0, 0));
        List<String> cleanWarnings = new ArrayList<>();
        OutputContractValidator.validate(List.of(clean), cleanWarnings::add);
        assertEquals(List.of(), cleanWarnings);
    }
}

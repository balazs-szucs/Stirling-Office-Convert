package stirling.software.officeconvert.topdf.docx;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.topdf.font.FontFace;
import stirling.software.officeconvert.topdf.font.FontLibrary;

// DrawingML WordArt sets its run's kern pairs at the size the shape sets them, like body text: the stretch to the
// shape's width divides by the kerned advance, so an A tightened against its pair still ends flush with the box.
// A VML text path carries no kern threshold and keeps its even spacing. The synth trio in
// resources/synth/wordartkern stacks the kerned, unkerned and VML shapes.
class DocxWordArtKernTest {

    @TempDir
    Path dir;

    private static final String STYLES = "<w:docDefaults><w:rPrDefault><w:rPr><w:rFonts w:ascii=\"Carlito\""
            + " w:hAnsi=\"Carlito\"/><w:sz w:val=\"20\"/></w:rPr></w:rPrDefault></w:docDefaults>";

    private DocxDoc doc() {
        return new DocxDoc().styles(STYLES);
    }

    private static long emu(float pt) {
        return Math.round(pt * 12700);
    }

    private static void assumeKernPair() {
        FontFace face = FontLibrary.system().find("Carlito", false, false);
        assumeTrue(face.kerning('A', 'V') < -20, "the resolved Carlito stand-in kerns A-V pairs");
    }

    static String dmlArt(float y, String kernVal, String text) {
        return "<w:p><w:r><w:drawing><wp:anchor distT=\"0\" distB=\"0\" distL=\"0\" distR=\"0\" simplePos=\"0\""
                + " relativeHeight=\"1\" behindDoc=\"0\" locked=\"0\" layoutInCell=\"1\" allowOverlap=\"1\">"
                + "<wp:simplePos x=\"0\" y=\"0\"/><wp:positionH relativeFrom=\"page\"><wp:posOffset>" + emu(100)
                + "</wp:posOffset></wp:positionH><wp:positionV relativeFrom=\"page\"><wp:posOffset>" + emu(y)
                + "</wp:posOffset></wp:positionV><wp:extent cx=\"" + emu(300) + "\" cy=\"" + emu(120) + "\"/>"
                + "<wp:wrapNone/><wp:docPr id=\"5\" name=\"WordArt 5\"/><a:graphic><a:graphicData"
                + " uri=\"http://schemas.microsoft.com/office/word/2010/wordprocessingShape\"><wps:wsp><wps:cNvSpPr"
                + " txBox=\"1\"/><wps:spPr><a:xfrm><a:off x=\"0\" y=\"0\"/><a:ext cx=\"" + emu(300) + "\" cy=\""
                + emu(120) + "\"/></a:xfrm><a:prstGeom prst=\"rect\"/></wps:spPr><wps:txbx><w:txbxContent><w:p><w:r>"
                + "<w:rPr xmlns:w14=\"http://schemas.microsoft.com/office/word/2010/wordml\"><w:rFonts"
                + " w:ascii=\"Carlito\" w:hAnsi=\"Carlito\"/><w:color w:val=\"000000\"/>"
                + (kernVal == null ? "" : "<w:kern w:val=\"" + kernVal + "\"/>")
                + "<w:sz w:val=\"2\"/></w:rPr><w:t>" + text + "</w:t></w:r>"
                + "</w:p></w:txbxContent></wps:txbx><wps:bodyPr fromWordArt=\"1\" wrap=\"square\"><a:prstTxWarp"
                + " prst=\"textPlain\"><a:avLst/></a:prstTxWarp><a:noAutofit/></wps:bodyPr></wps:wsp></a:graphicData>"
                + "</a:graphic></wp:anchor></w:drawing></w:r></w:p>";
    }

    static String vmlArt(float y, String text) {
        return "<w:p><w:r><w:pict><v:shape id=\"wa\" type=\"#_x0000_t136\" style=\"position:absolute;"
                + "margin-left:100pt;margin-top:" + y + "pt;width:300pt;height:120pt;z-index:-1;"
                + "mso-position-horizontal-relative:page;mso-position-vertical-relative:page\" fillcolor=\"black\""
                + " stroked=\"f\"><v:textpath style=\"font-family:&quot;Carlito&quot;;font-size:1pt\""
                + " string=\"" + text + "\"/></v:shape></w:pict></w:r></w:p>";
    }

    static String trioBody() {
        return dmlArt(100, "2", "AVVVVV") + dmlArt(260, null, "AVVVVV") + vmlArt(420, "AVVVVV") + DocxDoc.p("Body");
    }

    // The glyphs of one shape, left to right; the shape's own text is the only thing set anywhere near its size
    private static List<TextPosition> glyphs(DocxDoc.Rendered r, float top) throws IOException {
        List<TextPosition> out = new ArrayList<>();
        try (PDDocument d = r.open()) {
            new PDFTextStripper() {
                @Override
                protected void writeString(String t, List<TextPosition> ps) {
                    for (TextPosition p : ps) {
                        if (("AV".contains(p.getUnicode())) && p.getYScale() > 100
                                && Math.abs(p.getYDirAdj() - (top + 97)) < 25) {
                            out.add(p);
                        }
                    }
                }
            }.getText(d);
        }
        out.sort(Comparator.comparingDouble(TextPosition::getXDirAdj));
        return out;
    }

    private static float delta(List<TextPosition> glyphs, int i) {
        return glyphs.get(i + 1).getXDirAdj() - glyphs.get(i).getXDirAdj();
    }

    private static void assertEven(List<TextPosition> glyphs) {
        assertEquals(6, glyphs.size(), glyphs.toString());
        assertTrue(Math.abs(delta(glyphs, 0) - delta(glyphs, 2)) < 2,
                "AV and VV steps differ: " + delta(glyphs, 0) + " vs " + delta(glyphs, 2));
        TextPosition first = glyphs.get(0);
        TextPosition last = glyphs.get(glyphs.size() - 1);
        assertEquals(first.getXDirAdj() + 300, last.getXDirAdj() + last.getWidthDirAdj(), 3);
    }

    @Test
    void kernedWordArtTightensItsKernPairsAndStillFillsItsBox() throws IOException {
        assumeKernPair();
        DocxDoc.Rendered r = DocxDoc.render(dir, "kerned",
                doc().body(dmlArt(200, "2", "AVVVVV") + DocxDoc.p("Body")).bytes());
        List<TextPosition> glyphs = glyphs(r, 200);
        assertEquals(6, glyphs.size(), glyphs.toString());
        assertEquals(120, glyphs.get(0).getYScale(), 1.5f);
        assertTrue(delta(glyphs, 2) - delta(glyphs, 0) > 2,
                "A sits closer to its V than the Vs sit to each other: " + delta(glyphs, 0) + " vs "
                        + delta(glyphs, 2));
        TextPosition first = glyphs.get(0);
        TextPosition last = glyphs.get(glyphs.size() - 1);
        assertEquals(first.getXDirAdj() + 300, last.getXDirAdj() + last.getWidthDirAdj(), 3,
                "the kerned advance still fills the shape width");
    }

    @Test
    void unkernedWordArtKeepsEvenSpacing() throws IOException {
        DocxDoc.Rendered r = DocxDoc.render(dir, "unkerned",
                doc().body(dmlArt(200, null, "AVVVVV") + DocxDoc.p("Body")).bytes());
        assertEven(glyphs(r, 200));
    }

    @Test
    void kernThresholdAboveTheShapeHeightKeepsEvenSpacing() throws IOException {
        assumeKernPair();
        // w:kern val is in half-points: 400 half-points is a 200pt threshold over a 120pt shape
        DocxDoc.Rendered r = DocxDoc.render(dir, "threshold",
                doc().body(dmlArt(200, "400", "AVVVVV") + DocxDoc.p("Body")).bytes());
        assertEven(glyphs(r, 200));
    }

    @Test
    void synthTrioCarriesKernedUnkernedAndVmlSpacingThroughToThePdf() throws IOException {
        assumeKernPair();
        Path trio = Path.of("src/test/resources/synth/wordartkern/input.docx");
        byte[] input = Files.readAllBytes(trio);
        String xml = "";
        try (ZipInputStream zin = new ZipInputStream(new java.io.ByteArrayInputStream(input))) {
            ZipEntry e;
            while ((e = zin.getNextEntry()) != null) {
                if (e.getName().equals("word/document.xml")) {
                    xml = new String(zin.readAllBytes(), StandardCharsets.UTF_8);
                }
            }
        }
        assertTrue(xml.contains("prst=\"textPlain\"") && xml.contains("<w:kern") && xml.contains("v:textpath"),
                "the trio input carries the shapes");
        DocxDoc.Rendered r = DocxDoc.render(dir, "trio", input);
        List<TextPosition> kerned = glyphs(r, 100);
        assertEquals(6, kerned.size(), kerned.toString());
        assertTrue(delta(kerned, 2) - delta(kerned, 0) > 2, "trio kerned shape tightens AV");
        assertEven(glyphs(r, 260));
        assertEven(glyphs(r, 420));
        // The checked-in output is the same conversion, kept for visual diffing; its text must match the input.
        try (InputStream in = getClass().getResourceAsStream("/synth/wordartkern/output.pdf");
                PDDocument d = Loader.loadPDF(in.readAllBytes())) {
            String kept = new PDFTextStripper().getText(d).replaceAll("\\s", "");
            assertEquals(3, kept.split("AVVVVV", -1).length - 1, kept);
            assertTrue(kept.contains("Body"), kept);
        }
    }
}

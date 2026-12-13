package stirling.software.officeconvert.topdf.ofd;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.topdf.OfficeToPdf;
import stirling.software.officeconvert.topdf.testing.ZipBytes;

class OfdKernTest {

    private static final String NS = "xmlns:ofd=\"http://www.ofdspec.org/2016\"";

    private static final float MM = 72f / 25.4f;

    @TempDir
    Path dir;

    private static String root() {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\"?><ofd:OFD " + NS + " Version=\"1.0\" DocType=\"OFD\">"
                + "<ofd:DocBody><ofd:DocRoot>Doc_0/Document.xml</ofd:DocRoot></ofd:DocBody></ofd:OFD>";
    }

    private static String document() {
        return "<ofd:Document " + NS + "><ofd:CommonData><ofd:MaxUnitID>100</ofd:MaxUnitID><ofd:PageArea>"
                + "<ofd:PhysicalBox>0 0 210 140</ofd:PhysicalBox></ofd:PageArea>"
                + "<ofd:PublicRes>PublicRes.xml</ofd:PublicRes><ofd:DocumentRes>DocumentRes.xml</ofd:DocumentRes>"
                + "</ofd:CommonData><ofd:Pages><ofd:Page ID=\"1\" BaseLoc=\"Pages/Page_0/Content.xml\"/></ofd:Pages>"
                + "</ofd:Document>";
    }

    private static final String PUBLIC_RES = "<ofd:Res " + NS + " BaseLoc=\"Res\"><ofd:Fonts>"
            + "<ofd:Font ID=\"2\" FontName=\"Courier New\" FamilyName=\"Courier New\"/></ofd:Fonts></ofd:Res>";

    private List<TextPosition> glyphsOf(String textCode) throws IOException {
        String body = "<ofd:TextObject ID=\"10\" Boundary=\"10 10 180 100\" Font=\"2\" Size=\"5\">" + textCode
                + "</ofd:TextObject>";
        String page = "<ofd:Page " + NS + "><ofd:Content><ofd:Layer ID=\"9\">" + body
                + "</ofd:Layer></ofd:Content></ofd:Page>";
        byte[] data = new ZipBytes().add("OFD.xml", root()).add("Doc_0/Document.xml", document())
                .add("Doc_0/PublicRes.xml", PUBLIC_RES)
                .add("Doc_0/DocumentRes.xml", "<ofd:Res " + NS + " BaseLoc=\"Res\"/>")
                .add("Doc_0/Pages/Page_0/Content.xml", page).bytes();
        Path in = Files.write(dir.resolve("in.ofd"), data);
        Path out = dir.resolve("out.pdf");
        OfficeToPdf.convert(in, out);
        return glyphs(out);
    }

    private static List<TextPosition> glyphs(Path pdf) throws IOException {
        List<TextPosition> glyphs = new ArrayList<>();
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            PDFTextStripper stripper = new PDFTextStripper() {
                @Override
                protected void processTextPosition(TextPosition text) {
                    glyphs.add(text);
                }
            };
            stripper.getText(doc);
        }
        return glyphs;
    }

    private static void at(List<TextPosition> glyphs, int index, double xMm, double yMm) {
        assertEquals(xMm * MM, glyphs.get(index).getXDirAdj(), 1, "x of glyph " + index);
        assertEquals(yMm * MM, glyphs.get(index).getYDirAdj(), 1, "y of glyph " + index);
    }

    @Test
    void explicitDeltaXIsTheAdvanceBetweenGlyphs() throws IOException {
        List<TextPosition> glyphs = glyphsOf("<ofd:TextCode X=\"0\" Y=\"5\" DeltaX=\"20 5 30\">ABCD</ofd:TextCode>");
        assertEquals(4, glyphs.size());
        at(glyphs, 0, 10, 15);
        at(glyphs, 1, 30, 15);
        at(glyphs, 2, 35, 15);
        at(glyphs, 3, 65, 15);
    }

    @Test
    void deltaYOnlyStacksGlyphsVertically() throws IOException {
        List<TextPosition> glyphs = glyphsOf("<ofd:TextCode X=\"0\" Y=\"5\" DeltaY=\"6 7\">ABC</ofd:TextCode>");
        assertEquals(3, glyphs.size());
        at(glyphs, 0, 10, 15);
        at(glyphs, 1, 10, 21);
        at(glyphs, 2, 10, 28);
    }

    @Test
    void deltaXAndDeltaYAccumulatePerAxis() throws IOException {
        List<TextPosition> glyphs = glyphsOf(
                "<ofd:TextCode X=\"0\" Y=\"5\" DeltaX=\"20 20\" DeltaY=\"3 -2\">ABC</ofd:TextCode>");
        assertEquals(3, glyphs.size());
        at(glyphs, 0, 10, 15);
        at(glyphs, 1, 30, 18);
        at(glyphs, 2, 50, 16);
    }

    @Test
    void aShortDeltaXListRepeatsItsLastValue() throws IOException {
        List<TextPosition> glyphs = glyphsOf("<ofd:TextCode X=\"0\" Y=\"5\" DeltaX=\"20\">ABCD</ofd:TextCode>");
        assertEquals(4, glyphs.size());
        at(glyphs, 0, 10, 15);
        at(glyphs, 1, 30, 15);
        at(glyphs, 2, 50, 15);
        at(glyphs, 3, 70, 15);
    }

    @Test
    void aShortDeltaYListKeepsStackingVertically() throws IOException {
        List<TextPosition> glyphs = glyphsOf("<ofd:TextCode X=\"0\" Y=\"5\" DeltaY=\"6\">ABC</ofd:TextCode>");
        assertEquals(3, glyphs.size());
        at(glyphs, 0, 10, 15);
        at(glyphs, 1, 10, 21);
        at(glyphs, 2, 10, 27);
    }

    @Test
    void commasAndAnUppercaseRepeatAreAcceptedInDeltas() throws IOException {
        List<TextPosition> commas = glyphsOf("<ofd:TextCode X=\"0\" Y=\"5\" DeltaX=\"20,5,30\">ABCD</ofd:TextCode>");
        at(commas, 1, 30, 15);
        at(commas, 2, 35, 15);
        at(commas, 3, 65, 15);
        List<TextPosition> repeat = glyphsOf("<ofd:TextCode X=\"0\" Y=\"5\" DeltaX=\"G 2 20\">ABC</ofd:TextCode>");
        at(repeat, 1, 30, 15);
        at(repeat, 2, 50, 15);
    }

    @Test
    void synthTrioKeepsKernedPlacements() throws IOException {
        byte[] input;
        try (InputStream in = getClass().getResourceAsStream("/synth/ofd-kern/input.ofd")) {
            input = in.readAllBytes();
        }
        Path in = Files.write(dir.resolve("synth.ofd"), input);
        Path fresh = dir.resolve("synth.pdf");
        OfficeToPdf.convert(in, fresh);
        assertKerned(glyphs(fresh));
        Path committed = dir.resolve("committed.pdf");
        try (InputStream stream = getClass().getResourceAsStream("/synth/ofd-kern/output.pdf")) {
            Files.copy(stream, committed);
        }
        assertKerned(glyphs(committed));
    }

    private static void assertKerned(List<TextPosition> glyphs) {
        assertEquals(18, glyphs.size());
        assertEquals("ABCDABCABCDABCABCD",
                glyphs.stream().map(TextPosition::getUnicode).reduce("", String::concat));
        // Row 1: explicit DeltaX 20 5 30.
        at(glyphs, 0, 10, 15);
        at(glyphs, 1, 30, 15);
        at(glyphs, 2, 35, 15);
        at(glyphs, 3, 65, 15);
        // Row 2: DeltaX 20 20 with DeltaY 3 -2.
        at(glyphs, 4, 10, 35);
        at(glyphs, 5, 30, 38);
        at(glyphs, 6, 50, 36);
        // Row 3: short DeltaX 20 repeats.
        at(glyphs, 7, 10, 55);
        at(glyphs, 8, 30, 55);
        at(glyphs, 9, 50, 55);
        at(glyphs, 10, 70, 55);
        // Row 4: short DeltaY 6 repeats, stacked.
        at(glyphs, 11, 10, 75);
        at(glyphs, 12, 10, 81);
        at(glyphs, 13, 10, 87);
        // Row 5: comma-separated DeltaX 20,5,30.
        at(glyphs, 14, 10, 120);
        at(glyphs, 15, 30, 120);
        at(glyphs, 16, 35, 120);
        at(glyphs, 17, 65, 120);
    }
}

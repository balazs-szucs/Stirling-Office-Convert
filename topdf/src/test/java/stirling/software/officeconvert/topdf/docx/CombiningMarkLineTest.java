package stirling.software.officeconvert.topdf.docx;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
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
import stirling.software.officeconvert.topdf.RenderJob;
import stirling.software.officeconvert.topdf.font.FontFace;
import stirling.software.officeconvert.topdf.font.FontLibrary;
import stirling.software.officeconvert.topdf.io.OfficeZip;
import stirling.software.officeconvert.topdf.pdf.PdfOutput;
import stirling.software.officeconvert.topdf.testing.Fixtures;
import stirling.software.officeconvert.topdf.testing.TestFonts;

class CombiningMarkLineTest {

    @TempDir
    Path dir;

    // A font whose metrics promise 800 of ascent (of 2048) while the glyph it lends to the Thai
    // mark U+0E34 reaches its full height: a line holding the mark must grow to the ink.
    @Test
    void aLineGrowsToAMarkThatReachesPastTheFontsAscent() throws Exception {
        Path fontsDir = Files.createDirectories(dir.resolve("markfont"));
        byte[] tall = TestFonts.withGlyphs("MarkTall", 'A', 0x0E34);
        Files.write(fontsDir.resolve("MarkTall.ttf"), TestFonts.withLineMetrics(tall, 800, 400));
        FontLibrary fonts = FontLibrary.of(List.of(fontsDir));
        FontFace face = fonts.find("MarkTall", false, false);
        assertTrue(face.covers(0x0E34), face.toString());
        float[] ink = face.inkBox(0x0E34);
        assertNotNull(ink, "the lent glyph has no outline here");
        assertTrue(ink[3] > 800, "the lent glyph must reach past the promised ascent: " + ink[3]);

        String styles = "<w:docDefaults><w:rPrDefault><w:rPr><w:rFonts w:ascii=\"MarkTall\" w:hAnsi=\"MarkTall\""
                + " w:cs=\"MarkTall\"/><w:sz w:val=\"20\"/><w:szCs w:val=\"20\"/></w:rPr></w:rPrDefault>"
                + "<w:pPrDefault><w:pPr><w:spacing w:after=\"0\" w:line=\"240\" w:lineRule=\"auto\"/></w:pPr>"
                + "</w:pPrDefault></w:docDefaults>";
        String marked = "<w:p><w:r><w:t>A\u0E34</w:t></w:r></w:p>";
        String body = DocxDoc.p("Ann") + DocxDoc.p("Bob") + marked + DocxDoc.p("Dan");
        List<TextPosition> pos = convert(new DocxDoc().styles(styles).body(body).bytes(), fonts);
        float plain = y(pos, "B") - y(pos, "A");
        // y(D) - y(B) spans Bob's plain line and the marked line; less one plain line leaves the marked line's height
        float grown = y(pos, "D") - y(pos, "B") - plain;
        assertEquals((ink[3] + 400) * 10f / face.unitsPerEm(), grown, 0.3,
                "the marked line grows from the promised ascent to the mark's ink");
    }

    private List<TextPosition> convert(byte[] docx, FontLibrary fonts) throws Exception {
        Path in = Fixtures.write(dir, "marked.docx", docx);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (OfficeZip zip = OfficeZip.open(in); PdfOutput output = new PdfOutput(fonts)) {
            RenderJob job = new RenderJob(zip, OfficeToPdf.Format.DOCX, OfficeToPdf.Options.defaults(), fonts,
                    output);
            DocxRenderer.render(in, job);
            output.save(out);
        }
        List<TextPosition> all = new ArrayList<>();
        try (PDDocument d = Loader.loadPDF(out.toByteArray())) {
            new PDFTextStripper() {
                @Override
                protected void processTextPosition(TextPosition p) {
                    all.add(p);
                }
            }.getText(d);
        }
        return all;
    }

    private static float y(List<TextPosition> pos, String letter) {
        return pos.stream().filter(p -> p.getUnicode().equals(letter)).findFirst().orElseThrow().getYDirAdj();
    }
}

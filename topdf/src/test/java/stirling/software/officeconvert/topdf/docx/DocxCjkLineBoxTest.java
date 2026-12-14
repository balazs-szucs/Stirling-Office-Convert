package stirling.software.officeconvert.topdf.docx;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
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
import stirling.software.officeconvert.topdf.RenderJob;
import stirling.software.officeconvert.topdf.font.FontLibrary;
import stirling.software.officeconvert.topdf.io.OfficeZip;
import stirling.software.officeconvert.topdf.pdf.PdfOutput;
import stirling.software.officeconvert.topdf.testing.Fixtures;
import stirling.software.officeconvert.topdf.testing.TestFonts;

// A CJK face whose window metrics understate its own line height, as Songti SC's do
// (hhea 1060/-340 at 1000 upm against window 860/140: a 1.4 em line in a 1.0 em window box).
// SplitCjk (2048 upm): hhea 1536/512 with no gap is a 1.0 em line; window 1024/256 sums to
// 0.625 em, so the external leading is 0.375 em and the font's own line height is 1.0 em.
class DocxCjkLineBoxTest {

    @TempDir
    Path dir;

    private FontLibrary splitFonts() throws Exception {
        Path fonts = Files.createDirectories(dir.resolve("splitcjk"));
        Files.write(fonts.resolve("SplitCjk.ttf"), TestFonts.withSplitLineMetrics(
                TestFonts.withEastAsianGlyphs("SplitCjk"), 1536, 512, 1024, 256));
        Files.write(fonts.resolve("PlainSans.ttf"), TestFonts.renamed("PlainSans"));
        return FontLibrary.of(List.of(fonts));
    }

    private List<TextPosition> convert(byte[] docx, FontLibrary fonts) throws Exception {
        Path in = Fixtures.write(dir, "cjklinebox.docx", docx);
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

    private static String styles(String family) {
        return "<w:docDefaults><w:rPrDefault><w:rPr><w:rFonts w:ascii=\"" + family + "\" w:hAnsi=\"" + family
                + "\" w:eastAsia=\"" + family + "\"/><w:sz w:val=\"40\"/></w:rPr></w:rPrDefault>"
                + "<w:pPrDefault><w:pPr><w:spacing w:after=\"0\" w:line=\"240\" w:lineRule=\"auto\"/></w:pPr>"
                + "</w:pPrDefault></w:docDefaults>";
    }

    @Test
    void aSplitCjkFaceKeepsItsLeadingUnderWordsEastAsianExtra() throws Exception {
        String body = DocxDoc.p("Ann \u4e00") + DocxDoc.p("Bob \u4e00") + DocxDoc.p("Cat") + DocxDoc.p("Dan");
        byte[] docx = new DocxDoc().styles(styles("SplitCjk")).body(body).bytes();
        List<TextPosition> pos = convert(docx, splitFonts());
        // Word's line: the font's own 1.0 em plus its East Asian extra on the window box (0.3 x 0.625 em).
        // Discarding the external leading instead would leave 0.8125 em, under the font's own line.
        assertEquals(20 * 1.1875f, y(pos, "B") - y(pos, "A"), 0.2);
        assertEquals(20 * 1.1875f, y(pos, "C") - y(pos, "B"), 0.2);
    }

    @Test
    void theSynthFixtureKeepsEverySectionsPitch() throws Exception {
        byte[] docx;
        try (InputStream in = getClass().getResourceAsStream("/synth/cjk-linebox/input.docx")) {
            assertTrue(in != null, "synth fixture present");
            docx = in.readAllBytes();
        }
        List<TextPosition> pos = convert(docx, splitFonts());
        assertEquals(20 * 1.1875f, y(pos, "B") - y(pos, "A"), 0.2, "SplitCjk single");
        assertEquals(20f, y(pos, "D") - y(pos, "C"), 0.2, "SplitCjk exact 20");
        assertEquals(23f, y(pos, "F") - y(pos, "E"), 0.2, "PlainSans single");
    }
}

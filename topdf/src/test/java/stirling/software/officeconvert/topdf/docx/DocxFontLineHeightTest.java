package stirling.software.officeconvert.topdf.docx;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.apache.fontbox.ttf.TTFParser;
import org.apache.fontbox.ttf.TrueTypeFont;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.io.RandomAccessReadBuffer;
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

// Single-spaced 20pt lines (w:sz 40, w:line 240 auto) in Liberation Sans derivatives whose declared
// ascent/descent lie in different ways. The bundled font: win 1854/434, hhea gap 67, FontBBox -621..2007
// on a 2048 em, so its own pitch is 20 * (1854 + 434 + 67) / 2048 = 22.99 and the box height is 25.66.
class DocxFontLineHeightTest {

    @TempDir
    Path dir;

    private record Pitch(float firstBaseline, float pitch) {}

    private Pitch pitch(byte[] ttf, String family) throws Exception {
        Path fontsDir = Files.createDirectories(dir.resolve(family.replace(" ", "")));
        Files.write(fontsDir.resolve(family.replace(" ", "") + ".ttf"), ttf);
        FontLibrary fonts = FontLibrary.of(List.of(fontsDir));
        String styles = "<w:docDefaults><w:rPrDefault><w:rPr><w:rFonts w:ascii=\"" + family + "\" w:hAnsi=\"" + family
                + "\"/><w:sz w:val=\"40\"/></w:rPr></w:rPrDefault><w:pPrDefault><w:pPr><w:spacing w:after=\"0\""
                + " w:line=\"240\" w:lineRule=\"auto\"/></w:pPr></w:pPrDefault></w:docDefaults>";
        String body = DocxDoc.p("Alpha") + DocxDoc.p("Bravo") + DocxDoc.p("Charlie") + DocxDoc.p("Delta");
        Path in = Fixtures.write(dir, family.replace(" ", "") + ".docx",
                new DocxDoc().styles(styles).body(body).bytes());
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (OfficeZip zip = OfficeZip.open(in); PdfOutput output = new PdfOutput(fonts)) {
            RenderJob job = new RenderJob(zip, OfficeToPdf.Format.DOCX, OfficeToPdf.Options.defaults(), fonts,
                    output);
            DocxRenderer.render(in, job);
            output.save(out);
        }
        List<TextPosition> pos = new ArrayList<>();
        try (PDDocument d = Loader.loadPDF(out.toByteArray())) {
            new PDFTextStripper() {
                @Override
                protected void processTextPosition(TextPosition p) {
                    pos.add(p);
                }
            }.getText(d);
        }
        float first = y(pos, "A");
        return new Pitch(first, y(pos, "B") - first);
    }

    private static float y(List<TextPosition> pos, String letter) {
        return pos.stream().filter(p -> p.getUnicode().equals(letter)).findFirst().orElseThrow().getYDirAdj();
    }

    private FontFace face(byte[] ttf, String family) throws Exception {
        Path fontsDir = Files.createDirectories(dir.resolve(family.replace(" ", "") + "-face"));
        Files.write(fontsDir.resolve(family.replace(" ", "") + ".ttf"), ttf);
        return FontLibrary.of(List.of(fontsDir)).find(family, false, false);
    }

    @Test
    void zeroDeclaredMetricsTakeTheFontBoxHeight() throws Exception {
        byte[] font = TestFonts.withLineMetrics(TestFonts.renamed("FDZero"), 0, 0);
        var m = face(font, "FDZero").metrics();
        assertEquals(2007, m.layoutAscent(0));
        assertEquals(621, m.layoutDescent(0));
        Pitch p = pitch(font, "FDZero");
        // was a 0.5pt pile-up; now the box (2007 + 621) at 20pt, first baseline 72 + 19.6
        assertEquals(20f * (2007 + 621) / 2048, p.pitch(), 0.05);
        assertEquals(91.6f, p.firstBaseline(), 0.15);
    }

    @Test
    void wrappedNegativeWinMetricsTakeTheFontBoxHeight() throws Exception {
        // Writing -100/-300 into the unsigned OS/2 win fields reads back as 65436/65236
        byte[] font = TestFonts.withLineMetrics(TestFonts.renamed("FDNeg"), -100, -300);
        var m = face(font, "FDNeg").metrics();
        assertEquals(65436, m.winAscent());
        assertEquals(2007, m.layoutAscent(m.winAscent()));
        Pitch p = pitch(font, "FDNeg");
        // was a first baseline at 711 with every later line off the page
        assertEquals(20f * (2007 + 621) / 2048, p.pitch(), 0.05);
        assertEquals(91.6f, p.firstBaseline(), 0.15);
    }

    @Test
    void saneButLyingLowMetricsKeepTheirOwnPitch() throws Exception {
        // 300/100 claims are sane, so they stand, however far the glyphs ink past them:
        // LibreOffice pitches the same font at its claims too
        Pitch p = pitch(TestFonts.withLineMetrics(TestFonts.renamed("FDLyingLow"), 300, 100), "FDLyingLow");
        assertEquals(20f * 400 / 2048, p.pitch(), 0.05);
    }

    @Test
    void lowTypoMetricsKeepTheirPitchWhenTypoMetricsAreUsed() throws Exception {
        Pitch p = pitch(typoLow(TestFonts.renamed("FDTypoLow")), "FDTypoLow");
        assertEquals(20f * 400 / 2048, p.pitch(), 0.05);
    }

    @Test
    void fontBoxAloneNeverResizesTheLine() throws Exception {
        float own = 20f * (1854 + 434 + 67) / 2048;
        assertEquals(own, pitch(TestFonts.withFontBox(TestFonts.renamed("FDBBoxHuge"), -3000, 4000), "FDBBoxHuge")
                .pitch(), 0.05);
        assertEquals(own, pitch(TestFonts.withFontBox(TestFonts.renamed("FDBBoxSmall"), -10, 100), "FDBBoxSmall")
                .pitch(), 0.05);
        assertEquals(own, pitch(TestFonts.renamed("FDNormal"), "FDNormal").pitch(), 0.05);
    }

    @Test
    void saneClaimsAreHonouredExactly() throws Exception {
        var m = face(TestFonts.renamed("FDNormal"), "FDNormal").metrics();
        assertEquals(1854, m.layoutAscent(m.winAscent()));
        assertEquals(434, m.layoutDescent(m.winDescent()));
    }

    // Typo metrics at 300/100 with USE_TYPO_METRICS set; win and hhea stay at the bundled font's own
    private static byte[] typoLow(byte[] ttf) {
        try (TrueTypeFont font = new TTFParser().parse(new RandomAccessReadBuffer(ttf))) {
            byte[] out = ttf.clone();
            ByteBuffer b = ByteBuffer.wrap(out);
            int os2 = (int) font.getTableMap().get("OS/2").getOffset();
            b.putShort(os2 + 62, (short) ((b.getShort(os2 + 62) & 0xFFFF) | 0x80));
            b.putShort(os2 + 68, (short) 300).putShort(os2 + 70, (short) -100).putShort(os2 + 72, (short) 0);
            return out;
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }
}

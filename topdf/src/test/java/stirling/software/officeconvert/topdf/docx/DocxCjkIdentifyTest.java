package stirling.software.officeconvert.topdf.docx;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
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
import stirling.software.officeconvert.topdf.RenderJob;
import stirling.software.officeconvert.topdf.font.FontLibrary;
import stirling.software.officeconvert.topdf.io.OfficeZip;
import stirling.software.officeconvert.topdf.pdf.PdfOutput;
import stirling.software.officeconvert.topdf.testing.Fixtures;
import stirling.software.officeconvert.topdf.testing.TestFonts;

// A run naming a CJK family draws in a face of that family's script, even when the installed face is
// filed under the other name for the script (Source Han Sans CN for an SC request, TW for a TC one)
// or without its spaces (YuMincho for Yu Mincho), and never in a wrong-script distractor that happens
// to cover the same Han glyphs. The fonts are synthetic (renamed copies of the bundled Liberation Sans
// with a cmap for the test characters, so the run's own face covers them); see
// synth/cjk-identify/README.txt.
class DocxCjkIdentifyTest {

    private static final int[] GLYPHS = {0x4E2D, 0x6587, 0x7E41, 0x9AD4, 0x3042, 0x6F22, 0xD55C, 0xAE00, 0x660E,
            0x671D, 0x5B8B, 0x4F53};

    // Deliberately not in request order: a wrong-script face must never win just for being scanned first
    private static final String[] LIBRARY = {"Source Han Sans KR", "Source Han Serif CN", "Source Han Sans JP",
            "Source Han Sans TW", "YuMincho", "Source Han Sans CN"};

    @TempDir
    Path dir;

    FontLibrary trioFonts() throws IOException {
        Path fontDir = Files.createDirectories(dir.resolve("fonts"));
        int i = 0;
        for (String family : LIBRARY) {
            Files.write(fontDir.resolve(String.format("%02d.ttf", i++)),
                    TestFonts.withGlyphs(family, 'A', GLYPHS));
        }
        return FontLibrary.of(List.of(fontDir));
    }

    private record Out(byte[] pdf, List<String> warnings) {}

    private Out render(byte[] docx, FontLibrary fonts) throws Exception {
        Path in = Fixtures.write(dir, "in" + System.nanoTime() + ".docx", docx);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        List<String> warnings;
        try (OfficeZip zip = OfficeZip.open(in); PdfOutput output = new PdfOutput(fonts)) {
            RenderJob job = new RenderJob(zip, OfficeToPdf.Format.DOCX, OfficeToPdf.Options.defaults(), fonts,
                    output);
            DocxRenderer.render(in, job);
            output.save(out);
            warnings = job.warnings();
        }
        return new Out(out.toByteArray(), warnings);
    }

    static String run(String family, String text) {
        return "<w:p><w:r><w:rPr><w:rFonts w:ascii=\"" + family + "\" w:hAnsi=\"" + family + "\" w:eastAsia=\""
                + family + "\" w:cs=\"" + family + "\"/><w:sz w:val=\"48\"/></w:rPr>"
                + "<w:t xml:space=\"preserve\">" + DocxDoc.escape(text) + "</w:t></w:r></w:p>";
    }

    static byte[] trioDocx() {
        String body = run("Noto Sans SC", "SCaa\u4E2D\u6587")
                + run("Microsoft JhengHei", "TCbb\u7E41\u9AD4")
                + run("MS Gothic", "JPcc\u3042\u6F22")
                + run("Malgun Gothic", "KRdd\uD55C\uAE00")
                + run("Yu Mincho", "YMee\u660E\u671D")
                + run("Source Han Serif SC", "SSff\u5B8B\u4F53");
        return new DocxDoc().body(body).bytes();
    }

    private static List<TextPosition> positions(byte[] pdf) throws IOException {
        List<TextPosition> all = new ArrayList<>();
        try (PDDocument d = Loader.loadPDF(pdf)) {
            PDFTextStripper s = new PDFTextStripper() {
                @Override
                protected void processTextPosition(TextPosition p) {
                    all.add(p);
                }
            };
            s.setSortByPosition(true);
            s.getText(d);
        }
        return all;
    }

    private static String text(byte[] pdf) throws IOException {
        try (PDDocument d = Loader.loadPDF(pdf)) {
            return new PDFTextStripper().getText(d);
        }
    }

    private static TextPosition find(List<TextPosition> pos, int codePoint) {
        for (TextPosition p : pos) {
            if (p.getUnicode().codePoints().anyMatch(c -> c == codePoint)) {
                return p;
            }
        }
        throw new AssertionError("no glyph for U+" + Integer.toHexString(codePoint).toUpperCase() + " in " + pos);
    }

    private static void assertFont(List<TextPosition> pos, int codePoint, String family) {
        TextPosition p = find(pos, codePoint);
        assertTrue(p.getFont().getName().contains(family),
                "U+" + Integer.toHexString(codePoint).toUpperCase() + " in " + p.getFont().getName());
    }

    private static void assertTrioFonts(List<TextPosition> pos) {
        // SC: filed as Source Han Sans CN; TC: as Source Han Sans TW; JP: Source Han Sans JP;
        // KR: Source Han Sans KR; Yu Mincho: filed without its space; SC serif: Source Han Serif CN
        assertFont(pos, 'a', "SourceHanSansCN");
        assertFont(pos, 0x4E2D, "SourceHanSansCN");
        assertFont(pos, 'b', "SourceHanSansTW");
        assertFont(pos, 0x7E41, "SourceHanSansTW");
        assertFont(pos, 'c', "SourceHanSansJP");
        assertFont(pos, 0x3042, "SourceHanSansJP");
        assertFont(pos, 'd', "SourceHanSansKR");
        assertFont(pos, 0xD55C, "SourceHanSansKR");
        assertFont(pos, 'e', "YuMincho");
        assertFont(pos, 0x660E, "YuMincho");
        assertFont(pos, 'f', "SourceHanSerifCN");
        assertFont(pos, 0x5B8B, "SourceHanSerifCN");
    }

    @Test
    void eachRequestDrawsInAFaceOfItsOwnScript() throws Exception {
        Out out = render(trioDocx(), trioFonts());
        assertTrioFonts(positions(out.pdf()));
        String extracted = text(out.pdf()).replaceAll("\\s+", "");
        assertTrue(extracted.contains("SCaa\u4E2D\u6587"), extracted);
        assertTrue(extracted.contains("TCbb\u7E41\u9AD4"), extracted);
        assertTrue(extracted.contains("JPcc\u3042\u6F22"), extracted);
        assertTrue(extracted.contains("KRdd\uD55C\uAE00"), extracted);
        assertTrue(extracted.contains("YMee\u660E\u671D"), extracted);
        assertTrue(extracted.contains("SSff\u5B8B\u4F53"), extracted);
        assertTrue(out.warnings().stream().noneMatch(w -> w.contains("boxes")), out.warnings().toString());
    }

    @Test
    void synthTrioMatchesTheCode() throws Exception {
        byte[] input;
        byte[] expected;
        try (InputStream in = getClass().getResourceAsStream("/synth/cjk-identify/input.docx")) {
            assertNotNull(in, "synth/cjk-identify/input.docx");
            input = in.readAllBytes();
        }
        try (InputStream in = getClass().getResourceAsStream("/synth/cjk-identify/output.pdf")) {
            assertNotNull(in, "synth/cjk-identify/output.pdf");
            expected = in.readAllBytes();
        }
        assertNotNull(getClass().getResource("/synth/cjk-identify/README.txt"));
        assertTrioFonts(positions(expected));
        String storedText = text(expected).replaceAll("\\s+", "");

        Out fresh = render(input, trioFonts());
        assertTrioFonts(positions(fresh.pdf()));
        assertEquals(storedText, text(fresh.pdf()).replaceAll("\\s+", ""));
    }
}

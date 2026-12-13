package stirling.software.officeconvert.topdf.docx;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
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
import stirling.software.officeconvert.topdf.testing.PostScriptFonts;

/**
 * Mixed Simplified/Traditional DOCX runs. The synthetic SC face cmap-covers the traditional-only
 * codepoints and the TC face covers the simplified-only ones (except one), so only the variant
 * preference - never coverage - can keep each character in a face of its own variant.
 */
class DocxSctcFallbackTest {

    static final String TC_LINE = "A\u9AD4\u570B\u5B78\u8FD9"; // A + traditional-only + simplified-only
    static final String SC_LINE = "A\u4F53\u56FD\u5B66\u9AD4"; // A + simplified-only + traditional-only

    @TempDir
    Path dir;

    private static int[] latin() {
        List<Integer> cps = new ArrayList<>();
        cps.add((int) ' ');
        for (char c = 'A'; c <= 'Z'; c++) {
            cps.add((int) c);
        }
        for (char c = 'a'; c <= 'z'; c++) {
            cps.add((int) c);
        }
        for (char c = '0'; c <= '9'; c++) {
            cps.add((int) c);
        }
        cps.add(0x4E00);
        return cps.stream().mapToInt(Integer::intValue).toArray();
    }

    private static int[] plus(int... extra) {
        int[] base = latin();
        int[] out = new int[base.length + extra.length];
        System.arraycopy(base, 0, out, 0, base.length);
        System.arraycopy(extra, 0, out, base.length, extra.length);
        return out;
    }

    static FontLibrary fonts(Path base) throws Exception {
        Path d = Files.createDirectories(base.resolve("sctc-fonts"));
        Files.write(d.resolve("JhengHei.otf"), PostScriptFonts.font("Microsoft JhengHei", 400, false, latin()));
        Files.write(d.resolve("YaHei.otf"), PostScriptFonts.font("Microsoft YaHei", 400, false, latin()));
        Files.write(d.resolve("NotoSansSC.otf"), PostScriptFonts.font("Noto Sans SC", 400, false,
                plus(0x9AD4, 0x570B, 0x5B78, 0x8FD9, 0x4F53, 0x56FD, 0x5B66)));
        // The TC trap deliberately lacks U+8FD9: a simplified-only character in a TC run must then
        // cross over to the SC face instead of drawing a box (and never a converted codepoint)
        Files.write(d.resolve("NotoSansTC.otf"), PostScriptFonts.font("Noto Sans TC", 400, false,
                plus(0x9AD4, 0x570B, 0x5B78, 0x4F53, 0x56FD, 0x5B66)));
        return FontLibrary.of(List.of(d));
    }

    private static String run(String eastAsia, String lang, String text) {
        return "<w:r><w:rPr><w:rFonts w:ascii=\"" + eastAsia + "\" w:hAnsi=\"" + eastAsia + "\" w:eastAsia=\""
                + eastAsia + "\"/><w:lang w:eastAsia=\"" + lang + "\"/><w:sz w:val=\"32\"/></w:rPr>"
                + "<w:t xml:space=\"preserve\">" + text + "</w:t></w:r>";
    }

    static String body() {
        return "<w:p>" + run("Microsoft JhengHei", "zh-TW", TC_LINE) + "</w:p><w:p>"
                + run("Microsoft YaHei", "zh-CN", SC_LINE) + "</w:p>";
    }

    private byte[] convert(byte[] docx, FontLibrary fonts) throws Exception {
        Path in = Fixtures.write(dir, "sctc.docx", docx);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (OfficeZip zip = OfficeZip.open(in); PdfOutput output = new PdfOutput(fonts)) {
            RenderJob job = new RenderJob(zip, OfficeToPdf.Format.DOCX, OfficeToPdf.Options.defaults(), fonts,
                    output);
            DocxRenderer.render(in, job);
            output.save(out);
        }
        return out.toByteArray();
    }

    private static List<TextPosition> positions(byte[] pdf) throws Exception {
        List<TextPosition> all = new ArrayList<>();
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            new PDFTextStripper() {
                @Override
                protected void processTextPosition(TextPosition p) {
                    all.add(p);
                }
            }.getText(doc);
        }
        return all;
    }

    private static String fontOf(List<TextPosition> pos, String unicode, int occurrence) {
        int seen = 0;
        for (TextPosition p : pos) {
            if (unicode.equals(p.getUnicode())) {
                if (seen == occurrence) {
                    return p.getFont().getName();
                }
                seen++;
            }
        }
        return null;
    }

    static void assertVariantFonts(List<TextPosition> pos) {
        String ti = "\u9AD4";
        String zhe = "\u8FD9";
        String tiSc = "\u4F53";
        assertTrue(fontOf(pos, ti, 0).contains("NotoSansTC"),
                "traditional-only char in the TC run must draw from a TC face, drew " + fontOf(pos, ti, 0));
        assertTrue(fontOf(pos, "\u570B", 0).contains("NotoSansTC"),
                "U+570B in the TC run: " + fontOf(pos, "\u570B", 0));
        assertTrue(fontOf(pos, zhe, 0).contains("NotoSansSC"),
                "simplified-only char in the TC run (TC face lacks it) crosses to SC, drew "
                        + fontOf(pos, zhe, 0));
        assertTrue(fontOf(pos, tiSc, 0).contains("NotoSansSC"),
                "simplified-only char in the SC run: " + fontOf(pos, tiSc, 0));
        assertTrue(fontOf(pos, "\u56FD", 0).contains("NotoSansSC"),
                "U+56FD in the SC run: " + fontOf(pos, "\u56FD", 0));
        assertTrue(fontOf(pos, ti, 1).contains("NotoSansTC"),
                "traditional-only char in the SC run still draws from a TC face, drew " + fontOf(pos, ti, 1));
        assertTrue(fontOf(pos, "A", 0).contains("JhengHei"), "the TC run's Latin stays JhengHei");
        assertTrue(fontOf(pos, "A", 1).contains("YaHei"), "the SC run's Latin stays YaHei");
    }

    @Test
    void mixedScTcDocxKeepsEachCharacterInItsOwnVariant() throws Exception {
        byte[] pdf = convert(new DocxDoc().body(body()).bytes(), fonts(dir));
        List<TextPosition> pos = positions(pdf);
        StringBuilder text = new StringBuilder();
        for (TextPosition p : pos) {
            text.append(p.getUnicode());
        }
        assertEquals(TC_LINE + SC_LINE, text.toString(),
                "the PDF text is the document text: no simplified<->traditional conversion");
        assertVariantFonts(pos);
    }

    @Test
    void theSynthTrioConvertsWithTheSameVariantChoices() throws Exception {
        byte[] docx;
        byte[] expected;
        try (InputStream in = getClass().getResourceAsStream("/synth/sctc-fallback/input.docx")) {
            assertNotNull(in, "synth input.docx");
            docx = in.readAllBytes();
        }
        try (InputStream in = getClass().getResourceAsStream("/synth/sctc-fallback/output.pdf")) {
            assertNotNull(in, "synth output.pdf");
            expected = in.readAllBytes();
        }
        List<TextPosition> pos = positions(convert(docx, fonts(dir)));
        assertVariantFonts(pos);
        List<TextPosition> golden = positions(expected);
        StringBuilder text = new StringBuilder();
        for (TextPosition p : golden) {
            text.append(p.getUnicode());
        }
        assertEquals(TC_LINE + SC_LINE, text.toString(), "the committed output.pdf keeps the original codepoints");
        assertVariantFonts(golden);
    }
}

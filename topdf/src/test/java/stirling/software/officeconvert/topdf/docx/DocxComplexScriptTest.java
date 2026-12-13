package stirling.software.officeconvert.topdf.docx;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.topdf.OfficeToPdf;
import stirling.software.officeconvert.topdf.font.FontSet;
import stirling.software.officeconvert.topdf.testing.Fixtures;
import stirling.software.officeconvert.topdf.testing.TestFonts;

// w:rFonts w:cs and w:eastAsia runs: a Latin font with no glyphs beyond ASCII, a complex script
// font covering Thai, Arabic, Hebrew, Devanagari and the further complex blocks below, and an
// East Asian font covering CJK and Hangul Jamo Extended-B. Distractor faces cover the same code
// points narrowly and are the ones generic script fallback picks first (Tahoma for Thai, Arial
// for Arabic and Hebrew, Mangal for Devanagari, Microsoft YaHei for CJK, DejaVu Sans for the
// further complex blocks, Malgun Gothic for Hangul Jamo Extended-B), so a glyph drawn in
// ComplexFace or EastAsiaFace can only have come from the run's own cs or eastAsia slot.
class DocxComplexScriptTest {

    private static final String THAI = "สวัสดี";
    private static final String ARABIC = "مرحبا";
    private static final String HEBREW = "שלום";
    private static final String DEVA = "नमस्ते";
    private static final String CJK = "你好世界";
    private static final String ETHIOPIC = "ሰላም";
    private static final String MONGOLIAN = "ᠮᠣᠩᠭᠣᠯ";
    private static final String BALINESE = "ᬒᬁᬩᬮᬶ";
    private static final String DEVA_EXT = "ꣀꣁ";
    private static final String HANGUL_EXT = "\uD7B0\uD7B1";

    @TempDir
    Path dir;

    private Path fontsDir() throws IOException {
        Path f = Files.createDirectories(dir.resolve("fonts"));
        int[] thai = cps(THAI), arab = cps(ARABIC), heb = cps(HEBREW), deva = cps(DEVA), cjk = cps(CJK);
        int[] eth = cps(ETHIOPIC), mon = cps(MONGOLIAN), bal = cps(BALINESE), dext = cps(DEVA_EXT);
        int[] hang = cps(HANGUL_EXT);
        Files.write(f.resolve("LatinOnly.ttf"), TestFonts.withGlyphs("LatinOnly", 'o'));
        Files.write(f.resolve("ComplexFace.ttf"),
                TestFonts.withGlyphs("ComplexFace", 'W', cat(thai, arab, heb, deva, eth, mon, bal, dext)));
        Files.write(f.resolve("EastAsiaFace.ttf"), TestFonts.withGlyphs("EastAsiaFace", 'X', cat(cjk, hang)));
        Files.write(f.resolve("Tahoma.ttf"), TestFonts.withGlyphs("Tahoma", 'i', thai));
        Files.write(f.resolve("Arial.ttf"), TestFonts.withGlyphs("Arial", 'i', cat(arab, heb)));
        Files.write(f.resolve("Mangal.ttf"), TestFonts.withGlyphs("Mangal", 'i', deva));
        Files.write(f.resolve("MicrosoftYaHei.ttf"), TestFonts.withGlyphs("Microsoft YaHei", 'i', cjk));
        Files.write(f.resolve("DejaVuSans.ttf"),
                TestFonts.withGlyphs("DejaVu Sans", 'i', cat(eth, mon, bal, dext)));
        Files.write(f.resolve("MalgunGothic.ttf"), TestFonts.withGlyphs("Malgun Gothic", 'i', hang));
        return f;
    }

    private OfficeToPdf.Options options(Path fonts) {
        return OfficeToPdf.Options.defaults().fonts(FontSet.builder().directory(fonts).systemFonts(false).build())
                .timeout(Duration.ofMinutes(2));
    }

    private Path convert(String name, byte[] docx, Path fonts) throws IOException {
        Path in = dir.resolve(name + ".docx");
        Files.write(in, docx);
        Path out = dir.resolve(name + ".pdf");
        OfficeToPdf.Result result = OfficeToPdf.convert(in, out, options(fonts));
        assertTrue(result.warnings().stream().noneMatch(w -> w.startsWith("No installed font")),
                result.warnings().toString());
        return out;
    }

    private static int[] cps(String s) {
        return s.codePoints().toArray();
    }

    private static int[] cat(int[]... parts) {
        IntStream.Builder b = IntStream.builder();
        for (int[] part : parts) {
            for (int cp : part) {
                b.add(cp);
            }
        }
        return b.build().toArray();
    }

    private static String rFonts() {
        return "<w:rFonts w:ascii=\"LatinOnly\" w:hAnsi=\"LatinOnly\" w:cs=\"ComplexFace\""
                + " w:eastAsia=\"EastAsiaFace\"/>";
    }

    private static String para(String rFonts, String text) {
        return "<w:p><w:r><w:rPr>" + rFonts + "<w:sz w:val=\"20\"/><w:szCs w:val=\"20\"/></w:rPr>"
                + "<w:t xml:space=\"preserve\">" + text + "</w:t></w:r></w:p>";
    }

    private static Map<Integer, String> fontsByCodePoint(Path pdf) throws IOException {
        Map<Integer, String> out = new HashMap<>();
        try (PDDocument d = Loader.loadPDF(pdf.toFile())) {
            new PDFTextStripper() {
                @Override
                protected void writeString(String text, List<TextPosition> positions) {
                    for (TextPosition p : positions) {
                        if (p.getUnicode().isEmpty()) {
                            continue;
                        }
                        String font = p.getFont().getName();
                        p.getUnicode().codePoints().forEach(cp -> out.putIfAbsent(cp, font));
                    }
                }
            }.getText(d);
        }
        return out;
    }

    private static void assertFont(Map<Integer, String> fonts, String text, String family) {
        text.codePoints().forEach(cp -> {
            String font = fonts.get(cp);
            assertTrue(font != null && font.contains(family),
                    () -> String.format("U+%04X expected %s, got %s in %s", cp, family, font, fonts));
        });
    }

    private static int ink(Path pdf) throws IOException {
        try (PDDocument d = Loader.loadPDF(pdf.toFile())) {
            BufferedImage page = new PDFRenderer(d).renderImage(0, 1f);
            int n = 0;
            for (int y = 0; y < page.getHeight(); y++) {
                for (int x = 0; x < page.getWidth(); x++) {
                    if ((page.getRGB(x, y) & 0xFFFFFF) != 0xFFFFFF) {
                        n++;
                    }
                }
            }
            return n;
        }
    }

    private static String sortedText(Path pdf) throws IOException {
        try (PDDocument d = Loader.loadPDF(pdf.toFile())) {
            PDFTextStripper s = new PDFTextStripper();
            s.setSortByPosition(true);
            return s.getText(d);
        }
    }

    @Test
    void thaiArabicHebrewAndDevanagariRunsUseTheCsFontAndCjkRunsUseTheEastAsiaFont() throws IOException {
        Path pdf = convert("slots", new DocxDoc().body(para(rFonts(), "Ab " + THAI) + para(rFonts(), ARABIC + " "
                + HEBREW) + para(rFonts(), DEVA + " " + CJK)).bytes(), fontsDir());
        Map<Integer, String> fonts = fontsByCodePoint(pdf);
        assertFont(fonts, "Ab", "LatinOnly");
        assertFont(fonts, THAI, "ComplexFace");
        assertFont(fonts, ARABIC, "ComplexFace");
        assertFont(fonts, HEBREW, "ComplexFace");
        assertFont(fonts, DEVA, "ComplexFace");
        assertFont(fonts, CJK, "EastAsiaFace");
        String text = sortedText(pdf).replaceAll("\\s", "");
        assertTrue(text.contains(THAI) && text.contains(CJK) && text.contains("Ab"), text);
        assertTrue(ink(pdf) > 400, "ink " + ink(pdf));
    }

    @Test
    void furtherComplexBlocksUseTheCsFontAndHangulJamoExtendedUsesTheEastAsiaFont() throws IOException {
        assertTrue(Fonts.complexScript(0x0E01) && Fonts.complexScript(0x0627) && Fonts.complexScript(0x05D0)
                && Fonts.complexScript(0x0905) && Fonts.complexScript(0x1200) && Fonts.complexScript(0x1820)
                && Fonts.complexScript(0x1B00) && Fonts.complexScript(0xA8E0));
        assertTrue(Fonts.eastAsian(0x4E2D) && Fonts.eastAsian(0xA960) && Fonts.eastAsian(0xD7B0)
                && Fonts.eastAsian(0x3042));
        assertFalse(Fonts.complexScript(0xA960) || Fonts.complexScript(0xD7B0) || Fonts.eastAsian(0x1820)
                || Fonts.complexScript('A') || Fonts.eastAsian('A'));

        String body = para(rFonts(), ETHIOPIC) + para(rFonts(), MONGOLIAN) + para(rFonts(), BALINESE)
                + para(rFonts(), DEVA_EXT) + para(rFonts(), HANGUL_EXT);
        Map<Integer, String> fonts = fontsByCodePoint(convert("further", new DocxDoc().body(body).bytes(),
                fontsDir()));
        assertFont(fonts, ETHIOPIC, "ComplexFace");
        assertFont(fonts, MONGOLIAN, "ComplexFace");
        assertFont(fonts, BALINESE, "ComplexFace");
        assertFont(fonts, DEVA_EXT, "ComplexFace");
        assertFont(fonts, HANGUL_EXT, "EastAsiaFace");
    }

    @Test
    void aRunWithNoCsSlotFallsBackToItsAsciiFontAndEastAsianTextToItsHAnsiOrAsciiFont() throws IOException {
        String body = para("<w:rFonts w:ascii=\"ComplexFace\"/>", ETHIOPIC)
                + para("<w:rFonts w:hAnsi=\"EastAsiaFace\"/>", CJK)
                + para("<w:rFonts w:ascii=\"EastAsiaFace\"/>", CJK);
        Map<Integer, String> fonts = fontsByCodePoint(convert("fallbacks", new DocxDoc().body(body).bytes(),
                fontsDir()));
        assertFont(fonts, ETHIOPIC, "ComplexFace");
        assertFont(fonts, CJK, "EastAsiaFace");
    }

    @Test
    void smartArtTextUsesItsCsAndEastAsiaTypefaces() throws IOException {
        String step = "<dsp:sp modelId=\"{x}\"><dsp:nvSpPr><dsp:cNvPr id=\"0\" name=\"\"/><dsp:cNvSpPr/></dsp:nvSpPr>"
                + "<dsp:spPr><a:xfrm><a:off x=\"0\" y=\"0\"/><a:ext cx=\"1905000\" cy=\"1270000\"/></a:xfrm>"
                + "<a:prstGeom prst=\"roundRect\"><a:avLst/></a:prstGeom></dsp:spPr>"
                + "<dsp:txBody><a:bodyPr anchor=\"ctr\"/><a:lstStyle/><a:p><a:pPr algn=\"ctr\"/><a:r>"
                + "<a:rPr lang=\"en-US\" sz=\"2000\"><a:latin typeface=\"LatinOnly\"/>"
                + "<a:ea typeface=\"EastAsiaFace\"/><a:cs typeface=\"ComplexFace\"/>"
                + "<a:solidFill><a:srgbClr val=\"000000\"/></a:solidFill></a:rPr><a:t>" + THAI + " " + CJK
                + "</a:t></a:r></a:p></dsp:txBody></dsp:sp>";
        String drawing = "<dsp:drawing xmlns:dsp=\"http://schemas.microsoft.com/office/drawing/2008/diagram\""
                + " xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\"><dsp:spTree><dsp:nvGrpSpPr>"
                + "<dsp:cNvPr id=\"0\" name=\"\"/><dsp:cNvGrpSpPr/></dsp:nvGrpSpPr><dsp:grpSpPr/>" + step
                + "</dsp:spTree></dsp:drawing>";
        String data = "<dgm:dataModel xmlns:dgm=\"http://schemas.openxmlformats.org/drawingml/2006/diagram\""
                + " xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\"><dgm:ptLst/><dgm:extLst><a:ext"
                + " uri=\"http://schemas.microsoft.com/office/drawing/2008/diagram\"><dsp:dataModelExt"
                + " xmlns:dsp=\"http://schemas.microsoft.com/office/drawing/2008/diagram\" relId=\"rIdDsp\"/></a:ext>"
                + "</dgm:extLst></dgm:dataModel>";
        String graphic = "<w:p><w:r><w:drawing><wp:inline distT=\"0\" distB=\"0\" distL=\"0\" distR=\"0\">"
                + "<wp:extent cx=\"3810000\" cy=\"1270000\"/><wp:docPr id=\"5\" name=\"d\"/>"
                + "<a:graphic><a:graphicData uri=\"http://schemas.openxmlformats.org/drawingml/2006/diagram\">"
                + "<dgm:relIds xmlns:dgm=\"http://schemas.openxmlformats.org/drawingml/2006/diagram\" r:dm=\"rIdDm\"/>"
                + "</a:graphicData></a:graphic></wp:inline></w:drawing></w:r></w:p>";
        DocxDoc doc = new DocxDoc().body(graphic);
        doc.zip().put("word/diagrams/data1.xml", data);
        doc.zip().override("/word/diagrams/data1.xml",
                "application/vnd.openxmlformats-officedocument.drawingml.diagramData+xml");
        doc.zip().put("word/diagrams/drawing1.xml", drawing);
        doc.zip().override("/word/diagrams/drawing1.xml",
                "application/vnd.ms-office.drawingml.diagramDrawing+xml");
        doc.relationship("rIdDm", Fixtures.REL + "diagramData", "diagrams/data1.xml", false);
        doc.relationship("rIdDsp", "http://schemas.microsoft.com/office/2007/relationships/diagramDrawing",
                "diagrams/drawing1.xml", false);
        Map<Integer, String> fonts = fontsByCodePoint(convert("smartart", doc.bytes(), fontsDir()));
        assertFont(fonts, THAI, "ComplexFace");
        assertFont(fonts, CJK, "EastAsiaFace");
    }

    @Test
    void plainWarpedWordArtUsesTheCsFontForComplexScriptText() throws IOException {
        String body = "<w:p><w:r><w:drawing><wp:inline><wp:extent cx=\"5000000\" cy=\"2000000\"/>"
                + "<wp:docPr id=\"9\" name=\"t\"/>"
                + "<a:graphic xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\"><a:graphicData"
                + " uri=\"http://schemas.microsoft.com/office/word/2010/wordprocessingShape\">"
                + "<wps:wsp xmlns:wps=\"http://schemas.microsoft.com/office/word/2010/wordprocessingShape\">"
                + "<wps:spPr><a:xfrm><a:off x=\"0\" y=\"0\"/><a:ext cx=\"5000000\" cy=\"2000000\"/></a:xfrm></wps:spPr>"
                + "<wps:bodyPr><a:prstTxWarp prst=\"textPlain\"/></wps:bodyPr>"
                + "<wps:txbx><w:txbxContent><w:p><w:r><w:rPr>" + rFonts()
                + "<w:sz w:val=\"28\"/></w:rPr><w:t xml:space=\"preserve\">" + THAI
                + "</w:t></w:r></w:p></w:txbxContent></wps:txbx></wps:wsp>"
                + "</a:graphicData></a:graphic></wp:inline></w:drawing></w:r></w:p>";
        Map<Integer, String> fonts = fontsByCodePoint(convert("wordart", new DocxDoc().body(body).bytes(),
                fontsDir()));
        assertFont(fonts, THAI, "ComplexFace");
    }

    @Test
    void mathTextUsesTheCsFontForComplexScriptText() throws IOException {
        String body = "<w:p><m:oMath xmlns:m=\"http://schemas.openxmlformats.org/officeDocument/2006/math\">"
                + "<m:r><w:rPr>" + rFonts() + "<w:sz w:val=\"20\"/></w:rPr><m:t>" + THAI + "</m:t></m:r></m:oMath></w:p>";
        Map<Integer, String> fonts = fontsByCodePoint(convert("math", new DocxDoc().body(body).bytes(), fontsDir()));
        assertFont(fonts, THAI, "ComplexFace");
    }

    @Test
    void synthTrioCarriesTheNamedCsAndEastAsiaFontsThroughToThePdf() throws IOException {
        byte[] docx;
        try (InputStream in = getClass().getResourceAsStream("/synth/complexscript/input.docx")) {
            assertTrue(in != null, "synth input.docx is missing");
            docx = in.readAllBytes();
        }
        String document = Fixtures.edit(docx).text("word/document.xml");
        assertTrue(document.contains("w:cs=\"Thonburi\""), document);
        assertTrue(document.contains("w:eastAsia=\"Songti SC\""), document);
        assertTrue(document.contains("w:ascii=\"Courier New\""), document);

        Path pdf;
        try (InputStream in = getClass().getResourceAsStream("/synth/complexscript/output.pdf")) {
            assertTrue(in != null, "synth output.pdf is missing");
            pdf = dir.resolve("trio.pdf");
            Files.write(pdf, in.readAllBytes());
        }
        Map<Integer, String> fonts = fontsByCodePoint(pdf);
        assertFont(fonts, "Latin", "CourierNew");
        assertFont(fonts, THAI, "Thonburi");
        assertFont(fonts, ARABIC, "GeezaPro");
        assertFont(fonts, HEBREW, "TimesNewRoman");
        assertFont(fonts, DEVA, "Kohinoor");
        assertFont(fonts, CJK, "Songti");
        assertTrue(ink(pdf) > 400, "ink " + ink(pdf));
    }
}

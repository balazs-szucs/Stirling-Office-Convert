package stirling.software.officeconvert.topdf.html;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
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

import stirling.software.officeconvert.model.RunStyle;
import stirling.software.officeconvert.model.Scripts;
import stirling.software.officeconvert.topdf.OfficeToPdf;
import stirling.software.officeconvert.topdf.font.FontSet;
import stirling.software.officeconvert.topdf.testing.Fixtures;
import stirling.software.officeconvert.topdf.testing.TestFonts;

/** An HTML {@code lang} subtree names the CJK variant its shared Han glyphs are drawn with. */
class LangSubtreeTest {

    @TempDir
    Path dir;

    private static final String HAN = "中文人山川田";

    private static final int[] CPS = "中文人山川田繁體漢字简体語の日本語한국어"
            .codePoints().distinct().toArray();

    record Pos(int page, float x, float y, String text, String font) {}

    record Line(String text, List<Pos> positions) {
        /** The regional suffix of the font drawing each CJK glyph on this line, in reading order. */
        List<String> regions() {
            List<String> out = new ArrayList<>();
            for (Pos p : positions) {
                int cp = p.text().codePointAt(0);
                Character.UnicodeScript s = Character.UnicodeScript.of(cp);
                if (s == Character.UnicodeScript.HAN || s == Character.UnicodeScript.HIRAGANA
                        || s == Character.UnicodeScript.KATAKANA || s == Character.UnicodeScript.HANGUL) {
                    out.add(region(p.font()));
                }
            }
            return out;
        }

        String plain() {
            return text.replace(" ", "");
        }
    }

    private static String region(String font) {
        String name = font.substring(font.indexOf('+') + 1).replace(" ", "");
        for (String suffix : new String[] {"JP", "KR", "TC", "SC"}) {
            if (name.endsWith(suffix)) {
                return suffix;
            }
        }
        return name;
    }

    private static Path fonts;

    private Path fontsDir() throws IOException {
        if (fonts == null) {
            fonts = Files.createTempDirectory("lang-subtree-fonts");
            Files.write(fonts.resolve("latin.ttf"), TestFonts.renamed("Times New Roman"));
            for (String family : new String[] {"Noto Serif SC", "Noto Serif TC", "Noto Serif JP", "Noto Serif KR"}) {
                Files.write(fonts.resolve(family + ".ttf"), TestFonts.withGlyphs(family, 'A', CPS));
            }
            Files.write(fonts.resolve("cjk.ttf"), TestFonts.withGlyphs("Noto Sans CJK", 'A', CPS));
            for (String family : new String[] {"Noto Sans CJK SC", "Noto Sans CJK TC", "Noto Sans CJK JP",
                    "Noto Sans CJK KR"}) {
                Files.write(fonts.resolve(family + ".ttf"), TestFonts.withGlyphs(family, 'A', CPS));
            }
        }
        return fonts;
    }

    private OfficeToPdf.Options options() throws IOException {
        return OfficeToPdf.Options.defaults()
                .fonts(FontSet.builder().directory(fontsDir()).systemFonts(false).build())
                .timeout(Duration.ofMinutes(2));
    }

    private List<Line> lines(Path pdf) throws IOException {
        List<Pos> all = new ArrayList<>();
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            new PDFTextStripper() {
                @Override
                protected void writeString(String text, List<TextPosition> positions) {
                    for (TextPosition p : positions) {
                        all.add(new Pos(getCurrentPageNo(), p.getXDirAdj(), p.getYDirAdj(), p.getUnicode(),
                                p.getFont().getName()));
                    }
                }
            }.getText(doc);
        }
        all.sort(Comparator.comparingInt(Pos::page).thenComparing(p -> Math.round(p.y() / 3f))
                .thenComparing(Pos::x));
        List<Line> out = new ArrayList<>();
        for (Pos p : all) {
            if (!out.isEmpty()) {
                Line last = out.get(out.size() - 1);
                Pos head = last.positions().get(0);
                if (head.page() == p.page() && Math.abs(head.y() - p.y()) <= 3f) {
                    last.positions().add(p);
                    out.set(out.size() - 1, new Line(last.text() + p.text(), last.positions()));
                    continue;
                }
            }
            out.add(new Line(p.text(), new ArrayList<>(List.of(p))));
        }
        return out;
    }

    private Path convert(String name, byte[] content) throws IOException {
        Path in = Files.write(dir.resolve(name), content);
        Path out = dir.resolve(name + ".pdf");
        OfficeToPdf.convert(in, out, options());
        return out;
    }

    @Test
    void eastAsianLanguageTags() {
        assertEquals("zh-CN", Scripts.eastAsianLanguage("zh-Hans"));
        assertEquals("zh-CN", Scripts.eastAsianLanguage("zh-CN"));
        assertEquals("zh-CN", Scripts.eastAsianLanguage("zh"));
        assertEquals("zh-TW", Scripts.eastAsianLanguage("zh-Hant"));
        assertEquals("zh-TW", Scripts.eastAsianLanguage("zh-TW"));
        assertEquals("zh-TW", Scripts.eastAsianLanguage("zh-HK"));
        assertEquals("zh-TW", Scripts.eastAsianLanguage("yue-Hant-HK"));
        assertEquals("ja-JP", Scripts.eastAsianLanguage("ja"));
        assertEquals("ja-JP", Scripts.eastAsianLanguage("JA-jp"));
        assertEquals("ko-KR", Scripts.eastAsianLanguage("ko_KR"));
        assertNull(Scripts.eastAsianLanguage("en"));
        assertNull(Scripts.eastAsianLanguage("fr"));
        assertNull(Scripts.eastAsianLanguage(""));
        assertNull(Scripts.eastAsianLanguage(null));
    }

    @Test
    void runStyleKeepsItsLangThroughCopies() {
        RunStyle style = new RunStyle("Times New Roman", 12, false, false, false, false, 0, -1, 0, false)
                .withLang("ja-JP");
        assertEquals("ja-JP", style.withFont("Arial").lang());
        assertEquals("ja-JP", style.withSize(9).lang());
        assertEquals("ja-JP", style.withMath("x").lang());
        assertEquals("ja-JP", style.withLang("ja-JP").lang());
        assertNull(style.withLang(null).lang());
    }

    @Test
    void trioLangSubtreesPickTheNamedCjkVariant() throws Exception {
        byte[] html;
        try (InputStream in = getClass().getResourceAsStream("/synth/lang-subtree/input.html")) {
            html = in.readAllBytes();
        }
        List<Line> lines = lines(convert("trio.html", html)).stream()
                .filter(line -> !line.plain().isBlank()).toList();
        List<String> expectedText;
        try (InputStream in = getClass().getResourceAsStream("/synth/lang-subtree/output.txt")) {
            expectedText = new String(in.readAllBytes(), StandardCharsets.UTF_8).lines()
                    .filter(l -> !l.isBlank()).toList();
        }
        assertEquals(expectedText.size(), lines.size(), () -> lines.toString());
        for (int i = 0; i < lines.size(); i++) {
            assertEquals(expectedText.get(i), lines.get(i).plain(), "line " + i);
        }
        // nolang, hans, hant, ja, ko, trad, simp, kana, hangul, fr, nest (see synth README)
        List<List<String>> expected = List.of(
                List.of("SC", "SC", "SC", "SC", "SC", "SC"),
                List.of("SC", "SC", "SC", "SC", "SC", "SC"),
                List.of("TC", "TC", "TC", "TC", "TC", "TC"),
                List.of("JP", "JP", "JP", "JP", "JP", "JP"),
                List.of("KR", "KR", "KR", "KR", "KR", "KR"),
                List.of("TC", "TC", "TC", "TC", "TC", "TC"),
                List.of("SC", "SC", "SC", "SC", "SC", "SC"),
                List.of("JP", "JP", "JP", "JP", "JP", "JP"),
                List.of("KR", "KR", "KR", "KR", "KR"),
                List.of("SC", "SC", "SC", "SC", "SC", "SC"),
                List.of("JP", "JP", "TC", "TC", "JP", "JP"));
        for (int i = 0; i < expected.size(); i++) {
            Line line = lines.get(i);
            assertEquals(expected.get(i), line.regions(), "line " + i + " " + line.plain());
        }
    }

    @Test
    void documentLangIsInheritedAndASubtreeOverridesIt() throws Exception {
        String html = "<!DOCTYPE html><html lang=\"ja\"><head><meta charset=\"utf-8\"></head><body>"
                + "<p>docja:" + HAN + "</p>"
                + "<p><span lang=\"zh-Hans\">dochans:中文</span>中文</p>"
                + "</body></html>";
        List<Line> lines = lines(convert("doc.html", html.getBytes(StandardCharsets.UTF_8))).stream()
                .filter(line -> !line.plain().isBlank()).toList();
        assertEquals(2, lines.size(), () -> lines.toString());
        assertEquals(List.of("JP", "JP", "JP", "JP", "JP", "JP"), lines.get(0).regions());
        assertEquals(List.of("SC", "SC", "JP", "JP"), lines.get(1).regions());
    }

    @Test
    void docxRunsCarryTheSubtreeLanguageAndEastAsiaFont() throws Exception {
        Path in = Files.writeString(dir.resolve("runs.html"),
                new String(getClass().getResourceAsStream("/synth/lang-subtree/input.html").readAllBytes(),
                        StandardCharsets.UTF_8), StandardCharsets.UTF_8);
        ByteArrayOutputStream docx = new ByteArrayOutputStream();
        HtmlDocument.write(in, docx);
        String xml = "";
        try (ZipInputStream z = new ZipInputStream(new ByteArrayInputStream(docx.toByteArray()))) {
            for (ZipEntry e; (e = z.getNextEntry()) != null;) {
                if (e.getName().equals("word/document.xml")) {
                    xml = new String(z.readAllBytes(), StandardCharsets.UTF_8);
                }
            }
        }
        assertRun(xml, "nolang:", "SimSun", "zh-CN");
        assertRun(xml, "hans:", "SimSun", "zh-CN");
        assertRun(xml, "hant:", "PMingLiU", "zh-TW");
        assertRun(xml, "ja:", "MS Mincho", "ja-JP");
        assertRun(xml, "ko:", "Batang", "ko-KR");
        assertRun(xml, "trad:", "PMingLiU", "zh-TW");
    }

    private static void assertRun(String xml, String label, String eastAsianFont, String lang) {
        int at = xml.indexOf(label);
        assertTrue(at >= 0, label + " run missing");
        int from = xml.lastIndexOf("<w:r>", at);
        String run = xml.substring(from, xml.indexOf("</w:r>", at));
        assertTrue(run.contains("w:eastAsia=\"" + eastAsianFont + "\""), label + ": " + run);
        assertTrue(run.contains("<w:lang w:eastAsia=\"" + lang + "\"/>"), label + ": " + run);
    }

    @Test
    void aUnifiedCjkEastAsiaFontTakesTheRunsLanguageVariant() throws Exception {
        String ns = "xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"";
        String run = "<w:r><w:rPr><w:rFonts w:ascii=\"Times New Roman\" w:hAnsi=\"Times New Roman\""
                + " w:eastAsia=\"Noto Sans CJK\" w:cs=\"Times New Roman\"/>%s</w:rPr>"
                + "<w:t xml:space=\"preserve\">中文人</w:t></w:r>";
        String body = "<w:p>" + run.formatted("<w:lang w:eastAsia=\"ja-JP\"/>") + "</w:p>"
                + "<w:p>" + run.formatted("<w:lang w:eastAsia=\"zh-TW\"/>") + "</w:p>"
                + "<w:p>" + run.formatted("") + "</w:p>";
        Fixtures.Zip zip = Fixtures.edit(Fixtures.docx("placeholder"));
        zip.put("word/document.xml", "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<w:document " + ns + "><w:body>" + body
                + "<w:sectPr><w:pgSz w:w=\"12240\" w:h=\"15840\"/></w:sectPr></w:body></w:document>");
        Path in = Fixtures.write(dir, "unified.docx", zip.bytes());
        Path out = dir.resolve("unified.pdf");
        OfficeToPdf.convert(in, out, options());
        List<Line> lines = lines(out).stream().filter(line -> !line.plain().isBlank()).toList();
        assertEquals(3, lines.size(), () -> lines.toString());
        assertEquals(List.of("JP", "JP", "JP"), lines.get(0).regions());
        assertEquals(List.of("TC", "TC", "TC"), lines.get(1).regions());
        assertEquals(List.of("NotoSansCJK", "NotoSansCJK", "NotoSansCJK"), lines.get(2).regions());
    }
}

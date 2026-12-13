package stirling.software.officeconvert.topdf.docx;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.topdf.OfficeToPdf;

/**
 * Justified lines expand between ideographs and at word spaces, not inside Latin words, digits
 * or Hangul syllables: Chrome's {@code text-justify: inter-ideograph} / {@code auto} behaviour
 * probed for. Deltas are justified-minus-left pitches of the first visual line, measured
 * on a narrow measure so the per-gap share of the slack is well above measurement noise.
 */
class DocxCjkJustifyTest {

    private static final String FONT = "Liberation Sans";

    private static final String STYLES = "<w:docDefaults><w:rPrDefault><w:rPr><w:rFonts w:ascii=\"" + FONT
            + "\" w:hAnsi=\"" + FONT + "\"/><w:sz w:val=\"20\"/></w:rPr></w:rPrDefault><w:pPrDefault><w:pPr>"
            + "<w:spacing w:after=\"0\" w:line=\"240\" w:lineRule=\"auto\"/></w:pPr></w:pPrDefault></w:docDefaults>";

    private static final String NARROW = "<w:sectPr><w:pgSz w:w=\"12240\" w:h=\"15840\"/><w:pgMar w:top=\"1440\""
            + " w:right=\"3960\" w:bottom=\"1440\" w:left=\"3960\" w:header=\"720\" w:footer=\"720\" w:gutter=\"0\"/>"
            + "</w:sectPr>";

    @TempDir
    Path dir;

    private static String para(String jc, String text) {
        return "<w:p><w:pPr><w:jc w:val=\"" + jc + "\"/></w:pPr><w:r><w:rPr><w:rFonts w:eastAsia=\"SimSun\"/>"
                + "<w:lang w:eastAsia=\"zh-CN\"/></w:rPr><w:t xml:space=\"preserve\">" + text + "</w:t></w:r></w:p>";
    }

    private record Ch(String text, float x, float y, int page) {}

    private List<List<Ch>> lines(Path pdf) throws IOException {
        List<Ch> all = new ArrayList<>();
        try (PDDocument d = Loader.loadPDF(Files.readAllBytes(pdf))) {
            PDFTextStripper s = new PDFTextStripper() {
                @Override
                protected void writeString(String text, List<TextPosition> positions) {
                    for (TextPosition p : positions) {
                        all.add(new Ch(p.getUnicode(), p.getXDirAdj(), p.getYDirAdj(), getCurrentPageNo()));
                    }
                }
            };
            s.setSortByPosition(true);
            s.getText(d);
        }
        List<List<Ch>> out = new ArrayList<>();
        for (Ch c : all) {
            List<Ch> line = null;
            for (List<Ch> l : out) {
                if (!l.isEmpty() && l.get(0).page() == c.page() && Math.abs(l.get(0).y() - c.y()) < 2) {
                    line = l;
                    break;
                }
            }
            if (line == null) {
                line = new ArrayList<>();
                out.add(line);
            }
            line.add(c);
        }
        out.forEach(l -> l.sort(Comparator.comparingDouble(Ch::x)));
        out.removeIf(List::isEmpty);
        return out;
    }

    private static String kind(Ch c) {
        int cp = c.text().codePointAt(0);
        if (cp == ' ') return "SP";
        if (cp >= 0x4E00 && cp <= 0x9FFF) return "Han";
        if (cp >= 0x3000 && cp <= 0x303F || cp >= 0xFF00 && cp <= 0xFF60) return "FW";
        if (cp >= 0x3040 && cp <= 0x30FF) return "Kana";
        if (cp >= 0xAC00 && cp <= 0xD7AF) return "Hangul";
        if (cp >= '0' && cp <= '9') return "Digit";
        if (Character.isLetter(cp)) return "Latin";
        return "Other";
    }

    /** Mean pitch (next.x - cur.x) per adjacent kind pair on one visual line. */
    private static Map<String, Float> pitches(List<Ch> line) {
        Map<String, List<Float>> m = new TreeMap<>();
        for (int i = 0; i + 1 < line.size(); i++) {
            String k = kind(line.get(i)) + "-" + kind(line.get(i + 1));
            m.computeIfAbsent(k, x -> new ArrayList<>()).add(line.get(i + 1).x() - line.get(i).x());
        }
        Map<String, Float> out = new TreeMap<>();
        m.forEach((k, v) -> out.put(k, (float) v.stream().mapToDouble(Float::doubleValue).average().orElse(0)));
        return out;
    }

    private Map<String, Float> firstLinePitches(String name, String jc, String text) throws IOException {
        DocxDoc.Rendered r = DocxDoc.render(dir, name,
                new DocxDoc().styles(STYLES).body(para(jc, text)).section(NARROW).bytes());
        return pitches(lines(r.pdf()).get(0));
    }

    /** Justified pitch minus the left-aligned natural pitch, per pair kind. */
    private Map<String, Float> expansion(String label, String text) throws IOException {
        Map<String, Float> both = firstLinePitches(label + "-both", "both", text);
        Map<String, Float> left = firstLinePitches(label + "-left", "left", text);
        Map<String, Float> out = new TreeMap<>();
        both.forEach((k, v) -> {
            if (left.containsKey(k)) {
                out.put(k, v - left.get(k));
            }
        });
        return out;
    }

    private static float delta(Map<String, Float> m, String k) {
        return m.getOrDefault(k, 0f);
    }

    @Test
    void spacedHanExpandsBetweenIdeographsNotOnlyAtSpaces() throws IOException {
        Map<String, Float> d = expansion("hansp", "中文 文本 示例 ".repeat(10));
        assertTrue(delta(d, "Han-Han") > 0.03f, "Han-Han expands: " + d);
        assertTrue(Math.abs(delta(d, "Han-SP") - delta(d, "Han-Han")) < 0.06f, "Han-SP matches: " + d);
        assertTrue(Math.abs(delta(d, "SP-Han") - delta(d, "Han-Han")) < 0.06f, "SP-Han matches: " + d);
    }

    @Test
    void pureHanAndJapaneseExpandBetweenIdeographs() throws IOException {
        Map<String, Float> han = expansion("han", "中文文本示例".repeat(15));
        assertTrue(delta(han, "Han-Han") > 0.03f, "pure Han expands: " + han);
        Map<String, Float> ja = expansion("ja", "東京は日本の首都ですコンピュータは便利です".repeat(4));
        float kana = Math.abs(delta(ja, "Kana-Kana")) > 0 || ja.containsKey("Kana-Kana")
                ? delta(ja, "Kana-Kana") : delta(ja, "Han-Kana");
        assertTrue(kana > 0.03f, "kana gaps expand: " + ja);
        assertTrue(delta(ja, "Han-Han") > 0.03f, "kanji gaps expand: " + ja);
    }

    @Test
    void mixedLatinAndHanExpandsIdeographGapsAndSpacesButNotLatinLetters() throws IOException {
        Map<String, Float> d = expansion("mix",
                "hello world 这是一个测试文本用于检查对齐方式的效果如何 ".repeat(4));
        assertTrue(delta(d, "Han-Han") > 0.03f, "Han-Han expands: " + d);
        assertTrue(Math.abs(delta(d, "Latin-Latin")) < 0.04f, "Latin letters stay natural: " + d);
        assertTrue(Math.abs(delta(d, "Latin-SP")) < 0.04f, "gap after a Latin letter stays natural: " + d);
        assertTrue(delta(d, "SP-Han") > 0.03f, "gap after a space expands: " + d);
        assertTrue(Math.abs(delta(d, "SP-Han") - delta(d, "Han-Han")) < 0.06f, "uniform per point: " + d);
    }

    @Test
    void latinWordGluedToHanExpandsOnlyIdeographGaps() throws IOException {
        Map<String, Float> d = expansion("glued",
                "abcdefghij这是一个测试文本用于检查对齐方式的效果如何这是一个测试文本".repeat(3));
        assertTrue(delta(d, "Han-Han") > 0.03f, "Han gaps expand: " + d);
        assertTrue(Math.abs(delta(d, "Latin-Latin")) < delta(d, "Han-Han") * 0.4f,
                "Latin letters stay natural: " + d);
        assertTrue(Math.abs(delta(d, "Latin-Han")) < delta(d, "Han-Han") * 0.4f,
                "gap after a Latin letter stays natural: " + d);
    }

    @Test
    void digitsBeforeHanSqueezeOnlyIdeographGaps() throws IOException {
        Map<String, Float> d = expansion("digits", "2026年中文文本示例".repeat(14));
        assertTrue(delta(d, "Han-Han") < -0.03f, "Han gaps squeeze to fit: " + d);
        assertTrue(Math.abs(delta(d, "Digit-Digit")) < Math.abs(delta(d, "Han-Han")) * 0.4f,
                "digit gaps are not squeezed: " + d);
        assertTrue(Math.abs(delta(d, "Digit-Han")) < Math.abs(delta(d, "Han-Han")) * 0.4f,
                "gap after a digit is not squeezed: " + d);
    }

    @Test
    void koreanJustifiesAtSpacesNotBetweenSyllables() throws IOException {
        Map<String, Float> spaced = expansion("ko", "한국어 텍스트 정렬 테스트 문장입니다 ".repeat(6));
        assertTrue(Math.abs(delta(spaced, "Hangul-Hangul")) < 0.04f, "syllables stay natural: " + spaced);
        assertTrue(delta(spaced, "SP-Hangul") > 0.03f, "spaces expand: " + spaced);
        Map<String, Float> unspaced = expansion("ko2", "한국어텍스트정렬테스트문장입니다".repeat(4));
        assertTrue(Math.abs(delta(unspaced, "Hangul-Hangul")) < 0.04f,
                "unspaced syllables stay natural: " + unspaced);
    }

    @Test
    void latinStaysInterWordAndDistributeStaysInterCharacter() throws IOException {
        String latin = "the quick brown fox jumps over the lazy dog and runs far away today now then ".repeat(3);
        Map<String, Float> d = expansion("latin", latin);
        assertTrue(Math.abs(delta(d, "Latin-Latin")) < 0.04f, "Latin letters stay natural: " + d);
        assertTrue(delta(d, "SP-Latin") > 0.03f, "spaces expand: " + d);
        Map<String, Float> dist = firstLinePitches("latindist", "distribute", latin);
        Map<String, Float> distLeft = firstLinePitches("latindistleft", "left", latin);
        assertTrue(dist.getOrDefault("Latin-Latin", 0f) - distLeft.getOrDefault("Latin-Latin", 0f) > 0.03f,
                "distribute expands between Latin letters");
    }

    @Test
    void synthTrioJustifiesCjkByIdeographs() throws IOException {
        Path in = dir.resolve("cjk-justify.docx");
        try (InputStream s = getClass().getResourceAsStream("/synth/cjk-justify/input.docx")) {
            assertTrue(s != null, "synth/cjk-justify/input.docx missing");
            Files.copy(s, in);
        }
        Path out = dir.resolve("cjk-justify.pdf");
        OfficeToPdf.convert(in, out, OfficeToPdf.Options.defaults());
        List<List<Ch>> ls = lines(out);
        String joined = ls.stream().map(l -> l.stream().map(Ch::text).reduce("", String::concat))
                .reduce("", (a, b) -> a + "\n" + b);
        assertTrue(joined.contains("中文文本示例"), joined);
        assertTrue(joined.contains("hello world"), joined);
        assertTrue(joined.contains("2026年"), joined);
        assertTrue(joined.contains("한국어 텍스트"), joined);
        // Trio paragraphs 1-2 are the same Han text justified and left: the justified twin's
        // Han pitches are wider; paragraph 3 carries spaces between Han phrases and its
        // Han pitches likewise beat the left twin's.
        List<Map<String, Float>> hanLines = new ArrayList<>();
        for (List<Ch> l : ls) {
            String t = l.stream().map(Ch::text).reduce("", String::concat);
            if (t.startsWith("中文文本示例") && pitches(l).containsKey("Han-Han")) {
                hanLines.add(pitches(l));
            }
        }
        assertTrue(hanLines.size() >= 2, "justified and left Han lines found: " + hanLines.size());
        float widest = (float) hanLines.stream().mapToDouble(m -> m.get("Han-Han")).max().orElse(0);
        float narrowest = (float) hanLines.stream().mapToDouble(m -> m.get("Han-Han")).min().orElse(0);
        assertTrue(widest > narrowest + 0.03f,
                "justified Han expands vs left twin: " + hanLines);
    }
}

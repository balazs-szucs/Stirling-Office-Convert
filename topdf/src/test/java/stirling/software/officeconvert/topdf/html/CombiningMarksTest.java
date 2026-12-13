package stirling.software.officeconvert.topdf.html;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.topdf.OfficeToPdf;
import stirling.software.officeconvert.topdf.font.FontFace;
import stirling.software.officeconvert.topdf.font.FontLibrary;

class CombiningMarksTest {

    @TempDir
    Path dir;

    private static final String THAI = "กํา กั๋ กิ๊ก กู๋ ก่ ที่ คือ กำกับ ภาษาไทย";

    private static final String TAMIL = "க கா கி கீ கு கூ கெ கே கை கொ கோ கௌ க் க்ஷீ க்ஷு தமிழ் வணக்கம்";

    private record Converted(String text, List<TextPosition> positions) {}

    private Converted convert(String name, byte[] html) throws Exception {
        assumeThaiAndTamil();
        Path in = Files.write(dir.resolve(name), html);
        Path out = dir.resolve(name + ".pdf");
        OfficeToPdf.convert(in, out, OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        List<TextPosition> pos = new ArrayList<>();
        String text;
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            PDFTextStripper stripper = new PDFTextStripper() {
                @Override
                protected void processTextPosition(TextPosition p) {
                    pos.add(p);
                    super.processTextPosition(p);
                }
            };
            text = stripper.getText(doc);
        }
        return new Converted(text, pos);
    }

    private static void assumeThaiAndTamil() {
        FontLibrary fonts = FontLibrary.system();
        FontFace thai = fonts.fallback(0x0E01, false, false);
        assumeTrue(thai != null && thai.covers(0x0E34) && thai.covers(0x0E4A), "no Thai font here");
        FontFace tamil = fonts.fallback(0x0B95, false, false);
        assumeTrue(tamil != null && tamil.covers(0x0BC0) && tamil.covers(0x0BCD), "no Tamil font here");
    }

    @Test
    void synthFixtureKeepsEveryMarkWithItsLetter() throws Exception {
        byte[] html;
        try (InputStream in = CombiningMarksTest.class.getResourceAsStream("/synth/combining-marks/input.html")) {
            assertTrue(in != null, "synth/combining-marks/input.html is missing");
            html = in.readAllBytes();
        }
        Converted pdf = convert("combining-marks.html", html);
        // Compatibility-normalised on both sides: extraction may spell SARA AM (U+0E33) as its
        // decomposed pair, which is the same text under NFKD
        String flat = java.text.Normalizer.normalize(pdf.text(), java.text.Normalizer.Form.NFKD)
                .replaceAll("\\s+", "");
        assertTrue(flat.contains(java.text.Normalizer.normalize(THAI, java.text.Normalizer.Form.NFKD)
                .replace(" ", "")), pdf.text());
        assertTrue(flat.contains(java.text.Normalizer.normalize(TAMIL, java.text.Normalizer.Form.NFKD)
                .replace(" ", "")), pdf.text());
        for (String line : pdf.text().lines().toList()) {
            String s = line.stripLeading();
            if (!s.isEmpty()) {
                int type = Character.getType(s.codePointAt(0));
                assertTrue(type != Character.NON_SPACING_MARK && type != Character.ENCLOSING_MARK
                        && type != Character.COMBINING_SPACING_MARK, "a line starts with a mark: " + line);
            }
        }
    }

    // A specified line-height wins over the room stacked marks would like: the two tight
    // paragraphs sit one em apart (20px = 15pt), with no growth and no extra gap.
    @Test
    void aSpecifiedLineHeightIsNotGrownByStackedMarks() throws Exception {
        String html = "<style>@page{size:A4;margin:48pt}body{font-size:20px;margin:0}"
                + "p{margin:0;line-height:1}</style>"
                + "<p lang=\"th\">กิ๊ก กู๋ ที่</p><p lang=\"th\">กิ๊ก กู๋ ที่</p>";
        Converted pdf = convert("tight-thai.html", html.getBytes(StandardCharsets.UTF_8));
        List<Float> ys = new ArrayList<>();
        for (TextPosition p : pdf.positions()) {
            if (p.getUnicode().contains("ก")) {
                ys.add(p.getYDirAdj());
            }
        }
        assertTrue(ys.size() >= 2, ys.toString());
        float first = (float) ys.stream().mapToDouble(Float::doubleValue).min().orElseThrow();
        float second = (float) ys.stream().mapToDouble(Float::doubleValue).filter(y -> y > first + 5)
                .min().orElseThrow();
        assertEquals(15, second - first, 1.5, "one em at 20px, marks notwithstanding");
    }
}

package stirling.software.officeconvert.topdf.html;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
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

class FontVariationTest {

    @TempDir
    Path dir;

    private static byte[] synthVar() throws IOException {
        try (InputStream in = FontVariationTest.class.getResourceAsStream("/synth/font-variation/SynthVar.ttf")) {
            assertNotNull(in);
            return in.readAllBytes();
        }
    }

    private static FontFace synthFace() throws IOException {
        FontLibrary fonts = FontLibrary.of(List.of()).withFonts(List.of(synthVar()));
        FontFace face = fonts.exact("SynthVar", false, false);
        assertNotNull(face, "SynthVar must resolve");
        assertTrue(face.variableFont(), "SynthVar must parse as a variable font");
        return face;
    }

    private static FontFace varied(FontFace face, String settings) {
        return face.withVariation(FontFace.parseVariationSettings(settings));
    }

    // Advances below are what fontTools' instancer produces for SynthVar (see synth README).

    @Test
    void synthVarAxesComeFromFvarAndAdvancesFollowHvar() throws IOException {
        FontFace face = synthFace();
        assertEquals(List.of("wght", "wdth", "opsz"), face.variationAxisTags());
        assertEquals(900, face.advance('M'));
        assertEquals(280, face.advance('i'));
        assertEquals(450, varied(face, "\"wdth\" 50").advance('M'));
        assertEquals(140, varied(face, "\"wdth\" 50").advance('i'));
        assertEquals(1350, varied(face, "wdth 150").advance('M'));
        assertEquals(954, varied(face, "wght 900").advance('M'));
        assertEquals(868, varied(face, "wght 100").advance('M'));
        assertEquals(270, varied(face, "wght 100").advance('i'));
        assertEquals(936, varied(face, "opsz 12").advance('M'));
        assertEquals(882, varied(face, "opsz 48").advance('M'));
        assertEquals(504, varied(face, "wght 900, wdth 50").advance('M'));
        // values clamp to the axis range, and to the defaults between axes
        assertEquals(450, varied(face, "wdth 10").advance('M'));
        assertEquals(900, varied(face, "wght 400, wdth 100, opsz 24").advance('M'));
    }

    @Test
    void aStaticFontIgnoresVariationSettings() throws IOException {
        byte[] ttf;
        try (InputStream in = FontLibrary.class.getResourceAsStream(
                "/org/apache/pdfbox/resources/ttf/LiberationSans-Regular.ttf")) {
            assertNotNull(in);
            ttf = in.readAllBytes();
        }
        FontLibrary fonts = FontLibrary.of(List.of()).withFonts(List.of(ttf));
        FontFace face = fonts.exact("Liberation Sans", false, false);
        assertNotNull(face);
        assertEquals(face.advance('M'), varied(face, "wght 900, wdth 50").advance('M'));
    }

    @Test
    void lookParsesVariationSettingsWeightAndStretch() {
        Look root = new Look();
        Look child = root.child(java.util.Map.of("font-variation-settings", "\"wdth\" 50, \"wght\" 700"), 400, true);
        assertEquals("wght 700, wdth 50", child.run().variation());
        // font-weight and font-stretch set their axes, in the order they are inherited
        Look weighted = root.child(java.util.Map.of("font-weight", "300", "font-stretch", "condensed"), 400, true);
        assertEquals("wght 300, wdth 75", weighted.run().variation());
        assertEquals(false, weighted.bold);
        // normal clears inherited settings; a later font-variation-settings wins over font-weight
        Look reset = child.child(java.util.Map.of("font-variation-settings", "normal"), 400, true);
        assertEquals(null, reset.run().variation());
        Look overridden = root.child(java.util.Map.of("font-weight", "900",
                "font-variation-settings", "\"wght\" 100"), 400, true);
        assertEquals("wght 100", overridden.run().variation());
        assertEquals(true, overridden.bold);
    }

    private record Word(String text, float left, float top, float end) {}

    private List<Word> words(Path pdf) throws IOException {
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            List<Word> words = new ArrayList<>();
            PDFTextStripper stripper = new PDFTextStripper() {
                @Override
                protected void writeString(String text, List<TextPosition> positions) throws IOException {
                    List<TextPosition> run = new ArrayList<>();
                    for (TextPosition p : positions) {
                        boolean apart = !run.isEmpty() && Math.abs(run.getLast().getXDirAdj()
                                + run.getLast().getWidthDirAdj() - p.getXDirAdj()) > 2;
                        if (p.getUnicode().isBlank() || apart) {
                            add(run);
                            run.clear();
                        }
                        if (!p.getUnicode().isBlank()) {
                            run.add(p);
                        }
                    }
                    add(run);
                    super.writeString(text, positions);
                }

                private void add(List<TextPosition> run) {
                    if (run.isEmpty()) {
                        return;
                    }
                    StringBuilder sb = new StringBuilder();
                    run.forEach(p -> sb.append(p.getUnicode()));
                    String text = sb.toString();
                    float end = run.getFirst().getXDirAdj();
                    if (text.endsWith("END") && text.length() > 3) {
                        end = run.get(text.length() - 3).getXDirAdj();
                    }
                    words.add(new Word(text, run.getFirst().getXDirAdj(),
                            run.getFirst().getYDirAdj(), end));
                }
            };
            stripper.getText(doc);
            return words;
        }
    }

    // (row label, sample width in points at 15pt) for the trio page, in page order
    private static final float[][] ROWS = {{70.80f}, {35.40f}, {106.20f}, {75.06f}, {68.28f}, {73.62f}, {75.06f},
            {35.40f}, {81.00f}};

    private void assertVariationWidths(Path pdf) throws IOException {
        List<Word> words = words(pdf);
        // one sample per line: from its first M to the E of the END that follows it on the same line
        java.util.Map<Float, float[]> lines = new java.util.TreeMap<>();
        for (Word w : words) {
            if (w.text().startsWith("MMMM")) {
                lines.computeIfAbsent((float) Math.round(w.top()), k -> new float[] {Float.MAX_VALUE, Float.NaN});
                float[] line = lines.get((float) Math.round(w.top()));
                line[0] = Math.min(line[0], w.left());
                if (w.text().endsWith("END")) {
                    line[1] = w.end();
                }
            } else if (w.text().equals("END")) {
                lines.computeIfAbsent((float) Math.round(w.top()), k -> new float[] {Float.MAX_VALUE, Float.NaN});
                lines.get((float) Math.round(w.top()))[1] = w.left();
            }
        }
        assertEquals(ROWS.length, lines.size(), words.toString());
        int i = 0;
        for (float[] line : lines.values()) {
            assertEquals(ROWS[i][0], line[1] - line[0], 1.5f, "row " + i + " " + words);
            i++;
        }
    }

    @Test
    void variationSettingsSetTheWidthsOfHtmlText() throws IOException {
        String uri = "data:font/ttf;base64," + Base64.getEncoder().encodeToString(synthVar());
        String html = "<!doctype html><html><head><style>"
                + "@font-face{font-family:'SynthVar';src:url(" + uri + ") format('truetype');font-weight:100 900}"
                + "body{margin:0;font-family:'SynthVar';font-size:20px}p{margin:0 0 10px}"
                + ".narrow{font-variation-settings:\"wdth\" 50}.wide{font-variation-settings:\"wdth\" 150}"
                + ".heavy{font-variation-settings:\"wght\" 900}.light{font-variation-settings:\"wght\" 100}"
                + ".smallopsz{font-variation-settings:\"opsz\" 12}.numeric{font-weight:900}"
                + ".stretched{font-stretch:50%}.reset{font-variation-settings:normal}"
                + "</style></head><body>"
                + "<p>Default <span>MMMMiiii</span>END</p>"
                + "<p>Narrow <span class=\"narrow\">MMMMiiii</span>END</p>"
                + "<p>Wide <span class=\"wide\">MMMMiiii</span>END</p>"
                + "<p>Heavy <span class=\"heavy\">MMMMiiii</span>END</p>"
                + "<p>Light <span class=\"light\">MMMMiiii</span>END</p>"
                + "<p>SmallOpsz <span class=\"smallopsz\">MMMMiiii</span>END</p>"
                + "<p>Numeric900 <span class=\"numeric\">MMMMiiii</span>END</p>"
                + "<p>Stretch50 <span class=\"stretched\">MMMMiiii</span>END</p>"
                + "<p>Reset <span class=\"narrow\">MMMM<span class=\"reset\">MMMM</span></span>END</p>"
                + "</body></html>";
        Path in = Files.writeString(dir.resolve("variation.html"), html, StandardCharsets.UTF_8);
        Path out = dir.resolve("variation.pdf");
        OfficeToPdf.convert(in, out, OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        assertVariationWidths(out);
    }

    @Test
    void synthFontVariationTrioKeepsItsWidths() throws Exception {
        Path in = Path.of(getClass().getResource("/synth/font-variation/input.html").toURI());
        assertTrue(Files.exists(Path.of(getClass().getResource("/synth/font-variation/README.txt").toURI())));
        assertTrue(Files.exists(Path.of(getClass().getResource("/synth/font-variation/output.pdf").toURI())));
        Path out = dir.resolve("trio.pdf");
        OfficeToPdf.convert(in, out, OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        assertVariationWidths(out);
    }
}

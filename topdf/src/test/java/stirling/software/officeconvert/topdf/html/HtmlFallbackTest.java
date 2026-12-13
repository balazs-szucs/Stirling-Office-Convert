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
import stirling.software.officeconvert.topdf.font.FontSet;
import stirling.software.officeconvert.topdf.testing.TestFonts;

// An HTML text run whose font lacks a character is split at that character across the element's CSS
// font stack: covered parts keep the stack's first family that has them, in stack order, never a
// missing glyph alone, and layout measures those parts in the face that draws them. The fonts are
// synthetic (renamed copies of the bundled Liberation Sans), so the primary lacks the test characters
// on every host; see synth/html-fallback/README.txt.
class HtmlFallbackTest {

    private static final String PRIMARY = "Coverage Primary";

    private static final String FALLBACK = "Coverage Fallback";

    private static final String STACK = "font-family:'Coverage Primary','Coverage Fallback',sans-serif";

    @TempDir
    Path dir;

    private Path fontDir(boolean withFallback, boolean withWrong) throws IOException {
        Path fontDir = Files.createDirectories(dir.resolve("fonts" + System.nanoTime()));
        Files.writeString(fontDir.resolve("names.txt"), "");
        if (withWrong) {
            // Sorted first in the folder, so a library-wide search finds this before the stack's family
            Files.write(fontDir.resolve("Aardvark.ttf"), TestFonts.withGlyphs("Wrong Fallback", 'A', 0x2603));
        }
        Files.write(fontDir.resolve("Primary.ttf"), TestFonts.renamed(PRIMARY));
        if (withFallback) {
            Files.write(fontDir.resolve("Fallback.ttf"), TestFonts.withGlyphs(FALLBACK, 'A',
                    0x2603, 0x2713, 0x4E2D, 0x3042, 0x20D0));
        }
        return fontDir;
    }

    private OfficeToPdf.Options options(Path fontDir) {
        return OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2))
                .fonts(FontSet.builder().directory(fontDir).systemFonts(false).build());
    }

    private record Out(byte[] pdf, List<String> warnings) {}

    private Out render(String name, String html, Path fontDir) throws Exception {
        Path in = Files.writeString(dir.resolve(name), html, StandardCharsets.UTF_8);
        Path out = dir.resolve(name + ".pdf");
        OfficeToPdf.Result r = OfficeToPdf.convert(in, out, options(fontDir));
        return new Out(Files.readAllBytes(out), r.warnings());
    }

    private static List<TextPosition> positions(byte[] pdf) throws IOException {
        List<TextPosition> all = new java.util.ArrayList<>();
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

    @Test
    void bodyRunFallsBackAcrossTheCssStackInStackOrder() throws Exception {
        String sample = "A\u2603B\u2713\u4E2D\u3042C";
        Out out = render("mixed.html", "<html><body style=\"" + STACK + ";font-size:24px\"><p>" + sample
                + "</p></body></html>", fontDir(true, true));
        List<TextPosition> pos = positions(out.pdf());
        assertEquals(sample, text(out.pdf()).replaceAll("\\s+", ""));
        assertFont(pos, 'A', "CoveragePrimary");
        assertFont(pos, 'B', "CoveragePrimary");
        assertFont(pos, 'C', "CoveragePrimary");
        // The stack's family, not the Wrong Fallback a library-wide search sorts first
        assertFont(pos, 0x2603, "CoverageFallback");
        assertFont(pos, 0x2713, "CoverageFallback");
        assertFont(pos, 0x4E2D, "CoverageFallback");
        assertFont(pos, 0x3042, "CoverageFallback");
        assertTrue(out.warnings().stream().noneMatch(w -> w.contains("boxes")), out.warnings().toString());
    }

    @Test
    void bodyCombiningMarkFallsBack() throws Exception {
        Out out = render("mark.html", "<html><body style=\"" + STACK + ";font-size:24px\">"
                + "<p>a\u20D0b</p></body></html>", fontDir(true, false));
        List<TextPosition> pos = positions(out.pdf());
        assertEquals("a\u20D0b", text(out.pdf()).replaceAll("\\s+", ""));
        assertFont(pos, 'a', "CoveragePrimary");
        assertFont(pos, 'b', "CoveragePrimary");
        assertFont(pos, 0x20D0, "CoverageFallback");
    }

    @Test
    void layoutMeasuresFallbackCodepointsInTheFaceThatDrawsThem() throws Exception {
        FontLibrary fonts = FontLibrary.of(List.of(fontDir(true, false)));
        FontFace primary = fonts.find(PRIMARY, false, false);
        FontFace fallback = fonts.exact(FALLBACK, false, false);
        assertNotNull(fallback);
        float size = 20;
        float drawn = primary.width("A", size) + fallback.width("\u2603", size) + primary.width("B", size);
        Glyphs.fonts(fonts);
        try {
            assertEquals(drawn, Glyphs.measured("A\u2603B", size, PRIMARY, false, false), 0.01f);
            float word = Glyphs.word("A\u2603B", size, false, PRIMARY);
            assertTrue(word >= drawn + 1f - 0.01f, "word=" + word + " drawn=" + drawn);
        } finally {
            Glyphs.clearFonts();
        }
    }

    @Test
    void controlLabelFallsBackAcrossTheStack() throws Exception {
        Out out = render("control.html", "<html><body style=\"" + STACK + ";font-size:24px\">"
                + "<span style=\"display:inline-block;background:yellow;padding:6px\">A\u2603B</span>"
                + "</body></html>", fontDir(true, true));
        List<TextPosition> pos = positions(out.pdf());
        assertEquals("A\u2603B", text(out.pdf()).replaceAll("\\s+", ""));
        assertFont(pos, 'A', "CoveragePrimary");
        assertFont(pos, 'B', "CoveragePrimary");
        assertFont(pos, 0x2603, "CoverageFallback");
    }

    @Test
    void inlineSvgLabelFallsBackAcrossTheStack() throws Exception {
        Out out = render("svglabel.html", "<html><body><svg width=\"400\" height=\"100\">"
                + "<text x=\"10\" y=\"50\" font-family=\"'Coverage Primary','Coverage Fallback'\" font-size=\"24\">"
                + "A\u2603B\u4E2D</text></svg></body></html>", fontDir(true, true));
        List<TextPosition> pos = positions(out.pdf());
        assertFont(pos, 'A', "CoveragePrimary");
        assertFont(pos, 'B', "CoveragePrimary");
        assertFont(pos, 0x2603, "CoverageFallback");
        assertFont(pos, 0x4E2D, "CoverageFallback");
    }

    @Test
    void uncoveredCodepointsAreReportedNotSilent() throws Exception {
        Out out = render("uncovered.html", "<html><body style=\"" + STACK + ";font-size:24px\">"
                + "<p>A\u2603B</p></body></html>", fontDir(false, false));
        assertTrue(out.warnings().stream().anyMatch(w -> w.contains("U+2603")),
                out.warnings().toString());
        assertTrue(text(out.pdf()).contains("\u2603"), text(out.pdf()));
    }

    @Test
    void synthTrioMatchesTheCode() throws Exception {
        byte[] input;
        byte[] expected;
        try (InputStream in = getClass().getResourceAsStream("/synth/html-fallback/input.html")) {
            assertNotNull(in, "synth/html-fallback/input.html");
            input = in.readAllBytes();
        }
        try (InputStream in = getClass().getResourceAsStream("/synth/html-fallback/output.pdf")) {
            assertNotNull(in, "synth/html-fallback/output.pdf");
            expected = in.readAllBytes();
        }
        assertNotNull(getClass().getResource("/synth/html-fallback/README.txt"));
        List<TextPosition> stored = positions(expected);
        assertFont(stored, 'A', "CoveragePrimary");
        assertFont(stored, 0x2603, "CoverageFallback");
        assertFont(stored, 0x2713, "CoverageFallback");
        assertFont(stored, 0x4E2D, "CoverageFallback");
        assertFont(stored, 0x3042, "CoverageFallback");
        assertFont(stored, 0x20D0, "CoverageFallback");
        // A combining mark shaped on its own extracts with the dotted circle the shaper gives it
        String storedText = text(expected).replaceAll("\\s+", "").replace("\u25CC", "");
        assertTrue(storedText.contains("A\u2603B\u2713C"), storedText);
        assertTrue(storedText.contains("A\u4E2D\u3042B"), storedText);
        assertTrue(storedText.contains("a\u20D0b"), storedText);

        Path in = Files.write(dir.resolve("trio.html"), input);
        Path outFile = dir.resolve("trio.pdf");
        OfficeToPdf.convert(in, outFile, options(fontDir(true, false)));
        byte[] fresh = Files.readAllBytes(outFile);
        List<TextPosition> pos = positions(fresh);
        assertFont(pos, 0x2603, "CoverageFallback");
        assertFont(pos, 0x2713, "CoverageFallback");
        assertFont(pos, 0x4E2D, "CoverageFallback");
        assertFont(pos, 0x3042, "CoverageFallback");
        assertFont(pos, 0x20D0, "CoverageFallback");
        assertEquals(storedText, text(fresh).replaceAll("\\s+", "").replace("\u25CC", ""));
    }
}

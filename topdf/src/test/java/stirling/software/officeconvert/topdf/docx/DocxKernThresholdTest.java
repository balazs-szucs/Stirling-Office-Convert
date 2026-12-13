package stirling.software.officeconvert.topdf.docx;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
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
import stirling.software.officeconvert.topdf.font.FontSet;
import stirling.software.officeconvert.topdf.font.GlyphRun;
import stirling.software.officeconvert.topdf.testing.Fixtures;
import stirling.software.officeconvert.topdf.testing.TestFonts;

// w:kern carries a size threshold in half-points: kern pairs from the font apply only at or above
// that size. Plain runs gate through TextStyle; shaped runs (combining marks, RTL, complex
// scripts) must gate the same way in the shaper, in both measurement and painting.
class DocxKernThresholdTest {

    @TempDir
    Path dir;

    private static final String FONT = "KernSans";
    private static final String PLAIN = "AVAVAV";
    private static final String SHAPED = "AVAVe\u0301AVAV";
    private static final int THRESHOLD = 24; // half-points: 12 pt

    private FontFace face;
    private Path fontDir;

    private FontFace kernFace() throws Exception {
        if (face == null) {
            fontDir = Files.createDirectories(dir.resolve("fonts"));
            Files.write(fontDir.resolve("KernSans.ttf"), TestFonts.renamed(FONT));
            face = FontLibrary.of(List.of(fontDir)).find(FONT, false, false);
        }
        return face;
    }

    private static String run(String text, int sizeHalf, Integer kernHalf) {
        return "<w:p><w:r><w:rPr><w:rFonts w:ascii=\"" + FONT + "\" w:hAnsi=\"" + FONT + "\"/>"
                + (kernHalf == null ? "" : "<w:kern w:val=\"" + kernHalf + "\"/>")
                + "<w:sz w:val=\"" + sizeHalf + "\"/></w:rPr><w:t xml:space=\"preserve\">"
                + DocxDoc.escape(text) + "</w:t></w:r></w:p>";
    }

    private OfficeToPdf.Options options() throws Exception {
        kernFace();
        return OfficeToPdf.Options.defaults().fonts(
                FontSet.builder().directory(fontDir).systemFonts(false).build())
                .timeout(Duration.ofMinutes(2));
    }

    private byte[] render(String name, String body) throws Exception {
        Path in = Fixtures.write(dir, name + ".docx", new DocxDoc().body(body).bytes());
        Path out = dir.resolve(name + ".pdf");
        OfficeToPdf.convert(in, out, options());
        return Files.readAllBytes(out);
    }

    private record Placed(String text, float x, float y, float width) {}

    private static List<Placed> placed(byte[] pdf) throws Exception {
        List<Placed> out = new ArrayList<>();
        try (PDDocument d = Loader.loadPDF(pdf)) {
            new PDFTextStripper() {
                @Override
                protected void writeString(String text, List<TextPosition> positions) {
                    for (TextPosition p : positions) {
                        out.add(new Placed(p.getUnicode(), p.getXDirAdj(), p.getYDirAdj(), p.getWidthDirAdj()));
                    }
                }
            }.getText(d);
        }
        return out;
    }

    // Width of each paragraph's token, top to bottom: paragraphs sort by y, span is first glyph
    // origin to last glyph origin plus its width
    private static List<Float> spans(byte[] pdf) throws Exception {
        List<List<Placed>> lines = new ArrayList<>();
        for (Placed p : placed(pdf)) {
            if (p.text().isBlank()) {
                continue;
            }
            List<Placed> line = null;
            for (List<Placed> l : lines) {
                if (Math.abs(l.get(0).y() - p.y()) < 2) {
                    line = l;
                    break;
                }
            }
            if (line == null) {
                line = new ArrayList<>();
                lines.add(line);
            }
            line.add(p);
        }
        List<Float> spans = new ArrayList<>();
        for (List<Placed> l : lines) {
            float lo = l.stream().map(Placed::x).min(Float::compare).orElse(0f);
            float hi = l.stream().map(p -> p.x() + p.width()).max(Float::compare).orElse(0f);
            spans.add(hi - lo);
        }
        return spans;
    }

    private static float kernTotal(FontFace f, String text) {
        long total = 0;
        int previous = -1;
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            if (previous >= 0) {
                total += f.kerning(previous, cp);
            }
            previous = cp;
            i += Character.charCount(cp);
        }
        return total;
    }

    @Test
    void shapedRunsKernOnlyWhenTheShaperIsToldTo() throws Exception {
        FontFace f = kernFace();
        assertTrue(f.shapeable(), f + " must shape from its font file");
        assertTrue(kernTotal(f, PLAIN) < -100, "KernSans AV/VA pairs must kern, was " + kernTotal(f, PLAIN));
        for (String token : new String[] {PLAIN, SHAPED}) {
            GlyphRun off = f.shape(token, false, false);
            GlyphRun on = f.shape(token, false, true);
            assertEquals(off.size(), on.size(), token);
            for (int i = 0; i < off.size(); i++) {
                assertEquals(off.glyph(i), on.glyph(i), token + " glyph " + i + ": kerning moves glyphs, never swaps them");
            }
            assertTrue(on.advance() < off.advance() - 100,
                    token + ": kerned advance " + on.advance() + " vs unkerned " + off.advance());
            assertEquals(0, on.x(0), 0.01f);
            assertTrue(on.x(1) < off.x(1) - 1, token + ": second glyph must kern leftwards");
        }
        // the legacy shape() keeps its old unkerned behaviour for its other callers
        assertEquals(f.shape(PLAIN, false, false).advance(), f.shape(PLAIN, false).advance(), 0.01f);
    }

    @Test
    void unshapeableFallbackKernsOnlyWhenToldTo() throws Exception {
        FontLibrary lib = FontLibrary.of(List.of(Files.createDirectories(dir.resolve("none"))))
                .withFonts(List.of(TestFonts.renamed("Doc Kern Font")));
        FontFace f = lib.find("Doc Kern Font", false, false);
        org.junit.jupiter.api.Assumptions.assumeTrue(!f.shapeable(), f + " shapes here, so the fallback is not exercised");
        float natural = 0;
        for (int i = 0; i < PLAIN.length(); i++) {
            natural += f.advance(PLAIN.charAt(i));
        }
        assertEquals(natural, f.shape(PLAIN, false, false).advance(), 0.01f);
        assertEquals(natural + kernTotal(f, PLAIN), f.shape(PLAIN, false, true).advance(), 0.01f);
        GlyphRun rtl = f.shape(PLAIN, true, true);
        assertEquals(f.shape(PLAIN, false, true).advance(), rtl.advance(), 0.01f);
        assertEquals(f.advance('V') + f.kerning('A', 'V'), rtl.x(1), 0.01f,
                "the last logical pair kerns between its two glyphs in RTL too");
        // asymmetric pairs pin each kern between its own glyphs, not one pair to the side
        float shapedNatural = 0;
        for (int i = 0; i < SHAPED.length(); i++) {
            shapedNatural += f.advance(SHAPED.charAt(i));
        }
        GlyphRun rtlShaped = f.shape(SHAPED, true, true);
        assertEquals(shapedNatural + kernTotal(f, SHAPED), rtlShaped.advance(), 0.01f);
        int[] cps = SHAPED.codePoints().toArray();
        float expected = 0;
        for (int j = 4; j < cps.length; j++) {
            expected += f.advance(cps[j]);
        }
        for (int j = 3; j + 1 < cps.length; j++) {
            expected += f.kerning(cps[j], cps[j + 1]);
        }
        assertEquals(expected, rtlShaped.x(6), 0.01f, "visual glyph 6 is logical glyph 3, after the V-e kern");
    }

    @Test
    void plainRunsStraddlingTheThreshold() throws Exception {
        FontFace f = kernFace();
        float natural = 0;
        for (int i = 0; i < PLAIN.length(); i++) {
            natural += f.advance(PLAIN.charAt(i));
        }
        float kerned = natural + kernTotal(f, PLAIN);
        String body = run(PLAIN, 20, THRESHOLD)          // 10 pt, below 12 pt: no kern
                + run(PLAIN, 24, THRESHOLD)              // 12 pt, at: kern
                + run(PLAIN, 48, THRESHOLD)              // 24 pt, above: kern
                + run(PLAIN, 48, null)                   // no w:kern at all: no kern
                + run(PLAIN, 48, 96);                    // 48 pt threshold over a 24 pt run: no kern
        List<Float> s = spans(render("plain", body));
        assertEquals(5, s.size(), s.toString());
        assertEquals(natural * 10 / f.unitsPerEm(), s.get(0), 0.75f, "below threshold");
        assertEquals(kerned * 12 / f.unitsPerEm(), s.get(1), 0.75f, "at threshold");
        assertEquals(kerned * 24 / f.unitsPerEm(), s.get(2), 1.25f, "above threshold");
        assertEquals(natural * 24 / f.unitsPerEm(), s.get(3), 1.25f, "no w:kern element");
        assertEquals(s.get(3), s.get(4), 0.75f, "threshold above the size gates kern off");
    }

    @Test
    void shapedRunsStraddlingTheThreshold() throws Exception {
        FontFace f = kernFace();
        float offAdvance = f.shape(SHAPED, false, false).advance();
        float onAdvance = f.shape(SHAPED, false, true).advance();
        assertTrue(onAdvance < offAdvance - 100, offAdvance + " -> " + onAdvance);
        // Same-size pairs, so the assertions compare converter output with itself: the absolute
        // kerned width depends on whether the run took the layout or the fallback path in the
        // converter, and the two differ by the V-e pair (the layout composes e-acute first).
        String body = run(SHAPED, 24, 48)      // 12 pt below a 24 pt threshold: shaped, unkerned
                + run(SHAPED, 24, THRESHOLD)   // 12 pt at the threshold: shaped, kerned
                + run(SHAPED, 48, THRESHOLD)   // 24 pt above the threshold: shaped, kerned
                + run(SHAPED, 24, null)        // 12 pt, no w:kern: shaped, unkerned
                + run(SHAPED, 48, 96);         // 24 pt below a 48 pt threshold: shaped, unkerned
        List<Float> s = spans(render("shaped", body));
        assertEquals(5, s.size(), s.toString());
        assertEquals(offAdvance * 12 / f.unitsPerEm(), s.get(0), 1.0f, "below threshold");
        assertTrue(s.get(1) < s.get(0) - 3, "at threshold the kerned line is narrower: " + s);
        assertEquals(s.get(1) * 2, s.get(2), 2.5f, "above threshold scales the at-threshold line");
        assertEquals(s.get(0), s.get(3), 1.0f, "no w:kern element matches the gated-off line");
        assertEquals(s.get(0) * 2, s.get(4), 2.5f, "threshold over size gates kern off at 24 pt");
    }

    @Test
    void synthTrioAgreesWithTheConverter() throws Exception {
        byte[] input;
        try (InputStream in = getClass().getResourceAsStream("/synth/docx-kernthresh/input.docx")) {
            assertTrue(in != null, "synth input.docx is missing");
            input = in.readAllBytes();
        }
        Path inPath = Fixtures.write(dir, "trio.docx", input);
        Path out = dir.resolve("trio.pdf");
        OfficeToPdf.convert(inPath, out, options());
        List<Float> fresh = spans(Files.readAllBytes(out));
        byte[] expectedBytes;
        try (InputStream in = getClass().getResourceAsStream("/synth/docx-kernthresh/output.pdf")) {
            assertTrue(in != null, "synth output.pdf is missing");
            expectedBytes = in.readAllBytes();
        }
        List<Float> expected = spans(expectedBytes);
        assertEquals(expected.size(), fresh.size(), "line counts");
        for (int i = 0; i < fresh.size(); i++) {
            assertEquals(expected.get(i), fresh.get(i), 1.5f, "line " + i);
        }
        // same-size pairs (see README.txt for the line order): kerned lines are narrower than gated-off ones
        assertEquals(10, fresh.size(), fresh.toString());
        assertTrue(fresh.get(1) < fresh.get(0) - 3, "plain kerned line: " + fresh);
        assertEquals(fresh.get(0), fresh.get(4), 1.5f, "plain with no w:kern matches the gated-off line");
        assertTrue(fresh.get(6) < fresh.get(5) - 3, "shaped kerned line narrower than its gated-off twin: " + fresh);
        assertEquals(fresh.get(5), fresh.get(7), 1.5f, "shaped with no w:kern matches the gated-off line");
        assertEquals(fresh.get(2), fresh.get(1) * 2, 2.5f, "at-threshold plain line scales to the 24 pt kerned line");
        String expectedText;
        try (PDDocument d = Loader.loadPDF(expectedBytes)) {
            expectedText = new PDFTextStripper().getText(d);
        }
        assertTrue(expectedText.contains("AVAV"), expectedText);
    }
}

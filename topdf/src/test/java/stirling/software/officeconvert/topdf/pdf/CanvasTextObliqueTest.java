package stirling.software.officeconvert.topdf.pdf;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.topdf.font.FontFace;
import stirling.software.officeconvert.topdf.font.FontLibrary;
import stirling.software.officeconvert.topdf.testing.TestFonts;

/**
 * The shear that synthesizes a missing italic face must follow the face actually drawn, not the
 * primary face: a genuine italic primary borrowing a regular fallback glyph still slants it, a
 * synthetic primary borrowing a genuine italic glyph must not slant it twice, and the
 * missing-glyph box of a genuine italic face slants with the text it stands in for.
 */
class CanvasTextObliqueTest {

    @TempDir
    Path dir;

    private static final Pattern TM = Pattern.compile(
            "-?[0-9]+(?:\\.[0-9]+)? -?[0-9]+(?:\\.[0-9]+)? (-?[0-9]+(?:\\.[0-9]+)?) -?[0-9]+(?:\\.[0-9]+)?"
                    + " -?[0-9]+(?:\\.[0-9]+)? -?[0-9]+(?:\\.[0-9]+)? Tm");

    /** A copy of {@code ttf} whose OS/2, head and post tables claim an italic face. */
    private static byte[] italicPatched(byte[] ttf) {
        byte[] out = ttf.clone();
        ByteBuffer b = ByteBuffer.wrap(out);
        int tables = b.getShort(4) & 0xFFFF;
        for (int i = 0; i < tables; i++) {
            int at = 12 + 16 * i;
            String tag = new String(out, at, 4, StandardCharsets.ISO_8859_1);
            int offset = b.getInt(at + 8);
            switch (tag) {
                case "OS/2" -> b.putShort(offset + 62, (short) (b.getShort(offset + 62) | 0x01));
                case "head" -> b.putShort(offset + 44, (short) (b.getShort(offset + 44) | 0x02));
                case "post" -> b.putInt(offset + 4, 0xFFF40000);
                default -> {
                }
            }
        }
        return out;
    }

    /** A copy of {@code ttf} whose .notdef glyph has no contours, so the missing-glyph box comes from
     *  the library's box face rather than from the primary face itself. */
    private static byte[] invisibleNotdef(byte[] ttf) {
        byte[] out = ttf.clone();
        ByteBuffer b = ByteBuffer.wrap(out);
        int tables = b.getShort(4) & 0xFFFF;
        long loca = -1;
        long glyf = -1;
        int format = 0;
        for (int i = 0; i < tables; i++) {
            int at = 12 + 16 * i;
            String tag = new String(out, at, 4, StandardCharsets.ISO_8859_1);
            long offset = b.getInt(at + 8) & 0xFFFFFFFFL;
            switch (tag) {
                case "loca" -> loca = offset;
                case "glyf" -> glyf = offset;
                case "head" -> format = b.getShort((int) offset + 50);
                default -> {
                }
            }
        }
        long glyph0 = format == 0 ? (b.getShort((int) loca) & 0xFFFF) * 2L : b.getInt((int) loca) & 0xFFFFFFFFL;
        b.putShort((int) (glyf + glyph0), (short) 0);
        return out;
    }

    private FontLibrary library(byte[]... fonts) throws Exception {
        Path empty = Files.createDirectories(dir.resolve("no-fonts-" + System.nanoTime()));
        return FontLibrary.of(List.of(empty)).withFonts(List.of(fonts));
    }

    private record Drawn(String text, List<Float> skews) {}

    private Drawn draw(FontLibrary fonts, FontFace face, String text) throws Exception {
        byte[] pdf;
        try (PdfOutput out = new PdfOutput(fonts)) {
            try (PdfCanvas canvas = out.newPage(PageSize.A4)) {
                canvas.text(text, 72, 100, TextStyle.of(face, 24));
            }
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            out.save(bytes);
            pdf = bytes.toByteArray();
        }
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            String extracted = new PDFTextStripper().getText(doc);
            List<Float> skews = new ArrayList<>();
            var contents = doc.getPage(0).getContents();
            String content = new String(contents.readAllBytes(), StandardCharsets.ISO_8859_1);
            Matcher m = TM.matcher(content);
            while (m.find()) {
                skews.add(Float.parseFloat(m.group(1)));
            }
            return new Drawn(extracted, skews);
        }
    }

    private static boolean skewed(float s) {
        return Math.abs(s - PdfCanvas.ITALIC_SKEW) < 0.001;
    }

    @Test
    void missingGlyphBoxSlantsWithAGenuineItalicPrimary() throws Exception {
        FontLibrary fonts = library(italicPatched(invisibleNotdef(TestFonts.renamed("ProbeIt"))));
        FontFace face = fonts.find("ProbeIt", false, true);
        assertTrue(face.italic() && !face.syntheticItalic(), "the patched font is a genuine italic face");
        Drawn drawn = draw(fonts, face, "A\u4E2DB");
        assertTrue(drawn.text().contains("B"), drawn.text());
        assertTrue(drawn.skews().stream().anyMatch(CanvasTextObliqueTest::skewed),
                "the missing-glyph box is sheared: " + drawn.skews());
        assertEquals(1, drawn.skews().stream().filter(CanvasTextObliqueTest::skewed).count(), "" + drawn.skews());
    }

    @Test
    void borrowedRegularGlyphSlantsUnderAGenuineItalicPrimary() throws Exception {
        FontLibrary fonts = library(italicPatched(TestFonts.renamed("ProbeIt")),
                TestFonts.withGlyphs("ProbeFb", 'A', 0x4E2D));
        FontFace face = fonts.find("ProbeIt", false, true);
        assertTrue(face.italic() && !face.syntheticItalic());
        Drawn drawn = draw(fonts, face, "A\u4E2DB");
        assertTrue(drawn.text().contains("B"), drawn.text());
        assertTrue(drawn.skews().stream().anyMatch(CanvasTextObliqueTest::skewed),
                "the borrowed regular glyph is sheared: " + drawn.skews());
    }

    @Test
    void borrowedGenuineItalicGlyphIsNotSlantedTwiceUnderASyntheticPrimary() throws Exception {
        FontLibrary fonts = library(TestFonts.renamed("ProbeReg"),
                italicPatched(TestFonts.withGlyphs("ProbeFbIt", 'A', 0x4E2D)));
        FontFace face = fonts.find("ProbeReg", false, true);
        assertTrue(face.syntheticItalic() && !face.italic(), "the primary is a regular face asked for italic");
        Drawn drawn = draw(fonts, face, "A\u4E2DB");
        assertTrue(drawn.text().contains("B"), drawn.text());
        assertEquals(2, drawn.skews().stream().filter(CanvasTextObliqueTest::skewed).count(),
                "only the primary segments slant: " + drawn.skews());
        assertTrue(drawn.skews().stream().anyMatch(s -> Math.abs(s) < 0.001),
                "the genuine italic borrowed glyph is upright in its own slant: " + drawn.skews());
    }

    @Test
    void genuineItalicTextItselfIsNotSheared() throws Exception {
        FontLibrary fonts = library(italicPatched(TestFonts.renamed("ProbeIt")));
        FontFace face = fonts.find("ProbeIt", false, true);
        assertFalse(face.syntheticItalic());
        Drawn drawn = draw(fonts, face, "plainitalic");
        assertTrue(drawn.skews().stream().allMatch(s -> Math.abs(s) < 0.001), "" + drawn.skews());
    }
}

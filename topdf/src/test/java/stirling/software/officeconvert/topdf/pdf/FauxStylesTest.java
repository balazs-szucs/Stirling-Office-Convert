package stirling.software.officeconvert.topdf.pdf;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.apache.fontbox.ttf.TTFParser;
import org.apache.fontbox.ttf.TrueTypeFont;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.io.RandomAccessReadBuffer;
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

/**
 * Faux bold/italic synthesis on a family that has only a regular face. Stroke and
 * skew are read back from the content stream ("S" = synthetic bold stroke,
 * "K" = synthetic oblique skew), against the fixtures in synth/faux-styles and
 * the LibreOffice/Chrome behaviour recorded in expected.txt there.
 */
class FauxStylesTest {

    @TempDir
    Path dir;

    private record Block(boolean stroke, float width, float skew) {

        String flags() {
            return (stroke ? "S" : "") + (Math.abs(skew) > 0.001f ? "K" : stroke ? "" : ".");
        }
    }

    private static final Pattern OPS = Pattern.compile(
            "([0-9.]+) w\\s|BT\\s|ET\\s|(\\d+) Tr|(-?[\\d.]+) (-?[\\d.]+) (-?[\\d.]+) (-?[\\d.]+) (-?[\\d.]+) (-?[\\d.]+) Tm|Q\\s");

    private static List<Block> blocks(String content) {
        List<Block> out = new ArrayList<>();
        Matcher m = OPS.matcher(content);
        float width = -1;
        boolean in = false;
        boolean stroke = false;
        float skew = 0;
        float blockWidth = -1;
        while (m.find()) {
            if (m.group(1) != null) {
                width = Float.parseFloat(m.group(1));
            } else if (m.group(0).startsWith("BT")) {
                in = true;
                stroke = false;
                skew = 0;
                blockWidth = width;
            } else if (m.group(0).startsWith("ET")) {
                if (in) {
                    out.add(new Block(stroke, blockWidth, skew));
                }
                in = false;
            } else if (m.group(2) != null) {
                if (in && m.group(2).equals("2")) {
                    stroke = true;
                }
            } else if (m.group(3) != null) {
                if (in) {
                    skew = Math.max(skew, Math.abs(Float.parseFloat(m.group(5))));
                }
            } else if (in) {
                // Q inside a block does not occur in these fixtures
            } else {
                width = -1;
            }
        }
        return out;
    }

    private static List<String> flags(List<Block> blocks) {
        return blocks.stream().map(Block::flags).toList();
    }

    private static String content(byte[] pdf) throws Exception {
        StringBuilder out = new StringBuilder();
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            for (var page : doc.getPages()) {
                if (page.getContents() != null) {
                    out.append(new String(page.getContents().readAllBytes(), StandardCharsets.ISO_8859_1));
                }
            }
        }
        return out.toString();
    }

    private Path fauxFonts() throws Exception {
        Path fonts = Files.createDirectories(dir.resolve("fonts"));
        Files.write(fonts.resolve("FauxProbe.ttf"), TestFonts.renamed("FauxProbe"));
        return fonts;
    }

    private byte[] convert(String fixture) throws Exception {
        Path in = dir.resolve(fixture);
        try (InputStream stream = getClass().getResourceAsStream("/synth/faux-styles/" + fixture)) {
            assertNotNull(stream, fixture);
            Files.copy(stream, in);
        }
        Path out = dir.resolve(fixture + ".pdf");
        var options = OfficeToPdf.Options.defaults()
                .fonts(FontSet.builder().directory(fauxFonts()).systemFonts(false).build())
                .timeout(Duration.ofMinutes(2));
        OfficeToPdf.convert(in, out, options);
        return Files.readAllBytes(out);
    }

    @Test
    void syntheticBoldStrokesAndSyntheticItalicSkews() throws Exception {
        FontLibrary fonts = FontLibrary.of(List.of(fauxFonts()));
        FontFace plain = fonts.find("FauxProbe", false, false);
        FontFace bold = fonts.find("FauxProbe", true, false);
        FontFace italic = fonts.find("FauxProbe", false, true);
        FontFace boldItalic = fonts.find("FauxProbe", true, true);
        assertFalse(plain.syntheticBold() || plain.syntheticItalic());
        assertTrue(bold.syntheticBold() && !bold.syntheticItalic());
        assertTrue(!italic.syntheticBold() && italic.syntheticItalic());
        assertTrue(boldItalic.syntheticBold() && boldItalic.syntheticItalic());
        byte[] pdf;
        try (PdfOutput out = new PdfOutput(fonts)) {
            try (PdfCanvas c = out.newPage(PageSize.A4)) {
                c.text("Plain", 20, 60, TextStyle.of(plain, 20));
                c.text("Bold", 20, 90, TextStyle.of(bold, 20));
                c.text("Italic", 20, 120, TextStyle.of(italic, 20));
                c.text("BoldItalic", 20, 150, TextStyle.of(boldItalic, 20));
            }
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            out.save(bytes);
            pdf = bytes.toByteArray();
        }
        List<Block> blocks = blocks(content(pdf));
        assertEquals(List.of(".", "S", "K", "SK"), flags(blocks));
        assertEquals(20 * PdfCanvas.BOLD_STROKE, blocks.get(1).width(), 0.02f);
        assertEquals(20 * PdfCanvas.BOLD_STROKE, blocks.get(3).width(), 0.02f);
        assertEquals(PdfCanvas.ITALIC_SKEW, blocks.get(2).skew(), 0.001f);
        assertEquals(PdfCanvas.ITALIC_SKEW, blocks.get(3).skew(), 0.001f);
    }

    @Test
    void borrowedGlyphsTakeTheSkewOfTheFaceTheyAreDrawnFrom() throws Exception {
        Path fonts = Files.createDirectories(dir.resolve("borrowed"));
        Files.write(fonts.resolve("FauxAsciiItalic.ttf"), italicised(TestFonts.withGlyphs("FauxAsciiItalic", 'A')));
        FontLibrary library = FontLibrary.of(List.of(fonts));
        FontFace face = library.find("FauxAsciiItalic", false, true);
        assertTrue(face.italic() && !face.syntheticItalic(), face.toString());
        assertFalse(face.covers(0x5D0));
        byte[] pdf;
        try (PdfOutput out = new PdfOutput(library)) {
            try (PdfCanvas c = out.newPage(PageSize.A4)) {
                c.text("AB\u05D0", 20, 60, TextStyle.of(face, 20));
            }
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            out.save(bytes);
            pdf = bytes.toByteArray();
        }
        List<Block> blocks = blocks(content(pdf));
        assertEquals(2, blocks.size(), flags(blocks).toString());
        assertEquals(0, blocks.get(0).skew(), 0.001f);
        assertEquals(PdfCanvas.ITALIC_SKEW, blocks.get(1).skew(), 0.001f);
    }

    // A regular-only face whose OS/2 italic bit is set, covering ASCII only
    private static byte[] italicised(byte[] ttf) throws Exception {
        byte[] copy = ttf.clone();
        try (TrueTypeFont font = new TTFParser().parse(new RandomAccessReadBuffer(copy))) {
            ByteBuffer b = ByteBuffer.wrap(copy);
            int os2 = (int) font.getTableMap().get("OS/2").getOffset();
            b.putShort(os2 + 62, (short) (b.getShort(os2 + 62) | 1));
        }
        return copy;
    }

    @Test
    void docxComplexScriptStylesSynthesiseOnCsTextOnly() throws Exception {
        List<Block> blocks = blocks(content(convert("bcs.docx")));
        assertEquals(List.of(".", "S", "K", "SK", ".", ".", ".", ".", ".", "S", ".", "K", ".", "SK", "S", "S",
                ".", "SK", ".", ".", ".", ".", ".", "K", "S", "."), flags(blocks));
    }

    @Test
    void htmlWeightsAndStylesSynthesiseLikeChrome() throws Exception {
        byte[] pdf = convert("faux.html");
        List<Block> blocks = blocks(content(pdf));
        assertEquals(List.of(".", "S", ".", "S", "K", "K", "K", "SK", "S", ".", "K", "K", "SK"), flags(blocks));
        float[] shorthand = {-1};
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            var stripper = new PDFTextStripper() {
                @Override
                protected void writeString(String text, List<TextPosition> positions) {
                    if (text.contains("ShorthandOblique") && !positions.isEmpty()) {
                        shorthand[0] = positions.get(0).getFontSizeInPt();
                    }
                }
            };
            stripper.getText(doc);
        }
        assertEquals(48, shorthand[0], 2, "font: oblique 20deg 48pt keeps its size");
    }
}

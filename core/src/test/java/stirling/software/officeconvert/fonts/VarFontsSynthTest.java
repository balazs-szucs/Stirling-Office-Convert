package stirling.software.officeconvert.fonts;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import org.apache.fontbox.ttf.TTFParser;
import org.apache.fontbox.ttf.TrueTypeFont;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.io.RandomAccessReadBuffer;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDFontDescriptor;
import org.apache.pdfbox.pdmodel.font.PDTrueTypeFont;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;

/**
 * Trio fixture synth/varfonts: a fontTools varLib variable font embedded
 * in full, optimized with the variable font kept whole. See README.txt in
 * the fixture folder for how the font and the PDFs were generated.
 */
class VarFontsSynthTest {

    private static byte[] fixture(String name) throws Exception {
        try (InputStream in = VarFontsSynthTest.class.getResourceAsStream("/synth/varfonts/" + name)) {
            assertNotNull(in, name);
            return in.readAllBytes();
        }
    }

    private static byte[] program(Path pdf) throws Exception {
        try (PDDocument d = Loader.loadPDF(pdf.toFile())) {
            var res = d.getPage(0).getResources();
            PDFont f = res.getFont(res.getFontNames().iterator().next());
            PDFontDescriptor fd = ((PDTrueTypeFont) f).getFontDescriptor();
            COSStream s = fd.getFontFile2().getCOSObject();
            try (InputStream in = s.createInputStream()) {
                return in.readAllBytes();
            }
        }
    }

    private static byte[] program(byte[] pdf) throws Exception {
        Path tmp = Files.createTempFile("fd456-trio", ".pdf");
        Files.write(tmp, pdf);
        try {
            return program(tmp);
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    private static Map<String, byte[]> tablesOf(byte[] font) {
        Map<String, byte[]> tabs = new TreeMap<>();
        ByteBuffer b = ByteBuffer.wrap(font);
        for (int i = 0, n = b.getShort(4) & 0xFFFF; i < n; i++) {
            int r = 12 + 16 * i;
            String tag = new String(font, r, 4, StandardCharsets.ISO_8859_1);
            int off = b.getInt(r + 8);
            int len = b.getInt(r + 12);
            tabs.put(tag, Arrays.copyOfRange(font, off, off + len));
        }
        return tabs;
    }

    private static void assertSynthFont(byte[] fontProgram) throws Exception {
        Map<String, byte[]> tabs = tablesOf(fontProgram);
        for (String tag : List.of("fvar", "gvar", "HVAR", "STAT", "glyf", "hmtx", "cmap")) {
            assertTrue(tabs.containsKey(tag), tag);
        }
        try (TrueTypeFont t = new TTFParser(true).parse(new RandomAccessReadBuffer(fontProgram))) {
            assertEquals(5, t.getNumberOfGlyphs());
            assertEquals(1000, t.getUnitsPerEm());
            // Default coordinates (wght=400): advances and outlines below.
            // At wght=900 they would be A=900/[0,0,620,760], B=820, Z=880.
            assertEquals(700, t.getAdvanceWidth(t.getUnicodeCmapLookup().getGlyphId('A')));
            assertEquals(650, t.getAdvanceWidth(t.getUnicodeCmapLookup().getGlyphId('B')));
            assertEquals("[0.0,0.0,500.0,700.0]",
                    t.getGlyph().getGlyph(t.getUnicodeCmapLookup().getGlyphId('A')).getBoundingBox().toString());
            // Z is never shown; a subsetter would hollow it, keeping whole does not.
            var z = t.getGlyph().getGlyph(t.getUnicodeCmapLookup().getGlyphId('Z'));
            assertEquals(1, z.getNumberOfContours());
            assertEquals(8, z.getDescription().getPointCount());
        }
    }

    @Test
    void theInputEmbedsTheVariableFontInFull() throws Exception {
        byte[] input = fixture("input.pdf");
        assertNotNull(getClass().getResourceAsStream("/synth/varfonts/README.txt"));
        Path tmp = Files.createTempFile("fd456-in", ".pdf");
        Files.write(tmp, input);
        try (PDDocument d = Loader.loadPDF(tmp.toFile())) {
            assertEquals("AB A", new PDFTextStripper().getText(d).strip());
        } finally {
            Files.deleteIfExists(tmp);
        }
        assertSynthFont(program(input));
    }

    @Test
    void theOptimizedOutputKeepsTheVariableFontWholeAndRendersTheSame() throws Exception {
        byte[] input = fixture("input.pdf");
        byte[] output = fixture("output.pdf");
        byte[] inProgram = program(input);
        byte[] outProgram = program(output);
        assertArrayEquals(inProgram, outProgram);
        assertSynthFont(outProgram);
        Path inTmp = Files.createTempFile("fd456-in", ".pdf");
        Path outTmp = Files.createTempFile("fd456-out", ".pdf");
        Files.write(inTmp, input);
        Files.write(outTmp, output);
        try (PDDocument a = Loader.loadPDF(inTmp.toFile()); PDDocument b = Loader.loadPDF(outTmp.toFile())) {
            assertEquals("AB A", new PDFTextStripper().getText(b).strip());
            var ia = new PDFRenderer(a).renderImage(0, 2f);
            var ib = new PDFRenderer(b).renderImage(0, 2f);
            assertEquals(ia.getWidth(), ib.getWidth());
            assertEquals(ia.getHeight(), ib.getHeight());
            int diff = 0;
            for (int y = 0; y < ia.getHeight(); y++) {
                for (int x = 0; x < ia.getWidth(); x++) {
                    if (ia.getRGB(x, y) != ib.getRGB(x, y)) {
                        diff++;
                    }
                }
            }
            assertEquals(0, diff);
        } finally {
            Files.deleteIfExists(inTmp);
            Files.deleteIfExists(outTmp);
        }
    }
}

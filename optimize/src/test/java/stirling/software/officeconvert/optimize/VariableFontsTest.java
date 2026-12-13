package stirling.software.officeconvert.optimize;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import org.apache.fontbox.ttf.TTFParser;
import org.apache.fontbox.ttf.TrueTypeFont;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.io.RandomAccessReadBuffer;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDFontDescriptor;
import org.apache.pdfbox.pdmodel.font.PDTrueTypeFont;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.apache.pdfbox.pdmodel.font.encoding.WinAnsiEncoding;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Variable fonts (fvar/gvar/HVAR) embedded in a PDF. Subsetting drops the
 * variation tables and so instances the font at its default coordinates;
 * a PDF cannot name other coordinates, but its widths can encode a named
 * instance, so variable fonts are kept whole instead. The injected font
 * here is LiberationSans with minimal fvar/gvar/HVAR tables appended; the
 * trio under core/src/test/resources/synth/varfonts carries a fontTools
 * varLib-built variable font through the same pipeline.
 */
class VariableFontsTest {

    @TempDir
    Path dir;

    private record Tbl(String tag, byte[] data) {}

    private static byte[] liberation() throws Exception {
        try (InputStream in = PDTrueTypeFont.class.getResourceAsStream(
                "/org/apache/pdfbox/resources/ttf/LiberationSans-Regular.ttf")) {
            return in.readAllBytes();
        }
    }

    private static byte[] fvar() {
        ByteBuffer b = ByteBuffer.allocate(52);
        b.putInt(0x00010000);
        b.putShort(4, (short) 16).putShort(6, (short) 2).putShort(8, (short) 1)
                .putShort(10, (short) 20).putShort(12, (short) 2).putShort(14, (short) 8);
        b.putInt(16, 0x77676874);
        b.putInt(20, 100 << 16).putInt(24, 400 << 16).putInt(28, 900 << 16);
        b.putShort(32, (short) 0).putShort(34, (short) 256);
        b.putShort(36, (short) 257).putShort(38, (short) 0).putInt(40, 400 << 16);
        b.putShort(44, (short) 258).putShort(46, (short) 0).putInt(48, 700 << 16);
        return b.array();
    }

    private static byte[] gvar(int glyphs) {
        int header = 20;
        int dataAt = header + 2 * glyphs;
        ByteBuffer b = ByteBuffer.allocate(dataAt + 4);
        b.putInt(0x00010000).putShort(4, (short) 1).putShort(6, (short) 0)
                .putInt(8, dataAt).putInt(12, dataAt).putShort(16, (short) 0)
                .putShort(18, (short) glyphs);
        for (int i = 0; i < glyphs; i++) {
            b.putShort(header + 2 * i, (short) dataAt);
        }
        return b.array();
    }

    private static byte[] hvar() {
        ByteBuffer b = ByteBuffer.allocate(18);
        b.putInt(0x00010000).putInt(4, 0).putShort(8, (short) 1);
        return b.array();
    }

    private static byte[] injectedVf(byte[] base) {
        ByteBuffer src = ByteBuffer.wrap(base);
        List<Tbl> tabs = new ArrayList<>();
        int n = src.getShort(4) & 0xFFFF;
        int glyphs = 0;
        for (int i = 0; i < n; i++) {
            int r = 12 + 16 * i;
            String tag = new String(base, r, 4, StandardCharsets.ISO_8859_1);
            int off = src.getInt(r + 8);
            int len = src.getInt(r + 12);
            byte[] data = Arrays.copyOfRange(base, off, off + len);
            tabs.add(new Tbl(tag, data));
            if (tag.equals("maxp")) {
                glyphs = ByteBuffer.wrap(data).getShort(4) & 0xFFFF;
            }
        }
        tabs.add(new Tbl("HVAR", hvar()));
        tabs.add(new Tbl("fvar", fvar()));
        tabs.add(new Tbl("gvar", gvar(glyphs)));
        int count = tabs.size();
        long size = 12L + 16L * count;
        for (Tbl t : tabs) {
            size += t.data().length + 3L & ~3L;
        }
        byte[] outArr = new byte[(int) size];
        ByteBuffer out = ByteBuffer.wrap(outArr);
        int entry = 31 - Integer.numberOfLeadingZeros(count);
        out.putInt(0, src.getInt(0)).putShort(4, (short) count)
                .putShort(6, (short) (16 << entry)).putShort(8, (short) entry)
                .putShort(10, (short) (count * 16 - (16 << entry)));
        int at = 12 + 16 * count;
        int r = 12;
        int headAt = -1;
        for (Tbl t : tabs) {
            byte[] d = t.data();
            if (t.tag().equals("head")) {
                d = d.clone();
                ByteBuffer.wrap(d).putInt(8, 0);
                headAt = at;
            }
            System.arraycopy(d, 0, outArr, at, d.length);
            for (int k = 0; k < 4; k++) {
                outArr[r + k] = (byte) t.tag().charAt(k);
            }
            int sum = 0;
            for (int i = 0; i < ((d.length + 3) & ~3); i += 4) {
                int v = 0;
                for (int k = 0; k < 4; k++) {
                    v = v << 8 | (i + k < d.length ? d[i + k] & 0xFF : 0);
                }
                sum += v;
            }
            out.putInt(r + 4, sum).putInt(r + 8, at).putInt(r + 12, d.length);
            r += 16;
            at += d.length + 3 & ~3;
        }
        int total = 0;
        for (int i = 0; i < outArr.length; i += 4) {
            total += out.getInt(i);
        }
        out.putInt(headAt + 8, 0xB1B0AFBA - total);
        return outArr;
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

    private static int tableOffset(byte[] font, String tag) {
        ByteBuffer b = ByteBuffer.wrap(font);
        for (int i = 0, n = b.getShort(4) & 0xFFFF; i < n; i++) {
            int r = 12 + 16 * i;
            if (new String(font, r, 4, StandardCharsets.ISO_8859_1).equals(tag)) {
                return b.getInt(r + 8);
            }
        }
        throw new AssertionError(tag);
    }

    private static int advanceOf(byte[] font, char c) throws Exception {
        try (TrueTypeFont t = new TTFParser(true).parse(new RandomAccessReadBuffer(font))) {
            return t.getAdvanceWidth(t.getUnicodeCmapLookup().getGlyphId(c));
        }
    }

    @Test
    void subsettingKeepsAVariableFontWhole() throws Exception {
        byte[] vf = injectedVf(liberation());
        BitSet used = new BitSet();
        used.set(1, 500);
        assertNull(Sfnt.subset(vf, used, true));
        assertNull(Sfnt.subset(vf, used, false));
        assertNotNull(Sfnt.subset(liberation(), used, true));
    }

    @Test
    void aRepairedFontWhoseAxesWereCutOffCarriesNoVariationTables() throws Exception {
        byte[] vf = injectedVf(liberation());
        int cut = tableOffset(vf, "fvar") + 2;
        byte[] repaired = Sfnt.complete(Arrays.copyOf(vf, cut));
        assertNotNull(repaired);
        Map<String, byte[]> tabs = tablesOf(repaired);
        for (String tag : List.of("fvar", "gvar", "HVAR", "avar", "STAT")) {
            assertTrue(!tabs.containsKey(tag), tag);
        }
        assertEquals(advanceOf(vf, 'A'), advanceOf(repaired, 'A'));
    }

    @Test
    void aCompleteVariableFontSurvivesRepairAndTidyWhole() throws Exception {
        byte[] vf = injectedVf(liberation());
        byte[] repaired = Sfnt.complete(vf);
        assertNotNull(repaired);
        for (String tag : List.of("fvar", "gvar", "HVAR")) {
            assertArrayEquals(tablesOf(vf).get(tag), tablesOf(repaired).get(tag), tag);
        }
        byte[] padded = Arrays.copyOf(vf, vf.length + 50_000);
        Arrays.fill(padded, vf.length, padded.length, (byte) 0x5A);
        byte[] tidy = Sfnt.tidy(padded);
        assertNotNull(tidy);
        for (String tag : List.of("fvar", "gvar", "HVAR")) {
            assertArrayEquals(tablesOf(vf).get(tag), tablesOf(tidy).get(tag), tag);
        }
        assertEquals(advanceOf(vf, 'A'), advanceOf(tidy, 'A'));
    }

    private Path pdfWith(byte[] fontBytes, boolean cid, String name) throws Exception {
        Path in = dir.resolve(name);
        try (PDDocument d = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.A6);
            d.addPage(page);
            PDFont font = cid
                    ? PDType0Font.load(d, new ByteArrayInputStream(fontBytes), false)
                    : PDTrueTypeFont.load(d, new ByteArrayInputStream(fontBytes), WinAnsiEncoding.INSTANCE);
            try (PDPageContentStream cs = new PDPageContentStream(d, page)) {
                cs.beginText();
                cs.setFont(font, 12);
                cs.newLineAtOffset(20, 200);
                cs.showText("Hello");
                cs.endText();
            }
            d.save(in.toFile());
        }
        return in;
    }

    private static byte[] programOf(PDDocument d) throws Exception {
        var res = d.getPage(0).getResources();
        PDFont f = res.getFont(res.getFontNames().iterator().next());
        PDFontDescriptor fd = f instanceof PDType0Font t0
                ? t0.getDescendantFont().getFontDescriptor() : f.getFontDescriptor();
        COSStream s = fd.getFontFile2().getCOSObject();
        try (InputStream in = s.createInputStream()) {
            return in.readAllBytes();
        }
    }

    @Test
    void anOptimizedPdfKeepsItsVariableFontProgramByteForByte() throws Exception {
        byte[] vf = injectedVf(liberation());
        for (boolean cid : new boolean[] {false, true}) {
            Path in = pdfWith(vf, cid, cid ? "vf-cid.pdf" : "vf-simple.pdf");
            Path out = dir.resolve((cid ? "vf-cid" : "vf-simple") + "-out.pdf");
            PdfOptimizer.optimize(in, out, PdfOptimizer.Options.defaults().alwaysRewrite(true));
            try (PDDocument d = Loader.loadPDF(out.toFile())) {
                assertEquals("Hello", new PDFTextStripper().getText(d).strip());
                byte[] program = programOf(d);
                assertArrayEquals(vf, program);
                assertEquals(advanceOf(vf, 'H'), advanceOf(program, 'H'));
                try (TrueTypeFont t = new TTFParser(true).parse(new RandomAccessReadBuffer(program))) {
                    int z = t.getUnicodeCmapLookup().getGlyphId('Z');
                    assertTrue(t.getGlyph().getGlyph(z).getNumberOfContours() != 0);
                }
            }
            assertTrue(Files.size(out) > 0);
        }
    }
}

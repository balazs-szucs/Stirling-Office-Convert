package stirling.software.officeconvert.svg;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

import org.apache.fontbox.ttf.TTFParser;
import org.apache.fontbox.ttf.TrueTypeFont;
import org.apache.pdfbox.io.RandomAccessReadBuffer;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.font.PDTrueTypeFont;
import org.apache.pdfbox.pdmodel.font.encoding.WinAnsiEncoding;
import org.junit.jupiter.api.Test;

class SvgFontsTest {

    @Test
    void codePointsABrowserWouldJoinToTheirNeighbourAreDrawnAsOutlines() {
        assertTrue(SvgFonts.shaped(0x1033));
        assertTrue(SvgFonts.shaped(0x0301));
        assertTrue(SvgFonts.shaped(0x200D));
        assertFalse(SvgFonts.shaped('A'));
        assertFalse(SvgFonts.shaped(0x0627));
        assertFalse(SvgFonts.shaped(0x4E2D));
    }

    @Test
    void aFaceWithAnSvgTableKeepsItsWholeProgram() throws Exception {
        byte[] liberation;
        try (InputStream in = PDDocument.class.getResourceAsStream(
                "/org/apache/pdfbox/resources/ttf/LiberationSans-Regular.ttf")) {
            liberation = in.readAllBytes();
        }
        int gidA;
        try (TrueTypeFont parsed = new TTFParser(true).parse(new RandomAccessReadBuffer(liberation))) {
            gidA = parsed.getUnicodeCmapLookup().getGlyphId('A');
        }
        byte[] svgFont = withSvgTable(liberation, gidA);
        try (PDDocument doc = new PDDocument()) {
            PDTrueTypeFont font = PDTrueTypeFont.load(doc, new ByteArrayInputStream(svgFont),
                    WinAnsiEncoding.INSTANCE);
            TrueTypeFont web = new TTFParser(true).parse(new RandomAccessReadBuffer(svgFont));
            SvgFonts outer = new SvgFonts(null);
            SvgFonts.Face face = outer.new Face(font, "f0", web, svgFont,
                    web.getUnicodeCmapLookup(), 1f);
            face.used.add((int) 'A');
            // Subsetting would drop the SVG table; the whole program is kept.
            assertSame(svgFont, face.subset());
        }
    }

    private static byte[] withSvgTable(byte[] font, int gid) {
        ByteBuffer in = ByteBuffer.wrap(font);
        int n = in.getShort(4) & 0xFFFF;
        Map<String, byte[]> entries = new LinkedHashMap<>();
        for (int i = 0; i < n; i++) {
            int r = 12 + 16 * i;
            String tag = new String(font, r, 4, StandardCharsets.ISO_8859_1);
            int off = in.getInt(r + 8);
            int len = in.getInt(r + 12);
            entries.put(tag, Arrays.copyOfRange(font, off, off + len));
        }
        byte[] doc = "<svg xmlns=\"http://www.w3.org/2000/svg\"><rect width=\"10\" height=\"10\"/></svg>"
                .getBytes(StandardCharsets.UTF_8);
        int indexAt = 8;
        int docAt = indexAt + 2 + 12;
        ByteBuffer svg = ByteBuffer.allocate(docAt + 2 + doc.length);
        svg.putShort(0, (short) 0);
        svg.putInt(2, indexAt);
        svg.putShort(indexAt, (short) 1);
        svg.putShort(indexAt + 2, (short) gid);
        svg.putShort(indexAt + 4, (short) gid);
        svg.putInt(indexAt + 6, docAt);
        svg.putInt(indexAt + 10, 2 + doc.length);
        svg.putShort(docAt, (short) 0);
        svg.put(docAt + 2, doc);
        entries.put("SVG ", svg.array());
        int count = entries.size();
        long size = 12L + 16L * count;
        for (byte[] t : entries.values()) {
            size += t.length + 3L & ~3L;
        }
        byte[] out = new byte[(int) size];
        ByteBuffer b = ByteBuffer.wrap(out);
        b.putInt(0, in.getInt(0));
        b.putShort(4, (short) count);
        int entry = 31 - Integer.numberOfLeadingZeros(count);
        b.putShort(6, (short) (16 << entry));
        b.putShort(8, (short) entry);
        b.putShort(10, (short) (count * 16 - (16 << entry)));
        int at = 12 + 16 * count;
        int r = 12;
        int headAt = -1;
        for (Map.Entry<String, byte[]> e : entries.entrySet()) {
            byte[] data = e.getValue();
            System.arraycopy(data, 0, out, at, data.length);
            if (e.getKey().equals("head")) {
                headAt = at;
            }
            b.put(r, e.getKey().getBytes(StandardCharsets.ISO_8859_1));
            b.putInt(r + 4, sum(out, at, data.length));
            b.putInt(r + 8, at);
            b.putInt(r + 12, data.length);
            r += 16;
            at += data.length + 3 & ~3;
        }
        if (headAt >= 0) {
            b.putInt(headAt + 8, 0);
            b.putInt(headAt + 8, 0xB1B0AFBA - sum(out, 0, out.length));
        }
        return out;
    }

    private static int sum(byte[] data, int from, int length) {
        int total = 0;
        int end = from + length;
        for (int i = from; i < end; i += 4) {
            int v = 0;
            for (int k = 0; k < 4; k++) {
                v = v << 8 | (i + k < end ? data[i + k] & 0xFF : 0);
            }
            total += v;
        }
        return total;
    }
}

package stirling.software.officeconvert.fonts;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.util.BitSet;
import java.util.Map;
import java.util.TreeMap;

import org.apache.fontbox.ttf.CmapSubtable;
import org.apache.fontbox.ttf.KerningSubtable;
import org.apache.fontbox.ttf.TTFParser;
import org.apache.fontbox.ttf.TrueTypeFont;
import org.apache.pdfbox.io.RandomAccessReadBuffer;
import org.apache.pdfbox.pdmodel.font.PDTrueTypeFont;
import org.junit.jupiter.api.Test;

class KernPairsTest {

    private static final class Bytes {

        private final ByteArrayOutputStream out = new ByteArrayOutputStream();

        Bytes u16(int... values) {
            for (int v : values) {
                out.write(v >> 8 & 0xFF);
                out.write(v & 0xFF);
            }
            return this;
        }

        Bytes tag(String t) {
            for (char c : t.toCharArray()) {
                out.write(c);
            }
            return this;
        }

        byte[] bytes() {
            return out.toByteArray();
        }
    }

    // pairs (5,7,-50), (5,8,10), (9,11,-30) in one format 0 subtable
    private static byte[] kern() {
        return new Bytes()
                .u16(0, 1)
                .u16(0, 32, 1, 3, 12, 1, 6)
                .u16(5, 7, -50 & 0xFFFF)
                .u16(5, 8, 10)
                .u16(9, 11, -30 & 0xFFFF)
                .bytes();
    }

    // A 'kern' feature with a glyph pair list (5 then 7: -50) and, behind an extension, class
    // pairs (9 then 11-12: -30); the same layout as the topdf GposKerning fixture.
    private static byte[] gpos() {
        return new Bytes()
                .u16(1, 0, 10, 12, 28)
                .u16(0)
                .u16(1).tag("kern").u16(8)
                .u16(0, 2, 0, 1)
                .u16(2, 6, 38)
                .u16(2, 0, 1, 8)
                .u16(1, 12, 4, 0, 1, 18)
                .u16(1, 1, 5)
                .u16(1, 7, -50 & 0xFFFF)
                .u16(9, 0, 1, 8)
                .u16(1, 2, 0, 8)
                .u16(2, 24, 4, 0, 30, 38, 2, 2)
                .u16(0, 0, 0, -30 & 0xFFFF)
                .u16(1, 1, 9)
                .u16(1, 9, 1, 1)
                .u16(2, 1, 11, 12, 1)
                .bytes();
    }

    private static Map<Long, Integer> pairs(byte[] kern) {
        Map<Long, Integer> out = new TreeMap<>();
        ByteBuffer b = ByteBuffer.wrap(kern);
        assertEquals(0, b.getShort(0));
        int subtables = b.getShort(2) & 0xFFFF;
        int at = 4;
        for (int s = 0; s < subtables; s++) {
            assertEquals(0, b.getShort(at));
            int length = b.getShort(at + 2) & 0xFFFF;
            int n = b.getShort(at + 6) & 0xFFFF;
            int pow2 = 1;
            while (pow2 * 2 <= n) {
                pow2 *= 2;
            }
            assertEquals(pow2 * 6, b.getShort(at + 8) & 0xFFFF);
            assertEquals(n * 6 - pow2 * 6, b.getShort(at + 12) & 0xFFFF);
            assertEquals(14 + 6 * n, length);
            for (int i = 0; i < n; i++) {
                int p = at + 14 + i * 6;
                long key = (long) (b.getShort(p) & 0xFFFF) << 32 | b.getShort(p + 2) & 0xFFFF;
                out.put(key, (int) b.getShort(p + 4));
            }
            at += length;
        }
        return out;
    }

    private static long key(int l, int r) {
        return (long) l << 32 | r;
    }

    @Test
    void pruneRemapsPairsAndDropsThoseWhoseGlyphsDoNotSurvive() {
        Map<Integer, Integer> remap = Map.of(5, 2, 7, 3, 9, 4, 11, 5);
        byte[] out = KernPairs.prune(kern(), g -> remap.getOrDefault(g, -1));
        assertNotNull(out);
        assertEquals(Map.of(key(2, 3), -50, key(4, 5), -30), pairs(out));
    }

    @Test
    void pruneReportsEmptyWhenNothingSurvivesAndNullWhenItCannotRewrite() {
        byte[] empty = KernPairs.prune(kern(), g -> -1);
        assertNotNull(empty);
        assertEquals(0, empty.length);
        byte[] version1 = kern();
        version1[0] = 0;
        version1[1] = 1;
        assertNull(KernPairs.prune(version1, g -> g));
        assertNull(KernPairs.prune(new byte[] {0, 0, 0, 1, 0, 0, 0, 20, 0, 1, 0, 3}, g -> g));
        assertNull(KernPairs.prune(null, g -> g));
    }

    @Test
    void gposPairsBecomeAKernTable() {
        BitSet survivors = new BitSet();
        survivors.set(5);
        survivors.set(7);
        survivors.set(8);
        survivors.set(9);
        survivors.set(11);
        survivors.set(12);
        survivors.set(13);
        byte[] synth = KernPairs.fromGpos(gpos(), g -> g == 12 ? -1 : g, survivors);
        assertNotNull(synth);
        assertEquals(Map.of(key(5, 7), -50, key(9, 11), -30), pairs(synth));
        byte[] all = KernPairs.fromGpos(gpos(), g -> g, survivors);
        assertNotNull(all);
        assertEquals(Map.of(key(5, 7), -50, key(9, 11), -30, key(9, 12), -30), pairs(all));
    }

    @Test
    void damagedGposGivesNoTableInsteadOfFailing() {
        BitSet survivors = new BitSet();
        survivors.set(5);
        survivors.set(7);
        byte[] data = gpos();
        for (int cut = 0; cut < data.length; cut++) {
            KernPairs.fromGpos(java.util.Arrays.copyOf(data, cut), g -> g, survivors);
        }
        for (int i = 10; i < data.length; i += 2) {
            byte[] copy = data.clone();
            copy[i] = (byte) 0xFF;
            KernPairs.fromGpos(copy, g -> g, survivors);
        }
        assertNull(KernPairs.fromGpos(new byte[4], g -> g, survivors));
        assertNull(KernPairs.fromGpos(gpos(), g -> -1, survivors));
    }

    @Test
    void gposSynthesisReproducesTheKernPairsOfRetainedGlyphsInALiberation() throws Exception {
        byte[] font;
        try (InputStream in = PDTrueTypeFont.class.getResourceAsStream(
                "/org/apache/pdfbox/resources/ttf/LiberationSans-Regular.ttf")) {
            font = in.readAllBytes();
        }
        String text = "The quick brown fox jumps over the lazy dog AVAToTeWaY";
        BitSet keep = new BitSet();
        keep.set(0);
        Map<Long, Integer> expected = new TreeMap<>();
        byte[] synth;
        try (TrueTypeFont t = new TTFParser(true).parse(new RandomAccessReadBuffer(font))) {
            CmapSubtable cmap = t.getCmap().getSubtable(3, 1);
            for (char c : text.toCharArray()) {
                keep.set(cmap.getGlyphId(c));
            }
            KerningSubtable kern = t.getKerning().getHorizontalKerningSubtable();
            for (int l = keep.nextSetBit(0); l >= 0; l = keep.nextSetBit(l + 1)) {
                for (int r = keep.nextSetBit(0); r >= 0; r = keep.nextSetBit(r + 1)) {
                    int v = kern.getKerning(l, r);
                    if (v != 0) {
                        expected.put(key(l, r), v);
                    }
                }
            }
            assertTrue(expected.size() > 40, expected.size() + " pairs");
            synth = KernPairs.fromGpos(t.getTableBytes(t.getTableMap().get("GPOS")),
                    g -> keep.get(g) ? g : -1, keep);
        }
        assertNotNull(synth);
        assertEquals(expected, pairs(synth));
        // and the same pairs survive pruning the kern table itself
        byte[] pruned;
        try (TrueTypeFont t = new TTFParser(true).parse(new RandomAccessReadBuffer(font))) {
            pruned = KernPairs.prune(t.getTableBytes(t.getTableMap().get("kern")), g -> keep.get(g) ? g : -1);
        }
        assertNotNull(pruned);
        assertArrayEquals(synth, pruned);
    }
}

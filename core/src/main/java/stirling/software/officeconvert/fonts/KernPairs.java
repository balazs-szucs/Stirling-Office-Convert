package stirling.software.officeconvert.fonts;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntUnaryOperator;

/**
 * Kerning pair advances carried across a glyph subset: pruned and remapped from an existing
 * {@code kern} table, or synthesized as a {@code kern} table from the {@code kern} feature of
 * GPOS PairPos lookups when the font has no (usable) {@code kern} table.
 *
 * <p>Glyph mapping is caller supplied: {@code remap} takes a glyph id in the source font and
 * returns its glyph id in the subset font, or a negative value when the glyph does not survive.
 */
public final class KernPairs {

    private static final int MAX_FEATURES = 1024;

    private static final int MAX_LOOKUPS = 1024;

    private static final int MAX_SUBTABLES = 512;

    /** Survivor pairs enumerated for a class-based PairPos subtable are capped at this count. */
    private static final int MAX_CLASS_SURVIVORS = 2048;

    private KernPairs() {}

    /**
     * Rebuilds a version 0 {@code kern} table keeping only pairs whose glyphs both survive
     * {@code remap}, with glyph ids replaced by their mapped values. Subtable order and coverage
     * flags are preserved; pairs are sorted within each subtable.
     *
     * @return the rebuilt table, an empty array when the table is well formed but no pair
     *         survives, or {@code null} when the table is malformed or uses a form this method
     *         does not rewrite (a GID-preserving caller may keep such a table verbatim)
     */
    public static byte[] prune(byte[] kern, IntUnaryOperator remap) {
        if (kern == null || remap == null) {
            return null;
        }
        try {
            return prune0(kern, remap);
        } catch (RuntimeException e) {
            return null;
        }
    }

    /**
     * Synthesizes a version 0 {@code kern} table (one horizontal format 0 subtable) from the
     * PairPos lookups of the GPOS {@code kern} feature, keeping pairs whose glyphs both survive.
     * First-lookup-wins, matching how the pairs are read back. Class-based subtables are expanded
     * over {@code survivors} (source glyph ids that survive {@code remap}).
     *
     * @return the synthesized table, or {@code null} when GPOS carries no usable kern pairs
     */
    public static byte[] fromGpos(byte[] gpos, IntUnaryOperator remap, BitSet survivors) {
        if (gpos == null || remap == null || survivors == null) {
            return null;
        }
        try {
            return fromGpos0(gpos, remap, survivors);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static byte[] prune0(byte[] kern, IntUnaryOperator remap) {
        if (u16(kern, 0) != 0) {
            return null;
        }
        int subtables = u16(kern, 2);
        if (subtables > MAX_SUBTABLES) {
            return null;
        }
        List<Integer> covs = new ArrayList<>();
        List<List<int[]>> subs = new ArrayList<>();
        int at = 4;
        for (int s = 0; s < subtables; s++) {
            if (u16(kern, at) != 0) {
                return null;
            }
            int length = u16(kern, at + 2);
            int coverage = u16(kern, at + 4);
            if (length < 14 || at + length > kern.length) {
                return null;
            }
            int pairs = u16(kern, at + 6);
            if (14L + 6L * pairs > length) {
                return null;
            }
            List<int[]> sub = new ArrayList<>();
            for (int i = 0; i < pairs; i++) {
                int p = at + 14 + i * 6;
                int l = remap.applyAsInt(u16(kern, p));
                int r = remap.applyAsInt(u16(kern, p + 2));
                if (l < 0 || r < 0 || l > 0xFFFF || r > 0xFFFF) {
                    continue;
                }
                sub.add(new int[] {l, r, (short) u16(kern, p + 4)});
            }
            if (!sub.isEmpty()) {
                sub.sort(Comparator.comparingInt((int[] p) -> p[0]).thenComparingInt(p -> p[1]));
                covs.add(coverage);
                subs.add(sub);
            }
            at += length;
        }
        if (subs.isEmpty()) {
            return new byte[0];
        }
        return table(covs, subs);
    }

    private static byte[] fromGpos0(byte[] gpos, IntUnaryOperator remap, BitSet survivors) {
        if (gpos.length < 10 || u16(gpos, 0) != 1) {
            return null;
        }
        List<Integer> pairTables = pairTables(gpos);
        if (pairTables.isEmpty()) {
            return null;
        }
        int[] survivorGids = survivors.stream().toArray();
        Map<Long, Integer> pairs = new LinkedHashMap<>();
        for (int sub : pairTables) {
            int format = u16(gpos, sub);
            int vf1 = u16(gpos, sub + 4);
            int vf2 = u16(gpos, sub + 6);
            if ((vf1 & 4) == 0) {
                continue;
            }
            if (format == 1) {
                format1(gpos, sub, vf1, vf2, remap, pairs);
            } else if (format == 2 && survivorGids.length <= MAX_CLASS_SURVIVORS) {
                format2(gpos, sub, vf1, vf2, remap, survivorGids, pairs);
            }
        }
        List<int[]> kept = new ArrayList<>();
        for (Map.Entry<Long, Integer> e : pairs.entrySet()) {
            int value = e.getValue();
            if (value == 0) {
                continue;
            }
            kept.add(new int[] {(int) (e.getKey() >> 32), (int) (long) e.getKey(), value});
        }
        if (kept.isEmpty()) {
            return null;
        }
        kept.sort(Comparator.comparingInt((int[] p) -> p[0]).thenComparingInt(p -> p[1]));
        if (kept.size() > 0xFFFF) {
            kept = kept.subList(0, 0xFFFF);
        }
        return table(List.of(1), List.of(kept));
    }

    private static List<Integer> pairTables(byte[] gpos) {
        int features = u16(gpos, 6);
        int lookups = u16(gpos, 8);
        List<Integer> indices = new ArrayList<>();
        int featureCount = u16(gpos, features);
        for (int i = 0; i < featureCount && i < MAX_FEATURES; i++) {
            int rec = features + 2 + i * 6;
            String tag = new String(gpos, rec, 4, java.nio.charset.StandardCharsets.ISO_8859_1);
            if (!"kern".equals(tag)) {
                continue;
            }
            int feature = features + u16(gpos, rec + 4);
            int count = u16(gpos, feature + 2);
            for (int j = 0; j < count && j < MAX_LOOKUPS; j++) {
                int index = u16(gpos, feature + 4 + j * 2);
                if (!indices.contains(index)) {
                    indices.add(index);
                }
            }
        }
        indices.sort(null);
        int lookupCount = u16(gpos, lookups);
        List<Integer> tables = new ArrayList<>();
        for (int index : indices) {
            if (index >= lookupCount || tables.size() >= MAX_SUBTABLES) {
                continue;
            }
            int lookup = lookups + u16(gpos, lookups + 2 + index * 2);
            int type = u16(gpos, lookup);
            int subtables = u16(gpos, lookup + 4);
            for (int s = 0; s < subtables && tables.size() < MAX_SUBTABLES; s++) {
                int sub = lookup + u16(gpos, lookup + 6 + s * 2);
                int subType = type;
                if (type == 9 && u16(gpos, sub) == 1) {
                    subType = u16(gpos, sub + 2);
                    sub = sub + (int) u32(gpos, sub + 4);
                }
                if (subType == 2 && (u16(gpos, sub) == 1 || u16(gpos, sub) == 2)) {
                    tables.add(sub);
                }
            }
        }
        return tables;
    }

    private static void format1(byte[] gpos, int sub, int vf1, int vf2, IntUnaryOperator remap,
            Map<Long, Integer> pairs) {
        int coverageAt = sub + u16(gpos, sub + 2);
        int count = coverageCount(gpos, coverageAt);
        int xAdvanceAt = xAdvanceOffset(vf1);
        int record = 2 + valueSize(vf1) + valueSize(vf2);
        if ((vf1 & 4) == 0) {
            return;
        }
        for (int ci = 0; ci < count; ci++) {
            int left = coverageGlyph(gpos, coverageAt, ci);
            int mappedLeft = left <= 0 ? -1 : remap.applyAsInt(left);
            if (mappedLeft < 0) {
                continue;
            }
            int set = sub + u16(gpos, sub + 10 + ci * 2);
            int entries = u16(gpos, set);
            for (int i = 0; i < entries; i++) {
                int at = set + 2 + i * record;
                int right = u16(gpos, at);
                int mappedRight = right <= 0 ? -1 : remap.applyAsInt(right);
                if (mappedRight < 0 || mappedLeft > 0xFFFF || mappedRight > 0xFFFF) {
                    continue;
                }
                int value = (short) u16(gpos, at + 2 + xAdvanceAt);
                pairs.putIfAbsent(key(mappedLeft, mappedRight), value);
            }
        }
    }

    private static void format2(byte[] gpos, int sub, int vf1, int vf2, IntUnaryOperator remap,
            int[] survivors, Map<Long, Integer> pairs) {
        int class1At = sub + u16(gpos, sub + 8);
        int class2At = sub + u16(gpos, sub + 10);
        int class1Count = u16(gpos, sub + 12);
        int class2Count = u16(gpos, sub + 14);
        int xAdvanceAt = xAdvanceOffset(vf1);
        int record = valueSize(vf1) + valueSize(vf2);
        for (int left : survivors) {
            if (left <= 0) {
                continue;
            }
            int mappedLeft = remap.applyAsInt(left);
            if (mappedLeft < 0 || mappedLeft > 0xFFFF) {
                continue;
            }
            int c1 = classOf(gpos, class1At, left);
            if (c1 >= class1Count) {
                continue;
            }
            for (int right : survivors) {
                if (right <= 0) {
                    continue;
                }
                int mappedRight = remap.applyAsInt(right);
                if (mappedRight < 0 || mappedRight > 0xFFFF) {
                    continue;
                }
                int c2 = classOf(gpos, class2At, right);
                if (c2 >= class2Count) {
                    continue;
                }
                int at = sub + 16 + (c1 * class2Count + c2) * record;
                int value = (short) u16(gpos, at + xAdvanceAt);
                pairs.putIfAbsent(key(mappedLeft, mappedRight), value);
            }
        }
    }

    private static long key(int left, int right) {
        return (long) left << 32 | right & 0xFFFFFFFFL;
    }

    private static int valueSize(int format) {
        return Integer.bitCount(format & 0xFF) * 2;
    }

    private static int xAdvanceOffset(int format) {
        int offset = 0;
        if ((format & 1) != 0) {
            offset += 2;
        }
        if ((format & 2) != 0) {
            offset += 2;
        }
        return offset;
    }

    private static int coverageCount(byte[] data, int table) {
        int format = u16(data, table);
        int count = u16(data, table + 2);
        if (format == 1) {
            return count;
        }
        if (format != 2) {
            throw new IndexOutOfBoundsException("coverage format " + format);
        }
        int total = 0;
        for (int i = 0; i < count; i++) {
            int at = table + 4 + i * 6;
            total += u16(data, at + 2) - u16(data, at) + 1;
        }
        return total;
    }

    private static int coverageGlyph(byte[] data, int table, int index) {
        int format = u16(data, table);
        int count = u16(data, table + 2);
        if (index < 0) {
            throw new IndexOutOfBoundsException("coverage index " + index);
        }
        if (format == 1) {
            if (index >= count) {
                throw new IndexOutOfBoundsException("coverage index " + index);
            }
            return u16(data, table + 4 + index * 2);
        }
        if (format != 2) {
            throw new IndexOutOfBoundsException("coverage format " + format);
        }
        for (int i = 0; i < count; i++) {
            int at = table + 4 + i * 6;
            int start = u16(data, at);
            int span = u16(data, at + 2) - start + 1;
            int coverageIndex = u16(data, at + 4);
            if (index >= coverageIndex && index < coverageIndex + span) {
                return start + (index - coverageIndex);
            }
        }
        throw new IndexOutOfBoundsException("coverage range index " + index);
    }

    private static int classOf(byte[] data, int table, int glyph) {
        int format = u16(data, table);
        if (format == 1) {
            int start = u16(data, table + 2);
            int count = u16(data, table + 4);
            return glyph >= start && glyph < start + count ? u16(data, table + 6 + (glyph - start) * 2) : 0;
        }
        if (format == 2) {
            int count = u16(data, table + 2);
            int lo = 0;
            int hi = count - 1;
            while (lo <= hi) {
                int mid = (lo + hi) >>> 1;
                int at = table + 4 + mid * 6;
                if (glyph < u16(data, at)) {
                    hi = mid - 1;
                } else if (glyph > u16(data, at + 2)) {
                    lo = mid + 1;
                } else {
                    return u16(data, at + 4);
                }
            }
        }
        return 0;
    }

    private static byte[] table(List<Integer> coverages, List<List<int[]>> subs) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        write16(out, 0);
        write16(out, subs.size());
        for (int s = 0; s < subs.size(); s++) {
            List<int[]> pairs = subs.get(s);
            int n = pairs.size();
            int pow2 = 1;
            int selector = 0;
            while (pow2 * 2 <= n) {
                pow2 *= 2;
                selector++;
            }
            write16(out, 0);
            write16(out, 14 + 6 * n);
            write16(out, coverages.get(s));
            write16(out, n);
            write16(out, pow2 * 6);
            write16(out, selector);
            write16(out, n * 6 - pow2 * 6);
            for (int[] p : pairs) {
                write16(out, p[0]);
                write16(out, p[1]);
                write16(out, p[2]);
            }
        }
        return out.toByteArray();
    }

    private static int u16(byte[] data, int at) {
        if (at < 0 || at + 2 > data.length) {
            throw new IndexOutOfBoundsException("offset " + at);
        }
        return (data[at] & 0xFF) << 8 | data[at + 1] & 0xFF;
    }

    private static long u32(byte[] data, int at) {
        return (long) u16(data, at) << 16 | u16(data, at + 2);
    }

    private static void write16(ByteArrayOutputStream out, int value) {
        out.write(value >> 8 & 0xFF);
        out.write(value & 0xFF);
    }
}

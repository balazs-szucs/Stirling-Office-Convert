package stirling.software.officeconvert.optimize;

import java.io.ByteArrayOutputStream;
import java.util.List;

/**
 * Linearization hint-table stream contents (PDF 32000 Annex F), bit-packed MSB-first.
 *
 * <p>Layout mirrors the reference writer model: a page-offset table, then a shared-object
 * table, then an optional generic (outlines) table. All offsets stored here disregard the hint
 * stream itself (pass-1 offsets); readers add the hint length to offsets at or after the hint
 * stream. Each row of a vector field is flushed to a byte boundary.
 */
final class HintTable {

    private HintTable() {}

    /** One page's hint entry: private-object count, their total written length, shared ids used. */
    record PageHint(int nobjects, long pageLength, List<Integer> sharedIds) {}

    /** Optional generic table (outlines in the first-page section). */
    record Generic(int firstObject, long firstObjectOffset, int nobjects, long groupLength) {}

    /** Built hint content plus the byte offsets of its shared and generic subtables. */
    record Built(byte[] content, int sharedOffset, int outlineOffset) {}

    static int nbits(int value) {
        int bits = 0;
        while (value != 0) {
            bits++;
            value >>>= 1;
        }
        return bits;
    }

    private static final class Bits {
        private final ByteArrayOutputStream out = new ByteArrayOutputStream();
        private int pending;
        private int fill;

        void write(long value, int bits) {
            for (int i = bits - 1; i >= 0; i--) {
                pending = (pending << 1) | (int) ((value >>> i) & 1);
                if (++fill == 8) {
                    out.write(pending);
                    pending = 0;
                    fill = 0;
                }
            }
        }

        void flushRow() {
            if (fill != 0) {
                out.write(pending << (8 - fill));
                pending = 0;
                fill = 0;
            }
        }

        byte[] bytes() {
            flushRow();
            return out.toByteArray();
        }

        int size() {
            return out.size() + (fill == 0 ? 0 : 1);
        }
    }

    private static void vectorInt(Bits bits, int[] values, int width) {
        for (int v : values) {
            bits.write(v, width);
        }
        bits.flushRow();
    }

    private static void vectorLong(Bits bits, long[] values, int width) {
        for (long v : values) {
            bits.write(v, width);
        }
        bits.flushRow();
    }

    /**
     * @param pages per-page hints in page order (first page shared ids are written as none)
     * @param firstPageOffset pass-1 offset of the first page object
     * @param sharedLengths written length of each shared-table entry, in shared-table order
     * @param firstSharedObject object number of shared entry {@code nsharedFirstPage}, or 0
     * @param firstSharedOffset pass-1 offset of that object, or 0
     * @param nsharedFirstPage shared entries that form the first-page section (page 0 group)
     * @param outline generic outlines table, or null
     */
    static Built build(List<PageHint> pages, long firstPageOffset, List<Long> sharedLengths,
            int firstSharedObject, long firstSharedOffset, int nsharedFirstPage, Generic outline) {
        int npages = pages.size();
        int minNobjects = Integer.MAX_VALUE;
        int maxNobjects = 0;
        long minLength = Long.MAX_VALUE;
        long maxLength = 0;
        int maxShared = 0;
        for (PageHint p : pages) {
            minNobjects = Math.min(minNobjects, p.nobjects());
            maxNobjects = Math.max(maxNobjects, p.nobjects());
            minLength = Math.min(minLength, p.pageLength());
            maxLength = Math.max(maxLength, p.pageLength());
            maxShared = Math.max(maxShared, p.sharedIds().size());
        }
        int totalShared = sharedLengths.size();
        long minGroup = Long.MAX_VALUE;
        long maxGroup = 0;
        for (long len : sharedLengths) {
            minGroup = Math.min(minGroup, len);
            maxGroup = Math.max(maxGroup, len);
        }
        if (totalShared == 0) {
            minGroup = 0;
        }
        int bitsDeltaNobjects = nbits(maxNobjects - minNobjects);
        int bitsDeltaLength = nbits((int) (maxLength - minLength));
        int bitsNshared = nbits(maxShared);
        int bitsSharedId = nbits(totalShared);
        int bitsDeltaGroup = nbits((int) (maxGroup - minGroup));

        Bits bits = new Bits();
        // Page-offset table header (13 fields).
        bits.write(minNobjects, 32);
        bits.write(firstPageOffset, 32);
        bits.write(bitsDeltaNobjects, 16);
        bits.write(minLength, 32);
        bits.write(bitsDeltaLength, 16);
        bits.write(0, 32); // min content offset (always 0, per qpdf/Acrobat practice)
        bits.write(0, 16); // nbits delta content offset
        bits.write(minLength, 32); // min content length mirrors min page length
        bits.write(bitsDeltaLength, 16);
        bits.write(bitsNshared, 16);
        bits.write(bitsSharedId, 16);
        bits.write(0, 16); // nbits shared numerator (numerators are all zero)
        bits.write(4, 16); // shared denominator
        int[] deltaNobjects = new int[npages];
        long[] deltaLength = new long[npages];
        int[] nshared = new int[npages];
        for (int i = 0; i < npages; i++) {
            PageHint p = pages.get(i);
            deltaNobjects[i] = p.nobjects() - minNobjects;
            deltaLength[i] = p.pageLength() - minLength;
            nshared[i] = i == 0 ? 0 : p.sharedIds().size();
        }
        vectorInt(bits, deltaNobjects, bitsDeltaNobjects);
        vectorLong(bits, deltaLength, bitsDeltaLength);
        vectorInt(bits, nshared, bitsNshared);
        for (int i = 1; i < npages; i++) {
            for (int id : pages.get(i).sharedIds()) {
                bits.write(id, bitsSharedId);
            }
        }
        bits.flushRow();
        // Shared numerators: zero bits per identifier, row flush only.
        bits.flushRow();
        vectorLong(bits, new long[npages], 0); // delta content offset
        vectorLong(bits, deltaLength, bitsDeltaLength); // delta content length mirrors page length

        int sharedOffset = bits.size();
        // Shared-object table header (7 fields).
        bits.write(firstSharedObject, 32);
        bits.write(firstSharedOffset, 32);
        bits.write(nsharedFirstPage, 32);
        bits.write(totalShared, 32);
        bits.write(0, 16); // nbits nobjects (groups hold one object each)
        bits.write(minGroup, 32);
        bits.write(bitsDeltaGroup, 16);
        long[] deltaGroup = new long[totalShared];
        for (int i = 0; i < totalShared; i++) {
            deltaGroup[i] = sharedLengths.get(i) - minGroup;
        }
        vectorLong(bits, deltaGroup, bitsDeltaGroup);
        vectorInt(bits, new int[totalShared], 1); // signature present flags, all zero
        int outlineOffset = -1;
        if (outline != null) {
            outlineOffset = bits.size();
            bits.write(outline.firstObject(), 32);
            bits.write(outline.firstObjectOffset(), 32);
            bits.write(outline.nobjects(), 32);
            bits.write(outline.groupLength(), 32);
            bits.flushRow();
        }
        return new Built(bits.bytes(), sharedOffset, outlineOffset);
    }
}

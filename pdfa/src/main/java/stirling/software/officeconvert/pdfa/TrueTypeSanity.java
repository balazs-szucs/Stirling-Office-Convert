package stirling.software.officeconvert.pdfa;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.font.PDFontDescriptor;

final class TrueTypeSanity {

    private TrueTypeSanity() {}

    record Entry(String tag, int at, int offset, int length) {}

    static boolean sane(PDFontDescriptor fd) {
        if (fd == null || fd.getFontFile2() == null) {
            return true;
        }
        COSStream s = fd.getFontFile2().getCOSObject();
        byte[] b = StreamFixer.read(s);
        return b != null && sane(b);
    }

    static boolean cffOutlines(PDFontDescriptor fd) {
        if (fd == null || fd.getFontFile2() == null) {
            return false;
        }
        byte[] b = StreamFixer.read(fd.getFontFile2().getCOSObject());
        return b != null && b.length >= 4 && b[0] == 'O' && b[1] == 'T' && b[2] == 'T' && b[3] == 'O';
    }

    static byte[] program(PDFontDescriptor fd) {
        if (fd == null || fd.getFontFile2() == null) {
            return null;
        }
        return StreamFixer.read(fd.getFontFile2().getCOSObject());
    }

    static boolean sane(byte[] b) {
        List<Entry> entries = entries(b);
        if (entries == null) {
            return false;
        }
        Map<String, Entry> dir = byTag(entries);
        ByteBuffer buf = ByteBuffer.wrap(b);
        Entry head = dir.get("head");
        Entry hhea = dir.get("hhea");
        Entry maxp = dir.get("maxp");
        Entry hmtx = dir.get("hmtx");
        Entry post = dir.get("post");
        if (head == null || head.length() < 54 || hhea == null || hhea.length() < 36 || maxp == null
                || maxp.length() < 6 || hmtx == null || post != null && post.length() < 32) {
            return false;
        }
        int unitsPerEm = buf.getShort(head.offset() + 18) & 0xFFFF;
        int glyphs = buf.getShort(maxp.offset() + 4) & 0xFFFF;
        int metrics = buf.getShort(hhea.offset() + 34) & 0xFFFF;
        if (!(unitsPerEm >= 16 && unitsPerEm <= 16384 && glyphs > 0 && metrics > 0 && metrics <= glyphs
                && hmtx.length() >= 4L * metrics)) {
            return false;
        }
        if (isTtc(b)) {
            return true;
        }
        return locaOk(b, buf, dir, glyphs) && checksumsOk(b, buf, entries);
    }

    // Cross-table consistency a present-glyph check cannot see: maxp.numGlyphs
    // against the loca entry count for head.indexToLocFormat, loca offsets
    // monotonic and inside glyf with the last one ending the table, and (for
    // CFF-flavoured programs) CharStrings INDEX offsets. Readers that slice
    // glyf by loca (or CharStrings by the INDEX) draw garbage or nothing for
    // such programs while cmap and hmtx still claim the glyphs, so FontCheck
    // substitutes instead of rebuilding from the broken program.
    static boolean structurallyBroken(PDFontDescriptor fd) {
        byte[] b = program(fd);
        return b != null && structurallyBroken(b);
    }

    static boolean structurallyBroken(byte[] b) {
        if (isTtc(b)) {
            return false;
        }
        List<Entry> entries = entries(b);
        if (entries == null) {
            return true;
        }
        Map<String, Entry> dir = byTag(entries);
        ByteBuffer buf = ByteBuffer.wrap(b);
        Entry head = dir.get("head");
        Entry maxp = dir.get("maxp");
        if (head != null && head.length() >= 52 && maxp != null && maxp.length() >= 6 && dir.containsKey("glyf")) {
            int glyphs = buf.getShort(maxp.offset() + 4) & 0xFFFF;
            if (!locaOk(b, buf, dir, glyphs)) {
                return true;
            }
        }
        Entry cff = dir.get("CFF ");
        if (cff != null) {
            byte[] table = java.util.Arrays.copyOfRange(b, cff.offset(), cff.offset() + cff.length());
            return !CffSanity.indexOk(table);
        }
        return false;
    }

    private static boolean locaOk(byte[] b, ByteBuffer buf, Map<String, Entry> dir, int glyphs) {
        Entry glyf = dir.get("glyf");
        if (glyf == null) {
            return true;
        }
        Entry loca = dir.get("loca");
        Entry head = dir.get("head");
        if (loca == null || head == null || head.length() < 52) {
            return false;
        }
        int format = buf.getShort(head.offset() + 50) & 0xFFFF;
        if (format > 1) {
            return false;
        }
        int entry = format == 0 ? 2 : 4;
        if (loca.length() != (glyphs + 1L) * entry) {
            return false;
        }
        long prev = -1;
        long off = -1;
        for (int g = 0; g <= glyphs; g++) {
            off = format == 0 ? (buf.getShort(loca.offset() + 2 * g) & 0xFFFF) * 2L
                    : buf.getInt(loca.offset() + 4 * g) & 0xFFFFFFFFL;
            if (off < prev || off > glyf.length()) {
                return false;
            }
            prev = off;
        }
        return off == glyf.length();
    }

    // Per-table directory checksums and head.checkSumAdjustment (ISO 14496-22):
    // table sums are over the table padded to four bytes, with the adjustment
    // field itself counted as zero for head, and the whole font must sum to
    // 0xB1B0AFBA. Renderers ignore these, so a lie alone only forces a rebuild,
    // which rewrites the program with fresh checksums.
    private static boolean checksumsOk(byte[] b, ByteBuffer buf, List<Entry> entries) {
        for (Entry e : entries) {
            long dirChecksum = buf.getInt(e.at() + 4) & 0xFFFFFFFFL;
            int zeroAt = "head".equals(e.tag()) && e.length() >= 12 ? e.offset() + 8 : -1;
            if (checksum(b, e.offset(), e.length(), zeroAt) != dirChecksum) {
                return false;
            }
        }
        return checksum(b, 0, b.length, -1) == 0xB1B0AFBAL;
    }

    private static long checksum(byte[] b, int offset, int length, int zeroAt) {
        long sum = 0;
        int end = offset + length;
        for (int i = offset; i < end; i += 4) {
            long v = 0;
            for (int k = 0; k < 4; k++) {
                int at = i + k;
                boolean zeroed = zeroAt >= 0 && at >= zeroAt && at < zeroAt + 4;
                long octet = at < end && !zeroed ? b[at] & 0xFF : 0;
                v = (v << 8) | octet;
            }
            sum = (sum + v) & 0xFFFFFFFFL;
        }
        return sum;
    }

    private static boolean isTtc(byte[] b) {
        return b.length >= 4 && b[0] == 't' && b[1] == 't' && b[2] == 'c' && b[3] == 'f';
    }

    // Null when the directory itself runs past the bytes present.
    static List<Entry> entries(byte[] b) {
        if (b.length < 12) {
            return null;
        }
        ByteBuffer buf = ByteBuffer.wrap(b);
        int tables = buf.getShort(4) & 0xFFFF;
        if (12 + 16L * tables > b.length) {
            return null;
        }
        List<Entry> out = new ArrayList<>(tables);
        for (int i = 0; i < tables; i++) {
            int at = 12 + 16 * i;
            String tag = new String(b, at, 4, StandardCharsets.ISO_8859_1);
            long offset = buf.getInt(at + 8) & 0xFFFFFFFFL;
            long length = buf.getInt(at + 12) & 0xFFFFFFFFL;
            if (offset + length > b.length) {
                return null;
            }
            out.add(new Entry(tag, at, (int) offset, (int) length));
        }
        return out;
    }

    private static Map<String, Entry> byTag(List<Entry> entries) {
        Map<String, Entry> dir = new HashMap<>();
        for (Entry e : entries) {
            dir.put(e.tag(), e);
        }
        return dir;
    }
}

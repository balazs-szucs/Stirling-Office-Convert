package stirling.software.officeconvert.pdfa;

import java.nio.ByteBuffer;
import java.util.List;

import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.font.PDFontDescriptor;

final class CffSanity {

    private CffSanity() {}

    // CharStrings INDEX consistency for bare CFF programs (FontFile3 Type1C /
    // CIDFontType0C) and the CFF table of OpenType programs: walk Header ->
    // Name INDEX -> Top DICT (CharStrings operator 17) -> CharStrings INDEX and
    // require the INDEX the way readers slice it, first offset 1, offsets
    // monotonic, offSize within 1..4, and the data ending inside the program.
    // A shifted or reordered INDEX still parses in lenient readers but slices
    // the wrong bytes per glyph; strict readers refuse the font outright.

    static boolean broken(PDFontDescriptor fd) {
        if (fd == null) {
            return false;
        }
        COSStream stream = fd.getFontFile3() != null ? fd.getFontFile3().getCOSObject()
                : fd.getFontFile2() != null ? fd.getFontFile2().getCOSObject() : null;
        if (stream == null) {
            return false;
        }
        byte[] b = StreamFixer.read(stream);
        return b != null && !programOk(b);
    }

    static boolean programOk(byte[] b) {
        if (b.length >= 4 && (b[0] == 'O' || b[0] == 't' || b[0] == 0)) {
            List<TrueTypeSanity.Entry> entries = TrueTypeSanity.entries(b);
            if (entries != null) {
                for (TrueTypeSanity.Entry e : entries) {
                    if ("CFF ".equals(e.tag())) {
                        return indexOk(java.util.Arrays.copyOfRange(b, e.offset(), e.offset() + e.length()));
                    }
                }
            }
            return true;
        }
        return indexOk(b);
    }

    static boolean indexOk(byte[] cff) {
        try {
            return indexOk0(cff);
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static boolean indexOk0(byte[] cff) {
        // CFF2 (major version 2) has a different header and INDEX layout; its
        // programs are handled by the CFF2 paths, not judged here.
        if (cff.length < 4 || cff[0] != 1) {
            return cff.length >= 1 && cff[0] == 2;
        }
        ByteBuffer buf = ByteBuffer.wrap(cff);
        int topDictAt = skipIndex(buf, cff[2] & 0xFF);
        if (topDictAt < 0) {
            return false;
        }
        int[] top = index(buf, topDictAt);
        if (top == null || top.length < 3) {
            return false;
        }
        // Object ranges are [out[i + 1], out[i + 2]): the first Top DICT object.
        Integer charStrings = operands(buf, top[1], top[2], 17);
        if (charStrings == null) {
            return false;
        }
        return index(buf, charStrings) != null;
    }

    // Absolute [start, end) object ranges of an INDEX, or null when the INDEX
    // header or offsets are inconsistent: offSize outside 1..4, first offset
    // other than 1, offsets running backwards, or data ending past the program.
    private static int[] index(ByteBuffer buf, int at) {
        byte[] b = buf.array();
        if (at < 0 || at + 2 > b.length) {
            return null;
        }
        int count = buf.getShort(at) & 0xFFFF;
        if (count == 0) {
            return new int[] {at + 2, at + 2};
        }
        if (at + 3 > b.length) {
            return null;
        }
        int offSize = b[at + 2] & 0xFF;
        if (offSize < 1 || offSize > 4) {
            return null;
        }
        int offsetsAt = at + 3;
        int dataAt = offsetsAt + (count + 1) * offSize;
        if (dataAt > b.length) {
            return null;
        }
        int[] out = new int[count + 1 + 1];
        int prev = 0;
        for (int i = 0; i <= count; i++) {
            int v = 0;
            for (int k = 0; k < offSize; k++) {
                v = (v << 8) | b[offsetsAt + i * offSize + k] & 0xFF;
            }
            if (i == 0 && v != 1 || v < prev) {
                return null;
            }
            prev = v;
            out[i + 1] = dataAt + v - 1;
        }
        if (out[count + 1] > b.length) {
            return null;
        }
        out[0] = out[1];
        return out;
    }

    private static int skipIndex(ByteBuffer buf, int at) {
        int[] entries = index(buf, at);
        if (entries == null) {
            return -1;
        }
        return entries.length <= 2 ? entries[1] : entries[entries.length - 1];
    }

    private static Integer operands(ByteBuffer buf, int start, int end, int op) {
        List<Integer> stack = new java.util.ArrayList<>();
        byte[] b = buf.array();
        int at = start;
        while (at < end && end <= b.length) {
            int b0 = b[at] & 0xFF;
            if (b0 <= 21) {
                int key = b0 == 12 ? 0x0C00 | b[at + 1] & 0xFF : b0;
                if (key == op) {
                    return stack.isEmpty() ? null : stack.get(stack.size() - 1);
                }
                stack.clear();
                at += b0 == 12 ? 2 : 1;
            } else if (b0 == 28) {
                stack.add((int) buf.getShort(at + 1));
                at += 3;
            } else if (b0 == 29) {
                stack.add(buf.getInt(at + 1));
                at += 5;
            } else if (b0 == 30) {
                at++;
                boolean done = false;
                while (!done && at < end) {
                    int hi = b[at] & 0xF0;
                    int lo = b[at] & 0xF;
                    at++;
                    done = hi == 0xF0 || lo == 0xF;
                }
                stack.add(0);
            } else if (b0 >= 32 && b0 <= 246) {
                stack.add(b0 - 139);
                at++;
            } else if (b0 >= 247 && b0 <= 250) {
                stack.add((b0 - 247) * 256 + (b[at + 1] & 0xFF) + 108);
                at += 2;
            } else if (b0 >= 251 && b0 <= 254) {
                stack.add(-(b0 - 251) * 256 - (b[at + 1] & 0xFF) - 108);
                at += 2;
            } else {
                at++;
            }
        }
        return null;
    }
}

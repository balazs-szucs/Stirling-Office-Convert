package stirling.software.officeconvert.extract;

import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;

final class Jbig2Size {

    private static final int PAGE_INFORMATION = 48;
    private static final int END_OF_STRIPE = 50;
    private static final int PATTERN_DICTIONARY = 16;
    private static final int MAX_SEGMENTS = 100_000;

    private Jbig2Size() {}

    static long largestBitmap(InputStream stream) throws IOException {
        DataInputStream in = new DataInputStream(stream);
        long largest = 0;
        long pageWidth = 0;
        long pageBottom = 0;
        try {
            for (int s = 0; s < MAX_SEGMENTS; s++) {
                long number = in.readInt() & 0xFFFFFFFFL;
                int flags = in.readUnsignedByte();
                int type = flags & 0x3F;
                int first = in.readUnsignedByte();
                long refs = first >>> 5;
                // The decoder library reads every count above four in the
                // 29-bit long form, so the scan must parse headers the same
                // way or it lands in a different segment stream than the
                // decoder does.
                if (refs > 4) {
                    refs = (long) (first & 0x1F) << 24 | in.readUnsignedByte() << 16 | in.readUnsignedByte() << 8
                            | in.readUnsignedByte();
                    in.skipNBytes((refs + 8) / 8);
                }
                // The library keeps the segment number in a signed int, so
                // numbers above 2^31 take one-byte referred-to entries.
                int signed = (int) number;
                in.skipNBytes(refs * (signed > 65536 ? 4 : signed > 256 ? 2 : 1));
                in.skipNBytes((flags & 0x40) != 0 ? 4 : 1);
                long length = in.readInt() & 0xFFFFFFFFL;
                long read = 0;
                if (type == PAGE_INFORMATION) {
                    pageWidth = in.readInt() & 0xFFFFFFFFL;
                    long height = in.readInt() & 0xFFFFFFFFL;
                    pageBottom = height == 0xFFFFFFFFL ? 0 : height;
                    read = 8;
                } else if (type == END_OF_STRIPE) {
                    pageBottom = Math.max(pageBottom, (in.readInt() & 0xFFFFFFFFL) + 1);
                    read = 4;
                } else if (region(type)) {
                    long width = in.readInt() & 0xFFFFFFFFL;
                    long height = in.readInt() & 0xFFFFFFFFL;
                    largest = Math.max(largest, bytes(width, height));
                    read = 8;
                } else if (type == PATTERN_DICTIONARY) {
                    // Flags, pattern width and height (one byte each), then
                    // grayMax: the collective bitmap is (grayMax+1) patterns
                    // side by side, each pattern width by pattern height.
                    in.readUnsignedByte();
                    long patternWidth = in.readUnsignedByte();
                    long patternHeight = in.readUnsignedByte();
                    long grayMax = in.readInt() & 0xFFFFFFFFL;
                    largest = Math.max(largest, bytes((grayMax + 1) * patternWidth, patternHeight));
                    read = 7;
                }
                largest = Math.max(largest, bytes(pageWidth, pageBottom));
                if (length == 0xFFFFFFFFL) {
                    break;
                }
                in.skipNBytes(length - read);
            }
        } catch (EOFException end) {
        }
        return largest;
    }

    private static boolean region(int type) {
        return switch (type) {
            case 4, 6, 7, 20, 22, 23, 36, 38, 39, 40, 42, 43 -> true;
            default -> false;
        };
    }

    private static long bytes(long width, long height) {
        return (width + 7) / 8 * height;
    }
}

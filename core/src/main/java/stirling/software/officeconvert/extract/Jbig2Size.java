package stirling.software.officeconvert.extract;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;

final class Jbig2Size {

    private static final int PAGE_INFORMATION = 48;
    private static final int END_OF_STRIPE = 50;
    private static final int MAX_SEGMENTS = 100_000;

    private static final byte[] FILE_HEADER_ID = {
        (byte) 0x97, 0x4A, 0x42, 0x32, 0x0D, 0x0A, 0x1A, 0x0A
    };

    private Jbig2Size() {}

    static long largestBitmap(InputStream stream) throws IOException {
        DataInputStream in = new DataInputStream(new BufferedInputStream(stream));
        long largest = 0;
        long pageWidth = 0;
        long pageBottom = 0;
        try {
            skipFileHeader(in);
            for (int s = 0; s < MAX_SEGMENTS; s++) {
                long number = in.readInt() & 0xFFFFFFFFL;
                int flags = in.readUnsignedByte();
                int type = flags & 0x3F;
                int first = in.readUnsignedByte();
                long refs = first >>> 5;
                if (refs == 7) {
                    refs = (long) (first & 0x1F) << 24 | in.readUnsignedByte() << 16 | in.readUnsignedByte() << 8
                            | in.readUnsignedByte();
                    in.skipNBytes((refs + 8) / 8);
                } else if (refs > 4) {
                    throw new IOException("Invalid JBIG2 segment header");
                }
                in.skipNBytes(refs * (number <= 256 ? 1 : number <= 65536 ? 2 : 4));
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

    // A JBIG2Decode stream may carry a file header (T.88 Annex D.4); the decoder skips it,
    // so the scan must too, or the magic bytes are read as a segment header (D.4.2 flag
    // bit 1: a 4-byte page count follows only when it is clear).
    private static void skipFileHeader(DataInputStream in) throws IOException {
        in.mark(16);
        byte[] head = in.readNBytes(FILE_HEADER_ID.length + 1);
        boolean header = head.length == FILE_HEADER_ID.length + 1;
        for (int i = 0; header && i < FILE_HEADER_ID.length; i++) {
            header = head[i] == FILE_HEADER_ID[i];
        }
        if (!header) {
            in.reset();
        } else if ((head[FILE_HEADER_ID.length] & 2) == 0) {
            in.skipNBytes(4);
        }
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

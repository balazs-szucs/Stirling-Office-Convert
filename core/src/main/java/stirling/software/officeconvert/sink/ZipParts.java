package stirling.software.officeconvert.sink;

import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

public final class ZipParts {

    // Parts no larger than this are stored uncompressed. Measured on the small XML parts these
    // writers emit, deflate framing stops paying below roughly this size: at 100 bytes a deflated
    // entry is larger than the stored one, and the per-entry deflater flush costs more time than
    // writing the bytes, while from about 180 bytes up deflate is again smaller.
    static final int TINY_PART = 128;

    // Image formats whose bytes are already compressed. Deflating them again at level 6 measured
    // only about 3 percent smaller for JPEG while costing a full deflate pass over every media
    // byte, so these are stored, as PNG already was. BMP (raw pixels) and SVG (text) are absent:
    // deflate still wins clearly on both.
    private static final String[] COMPRESSED_PICTURES = {".png", ".jpg", ".jpeg", ".gif", ".webp"};

    private ZipParts() {}

    public static ZipOutputStream open(OutputStream target) {
        return new FixedTimeZip(new BufferedOutputStream(new KeepOpen(target), 1 << 16), StandardCharsets.UTF_8);
    }

    public static void stored(ZipOutputStream zip, String name, byte[] bytes) throws IOException {
        ZipEntry e = new ZipEntry(name);
        e.setMethod(ZipEntry.STORED);
        e.setSize(bytes.length);
        e.setCompressedSize(bytes.length);
        CRC32 crc = new CRC32();
        crc.update(bytes);
        e.setCrc(crc.getValue());
        zip.putNextEntry(e);
        zip.write(bytes);
        zip.closeEntry();
    }

    public static void picture(ZipOutputStream zip, String name, byte[] bytes) throws IOException {
        part(zip, name, bytes);
    }

    /**
     * Writes one part that is already in memory, choosing the compression by part kind: stored for
     * already-compressed pictures and for tiny parts (see {@link #TINY_PART}), deflated otherwise.
     * The entry name, order and uncompressed bytes are exactly as given; only the zip entry method
     * (and therefore the compressed size) differs from always deflating.
     */
    public static void part(ZipOutputStream zip, String name, byte[] bytes) throws IOException {
        if (bytes.length <= TINY_PART || compressedPicture(name)) {
            stored(zip, name, bytes);
            return;
        }
        zip.putNextEntry(new ZipEntry(name));
        zip.write(bytes);
        zip.closeEntry();
    }

    static boolean compressedPicture(String name) {
        for (String suffix : COMPRESSED_PICTURES) {
            int at = name.length() - suffix.length();
            if (at >= 0 && name.regionMatches(true, at, suffix, 0, suffix.length())) {
                return true;
            }
        }
        return false;
    }
}

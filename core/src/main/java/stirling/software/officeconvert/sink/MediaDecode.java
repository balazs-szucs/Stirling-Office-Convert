package stirling.software.officeconvert.sink;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;

/** Decodes picture bytes from an untrusted document. Null when the bytes cannot be decoded, so callers keep the
 *  original picture instead of failing the whole conversion. */
public final class MediaDecode {

    private static final byte[] ICC_PROFILE = "ICC_PROFILE\0".getBytes(StandardCharsets.US_ASCII);

    private MediaDecode() {}

    public static BufferedImage read(byte[] bytes) {
        if (bytes == null) {
            return null;
        }
        // Memory-cached streams keep document bytes out of ImageIO's temp-file cache.
        try {
            return ImageIO.read(new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes)));
        } catch (IOException | RuntimeException e) {
            // fall through to the ICC-stripped retry
        }
        byte[] stripped = withoutIccProfile(bytes);
        if (stripped == null) {
            return null;
        }
        try {
            return ImageIO.read(new MemoryCacheImageInputStream(new ByteArrayInputStream(stripped)));
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    // A CMYK printer profile embedded in an RGB JPEG makes the JDK JPEG reader fail with "Numbers of source
    // Raster bands and source color space components do not match". The picture is reshaped into sRGB here
    // anyway, so dropping the embedded profile on the retry loses nothing the caller would have kept.
    private static byte[] withoutIccProfile(byte[] b) {
        if (b.length < 4 || (b[0] & 0xFF) != 0xFF || (b[1] & 0xFF) != 0xD8) {
            return null;
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream(b.length);
        out.write(b, 0, 2);
        boolean dropped = false;
        int i = 2;
        while (i + 4 <= b.length) {
            if ((b[i] & 0xFF) != 0xFF) {
                return null;
            }
            int marker = b[i + 1] & 0xFF;
            if (marker == 0xDA) {
                out.write(b, i, b.length - i);
                return dropped ? out.toByteArray() : null;
            }
            if (marker == 0x01 || (marker >= 0xD0 && marker <= 0xD9)) {
                out.write(b, i, 2);
                i += 2;
                continue;
            }
            int len = ((b[i + 2] & 0xFF) << 8) | (b[i + 3] & 0xFF);
            if (len < 2 || i + 2 + len > b.length) {
                return null;
            }
            boolean icc = marker == 0xE2 && len - 2 >= ICC_PROFILE.length
                    && startsWith(b, i + 4, ICC_PROFILE);
            if (icc) {
                dropped = true;
            } else {
                out.write(b, i, 2 + len);
            }
            i += 2 + len;
        }
        return null;
    }

    private static boolean startsWith(byte[] b, int at, byte[] prefix) {
        for (int k = 0; k < prefix.length; k++) {
            if (b[at + k] != prefix[k]) {
                return false;
            }
        }
        return true;
    }
}

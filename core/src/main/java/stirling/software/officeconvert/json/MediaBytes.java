package stirling.software.officeconvert.json;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;

import javax.imageio.ImageIO;
import javax.imageio.stream.ImageOutputStream;
import javax.imageio.stream.MemoryCacheImageInputStream;
import javax.imageio.stream.MemoryCacheImageOutputStream;

import stirling.software.officeconvert.extract.Jpeg;

/** A picture from an untrusted document, kept as PNG or JPEG with its size read from its header; GIF and BMP are
 * redrawn as PNG. Pictures are only decoded when drawn, by the renderer's guarded decoder. */
public record MediaBytes(byte[] bytes, String ext, int pixelWidth, int pixelHeight) {

    public static final long MAX_PIXELS = 50_000_000L;

    private static final long MAX_REDRAWN_PIXELS = 25_000_000L;

    /** Null when the bytes are not a PNG, JPEG, GIF or BMP picture, or one too large to draw. */
    public static MediaBytes of(byte[] b) {
        if (b == null || b.length < 26) {
            return null;
        }
        int[] size;
        String kind;
        if ((b[0] & 0xFF) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G') {
            kind = "png";
            // Sized from the first chunk only when it really is the IHDR a
            // PNG decoder reads first; bytes at the IHDR offsets inside an
            // earlier decoy chunk must not stand in for it.
            size = be32(b, 8) == 13 && b[12] == 'I' && b[13] == 'H' && b[14] == 'D' && b[15] == 'R'
                    ? new int[] {be32(b, 16), be32(b, 20)} : null;
        } else if ((b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xD8) {
            kind = "jpeg";
            Jpeg.Frame frame = Jpeg.frame(b);
            size = frame == null || frame.components() <= 0 ? null
                    : new int[] {frame.width(), frame.height()};
        } else if (b[0] == 'G' && b[1] == 'I' && b[2] == 'F') {
            kind = "gif";
            size = gifFrame(b);
        } else if (b[0] == 'B' && b[1] == 'M') {
            kind = "bmp";
            size = wrapsJpegOrPng(b) ? null : new int[] {le32(b, 18), Math.abs(le32(b, 22))};
        } else {
            return null;
        }
        if (size == null || size[0] <= 0 || size[1] <= 0 || (long) size[0] * size[1] > MAX_PIXELS) {
            return null;
        }
        if (kind.equals("png") || kind.equals("jpeg")) {
            return new MediaBytes(b, kind, size[0], size[1]);
        }
        return (long) size[0] * size[1] > MAX_REDRAWN_PIXELS ? null : redrawn(b);
    }

    // GIF and BMP have no place in a Word package, so they are drawn once into a PNG
    private static MediaBytes redrawn(byte[] b) {
        // Memory-cached streams keep document bytes out of ImageIO's temp-file cache; read closes its input
        try {
            BufferedImage img = ImageIO.read(new MemoryCacheImageInputStream(new ByteArrayInputStream(b)));
            if (img == null) {
                return null;
            }
            ByteArrayOutputStream png = new ByteArrayOutputStream();
            try (ImageOutputStream out = new MemoryCacheImageOutputStream(png)) {
                if (!ImageIO.write(img, "png", out)) {
                    return null;
                }
            }
            return new MediaBytes(png.toByteArray(), "png", img.getWidth(), img.getHeight());
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    // The first frame is what gets decoded and its own size, not the screen size, is what gets allocated
    private static int[] gifFrame(byte[] b) {
        int i = 13;
        if ((b[10] & 0x80) != 0) {
            i += 3 << ((b[10] & 7) + 1);
        }
        while (i < b.length) {
            int block = b[i] & 0xFF;
            if (block == 0x2C) {
                return i + 9 <= b.length ? new int[] {le16(b, i + 5), le16(b, i + 7)} : null;
            }
            if (block != 0x21 || i + 2 >= b.length) {
                return null;
            }
            i += 2;
            while (i < b.length && (b[i] & 0xFF) != 0) {
                i += (b[i] & 0xFF) + 1;
            }
            i++;
        }
        return null;
    }

    private static boolean wrapsJpegOrPng(byte[] b) {
        if (le32(b, 14) < 40) {
            return false;
        }
        if (b.length < 34) {
            return true;
        }
        int compression = le32(b, 30);
        return compression == 4 || compression == 5;
    }

    private static int be32(byte[] b, int at) {
        return (b[at] & 0xFF) << 24 | (b[at + 1] & 0xFF) << 16 | (b[at + 2] & 0xFF) << 8 | b[at + 3] & 0xFF;
    }

    private static int le16(byte[] b, int at) {
        return b[at] & 0xFF | (b[at + 1] & 0xFF) << 8;
    }

    private static int le32(byte[] b, int at) {
        return le16(b, at) | le16(b, at + 2) << 16;
    }
}

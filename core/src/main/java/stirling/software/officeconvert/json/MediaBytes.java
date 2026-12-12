package stirling.software.officeconvert.json;

import java.awt.color.ColorSpace;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Arrays;

import javax.imageio.ImageIO;
import javax.imageio.stream.ImageOutputStream;
import javax.imageio.stream.MemoryCacheImageInputStream;
import javax.imageio.stream.MemoryCacheImageOutputStream;

/** A picture from an untrusted document, kept as PNG or JPEG with its size read from its header; GIF and BMP are
 * redrawn as PNG, as is a JPEG or PNG whose EXIF orientation (tag 0112h) is not upright, turned the way a browser
 * turns it by default. An oriented picture too large to redraw keeps its stored bytes rather than vanishing.
 * Pictures are otherwise only decoded when drawn, by the renderer's guarded decoder. */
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
            size = new int[] {be32(b, 16), be32(b, 20)};
        } else if ((b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xD8) {
            kind = "jpeg";
            size = jpegSize(b);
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
            int orientation = kind.equals("png") ? pngOrientation(b) : jpegOrientation(b);
            if (orientation >= 2 && orientation <= 8 && (long) size[0] * size[1] <= MAX_REDRAWN_PIXELS) {
                MediaBytes baked = oriented(b, kind, orientation);
                if (baked != null) {
                    return baked;
                }
            }
            return new MediaBytes(b, kind, size[0], size[1]);
        }
        return (long) size[0] * size[1] > MAX_REDRAWN_PIXELS ? null : redrawn(b);
    }

    // GIF and BMP have no place in a Word package, so they are drawn once into a PNG
    private static MediaBytes redrawn(byte[] b) {
        // Memory-cached streams keep document bytes out of ImageIO's temp-file cache; read closes its input
        try {
            BufferedImage img = ImageIO.read(new MemoryCacheImageInputStream(new ByteArrayInputStream(b)));
            return img == null ? null : png(img);
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    // A picture stored turned: its pixels are put upright (a pure permutation, no resampling) and the size
    // follows them, as a browser shows it. Null when the picture cannot be turned that way; the caller then
    // keeps the stored bytes. CMYK is left stored: getRGB cannot be trusted with Adobe-inverted samples.
    // A PNG keeps its iCCP chunk: the JDK PNG reader hands back raw samples, so the profile still describes them.
    private static MediaBytes oriented(byte[] b, String kind, int orientation) {
        try {
            BufferedImage img = ImageIO.read(new MemoryCacheImageInputStream(new ByteArrayInputStream(b)));
            if (img == null || img.getColorModel().getColorSpace().getType() == ColorSpace.TYPE_CMYK) {
                return null;
            }
            int w = img.getWidth();
            int h = img.getHeight();
            boolean swapped = orientation >= 5;
            int type = img.getColorModel().hasAlpha() ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_INT_RGB;
            BufferedImage out = new BufferedImage(swapped ? h : w, swapped ? w : h, type);
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) {
                    int[] d = switch (orientation) {
                        case 2 -> new int[] {w - 1 - x, y};
                        case 3 -> new int[] {w - 1 - x, h - 1 - y};
                        case 4 -> new int[] {x, h - 1 - y};
                        case 5 -> new int[] {y, x};
                        case 6 -> new int[] {h - 1 - y, x};
                        case 7 -> new int[] {h - 1 - y, w - 1 - x};
                        default -> new int[] {y, w - 1 - x};
                    };
                    out.setRGB(d[0], d[1], img.getRGB(x, y));
                }
            }
            MediaBytes baked = png(out);
            if (baked != null && kind.equals("png")) {
                byte[] iccp = pngChunk(b, "iCCP");
                if (iccp != null) {
                    baked = new MediaBytes(withChunk(baked.bytes(), iccp), "png", baked.pixelWidth(),
                            baked.pixelHeight());
                }
            }
            return baked;
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    private static MediaBytes png(BufferedImage img) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ImageOutputStream out = new MemoryCacheImageOutputStream(bytes)) {
            if (!ImageIO.write(img, "png", out)) {
                return null;
            }
        }
        return new MediaBytes(bytes.toByteArray(), "png", img.getWidth(), img.getHeight());
    }

    /** EXIF orientation (1-8) from the first Exif APP1 segment, or 1 when there is none or it does not parse. */
    static int jpegOrientation(byte[] b) {
        int i = 2;
        while (i + 4 <= b.length) {
            if ((b[i] & 0xFF) != 0xFF) {
                return 1;
            }
            int marker = b[i + 1] & 0xFF;
            if (marker == 0xFF) {
                i++;
                continue;
            }
            if (marker == 0xDA) {
                return 1;
            }
            if (marker == 0x01 || (marker >= 0xD0 && marker <= 0xD8)) {
                i += 2;
                continue;
            }
            int len = (b[i + 2] & 0xFF) << 8 | b[i + 3] & 0xFF;
            if (len < 2 || i + 2 + len > b.length) {
                return 1;
            }
            if (marker == 0xE1 && len >= 8 && b[i + 4] == 'E' && b[i + 5] == 'x' && b[i + 6] == 'i'
                    && b[i + 7] == 'f' && b[i + 8] == 0 && b[i + 9] == 0) {
                return tiffOrientation(b, i + 10, i + 2 + len);
            }
            i += 2 + len;
        }
        return 1;
    }

    /** EXIF orientation (1-8) from the PNG eXIf chunk, or 1 when there is none or it does not parse. */
    static int pngOrientation(byte[] b) {
        int at = pngChunkAt(b, "eXIf");
        return at < 0 ? 1 : tiffOrientation(b, at, at + be32(b, at - 8));
    }

    /** The whole chunk (length, type, data, CRC) named type, or null when the PNG has none that parses. */
    private static byte[] pngChunk(byte[] b, String type) {
        int at = pngChunkAt(b, type);
        if (at < 0) {
            return null;
        }
        int from = at - 8;
        int to = at + be32(b, from) + 4;
        return to <= b.length ? Arrays.copyOfRange(b, from, to) : null;
    }

    /** Offset of the data of the first chunk named type, or -1. Chunk lengths are checked against the file. */
    private static int pngChunkAt(byte[] b, String type) {
        long at = 8;
        for (int n = 0; at + 8 <= b.length && n < 10_000; n++) {
            int i = (int) at;
            long len = be32(b, i) & 0xFFFFFFFFL;
            if (at + 12 + len > b.length) {
                return -1;
            }
            if (b[i + 4] == type.charAt(0) && b[i + 5] == type.charAt(1) && b[i + 6] == type.charAt(2)
                    && b[i + 7] == type.charAt(3)) {
                return i + 8;
            }
            at += 12 + len;
        }
        return -1;
    }

    /** The PNG with chunk inserted after its IHDR, or unchanged when either side does not parse as PNG chunks. */
    private static byte[] withChunk(byte[] png, byte[] chunk) {
        if (png.length < 33 || pngChunkAt(png, "IHDR") != 16) {
            return png;
        }
        int at = 33;
        byte[] out = new byte[png.length + chunk.length];
        System.arraycopy(png, 0, out, 0, at);
        System.arraycopy(chunk, 0, out, at, chunk.length);
        System.arraycopy(png, at, out, at + chunk.length, png.length - at);
        return out;
    }

    private static int tiffOrientation(byte[] b, int off, int end) {
        if (off + 8 > end || off < 0 || end > b.length) {
            return 1;
        }
        boolean little;
        if (b[off] == 'I' && b[off + 1] == 'I') {
            little = true;
        } else if (b[off] == 'M' && b[off + 1] == 'M') {
            little = false;
        } else {
            return 1;
        }
        if (u16(b, off + 2, little) != 42) {
            return 1;
        }
        long ifd = u32(b, off + 4, little);
        long at = off + ifd;
        if (at < off || at + 2 > end) {
            return 1;
        }
        int entries = u16(b, (int) at, little);
        for (int e = 0; e < entries; e++) {
            long entry = at + 2 + e * 12L;
            if (entry + 12 > end) {
                return 1;
            }
            int field = (int) entry;
            if (u16(b, field, little) != 0x0112) {
                continue;
            }
            int type = u16(b, field + 2, little);
            long count = u32(b, field + 4, little);
            if (count < 1) {
                return 1;
            }
            int value = type == 4 ? (int) u32(b, field + 8, little) : u16(b, field + 8, little);
            return value >= 1 && value <= 8 ? value : 1;
        }
        return 1;
    }

    private static int u16(byte[] b, int at, boolean little) {
        return little ? (b[at] & 0xFF) | (b[at + 1] & 0xFF) << 8 : (b[at] & 0xFF) << 8 | b[at + 1] & 0xFF;
    }

    private static long u32(byte[] b, int at, boolean little) {
        return little
                ? (b[at] & 0xFFL) | (b[at + 1] & 0xFFL) << 8 | (b[at + 2] & 0xFFL) << 16 | (b[at + 3] & 0xFFL) << 24
                : (b[at] & 0xFFL) << 24 | (b[at + 1] & 0xFFL) << 16 | (b[at + 2] & 0xFFL) << 8 | b[at + 3] & 0xFFL;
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

    private static int[] jpegSize(byte[] b) {
        int i = 2;
        while (i + 9 < b.length) {
            if ((b[i] & 0xFF) != 0xFF) {
                return null;
            }
            int marker = b[i + 1] & 0xFF;
            if (marker == 0xFF) {
                i++;
                continue;
            }
            int len = (b[i + 2] & 0xFF) << 8 | b[i + 3] & 0xFF;
            boolean frame = marker >= 0xC0 && marker <= 0xCF && marker != 0xC4 && marker != 0xC8 && marker != 0xCC;
            if (frame) {
                return new int[] {(b[i + 7] & 0xFF) << 8 | b[i + 8] & 0xFF, (b[i + 5] & 0xFF) << 8 | b[i + 6] & 0xFF};
            }
            if (len < 2) {
                return null;
            }
            i += 2 + len;
        }
        return null;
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

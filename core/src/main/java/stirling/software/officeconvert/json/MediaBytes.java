package stirling.software.officeconvert.json;

import java.awt.Graphics2D;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageOutputStream;
import javax.imageio.stream.MemoryCacheImageInputStream;
import javax.imageio.stream.MemoryCacheImageOutputStream;

/** A picture from an untrusted document, kept as PNG or JPEG with its size read from its header; GIF and BMP are
 * redrawn as PNG, as are JPEGs whose EXIF orientation is not normal (browsers display those rotated, so they are
 * turned the way the tag says and stored dimensions no longer apply). Pictures are only decoded when drawn, by
 * the renderer's guarded decoder. */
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
        if (kind.equals("png")) {
            return new MediaBytes(b, kind, size[0], size[1]);
        }
        if (kind.equals("jpeg")) {
            int orientation = exifOrientation(b);
            if (orientation >= 2 && orientation <= 8 && (long) size[0] * size[1] <= MAX_REDRAWN_PIXELS) {
                MediaBytes turned = reoriented(b, orientation);
                if (turned != null) {
                    return turned;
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

    // The EXIF orientation a browser would apply to this JPEG, or 0 when there is none that can be read
    private static int exifOrientation(byte[] b) {
        int i = 2;
        while (i + 9 < b.length && (b[i] & 0xFF) == 0xFF) {
            int marker = b[i + 1] & 0xFF;
            if (marker == 0xFF) {
                i++;
                continue;
            }
            if (marker == 0xDA || marker == 0xD9) {
                break;
            }
            if (marker == 0x01 || marker >= 0xD0 && marker <= 0xD8) {
                i += 2;
                continue;
            }
            int len = (b[i + 2] & 0xFF) << 8 | b[i + 3] & 0xFF;
            if (len < 2 || i + 2 + len > b.length) {
                return 0;
            }
            if (marker == 0xE1) {
                int orientation = exifIn(b, i + 4, i + 2 + len);
                if (orientation != 0) {
                    return orientation;
                }
            }
            i += 2 + len;
        }
        return 0;
    }

    private static int exifIn(byte[] b, int start, int end) {
        if (end - start < 14 || b[start] != 'E' || b[start + 1] != 'x' || b[start + 2] != 'i' || b[start + 3] != 'f'
                || b[start + 4] != 0 || b[start + 5] != 0) {
            return 0;
        }
        int tiff = start + 6;
        boolean le;
        if (b[tiff] == 'I' && b[tiff + 1] == 'I') {
            le = true;
        } else if (b[tiff] == 'M' && b[tiff + 1] == 'M') {
            le = false;
        } else {
            return 0;
        }
        if (u16(b, tiff + 2, le) != 42) {
            return 0;
        }
        long ifdAt = u32(b, tiff + 4, le);
        if (ifdAt < 8 || ifdAt > end - tiff - 2L) {
            return 0;
        }
        int ifd = tiff + (int) ifdAt;
        int count = u16(b, ifd, le);
        for (int n = 0; n < count; n++) {
            int e = ifd + 2 + n * 12;
            if (e + 12 > end) {
                return 0;
            }
            if (u16(b, e, le) != 0x0112) {
                continue;
            }
            int type = u16(b, e + 2, le);
            long value = type == 3 ? u16(b, e + 8, le) : type == 4 ? u32(b, e + 8, le) : 0;
            return value >= 1 && value <= 8 ? (int) value : 0;
        }
        return 0;
    }

    private static int u16(byte[] b, int at, boolean le) {
        if (at < 0 || at + 2 > b.length) {
            return 0;
        }
        return le ? b[at] & 0xFF | (b[at + 1] & 0xFF) << 8 : (b[at] & 0xFF) << 8 | b[at + 1] & 0xFF;
    }

    private static long u32(byte[] b, int at, boolean le) {
        if (at < 0 || at + 4 > b.length) {
            return 0;
        }
        long v = le ? b[at] & 0xFFL | (b[at + 1] & 0xFFL) << 8 | (b[at + 2] & 0xFFL) << 16 | (b[at + 3] & 0xFFL) << 24
                : (b[at] & 0xFFL) << 24 | (b[at + 1] & 0xFFL) << 16 | (b[at + 2] & 0xFFL) << 8 | b[at + 3] & 0xFFL;
        return v;
    }

    // A JPEG turned the way its EXIF orientation says, re-encoded as JPEG; null leaves the stored pixels untouched
    private static MediaBytes reoriented(byte[] b, int orientation) {
        try {
            BufferedImage img = ImageIO.read(new MemoryCacheImageInputStream(new ByteArrayInputStream(b)));
            if (img == null) {
                return null;
            }
            int w = img.getWidth();
            int h = img.getHeight();
            boolean swap = orientation >= 5;
            double[] m = switch (orientation) {
                case 2 -> new double[] {-1, 0, 0, 1, w, 0};
                case 3 -> new double[] {-1, 0, 0, -1, w, h};
                case 4 -> new double[] {1, 0, 0, -1, 0, h};
                case 5 -> new double[] {0, 1, 1, 0, 0, 0};
                case 6 -> new double[] {0, 1, -1, 0, h, 0};
                case 7 -> new double[] {0, -1, -1, 0, h, w};
                default -> new double[] {0, -1, 1, 0, 0, w};
            };
            BufferedImage out = new BufferedImage(swap ? h : w, swap ? w : h, BufferedImage.TYPE_INT_RGB);
            Graphics2D g = out.createGraphics();
            try {
                g.drawImage(img, new AffineTransform(m[0], m[1], m[2], m[3], m[4], m[5]), null);
            } finally {
                g.dispose();
            }
            ByteArrayOutputStream jpeg = new ByteArrayOutputStream();
            ImageWriter writer = ImageIO.getImageWritersByFormatName("jpeg").next();
            try {
                ImageWriteParam param = writer.getDefaultWriteParam();
                param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
                param.setCompressionQuality(0.92f);
                try (ImageOutputStream ios = new MemoryCacheImageOutputStream(jpeg)) {
                    writer.setOutput(ios);
                    writer.write(null, new IIOImage(out, null, null), param);
                }
            } finally {
                writer.dispose();
            }
            byte[] bytes = jpeg.toByteArray();
            return jpegSize(bytes) == null ? null : new MediaBytes(bytes, "jpeg", out.getWidth(), out.getHeight());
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

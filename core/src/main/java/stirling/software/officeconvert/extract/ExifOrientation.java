package stirling.software.officeconvert.extract;

import java.awt.image.BufferedImage;

/** EXIF orientation (tag 0112h) of a JPEG and the pixel turn that makes it upright, as a browser shows it. */
public final class ExifOrientation {

    private ExifOrientation() {}

    /** Orientation 1-8 from the first Exif APP1 segment, or 1 when there is none or it does not parse. */
    public static int orientation(byte[] jpeg) {
        if (jpeg == null || jpeg.length < 4 || (jpeg[0] & 0xFF) != 0xFF || (jpeg[1] & 0xFF) != 0xD8) {
            return 1;
        }
        int i = 2;
        while (i + 4 <= jpeg.length) {
            if ((jpeg[i] & 0xFF) != 0xFF) {
                return 1;
            }
            int marker = jpeg[i + 1] & 0xFF;
            if (marker == 0xFF) {
                i++;
                continue;
            }
            if (marker == 0xDA) {
                return 1;
            }
            if (marker == 0x01 || marker >= 0xD0 && marker <= 0xD8) {
                i += 2;
                continue;
            }
            int len = (jpeg[i + 2] & 0xFF) << 8 | jpeg[i + 3] & 0xFF;
            if (len < 2 || i + 2 + len > jpeg.length) {
                return 1;
            }
            if (marker == 0xE1 && len >= 8 && jpeg[i + 4] == 'E' && jpeg[i + 5] == 'x' && jpeg[i + 6] == 'i'
                    && jpeg[i + 7] == 'f' && jpeg[i + 8] == 0 && jpeg[i + 9] == 0) {
                return tiffOrientation(jpeg, i + 10, i + 2 + len);
            }
            i += 2 + len;
        }
        return 1;
    }

    private static int tiffOrientation(byte[] b, int off, int end) {
        if (off + 8 > end) {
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

    /** The stored pixels put upright for the orientation; the image itself for orientation 1. */
    public static BufferedImage turn(BufferedImage img, int orientation) {
        if (orientation < 2 || orientation > 8) {
            return img;
        }
        int w = img.getWidth();
        int h = img.getHeight();
        boolean swapped = orientation >= 5;
        int ow = swapped ? h : w;
        int type = img.getColorModel().hasAlpha() ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_INT_RGB;
        int[] src = img.getRGB(0, 0, w, h, null, 0, w);
        int[] dst = new int[src.length];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int dx;
                int dy;
                switch (orientation) {
                    case 2 -> {
                        dx = w - 1 - x;
                        dy = y;
                    }
                    case 3 -> {
                        dx = w - 1 - x;
                        dy = h - 1 - y;
                    }
                    case 4 -> {
                        dx = x;
                        dy = h - 1 - y;
                    }
                    case 5 -> {
                        dx = y;
                        dy = x;
                    }
                    case 6 -> {
                        dx = h - 1 - y;
                        dy = x;
                    }
                    case 7 -> {
                        dx = h - 1 - y;
                        dy = w - 1 - x;
                    }
                    default -> {
                        dx = y;
                        dy = w - 1 - x;
                    }
                }
                dst[dy * ow + dx] = src[y * w + x];
            }
        }
        BufferedImage out = new BufferedImage(ow, swapped ? w : h, type);
        out.setRGB(0, 0, ow, out.getHeight(), dst, 0, ow);
        return out;
    }
}

package stirling.software.officeconvert.pdfa;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.Arrays;
import java.util.zip.Deflater;
import java.util.zip.Inflater;

import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.graphics.color.PDColorSpace;

import stirling.software.officeconvert.extract.PdfFiles;

/**
 * Losslessly shrinks large FlateDecode (or unfiltered) image XObjects. Many producers write raw
 * scanlines with no PNG predictor, so deflate barely compresses photo-like data; predicting each
 * row from its neighbours first (the predictor the filter was designed for) typically cuts such
 * an image by most of its size. The pixel bytes are unchanged: the winning candidate is inflated
 * and unpredicted back to the original pixels before it is adopted, and it is adopted only when
 * it is clearly smaller than the encoding already present. DCT/JPX/CCITT/JBIG2 images and small
 * images are left exactly as they are.
 */
final class ImageRecompress {

    static final long MIN_ENCODED_BYTES = 64L << 10;

    static final long MAX_DECODED_BYTES = 64L << 20;

    private static final long MIN_SAVING_BYTES = 4L << 10;

    private static final double MAX_RATIO = 0.98;

    // PDF predictor numbers for the row filters tried here; 15 picks a filter per row.
    private static final int[] PREDICTORS = {11, 12, 14, 15};

    private ImageRecompress() {}

    static void run(PDDocument doc) throws IOException {
        CosWalk.walk(doc, b -> {
            if (b instanceof COSStream s && COSName.IMAGE.equals(s.getCOSName(COSName.SUBTYPE))) {
                shrink(s);
            }
        });
    }

    private static void shrink(COSStream s) throws IOException {
        if (s.containsKey(COSName.getPDFName("F")) || s.getBoolean(COSName.IMAGE_MASK, false)) {
            return;
        }
        int w = s.getInt(COSName.WIDTH, 0);
        int h = s.getInt(COSName.HEIGHT, 0);
        int bpc = s.getInt(COSName.BITS_PER_COMPONENT, 0);
        if (w <= 0 || h <= 0 || bpc != 8 && bpc != 16) {
            return;
        }
        org.apache.pdfbox.cos.COSBase filter = s.getDictionaryObject(COSName.FILTER);
        boolean flate = COSName.FLATE_DECODE.equals(filter);
        if (filter != null && !flate) {
            return;
        }
        if (predictorOf(s) < 0) {
            return;
        }
        int components = components(s);
        if (components <= 0 || components > 32) {
            return;
        }
        long encoded = s.getLength();
        if (encoded < MIN_ENCODED_BYTES) {
            return;
        }
        long stride = ((long) w * components * bpc + 7) >> 3;
        long expected = stride * h;
        if (expected > MAX_DECODED_BYTES || expected > Integer.MAX_VALUE - 8) {
            return;
        }
        byte[] pixels;
        try {
            pixels = Decoded.bytes(s, MAX_DECODED_BYTES, "An image");
        } catch (java.io.InterruptedIOException e) {
            throw e;
        } catch (IOException e) {
            return;
        }
        if (pixels.length != expected) {
            return;
        }
        int row = (int) stride;
        int bpp = Math.max(1, components * bpc >> 3);
        Candidate best = new Candidate(deflate(pixels, Deflater.DEFAULT_COMPRESSION), 1);
        for (int p : PREDICTORS) {
            PdfFiles.stopIfInterrupted();
            byte[] packed = deflatePredicted(pixels, row, bpp, p, Deflater.DEFAULT_COMPRESSION);
            if (packed.length < best.data.length) {
                best = new Candidate(packed, p);
            }
        }
        PdfFiles.stopIfInterrupted();
        byte[] winner = best.data;
        int winnerPredictor = best.predictor;
        if (winnerPredictor != 1) {
            byte[] squeezed = deflatePredicted(pixels, row, bpp, winnerPredictor, Deflater.BEST_COMPRESSION);
            if (squeezed.length < winner.length) {
                winner = squeezed;
            }
        } else {
            byte[] squeezed = deflate(pixels, Deflater.BEST_COMPRESSION);
            if (squeezed.length < winner.length) {
                winner = squeezed;
            }
        }
        if (winner.length > encoded * MAX_RATIO || encoded - winner.length < MIN_SAVING_BYTES) {
            return;
        }
        byte[] restored = inflate(winner, winnerPredictor == 1 ? pixels.length : pixels.length + h);
        if (winnerPredictor != 1) {
            restored = unforecast(restored, row, bpp);
        }
        if (restored == null || !Arrays.equals(restored, pixels)) {
            return;
        }
        s.removeItem(COSName.FILTER);
        s.removeItem(COSName.DECODE_PARMS);
        s.removeItem(COSName.getPDFName("DL"));
        try (OutputStream out = s.createRawOutputStream()) {
            out.write(winner);
        }
        s.setItem(COSName.FILTER, COSName.FLATE_DECODE);
        if (winnerPredictor != 1) {
            COSDictionary parms = new COSDictionary();
            parms.setInt(COSName.getPDFName("Predictor"), winnerPredictor);
            parms.setInt(COSName.COLORS, components);
            parms.setInt(COSName.BITS_PER_COMPONENT, bpc);
            parms.setInt(COSName.COLUMNS, w);
            s.setItem(COSName.DECODE_PARMS, parms);
        }
    }

    private record Candidate(byte[] data, int predictor) {}

    private static int predictorOf(COSStream s) {
        Object parms = s.getDictionaryObject(COSName.DECODE_PARMS);
        if (parms == null) {
            return 1;
        }
        if (!(parms instanceof COSDictionary d)) {
            return -1;
        }
        int p = d.getInt(COSName.getPDFName("Predictor"), 1);
        return p == 1 || p >= 10 && p <= 15 ? p : -1;
    }

    private static int components(COSStream s) {
        try {
            var cs = s.getDictionaryObject(COSName.COLORSPACE);
            return cs == null ? -1 : PDColorSpace.create(cs).getNumberOfComponents();
        } catch (IOException | RuntimeException e) {
            return -1;
        }
    }

    // Deflates already-prepared bytes in chunks so a timed-out conversion can stop between chunks.
    private static byte[] deflate(byte[] data, int level) throws IOException {
        int len = data.length;
        Deflater d = new Deflater(level);
        ByteArrayOutputStream out = new ByteArrayOutputStream(Math.max(64, len / 4));
        byte[] buf = new byte[1 << 16];
        try {
            d.setInput(data);
            d.finish();
            long written = 0;
            while (!d.finished()) {
                int n = d.deflate(buf);
                out.write(buf, 0, n);
                written += n;
                if (written >= (1L << 20)) {
                    written = 0;
                    PdfFiles.stopIfInterrupted();
                }
            }
            return out.toByteArray();
        } finally {
            d.end();
        }
    }

    private static byte[] deflatePredicted(byte[] pixels, int row, int bpp, int predictor, int level)
            throws IOException {
        int rows = pixels.length / row;
        Deflater d = new Deflater(level);
        ByteArrayOutputStream out = new ByteArrayOutputStream(Math.max(64, pixels.length / 8));
        byte[] buf = new byte[1 << 16];
        int chunkRows = Math.max(1, (1 << 16) / (row + 1));
        byte[] chunk = new byte[chunkRows * (row + 1)];
        try {
            int chunks = 0;
            for (int r = 0; r < rows; ) {
                int used = 0;
                for (int k = 0; k < chunkRows && r < rows; k++, r++) {
                    int src = r * row;
                    int f = predictor == 15 ? choose(pixels, src, row, bpp, r > 0) : predictor - 10;
                    chunk[used++] = (byte) f;
                    filterRow(pixels, src, row, bpp, r > 0, f, chunk, used);
                    used += row;
                }
                if ((++chunks & 15) == 0) {
                    PdfFiles.stopIfInterrupted();
                }
                d.setInput(chunk, 0, used);
                while (!d.needsInput()) {
                    int n = d.deflate(buf);
                    out.write(buf, 0, n);
                }
            }
            d.finish();
            while (!d.finished()) {
                out.write(buf, 0, d.deflate(buf));
            }
            return out.toByteArray();
        } finally {
            d.end();
        }
    }

    private static int choose(byte[] px, int src, int row, int bpp, boolean hasPrev) {
        long[] cost = new long[5];
        int prev = src - row;
        for (int i = 0; i < row; i++) {
            int x = px[src + i] & 0xFF;
            int a = i >= bpp ? px[src + i - bpp] & 0xFF : 0;
            int b = hasPrev ? px[prev + i] & 0xFF : 0;
            int c = hasPrev && i >= bpp ? px[prev + i - bpp] & 0xFF : 0;
            cost[0] += Math.abs((byte) x);
            cost[1] += Math.abs((byte) (x - a));
            cost[2] += Math.abs((byte) (x - b));
            cost[3] += Math.abs((byte) (x - (a + b >>> 1)));
            cost[4] += Math.abs((byte) (x - paeth(a, b, c)));
        }
        int best = 0;
        for (int f = 1; f < 5; f++) {
            if (cost[f] < cost[best]) {
                best = f;
            }
        }
        return best;
    }

    private static void filterRow(byte[] px, int src, int row, int bpp, boolean hasPrev, int f, byte[] out, int dst) {
        int prev = src - row;
        for (int i = 0; i < row; i++) {
            int x = px[src + i] & 0xFF;
            int a = i >= bpp ? px[src + i - bpp] & 0xFF : 0;
            int b = hasPrev ? px[prev + i] & 0xFF : 0;
            int c = hasPrev && i >= bpp ? px[prev + i - bpp] & 0xFF : 0;
            int v = switch (f) {
                case 1 -> x - a;
                case 2 -> x - b;
                case 3 -> x - (a + b >>> 1);
                case 4 -> x - paeth(a, b, c);
                default -> x;
            };
            out[dst + i] = (byte) v;
        }
    }

    private static byte[] unforecast(byte[] data, int row, int bpp) {
        int rows = data.length / (row + 1);
        if (data.length % (row + 1) != 0) {
            return null;
        }
        byte[] out = new byte[rows * row];
        for (int r = 0; r < rows; r++) {
            int src = r * (row + 1);
            int tag = data[src] & 0xFF;
            if (tag > 4) {
                return null;
            }
            int dst = r * row;
            int prev = dst - row;
            for (int i = 0; i < row; i++) {
                int x = data[src + 1 + i] & 0xFF;
                int a = i >= bpp ? out[dst + i - bpp] & 0xFF : 0;
                int b = r > 0 ? out[prev + i] & 0xFF : 0;
                int c = r > 0 && i >= bpp ? out[prev + i - bpp] & 0xFF : 0;
                int v = switch (tag) {
                    case 1 -> x + a;
                    case 2 -> x + b;
                    case 3 -> x + (a + b >>> 1);
                    case 4 -> x + paeth(a, b, c);
                    default -> x;
                };
                out[dst + i] = (byte) v;
            }
        }
        return out;
    }

    private static byte[] inflate(byte[] data, int expected) {
        Inflater inf = new Inflater();
        try {
            inf.setInput(data);
            byte[] out = new byte[expected];
            int at = 0;
            while (!inf.finished()) {
                int n = inf.inflate(out, at, out.length - at);
                if (n == 0 && !inf.finished()) {
                    return null;
                }
                at += n;
            }
            return at == expected && inf.getRemaining() == 0 ? out : null;
        } catch (java.util.zip.DataFormatException e) {
            return null;
        } finally {
            inf.end();
        }
    }

    static int paeth(int a, int b, int c) {
        int p = a + b - c;
        int pa = Math.abs(p - a);
        int pb = Math.abs(p - b);
        int pc = Math.abs(p - c);
        return pa <= pb && pa <= pc ? a : pb <= pc ? b : c;
    }
}

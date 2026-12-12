package stirling.software.officeconvert.lineart;

import java.awt.color.ColorSpace;
import java.awt.image.BufferedImage;
import java.awt.image.DataBuffer;
import java.awt.image.DataBufferByte;
import java.awt.image.DataBufferInt;
import java.awt.image.PixelInterleavedSampleModel;
import java.awt.image.Raster;
import java.awt.image.SinglePixelPackedSampleModel;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Arrays;

final class Binarizer {

    private static final double QUANTUM = 65535.0;

    private static final double EIGHT_SCALE = 1 / 257.0;

    private static final double[] RED = weights(0.212656);

    private static final double[] GREEN = weights(0.715158);

    private static final double[] BLUE = weights(0.072186);

    private static final int MIN_BLUE_DEFICIT = 48;

    interface Rows {
        void process(float[] buffer, int first, int from, int to) throws IOException;
    }

    interface RingRows {
        void process(float[] rows, int capacity, int from, int to) throws IOException;
    }

    interface GreyBand {
        void accept(int y, float[] grey, int rows) throws IOException;
    }

    interface Greys {
        void each(GreyBand band) throws IOException;
    }

    private Binarizer() {}

    static Bitmap binarize(BufferedImage image, LineArt.Options options) {
        try {
            if (options.method() == LineArt.Method.EDGES && image.getColorModel().hasAlpha()) {
                Bitmap out = AlphaEdges.binarize(image, options);
                return options.inkColour() ? out.withInk(meanInk(Source.of(image), image.getHeight(), out)) : out;
            }
            return binarize(Source.of(image), options, image.getHeight());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static Bitmap binarize(Source source, LineArt.Options options, int rows) throws IOException {
        return binarize(source, options, rows, rows >= source.height);
    }

    static Bitmap binarize(Source source, LineArt.Options options, int rows, boolean keepEdges) throws IOException {
        LineArt.checkpoint();
        int w = source.width;
        int h = source.height;
        Tint tint = options.method() == LineArt.Method.SAUVOLA ? new Tint(w, h) : null;
        Greys greys = greys(source, rows, tint);
        Bitmap out = Bitmap.blank(w, h);
        switch (options.method()) {
            case FIXED -> {
                double level = options.threshold() / 100 * QUANTUM;
                scan(greys, w, h, 0, (buffer, first, from, to) -> {
                    for (int y = from; y < to; y++) {
                        LineArt.checkpoint();
                        int base = (y - first) * w;
                        for (int x = 0; x < w; x++) {
                            if (buffer[base + x] <= level) {
                                out.set(x, y);
                            }
                        }
                    }
                });
            }
            case OTSU -> {
                long[] histogram = new long[256];
                scan(greys, w, h, 0, (buffer, first, from, to) -> {
                    for (int i = (from - first) * w; i < (to - first) * w; i++) {
                        histogram[eight(buffer[i])]++;
                    }
                });
                int level = otsuLevel(histogram);
                scan(greys, w, h, 0, (buffer, first, from, to) -> {
                    for (int y = from; y < to; y++) {
                        LineArt.checkpoint();
                        int base = (y - first) * w;
                        for (int x = 0; x < w; x++) {
                            if (eight(buffer[base + x]) <= level) {
                                out.set(x, y);
                            }
                        }
                    }
                });
            }
            case FLOYD -> {
                double level = options.threshold() / 100 * QUANTUM;
                double[] below = new double[w];
                double[] carry = new double[w];
                scan(greys, w, h, 0, (buffer, first, from, to) -> {
                    for (int y = from; y < to; y++) {
                        LineArt.checkpoint();
                        int base = (y - first) * w;
                        System.arraycopy(below, 0, carry, 0, w);
                        Arrays.fill(below, 0);
                        for (int x = 0; x < w; x++) {
                            double value = buffer[base + x] + carry[x];
                            boolean ink = value <= level;
                            if (ink) {
                                out.set(x, y);
                            }
                            double error = value - (ink ? 0 : QUANTUM);
                            if (x + 1 < w) {
                                carry[x + 1] += error * 7 / 16;
                                below[x + 1] += error / 16;
                            }
                            if (x > 0) {
                                below[x - 1] += error * 3 / 16;
                            }
                            below[x] += error * 5 / 16;
                        }
                    }
                });
            }
            case SAUVOLA -> {
                int window = window(options.window(), w, h);
                Paper paper = new Paper(w, h, window);
                Bitmap core = Bitmap.blank(w, h);
                Bitmap edge = Bitmap.blank(w, h);
                int ahead = window / 2 + Paper.lookahead(w, h, window);
                Sauvola sauvola = new Sauvola(w, h, window, options.k(), tint);
                ring(greys, w, h, window / 2, ahead, (slots, capacity, from, to) -> {
                    paper.feed(slots, capacity, Math.min(h, to + ahead));
                    sauvola.rows(slots, capacity, from, to, paper, out, core, edge);
                });
                Paper.grow(out, core, edge, window);
            }
            case EDGES -> edges(greys, w, h, options.edgeLevel(), options.threshold(), out, keepEdges);
        }
        return options.inkColour() ? out.withInk(meanInk(source, rows, out)) : out;
    }

    static int context(LineArt.Options options, int w, int h) {
        return switch (options.method()) {
            case SAUVOLA -> {
                int window = window(options.window(), w, h);
                yield window / 2 + 1 + Math.ceilDiv(Paper.lookahead(w, h, window), 2);
            }
            case EDGES -> 2 * options.edgeLevel() + 1;
            case FIXED, FLOYD, OTSU -> 0;
        };
    }

    static int window(int requested, int w, int h) {
        if (requested > 0) {
            return requested | 1;
        }
        return Math.clamp(Math.min(w, h) / 48, 15, 127) | 1;
    }

    static Greys greys(Source source, int rows) throws IOException {
        return greys(source, rows, null);
    }

    static Greys greys(Source source, int rows, Tint tint) throws IOException {
        if (rows < source.height) {
            float[][] reuse = new float[2][];
            return band -> source.bands(rows, false, (y, image) -> {
                int slot = y == 0 ? 0 : 1;
                float[] values = grey(image, reuse[slot], tint, y);
                band.accept(y, values, image.getHeight());
                reuse[slot] = values;
            });
        }
        float[][] whole = new float[1][];
        source.bands(rows, false, (y, image) -> whole[0] = grey(image, null, tint, y));
        return band -> band.accept(0, whole[0], source.height);
    }

    static void scan(Greys greys, int w, int h, int radius, Rows sink) throws IOException {
        int[] state = new int[3];
        float[][] holder = {new float[0]};
        greys.each((y, grey, n) -> {
            LineArt.checkpoint();
            int first = state[0];
            int count = state[1];
            float[] buffer = holder[0];
            if (count == 0) {
                buffer = grey;
                first = y;
            } else {
                if (buffer.length < (count + n) * w) {
                    buffer = Arrays.copyOf(buffer, Math.multiplyExact(count + n, w));
                }
                System.arraycopy(grey, 0, buffer, count * w, n * w);
            }
            count += n;
            int available = first + count;
            int done = state[2];
            int to = available >= h ? h : available - radius;
            if (to > done) {
                sink.process(buffer, first, done, to);
                done = to;
            }
            int keep = Math.max(first, done - radius);
            if (keep > first && done < h) {
                int drop = keep - first;
                System.arraycopy(buffer, drop * w, buffer, 0, (count - drop) * w);
                count -= drop;
                first = keep;
            }
            holder[0] = buffer;
            state[0] = first;
            state[1] = count;
            state[2] = done;
        });
    }

    static void ring(Greys greys, int w, int h, int behind, int ahead, RingRows sink) throws IOException {
        float[][] holder = {null};
        int[] state = new int[2];
        greys.each((y, grey, n) -> {
            LineArt.checkpoint();
            float[] rows = holder[0];
            int capacity = state[0];
            int done = state[1];
            if (rows == null && y == 0 && n >= h) {
                rows = grey;
                capacity = h;
            } else {
                int alive = Math.max(0, Math.min(y, done - behind));
                if (rows == null || y + n - alive > capacity) {
                    int grown = Math.min(h, Math.max(y + n - alive, behind + ahead + n + 1));
                    float[] bigger = new float[Math.multiplyExact(grown, w)];
                    for (int row = alive; row < y; row++) {
                        System.arraycopy(rows, (row % capacity) * w, bigger, (row % grown) * w, w);
                    }
                    rows = bigger;
                    capacity = grown;
                }
                for (int i = 0; i < n; ) {
                    int slot = (y + i) % capacity;
                    int run = Math.min(n - i, capacity - slot);
                    System.arraycopy(grey, i * w, rows, slot * w, run * w);
                    i += run;
                }
            }
            int available = y + n;
            int to = available >= h ? h : available - ahead;
            if (to > done) {
                sink.process(rows, capacity, done, to);
                done = to;
            }
            holder[0] = rows;
            state[0] = capacity;
            state[1] = done;
        });
    }

    static float[] grey(BufferedImage image) {
        return grey(image, null);
    }

    static float[] grey(BufferedImage image, float[] reuse) {
        return grey(image, reuse, null, 0);
    }

    static float[] grey(BufferedImage image, float[] reuse, Tint tint, int top) {
        int w = image.getWidth();
        int h = image.getHeight();
        int size = Math.multiplyExact(w, h);
        float[] grey = reuse != null && reuse.length >= size ? reuse : new float[size];
        Raster raster = image.getRaster();
        if (raster.getNumBands() == 1 && image.getColorModel().getColorSpace().getType() == ColorSpace.TYPE_GRAY
                && image.getColorModel().getPixelSize() >= 8) {
            float scale = raster.getTransferType() == DataBuffer.TYPE_BYTE ? 257f : 1f;
            int[] row = new int[w];
            for (int y = 0; y < h; y++) {
                LineArt.checkpoint();
                raster.getSamples(0, y, w, 1, 0, row);
                for (int x = 0; x < w; x++) {
                    grey[y * w + x] = row[x] * scale;
                }
            }
            return grey;
        }
        boolean vivid = tint != null;
        boolean packed = (image.getType() == BufferedImage.TYPE_INT_RGB || image.getType() == BufferedImage.TYPE_INT_ARGB)
                && raster.getDataBuffer() instanceof DataBufferInt
                && raster.getSampleModel() instanceof SinglePixelPackedSampleModel;
        int dx = -raster.getSampleModelTranslateX();
        int dy = -raster.getSampleModelTranslateY();
        if (image.getType() == BufferedImage.TYPE_3BYTE_BGR && raster.getDataBuffer() instanceof DataBufferByte bytes
                && raster.getSampleModel() instanceof PixelInterleavedSampleModel model) {
            byte[] data = bytes.getData();
            int step = model.getPixelStride();
            int[] bands = model.getBandOffsets();
            for (int y = 0; y < h; y++) {
                LineArt.checkpoint();
                int offset = (y + dy) * model.getScanlineStride() + dx * step + bytes.getOffset();
                plainRow(data, offset, step, bands, grey, y * w, w);
                if (vivid && markBlocks(data, offset, step, bands, w, tint, top + y)) {
                    vividBlocks(data, offset, step, bands, grey, y * w, w, tint, top + y);
                }
            }
            return grey;
        }
        int[] data = packed ? ((DataBufferInt) raster.getDataBuffer()).getData() : null;
        int scan = packed ? ((SinglePixelPackedSampleModel) raster.getSampleModel()).getScanlineStride() : 0;
        int[] row = packed ? null : new int[w];
        for (int y = 0; y < h; y++) {
            LineArt.checkpoint();
            int offset = 0;
            if (packed) {
                offset = (y + dy) * scan + dx + raster.getDataBuffer().getOffset();
            } else {
                image.getRGB(0, y, w, 1, row, 0, w);
            }
            int[] pixels = packed ? data : row;
            int start = packed ? offset : 0;
            plainRow(pixels, start, grey, y * w, w);
            if (vivid && markBlocks(pixels, start, w, tint, top + y)) {
                vividBlocks(pixels, start, grey, y * w, w, tint, top + y);
            }
        }
        return grey;
    }

    private static void plainRow(byte[] data, int offset, int step, int[] bands, float[] grey, int row, int w) {
        for (int x = 0, o = offset; x < w; x++, o += step) {
            grey[row + x] = (float) (RED[data[o + bands[0]] & 0xFF] + GREEN[data[o + bands[1]] & 0xFF]
                    + BLUE[data[o + bands[2]] & 0xFF]);
        }
    }

    private static void plainRow(int[] pixels, int start, float[] grey, int row, int w) {
        for (int x = 0; x < w; x++) {
            int p = pixels[start + x];
            grey[row + x] = (float) (RED[(p >>> 16) & 0xFF] + GREEN[(p >>> 8) & 0xFF] + BLUE[p & 0xFF]);
        }
    }

    private static void vividBlocks(byte[] data, int offset, int step, int[] bands, float[] grey, int row, int w,
            Tint tint, int y) {
        for (int index = 0, words = tint.words(); index < words; index++) {
            for (long bits = tint.word(y, index); bits != 0; ) {
                int first = Long.numberOfTrailingZeros(bits);
                int run = Long.numberOfTrailingZeros(~(bits >>> first));
                bits &= run == 64 ? 0 : ~(((1L << run) - 1) << first);
                int from = (index * 64 + first) * Tint.BLOCK;
                for (int x = from, end = Math.min(w, from + run * Tint.BLOCK), o = offset + from * step; x < end;
                        x++, o += step) {
                    grey[row + x] = tagged(grey[row + x], deficit(data[o + bands[0]] & 0xFF,
                            data[o + bands[1]] & 0xFF, data[o + bands[2]] & 0xFF));
                }
            }
        }
    }

    private static void vividBlocks(int[] pixels, int start, float[] grey, int row, int w, Tint tint, int y) {
        for (int index = 0, words = tint.words(); index < words; index++) {
            for (long bits = tint.word(y, index); bits != 0; ) {
                int first = Long.numberOfTrailingZeros(bits);
                int run = Long.numberOfTrailingZeros(~(bits >>> first));
                bits &= run == 64 ? 0 : ~(((1L << run) - 1) << first);
                int from = (index * 64 + first) * Tint.BLOCK;
                for (int x = from, end = Math.min(w, from + run * Tint.BLOCK); x < end; x++) {
                    int p = pixels[start + x];
                    grey[row + x] = tagged(grey[row + x], deficit((p >>> 16) & 0xFF, (p >>> 8) & 0xFF, p & 0xFF));
                }
            }
        }
    }

    private static boolean markBlocks(byte[] data, int offset, int step, int[] bands, int w, Tint tint, int y) {
        boolean any = false;
        for (int x = 0; x < w; x += Tint.BLOCK, offset += Tint.BLOCK * step) {
            int b = data[offset + bands[2]] & 0xFF;
            if ((data[offset + bands[0]] & 0xFF) - b >= MIN_BLUE_DEFICIT
                    && (data[offset + bands[1]] & 0xFF) - b >= MIN_BLUE_DEFICIT) {
                tint.mark(y, x / Tint.BLOCK);
                if (x > 0) {
                    tint.mark(y, x / Tint.BLOCK - 1);
                }
                any = true;
            }
        }
        return any;
    }

    private static boolean markBlocks(int[] pixels, int start, int w, Tint tint, int y) {
        boolean any = false;
        for (int x = 0; x < w; x += Tint.BLOCK) {
            int p = pixels[start + x];
            int b = p & 0xFF;
            if (((p >>> 16) & 0xFF) - b >= MIN_BLUE_DEFICIT && ((p >>> 8) & 0xFF) - b >= MIN_BLUE_DEFICIT) {
                tint.mark(y, x / Tint.BLOCK);
                if (x > 0) {
                    tint.mark(y, x / Tint.BLOCK - 1);
                }
                any = true;
            }
        }
        return any;
    }

    static int deficit(int r, int g, int b) {
        int deficit = Math.min(r, g) - b;
        return deficit & ~(deficit - MIN_BLUE_DEFICIT >> 31);
    }

    static float tagged(float luminance, int deficit) {
        return Float.intBitsToFloat(Float.floatToRawIntBits(luminance) & ~0xFF | deficit);
    }

    static int blueDeficit(float tagged) {
        return Float.floatToRawIntBits(tagged) & 0xFF;
    }

    private static double[] weights(double weight) {
        double[] table = new double[256];
        for (int i = 0; i < 256; i++) {
            table[i] = weight * (i * 257);
        }
        return table;
    }

    private static void edges(Greys greys, int w, int h, int level, double threshold, Bitmap out, boolean keep)
            throws IOException {
        float[] line = new float[w];
        double[][] ring = new double[2 * level + 1][];
        int[] ringRow = new int[2 * level + 1];
        thresholdEdges(band -> {
            Arrays.fill(ringRow, -1);
            scan(greys, w, h, level, (buffer, first, from, to) -> {
                for (int y = from; y < to; y++) {
                    LineArt.checkpoint();
                    negatedEdges(buffer, first, w, h, y, level, ring, ringRow, line);
                    band.accept(y, line, 1);
                }
            });
        }, w, h, threshold, out, keep);
    }

    static void thresholdEdges(Greys lines, int w, int h, double threshold, Bitmap out) throws IOException {
        thresholdEdges(lines, w, h, threshold, out, false);
    }

    static void thresholdEdges(Greys lines, int w, int h, double threshold, Bitmap out, boolean keep)
            throws IOException {
        double[] histogram = new double[65536];
        char[] bins = keep ? new char[Math.multiplyExact(w, h)] : null;
        lines.each((y, line, rows) -> {
            int at = y * w;
            for (float f : line) {
                int j = bin(f);
                histogram[j]++;
                if (bins != null && at < bins.length) {
                    bins[at++] = (char) j;
                }
            }
        });
        double[] first = stretch(histogram, (double) w * h);
        double[] again = new double[65536];
        for (int j = 0; j < first.length; j++) {
            again[bin((float) first[j])] += histogram[j];
        }
        double[] second = stretch(again, (double) w * h);
        boolean[] ink = new boolean[65536];
        double level = threshold / 100 * QUANTUM;
        for (int j = 0; j < ink.length; j++) {
            ink[j] = second[bin((float) first[j])] <= level;
        }
        if (bins != null) {
            for (int y = 0; y < h; y++) {
                LineArt.checkpoint();
                int row = y * w;
                for (int x = 0; x < w; x++) {
                    if (ink[bins[row + x]]) {
                        out.set(x, y);
                    }
                }
            }
            return;
        }
        lines.each((y, line, rows) -> {
            for (int x = 0; x < w; x++) {
                if (ink[bin(line[x])]) {
                    out.set(x, y);
                }
            }
        });
    }

    private static double[] stretch(double[] histogram, double n) {
        double blackPoint = 0.02 * n;
        double whitePoint = 0.99 * n;
        int black = 0;
        double sum = 0;
        for (; black <= 65535; black++) {
            sum += histogram[black];
            if (sum > blackPoint) {
                break;
            }
        }
        int white = 65535;
        sum = 0;
        for (; white != 0; white--) {
            sum += histogram[white];
            if (sum > n - whitePoint) {
                break;
            }
        }
        double[] map = new double[65536];
        double gamma = white == black ? 0 : 1.0 / (white - black);
        for (int j = 0; j < map.length; j++) {
            map[j] = white == black ? j : j < black ? 0 : j > white ? QUANTUM
                    : (float) Math.clamp(QUANTUM * gamma * (j - black), 0, QUANTUM);
        }
        return map;
    }

    static long edgeBytes(int w, int h) {
        return 2L * w * h;
    }

    private static int bin(float f) {
        if (!(f > 0)) {
            return 0;
        }
        if (f >= 65535f) {
            return 65535;
        }
        return (int) (f + 0.5);
    }

    private static void negatedEdges(float[] buffer, int first, int w, int h, int y, int r, double[][] ring,
            int[] ringRow, float[] line) {
        int k = 2 * r + 1;
        double area = k * k;
        for (int dy = -r; dy <= r; dy++) {
            int yy = Math.clamp(y + dy, 0, h - 1);
            int slot = yy % k;
            if (ringRow[slot] != yy) {
                ring[slot] = across(buffer, (yy - first) * w, w, r, ring[slot]);
                ringRow[slot] = yy;
            }
        }
        int row = (y - first) * w;
        for (int x = 0; x < w; x++) {
            double total = 0;
            for (int dy = -r; dy <= r; dy++) {
                total += ring[Math.clamp(y + dy, 0, h - 1) % k][x];
            }
            float edge = (float) (area * buffer[row + x] - total);
            line[x] = (float) (QUANTUM - edge);
        }
    }

    private static double[] across(float[] buffer, int row, int w, int r, double[] reuse) {
        double[] sums = reuse != null && reuse.length == w ? reuse : new double[w];
        double s = 0;
        for (int dx = -r; dx <= r; dx++) {
            s += buffer[row + Math.clamp(dx, 0, w - 1)];
        }
        sums[0] = s;
        for (int x = 1; x < w; x++) {
            s += (double) buffer[row + Math.min(x + r, w - 1)] - buffer[row + Math.max(x - r - 1, 0)];
            sums[x] = s;
        }
        return sums;
    }

    static int otsuLevel(long[] histogram) {
        long total = 0;
        double sumAll = 0;
        for (int i = 0; i < 256; i++) {
            total += histogram[i];
            sumAll += (double) i * histogram[i];
        }
        double sumBelow = 0;
        long below = 0;
        double best = -1;
        int level = 127;
        for (int t = 0; t < 255; t++) {
            below += histogram[t];
            sumBelow += (double) t * histogram[t];
            long above = total - below;
            if (below == 0 || above == 0) {
                continue;
            }
            double meanBelow = sumBelow / below;
            double meanAbove = (sumAll - sumBelow) / above;
            double between = (double) below * above * (meanBelow - meanAbove) * (meanBelow - meanAbove);
            if (between > best) {
                best = between;
                level = t;
            }
        }
        return level;
    }

    static int eight(float f) {
        return Math.max(0, Math.min(255, (int) (f * EIGHT_SCALE + 0.5)));
    }

    private static int meanInk(Source source, int rows, Bitmap bitmap) throws IOException {
        int w = bitmap.width();
        int[] row = new int[w];
        long[] sums = new long[4];
        boolean[] grey = {false};
        source.bands(rows, false, (y0, image) -> {
            if (image.getRaster().getNumBands() == 1) {
                grey[0] = true;
                return;
            }
            for (int y = 0; y < image.getHeight(); y++) {
                LineArt.checkpoint();
                image.getRGB(0, y, w, 1, row, 0, w);
                for (int x = 0; x < w; x++) {
                    if (bitmap.ink(x, y0 + y)) {
                        int p = row[x];
                        sums[0] += (p >>> 16) & 0xFF;
                        sums[1] += (p >>> 8) & 0xFF;
                        sums[2] += p & 0xFF;
                        sums[3]++;
                    }
                }
            }
        });
        if (grey[0] || sums[3] == 0) {
            return 0;
        }
        long n = sums[3];
        return (int) (sums[0] / n) << 16 | (int) (sums[1] / n) << 8 | (int) (sums[2] / n);
    }
}

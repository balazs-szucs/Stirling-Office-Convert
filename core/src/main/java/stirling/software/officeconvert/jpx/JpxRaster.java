package stirling.software.officeconvert.jpx;

public final class JpxRaster {

    private static final long MAX_SAMPLES = Integer.MAX_VALUE - 8;

    private final int[] widths;

    private final int[] heights;

    private final int[] depths;

    private final boolean[] signed;

    private final int[] x0;

    private final int[] y0;

    private final int[] dx;

    private final int[] dy;

    private final byte[][] bytes;

    private final short[][] shorts;

    private final int imageX0;

    private final int imageY0;

    private final int width;

    private final int height;

    JpxRaster(Siz siz, int reduce, long maxSamples, int bands) throws JpxException {
        this(siz, reduce, maxSamples, bands, null);
    }

    JpxRaster(Siz siz, int reduce, long maxSamples, int bands, TileDecoder.Scratch scratch) throws JpxException {
        int n = siz.components();
        widths = new int[n];
        heights = new int[n];
        depths = new int[n];
        signed = new boolean[n];
        x0 = new int[n];
        y0 = new int[n];
        dx = siz.dx().clone();
        dy = siz.dy().clone();
        bytes = new byte[n][];
        shorts = new short[n][];
        long total = 0;
        for (int c = 0; c < n; c++) {
            x0[c] = (int) Siz.ceilShift(Siz.ceilDiv(siz.x0(), dx[c]), reduce);
            y0[c] = (int) Siz.ceilShift(Siz.ceilDiv(siz.y0(), dy[c]), reduce);
            widths[c] = (int) Siz.ceilShift(Siz.ceilDiv(siz.width(), dx[c]), reduce) - x0[c];
            heights[c] = (int) Siz.ceilShift(Siz.ceilDiv(siz.height(), dy[c]), reduce) - y0[c];
            depths[c] = Math.min(16, siz.depth()[c]);
            signed[c] = siz.signed()[c];
            long term = Math.max(0L, (long) widths[c] * heights[c]);
            total = term > Long.MAX_VALUE - total ? Long.MAX_VALUE : total + term;
        }
        ImageGrid grid = ImageGrid.of(siz, reduce);
        imageX0 = grid.x0();
        imageY0 = grid.y0();
        width = grid.width();
        height = grid.height();
        if (width <= 0 || height <= 0) {
            throw new JpxException("JPEG 2000 image is empty");
        }
        long gridSamples = (long) width * height;
        long bandsSamples = gridSamples > Long.MAX_VALUE / Math.max(1, bands) ? Long.MAX_VALUE
                : gridSamples * Math.max(1, bands);
        long samples = Math.max(total, bandsSamples);
        long limit = Math.min(maxSamples, MAX_SAMPLES);
        if (samples > limit) {
            throw new JpxException("JPEG 2000 image has " + samples + " samples, more than " + limit);
        }
        for (int c = 0; c < n; c++) {
            int size = widths[c] * heights[c];
            if (depths[c] <= 8) {
                bytes[c] = scratch == null ? new byte[size] : scratch.bytes(c, size);
            } else {
                shorts[c] = scratch == null ? new short[size] : scratch.shorts(c, size);
            }
        }
        if (siz.uniform()) {
            for (int c = 0; c < n; c++) {
                dx[c] = 1;
                dy[c] = 1;
            }
        }
    }

    public int components() {
        return widths.length;
    }

    public int width() {
        return width;
    }

    public int height() {
        return height;
    }

    public int width(int c) {
        return widths[c];
    }

    public int height(int c) {
        return heights[c];
    }

    public int depth(int c) {
        return depths[c];
    }

    public boolean signed(int c) {
        return signed[c];
    }

    public int sample(int c, int x, int y) {
        int i = y * widths[c] + x;
        return bytes[c] != null ? bytes[c][i] & 0xFF : shorts[c][i] & 0xFFFF;
    }

    void row(int c, int y, int[] out, int minus) {
        int w = widths[c];
        int at = y * w;
        if (bytes[c] != null) {
            byte[] b = bytes[c];
            for (int x = 0; x < w; x++) {
                out[x] = (b[at + x] & 0xFF) - minus;
            }
        } else {
            short[] s = shorts[c];
            for (int x = 0; x < w; x++) {
                out[x] = (s[at + x] & 0xFFFF) - minus;
            }
        }
    }

    public int imageSample(int c, int x, int y) {
        if (widths[c] == 0 || heights[c] == 0) {
            return 0;
        }
        if (dx[c] == 1 && dy[c] == 1) {
            return sample(c, x, y);
        }
        int sx = Math.clamp(Math.floorDiv(imageX0 + x, dx[c]) - x0[c], 0, widths[c] - 1);
        int sy = Math.clamp(Math.floorDiv(imageY0 + y, dy[c]) - y0[c], 0, heights[c] - 1);
        return sample(c, sx, sy);
    }

    boolean subsampled(int c) {
        return dx[c] > 1 || dy[c] > 1;
    }

    int originX(int c) {
        return x0[c];
    }

    int originY(int c) {
        return y0[c];
    }

    void set(int c, int i, int v) {
        if (bytes[c] != null) {
            bytes[c][i] = (byte) v;
        } else {
            shorts[c][i] = (short) v;
        }
    }
}

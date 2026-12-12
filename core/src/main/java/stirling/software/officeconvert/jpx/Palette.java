package stirling.software.officeconvert.jpx;

record Palette(int entries, int[] depth, int[][] values) {

    static Palette read(Bytes b) throws JpxException {
        int entries = b.u16();
        int columns = b.u8();
        if (entries < 1 || entries > 1024 || columns < 1) {
            throw new JpxException("Invalid JPEG 2000 palette");
        }
        int[] depth = new int[columns];
        int[] precision = new int[columns];
        for (int i = 0; i < columns; i++) {
            precision[i] = (b.u8() & 0x7F) + 1;
            if (precision[i] > 32) {
                throw new JpxException("Invalid JPEG 2000 palette");
            }
            depth[i] = Math.min(16, precision[i]);
        }
        int[][] values = new int[columns][entries];
        for (int e = 0; e < entries; e++) {
            for (int i = 0; i < columns; i++) {
                int bytes = (precision[i] + 7) / 8;
                long v = 0;
                for (int k = 0; k < bytes; k++) {
                    v = v << 8 | b.u8();
                }
                int down = Math.max(0, precision[i] - 16);
                values[i][e] = (int) (v >> down) & (1 << depth[i]) - 1;
            }
        }
        return new Palette(entries, depth, values);
    }
}

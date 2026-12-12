package stirling.software.officeconvert.jpx;

import java.awt.Rectangle;
import java.io.IOException;

public final class JpxDecoder {

    private JpxDecoder() {}

    public static JpxImage decode(byte[] data) throws IOException {
        return decode(data, JpxOptions.defaults());
    }

    public static JpxImage decode(byte[] data, JpxOptions options) throws IOException {
        return decode(data, options, null);
    }

    static JpxImage decode(byte[] data, JpxOptions options, TileDecoder.Scratch scratch) throws IOException {
        Jp2Boxes boxes = Jp2Boxes.read(data);
        Codestream cs = Codestream.parse(data, boxes.codestreamStart, boxes.codestreamEnd);
        int reduce = Math.min(options.reduce(), minimumLevels(cs));
        if (boxes.palette != null) {
            reduce = 0;
        }
        JpxRaster raster = new JpxRaster(cs.siz, reduce, options.maxSamples(),
                ImageComposer.bands(boxes, cs.siz.components()), scratch);
        TileDecoder decoder = new TileDecoder(cs, raster, reduce, options.maxSamples(), scratch);
        Rectangle region = options.region();
        for (int t = 0; t < cs.tiles.length; t++) {
            if (wanted(cs.siz, t, region)) {
                decoder.decode(t);
            }
        }
        return new JpxImage(raster, boxes, reduce);
    }

    public static boolean palette(byte[] data) {
        try {
            return Jp2Boxes.read(data).palette != null;
        } catch (JpxException e) {
            return false;
        }
    }

    public static boolean inferredSycc(byte[] data) {
        try {
            Jp2Boxes boxes = Jp2Boxes.read(data);
            if (boxes.palette != null) {
                return false;
            }
            for (ColourSpec spec : boxes.colours) {
                if (spec.method() == 1 && knownEnumerated(spec.enumerated())) {
                    return false;
                }
                if ((spec.method() == 2 || spec.method() == 3) && spec.icc() != null
                        && Profiles.icc(spec.icc()) != null) {
                    return false;
                }
            }
            if (boxes.definitions != null) {
                for (int[] d : boxes.definitions) {
                    if (d.length > 1 && (d[1] == 1 || d[1] == 2)) {
                        return false;
                    }
                }
            }
            Siz siz = Codestream.header(data, boxes.codestreamStart, boxes.codestreamEnd);
            return siz.components() == 3 && siz.dx()[0] == 1 && siz.dy()[0] == 1
                    && (siz.dx()[1] > 1 || siz.dy()[1] > 1);
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }

    private static boolean knownEnumerated(int enumerated) {
        return switch (enumerated) {
            case ColourSpec.SRGB, ColourSpec.GREY, ColourSpec.SYCC, ColourSpec.CMYK, ColourSpec.YCCK,
                    ColourSpec.LAB, ColourSpec.ESRGB, ColourSpec.ROMM, ColourSpec.ESYCC -> true;
            default -> false;
        };
    }

    public static int[] size(byte[] data) throws IOException {
        Jp2Boxes boxes = Jp2Boxes.read(data);
        Siz siz = Codestream.header(data, boxes.codestreamStart, boxes.codestreamEnd);
        ImageGrid grid = ImageGrid.of(siz, 0);
        return new int[] {grid.width(), grid.height(), siz.components()};
    }

    private static int minimumLevels(Codestream cs) {
        int min = levels(cs.main);
        for (TileStream t : cs.tiles) {
            if (t.present()) {
                min = Math.min(min, levels(t.markers));
            }
        }
        return min;
    }

    private static int levels(MarkerSet m) {
        int min = m.cod == null ? Integer.MAX_VALUE : m.cod.style().levels();
        for (ComponentStyle s : m.coc.values()) {
            min = Math.min(min, s.levels());
        }
        return min;
    }

    private static boolean wanted(Siz siz, int t, Rectangle region) {
        if (region == null) {
            return true;
        }
        long[] r = siz.tileRect(t);
        int sx = 1;
        int sy = 1;
        if (siz.uniform()) {
            sx = siz.dx()[0];
            sy = siz.dy()[0];
        }
        long x0 = siz.x0() + (long) region.x * sx;
        long y0 = siz.y0() + (long) region.y * sy;
        long x1 = x0 + (long) region.width * sx;
        long y1 = y0 + (long) region.height * sy;
        return r[0] < x1 && r[2] > x0 && r[1] < y1 && r[3] > y0;
    }
}

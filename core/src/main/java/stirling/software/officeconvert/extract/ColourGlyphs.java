package stirling.software.officeconvert.extract;

import java.awt.Color;
import java.awt.geom.AffineTransform;
import java.awt.geom.GeneralPath;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.apache.fontbox.ttf.GlyphData;
import org.apache.fontbox.ttf.GlyphTable;
import org.apache.fontbox.ttf.TrueTypeFont;

/**
 * Colour paint carried outside the glyf outlines: COLRv0 layers coloured from
 * the CPAL palette, and bitmap strikes (sbix/CBDT) that leave the glyf empty.
 * PDFBox paints only the glyf outline, so a colour glyph would render blank
 * and count as blank during extraction unless the paint is honoured here.
 */
public final class ColourGlyphs {

    private static final Set<String> COLOUR_TABLES = Set.of("COLR", "CPAL", "sbix", "CBDT", "CBLC", "SVG ");

    // Counts are uint16 in the table; the bounds check against the table
    // length below is what actually guards the arrays.
    private static final int MAX_LAYERS = 65_535;

    private static final int MAX_CACHED_PATHS = 4096;

    /** One paint layer: a normalized (1000-upem) outline and its palette colour, or null for the text colour. */
    record Layer(GeneralPath path, Color colour) {}

    private final TrueTypeFont font;
    private final int[] baseGlyphs;
    private final int[] baseFirstLayer;
    private final int[] baseNumLayers;
    private final int[] layerGlyphs;
    private final int[] layerPalettes;
    private final Color[] palette;
    private final byte[] sbix;
    private final boolean bitmap;
    private final Map<Integer, List<Layer>> paths = new LinkedHashMap<>();

    private ColourGlyphs(TrueTypeFont font, int[] baseGlyphs, int[] baseFirstLayer, int[] baseNumLayers,
            int[] layerGlyphs, int[] layerPalettes, Color[] palette, byte[] sbix, boolean bitmap) {
        this.font = font;
        this.baseGlyphs = baseGlyphs;
        this.baseFirstLayer = baseFirstLayer;
        this.baseNumLayers = baseNumLayers;
        this.layerGlyphs = layerGlyphs;
        this.layerPalettes = layerPalettes;
        this.palette = palette;
        this.sbix = sbix;
        this.bitmap = bitmap;
    }

    public static boolean colourFont(TrueTypeFont font) {
        return font != null && font.getTableMap() != null
                && font.getTableMap().keySet().stream().anyMatch(COLOUR_TABLES::contains);
    }

    /** Parses the colour tables of an embedded program, or null when it carries none. */
    static ColourGlyphs of(TrueTypeFont font) {
        if (font == null || !colourFont(font)) {
            return null;
        }
        try {
            byte[] colr = table(font, "COLR");
            byte[] cpal = table(font, "CPAL");
            byte[] sbix = table(font, "sbix");
            boolean bitmap = font.getTableMap().containsKey("CBDT") || font.getTableMap().containsKey("sbix");
            Color[] palette = palette(cpal);
            int[] baseGlyphs = new int[0];
            int[] baseFirst = new int[0];
            int[] baseCount = new int[0];
            int[] layerGlyphs = new int[0];
            int[] layerPalettes = new int[0];
            if (colr != null && colr.length >= 14) {
                ByteBuffer b = ByteBuffer.wrap(colr);
                if ((b.getShort(0) & 0xFFFF) == 0) {
                    // COLRv0 header: version, base count, base array offset,
                    // layer array offset, layer count (then v1 offsets).
                    int bases = b.getShort(2) & 0xFFFF;
                    long baseAt = b.getInt(4) & 0xFFFFFFFFL;
                    long layerAt = b.getInt(8) & 0xFFFFFFFFL;
                    int layers = b.getShort(12) & 0xFFFF;
                    if (bases <= MAX_LAYERS && layers <= MAX_LAYERS && baseAt + 6L * bases <= colr.length
                            && layerAt + 4L * layers <= colr.length) {
                        baseGlyphs = new int[bases];
                        baseFirst = new int[bases];
                        baseCount = new int[bases];
                        for (int i = 0; i < bases; i++) {
                            int at = (int) baseAt + 6 * i;
                            baseGlyphs[i] = b.getShort(at) & 0xFFFF;
                            baseFirst[i] = b.getShort(at + 2) & 0xFFFF;
                            baseCount[i] = b.getShort(at + 4) & 0xFFFF;
                        }
                        layerGlyphs = new int[layers];
                        layerPalettes = new int[layers];
                        for (int i = 0; i < layers; i++) {
                            int at = (int) layerAt + 4 * i;
                            layerGlyphs[i] = b.getShort(at) & 0xFFFF;
                            layerPalettes[i] = b.getShort(at + 2) & 0xFFFF;
                        }
                    }
                }
            }
            return new ColourGlyphs(font, baseGlyphs, baseFirst, baseCount, layerGlyphs, layerPalettes, palette,
                    sbix, bitmap);
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    private static byte[] table(TrueTypeFont font, String tag) throws IOException {
        var t = font.getTableMap().get(tag);
        return t == null ? null : font.getTableBytes(t);
    }

    private static Color[] palette(byte[] cpal) {
        if (cpal == null || cpal.length < 12) {
            return new Color[0];
        }
        ByteBuffer b = ByteBuffer.wrap(cpal);
        int entries = b.getShort(2) & 0xFFFF;
        int numPalettes = b.getShort(4) & 0xFFFF;
        int numRecords = b.getShort(6) & 0xFFFF;
        long records = b.getInt(8) & 0xFFFFFFFFL;
        if (entries == 0 || numPalettes == 0 || records + 4L * numRecords > cpal.length) {
            return new Color[0];
        }
        // One start index per palette precedes the colour records; palette 0 is the default.
        int first = 0;
        if (12 + 2L * numPalettes <= cpal.length) {
            first = b.getShort(12) & 0xFFFF;
        }
        if (first + entries > numRecords) {
            return new Color[0];
        }
        Color[] out = new Color[entries];
        for (int i = 0; i < entries; i++) {
            int at = (int) records + 4 * (first + i);
            int blue = cpal[at] & 0xFF;
            int green = cpal[at + 1] & 0xFF;
            int red = cpal[at + 2] & 0xFF;
            int alpha = cpal[at + 3] & 0xFF;
            out[i] = alpha == 0 ? null : new Color(red, green, blue, alpha);
        }
        return out;
    }

    /** True when the glyph carries paint outside glyf (a COLR layer stack or a bitmap strike). */
    boolean painted(int gid) {
        return !layers(gid).isEmpty() || sbixPainted(gid) || bitmapAt(gid);
    }

    private boolean bitmapAt(int gid) {
        // CBDT strikes cannot be indexed cheaply per glyph here; a font carrying
        // bitmap strikes paints glyphs whose glyf is empty, so keeping the
        // mapped scalar beats replacing it with a space.
        return bitmap && sbix == null;
    }

    private boolean sbixPainted(int gid) {
        if (sbix == null || sbix.length < 12 || gid < 0) {
            return false;
        }
        try {
            ByteBuffer b = ByteBuffer.wrap(sbix);
            long strikes = b.getInt(4) & 0xFFFFFFFFL;
            if (strikes < 1 || strikes > 64) {
                return false;
            }
            for (int s = 0; s < strikes; s++) {
                int at = 8 + 4 * s;
                if (at + 4 > sbix.length) {
                    return false;
                }
                int strike = b.getInt(at);
                if (strike < 0 || strike + 12 > sbix.length) {
                    continue;
                }
                int records = strike + b.getInt(strike + 4);
                // One Offset32 per glyph, from the start of the strike's records.
                int glyphAt = records + 4 * gid;
                if (glyphAt < 0 || glyphAt + 4 > sbix.length) {
                    continue;
                }
                int offset = b.getInt(glyphAt);
                int next = glyphAt + 8 <= sbix.length ? b.getInt(glyphAt + 4) : 0;
                // Glyph data carries an 8-byte header; a bare offset with no bytes is no paint.
                if (offset > 0 && (next <= 0 || next - offset > 8) && records + offset + 12 <= sbix.length) {
                    return true;
                }
            }
        } catch (RuntimeException e) {
            return false;
        }
        return false;
    }

    /** The glyph's COLRv0 paint layers in drawing order; empty when it has none. */
    synchronized List<Layer> layers(int gid) {
        List<Layer> known = paths.get(gid);
        if (known != null) {
            return known;
        }
        List<Layer> out = new ArrayList<>();
        int base = baseIndex(gid);
        GlyphTable glyphTable = null;
        int upem = 0;
        if (base >= 0) {
            try {
                glyphTable = font.getGlyph();
                upem = font.getUnitsPerEm();
            } catch (IOException | RuntimeException e) {
                glyphTable = null;
            }
        }
        if (base >= 0 && glyphTable != null) {
            int first = baseFirstLayer[base];
            int count = baseNumLayers[base];
            float scale = upem > 0 ? 1000f / upem : 1f;
            for (int i = 0; i < count && first + i < layerGlyphs.length; i++) {
                int layerGid = layerGlyphs[first + i];
                try {
                    GlyphData data = glyphTable.getGlyph(layerGid);
                    if (data == null) {
                        continue;
                    }
                    GeneralPath raw = data.getPath();
                    if (raw == null || raw.getBounds2D().isEmpty()) {
                        continue;
                    }
                    GeneralPath path = new GeneralPath(raw);
                    if (scale != 1f) {
                        path.transform(AffineTransform.getScaleInstance(scale, scale));
                    }
                    int paletteIndex = layerPalettes[first + i];
                    boolean foreground = paletteIndex == 0xFFFF;
                    Color colour = foreground || paletteIndex >= palette.length ? null : palette[paletteIndex];
                    if (!foreground && paletteIndex < palette.length && colour == null) {
                        continue; // a fully transparent palette entry paints nothing
                    }
                    out.add(new Layer(path, colour));
                } catch (IOException | RuntimeException e) {
                    continue;
                }
            }
        }
        List<Layer> result = List.copyOf(out);
        if (paths.size() < MAX_CACHED_PATHS) {
            paths.put(gid, result);
        }
        return result;
    }

    private int baseIndex(int gid) {
        int lo = 0;
        int hi = baseGlyphs.length - 1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            if (baseGlyphs[mid] < gid) {
                lo = mid + 1;
            } else if (baseGlyphs[mid] > gid) {
                hi = mid - 1;
            } else {
                return mid;
            }
        }
        return -1;
    }
}

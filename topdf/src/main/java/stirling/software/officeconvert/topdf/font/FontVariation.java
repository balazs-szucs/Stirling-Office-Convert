package stirling.software.officeconvert.topdf.font;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The advance-width variation of a variable font: its {@code fvar} axes and the {@code HVAR} deltas
 * (an item variation store over a delta-set index map). Parsing follows the OpenType layout fontTools
 * reads and writes; anything malformed simply yields no variation, never a broken font.
 */
final class FontVariation {

    record Axis(String tag, float min, float def, float max) {}

    private static final int MAX_AXES = 64;

    private static final int MAX_REGIONS = 8192;

    private static final int MAX_SUBTABLES = 512;

    private static final int MAX_DELTAS = 4_000_000;

    private final List<Axis> axes;

    // [region][axis] -> {start, peak, end} in normalized coordinates
    private final float[][][] regions;

    // varIdx per glyph: subtable in the high 16 bits, item in the low 16; -1 when there is no map
    private final int[] glyphVarIdx;

    // per subtable: region index per stored delta slot, and the flattened delta values [item][slot]
    private final int[][] subtableRegions;

    private final int[][] subtableDeltas;

    private FontVariation(List<Axis> axes, float[][][] regions, int[] glyphVarIdx, int[][] subtableRegions,
            int[][] subtableDeltas) {
        this.axes = axes;
        this.regions = regions;
        this.glyphVarIdx = glyphVarIdx;
        this.subtableRegions = subtableRegions;
        this.subtableDeltas = subtableDeltas;
    }

    List<Axis> axes() {
        return axes;
    }

    /** Parses {@code wght 700, wdth 50} (tags may be quoted, as in CSS); empty when nothing parses. */
    static Map<String, Float> parseSettings(String settings) {
        Map<String, Float> out = new LinkedHashMap<>();
        if (settings == null) {
            return out;
        }
        for (String part : settings.split(",")) {
            String s = part.strip();
            if (s.isEmpty()) {
                continue;
            }
            int i = 0;
            String tag;
            if (s.charAt(0) == '"' || s.charAt(0) == '\'') {
                int end = s.indexOf(s.charAt(0), 1);
                if (end < 0) {
                    continue;
                }
                tag = s.substring(1, end);
                i = end + 1;
            } else {
                int end = 0;
                while (end < s.length() && !Character.isWhitespace(s.charAt(end))) {
                    end++;
                }
                tag = s.substring(0, end);
                i = end;
            }
            while (i < s.length() && Character.isWhitespace(s.charAt(i))) {
                i++;
            }
            if (tag.length() != 4 || i >= s.length()) {
                continue;
            }
            try {
                float value = Float.parseFloat(s.substring(i).strip());
                if (Float.isFinite(value)) {
                    out.put(tag, value);
                }
            } catch (NumberFormatException ignored) {
                // a malformed axis setting is dropped, as a browser drops it
            }
        }
        return out;
    }

    /** The settings as {@code wght 700, wdth 50}: whole numbers without a decimal point. */
    static String formatSettings(Map<String, Float> settings) {
        java.util.List<String> keys = new java.util.ArrayList<>(settings.keySet());
        keys.sort(java.util.Comparator.comparingInt(
                (String tag) -> switch (tag) {
                    case "wght" -> 0;
                    case "wdth" -> 1;
                    case "opsz" -> 2;
                    default -> 3;
                }).thenComparing(java.util.Comparator.<String>naturalOrder()));
        StringBuilder sb = new StringBuilder();
        for (String tag : keys) {
            Map.Entry<String, Float> e = Map.entry(tag, settings.get(tag));
            if (sb.length() > 0) {
                sb.append(", ");
            }
            float v = e.getValue();
            sb.append(e.getKey()).append(' ');
            if (v == Math.rint(v) && Math.abs(v) < 1_000_000) {
                sb.append((long) v);
            } else {
                sb.append(v);
            }
        }
        return sb.toString();
    }

    /** Normalized coordinates (-1..1) for user axis values aligned with {@link #axes()}. */
    float[] normalized(float[] user) {
        float[] n = new float[axes.size()];
        for (int i = 0; i < axes.size(); i++) {
            Axis a = axes.get(i);
            float v = user != null && i < user.length ? user[i] : a.def();
            v = Math.max(a.min(), Math.min(a.max(), v));
            if (v < a.def()) {
                n[i] = a.def() > a.min() ? (v - a.def()) / (a.def() - a.min()) : 0;
            } else if (v > a.def()) {
                n[i] = a.max() > a.def() ? (v - a.def()) / (a.max() - a.def()) : 0;
            }
        }
        return n;
    }

    /** The scalar of every region at normalized coordinates {@code n} (OpenType support scalars). */
    float[] scalars(float[] n) {
        float[] out = new float[regions.length];
        for (int r = 0; r < regions.length; r++) {
            float scalar = 1;
            for (int a = 0; a < axes.size(); a++) {
                float[] s = regions[r][a];
                float start = s[0];
                float peak = s[1];
                float end = s[2];
                if (peak == 0 || start > peak || peak > end || start < 0 && end > 0) {
                    continue;
                }
                float v = n[a];
                if (v == peak) {
                    continue;
                }
                if (v <= start || v >= end) {
                    scalar = 0;
                    break;
                }
                scalar *= v < peak ? (v - start) / (peak - start) : (v - end) / (peak - end);
            }
            out[r] = scalar;
        }
        return out;
    }

    /** The advance delta of {@code glyph} at the region scalars of {@link #scalars(float[])}. */
    int delta(int glyph, float[] scalars) {
        if (glyphVarIdx != null && (glyph < 0 || glyph >= glyphVarIdx.length)) {
            return 0;
        }
        int varIdx = glyphVarIdx == null ? glyph : glyphVarIdx[glyph];
        int sub = varIdx >>> 16;
        int item = varIdx & 0xFFFF;
        if (sub < 0 || sub >= subtableDeltas.length) {
            return 0;
        }
        int[] slots = subtableRegions[sub];
        int[] values = subtableDeltas[sub];
        int per = slots.length;
        if (per == 0 || item < 0 || (long) (item + 1) * per > values.length) {
            return 0;
        }
        float sum = 0;
        for (int i = 0; i < per; i++) {
            int region = slots[i];
            if (region >= 0 && region < scalars.length) {
                sum += scalars[region] * values[item * per + i];
            }
        }
        return Math.round(sum);
    }

    static FontVariation parse(byte[] fvarBytes, byte[] hvarBytes, int glyphCount) {
        try {
            List<Axis> axes = parseAxes(fvarBytes);
            if (axes == null || axes.isEmpty() || hvarBytes == null || hvarBytes.length < 20) {
                return null;
            }
            ByteBuffer hvar = ByteBuffer.wrap(hvarBytes);
            // HVAR header: version, varStoreOffset, advWidthMapOffset, lsbMapOffset, rsbMapOffset (all u32)
            int varStoreAt = hvar.getInt(4);
            int advMapAt = hvar.getInt(8);
            if (varStoreAt <= 0 || varStoreAt + 8 > hvarBytes.length) {
                return null;
            }
            ByteBuffer store = slice(ByteBuffer.wrap(hvarBytes), varStoreAt);
            if (store == null || store.getShort(0) != 1) {
                return null;
            }
            int regionListAt = store.getInt(2);
            int dataCount = store.getShort(6) & 0xFFFF;
            if (regionListAt <= 0 || dataCount <= 0 || dataCount > MAX_SUBTABLES
                    || 8L + 4L * dataCount > store.capacity()) {
                return null;
            }
            ByteBuffer list = slice(store, regionListAt);
            if (list == null || list.capacity() < 4) {
                return null;
            }
            int axisCount = list.getShort(0) & 0xFFFF;
            int regionCount = list.getShort(2) & 0xFFFF;
            if (axisCount != axes.size() || regionCount > MAX_REGIONS
                    || 4L + (long) regionCount * axisCount * 6 > list.capacity()) {
                return null;
            }
            float[][][] regions = new float[regionCount][axisCount][3];
            int p = 4;
            for (int r = 0; r < regionCount; r++) {
                for (int a = 0; a < axisCount; a++) {
                    for (int k = 0; k < 3; k++) {
                        regions[r][a][k] = list.getShort(p) / 16384f;
                        p += 2;
                    }
                }
            }
            int[][] subRegions = new int[dataCount][];
            int[][] subDeltas = new int[dataCount][];
            long total = 0;
            for (int s = 0; s < dataCount; s++) {
                int at = store.getInt(8 + 4 * s);
                ByteBuffer data = at <= 0 ? null : slice(store, at);
                if (data == null || data.capacity() < 6) {
                    return null;
                }
                int itemCount = data.getShort(0) & 0xFFFF;
                int numShortsRaw = data.getShort(2) & 0xFFFF;
                int regionSlots = data.getShort(4) & 0xFFFF;
                if (regionSlots > regionCount || 6L + 2L * regionSlots > data.capacity()) {
                    return null;
                }
                int[] slots = new int[regionSlots];
                for (int i = 0; i < regionSlots; i++) {
                    slots[i] = data.getShort(6 + 2 * i) & 0xFFFF;
                }
                total += (long) itemCount * regionSlots;
                if (total > MAX_DELTAS) {
                    return null;
                }
                boolean longWords = (numShortsRaw & 0x8000) != 0;
                int wordCount = numShortsRaw & 0x7FFF;
                int per = Math.max(regionSlots, wordCount);
                int[] values = new int[per > 0 && itemCount > 0 ? itemCount * regionSlots : 0];
                int q = 6 + 2 * regionSlots;
                int big = Math.min(regionSlots, wordCount);
                for (int item = 0; item < itemCount; item++) {
                    for (int i = 0; i < per; i++) {
                        int value;
                        if (i < big) {
                            if (longWords) {
                                if (q + 4 > data.capacity()) {
                                    return null;
                                }
                                value = data.getInt(q);
                                q += 4;
                            } else {
                                if (q + 2 > data.capacity()) {
                                    return null;
                                }
                                value = data.getShort(q);
                                q += 2;
                            }
                        } else if (longWords) {
                            if (q + 2 > data.capacity()) {
                                return null;
                            }
                            value = data.getShort(q);
                            q += 2;
                        } else {
                            if (q + 1 > data.capacity()) {
                                return null;
                            }
                            value = data.get(q);
                            q += 1;
                        }
                        if (i < regionSlots) {
                            values[item * regionSlots + i] = value;
                        }
                    }
                }
                subRegions[s] = slots;
                subDeltas[s] = values;
            }
            int[] glyphVarIdx = advMapAt <= 0 ? null : parseMap(hvarBytes, advMapAt, glyphCount);
            if (advMapAt > 0 && glyphVarIdx == null) {
                return null;
            }
            return new FontVariation(List.copyOf(axes), regions, glyphVarIdx, subRegions, subDeltas);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static List<Axis> parseAxes(byte[] bytes) {
        if (bytes == null || bytes.length < 12) {
            return null;
        }
        ByteBuffer b = ByteBuffer.wrap(bytes);
        int at = b.getShort(4) & 0xFFFF;
        int count = b.getShort(8) & 0xFFFF;
        int size = b.getShort(10) & 0xFFFF;
        if (count <= 0 || count > MAX_AXES || size < 20 || at <= 0 || (long) at + (long) count * size > bytes.length) {
            return null;
        }
        List<Axis> axes = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            int p = at + i * size;
            String tag = new String(bytes, p, 4, java.nio.charset.StandardCharsets.ISO_8859_1);
            float min = fixed(b, p + 4);
            float def = fixed(b, p + 8);
            float max = fixed(b, p + 12);
            if (!Float.isFinite(min) || !Float.isFinite(def) || !Float.isFinite(max) || max <= min) {
                return null;
            }
            axes.add(new Axis(tag, min, def, max));
        }
        return axes;
    }

    private static float fixed(ByteBuffer b, int at) {
        return b.getInt(at) / 65536f;
    }

    // DeltaSetIndexMap: format 0 (u16 count) or 1 (u32 count); entries pack outer/inner indexes
    private static int[] parseMap(byte[] hvarBytes, int at, int glyphCount) {
        ByteBuffer b = slice(ByteBuffer.wrap(hvarBytes), at);
        if (b == null || b.capacity() < 2) {
            return null;
        }
        int format = b.get(0) & 0xFF;
        int entryFormat = b.get(1) & 0xFF;
        long count;
        int p;
        if (format == 0) {
            if (b.capacity() < 4) {
                return null;
            }
            count = b.getShort(2) & 0xFFFF;
            p = 4;
        } else if (format == 1) {
            if (b.capacity() < 6) {
                return null;
            }
            count = b.getInt(2) & 0xFFFFFFFFL;
            p = 6;
        } else {
            return null;
        }
        int innerBits = 1 + (entryFormat & 0x0F);
        int innerMask = (1 << innerBits) - 1;
        int outerShift = 16 - innerBits;
        int entrySize = 1 + ((entryFormat >> 4) & 0x3);
        int n = (int) Math.min(count, glyphCount);
        if ((long) p + (long) n * entrySize > b.capacity()) {
            return null;
        }
        int[] out = new int[glyphCount];
        for (int g = 0; g < glyphCount; g++) {
            out[g] = g;
        }
        for (int i = 0; i < n; i++) {
            long raw = 0;
            for (int k = 0; k < entrySize; k++) {
                raw = raw << 8 | b.get(p + i * entrySize + k) & 0xFF;
            }
            out[i] = (int) (((raw & ~innerMask) << outerShift) | (raw & innerMask));
        }
        return out;
    }

    private static ByteBuffer slice(ByteBuffer b, int at) {
        if (at < 0 || at >= b.capacity()) {
            return null;
        }
        ByteBuffer s = b.duplicate();
        s.position(at);
        s = s.slice();
        return s;
    }
}

package stirling.software.officeconvert.topdf.font;

import java.util.Arrays;
import java.util.HexFormat;
import java.util.Objects;

/**
 * PANOSE-1 scoring for substitution ties. The ten digits live in a font's OS/2 table (bytes 32-41); a digit of
 * 0 means "Any" and matches everything, so it never adds a penalty. Distances only break ties the family name
 * and the weight have already left undecided, and a font whose PANOSE cannot be read sorts last among equals.
 */
final class Panose {

    static final int UNREADABLE = 1_000_000;

    // familyType, serifStyle, weight, proportion, contrast, strokeVariation, armStyle, letterform, midline, xHeight
    private static final int[] WEIGHTS = {4, 4, 1, 2, 1, 1, 2, 1, 1, 1};

    private Panose() {}

    static int distance(byte[] wanted, byte[] actual) {
        if (wanted == null || actual == null) {
            return UNREADABLE;
        }
        int total = 0;
        for (int i = 0; i < 10; i++) {
            int w = wanted[i] & 0xFF;
            int a = actual[i] & 0xFF;
            if (w != 0 && a != 0) {
                total += WEIGHTS[i] * Math.abs(w - a);
            }
        }
        return total;
    }

    /** The digits as read, or null when there are none to read (absent OS/2 table, or every digit "Any"). */
    static byte[] readable(byte[] panose) {
        if (panose == null || panose.length < 10) {
            return null;
        }
        for (int i = 0; i < 10; i++) {
            if (panose[i] != 0) {
                return Arrays.copyOf(panose, 10);
            }
        }
        return null;
    }

    static byte[] parse(String hex) {
        Objects.requireNonNull(hex, "hex");
        String h = hex.strip();
        if (h.length() != 20) {
            throw new IllegalArgumentException("A PANOSE-1 value is ten bytes (20 hex digits), was \"" + hex + "\"");
        }
        try {
            return HexFormat.of().parseHex(h);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("A PANOSE-1 value is ten bytes (20 hex digits), was \"" + hex + "\"", e);
        }
    }

    static String hex(byte[] panose) {
        return HexFormat.of().formatHex(Objects.requireNonNull(panose, "panose"));
    }
}

package stirling.software.officeconvert.topdf.docx;

import java.util.Locale;
import java.util.function.IntPredicate;

import stirling.software.officeconvert.fonts.SymbolCodes;
import stirling.software.officeconvert.topdf.font.FontFace;
import stirling.software.officeconvert.topdf.font.FontLibrary;

// Word's Symbol, Wingdings and Webdings codes as Unicode, for when a Unicode face draws them instead
final class SymbolChars {

    static final int BULLET = 0x2022;

    private SymbolChars() {}

    static String remap(String text, FontFace face, boolean label, IntPredicate drawable) {
        // A real Symbol/Wingdings face (not a stand-in for a missing one) draws its own
        // codes correctly, so only fallback faces get remapped to Unicode look-alikes
        if (table(face.requestedFamily()) == null || !face.substituted()) {
            return text;
        }
        // A symbol-encoded face draws the right glyph but its codes extract as they are, so remap every code
        IntPredicate covers = face.symbolEncoded() ? c -> false : face::covers;
        return remap(text, face.requestedFamily(), label, covers, drawable);
    }

    static String remap(String text, String family, boolean label, IntPredicate covers, IntPredicate drawable) {
        int[][] table = table(family);
        if (table == null) {
            return text;
        }
        StringBuilder out = null;
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            int n = Character.charCount(cp);
            int mapped = map(table, cp, covers);
            if (mapped > 0 && label && !drawable.test(mapped)) {
                mapped = BULLET;
            }
            if (mapped <= 0 && label && code(cp, covers) > 0x20) {
                mapped = BULLET;
            }
            if (mapped > 0 && mapped != cp && out == null) {
                out = new StringBuilder(text.length());
                out.append(text, 0, i);
            }
            if (out != null) {
                out.appendCodePoint(mapped > 0 ? mapped : cp);
            }
            i += n;
        }
        return out == null ? text : out.toString();
    }

    private static int map(int[][] table, int cp, IntPredicate covers) {
        int code = code(cp, covers);
        if (code < 0x20 || code > 0xFF) {
            return -1;
        }
        int[] candidates = table[code];
        return candidates == null || candidates.length == 0 ? -1 : widest(candidates);
    }

    // The common BMP look-alike where there is one, as in SymbolCodes.plain, else the first candidate
    private static int widest(int[] candidates) {
        for (int cp : candidates) {
            if (cp < 0x2B00) {
                return cp;
            }
        }
        for (int cp : candidates) {
            if (Character.isBmpCodePoint(cp)) {
                return cp;
            }
        }
        return candidates[0];
    }

    private static int code(int cp, IntPredicate covers) {
        if (cp >= 0xF020 && cp <= 0xF0FF && !covers.test(cp)) {
            return cp - 0xF000;
        }
        return cp >= 0x20 && cp <= 0xFF ? cp : -1;
    }

    // Win ascent and descent in ems of the Windows fonts, which set the line height of a list label even when missing
    static float[] vertical(String family) {
        if (family == null) {
            return null;
        }
        return switch (family.strip().toLowerCase(Locale.ROOT)) {
            case "symbol" -> new float[] {2059f / 2048, 450f / 2048};
            case "wingdings" -> new float[] {1841f / 2048, 432f / 2048};
            case "wingdings 2" -> new float[] {1727f / 2048, 432f / 2048};
            case "wingdings 3" -> new float[] {1900f / 2048, 432f / 2048};
            case "segoe ui symbol" -> new float[] {2210f / 2048, 514f / 2048};
            default -> null;
        };
    }

    static boolean symbolFont(String family) {
        return table(family) != null;
    }

    private static int[][] table(String family) {
        return family == null ? null : SymbolCodes.table(FontLibrary.normalize(family));
    }
}

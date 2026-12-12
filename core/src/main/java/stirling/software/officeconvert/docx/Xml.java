package stirling.software.officeconvert.docx;

import stirling.software.officeconvert.sink.ColourHex;
import stirling.software.officeconvert.sink.XmlText;

final class Xml {

    private Xml() {}

    static void text(StringBuilder sb, String s) {
        XmlText.escapeKeepingTabs(sb, s);
    }

    static void runText(StringBuilder sb, String s) {
        int from = 0;
        for (int i = s.indexOf('\u00AD'); i >= 0; i = s.indexOf('\u00AD', from)) {
            text(sb, s.substring(from, i));
            sb.append("</w:t><w:softHyphen/><w:t xml:space=\"preserve\">");
            from = i + 1;
        }
        text(sb, s.substring(from));
    }

    static String esc(String s) {
        // Fast path: nothing to escape or drop -> return input untouched.
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '<' || c == '>' || c == '&' || c == '"' || c < 0x20 && c != '\t'
                    || c == '\uFFFE' || c == '\uFFFF') {
                break;
            }
            if (Character.isHighSurrogate(c)) {
                if (i + 1 >= s.length() || !Character.isLowSurrogate(s.charAt(i + 1))) {
                    break;
                }
                i++;
            } else if (Character.isLowSurrogate(c)) {
                break;
            }
            if (i == s.length() - 1) {
                return s;
            }
        }
        StringBuilder sb = new StringBuilder(s.length() + 8);
        text(sb, s);
        return sb.toString();
    }

    static int twips(float pt) {
        return Math.round(pt * 20f);
    }

    static int halfPoints(float pt) {
        return Math.min(3276, Math.max(2, Math.round(pt * 2f)));
    }

    static String size(float pt, boolean exact) {
        int hp = halfPoints(pt);
        float hundredths = Math.round(Math.min(1638f, Math.max(1f, pt)) * 100f) / 100f;
        if (!exact || Math.abs(hundredths * 2f - hp) < 0.01f) {
            return Integer.toString(hp);
        }
        return new java.math.BigDecimal(Float.toString(hundredths)).stripTrailingZeros().toPlainString() + "pt";
    }

    private static final long MAX_EMU = 2L * 1584 * 12700;

    static long emu(float pt) {
        return Math.min(MAX_EMU, Math.max(1L, Math.round(pt * 12700.0)));
    }

    static long emuOffsetDown(float pt) {
        return Math.max(0, emuOffset(pt));
    }

    static long emuOffset(float pt) {
        return Math.max(-MAX_EMU, Math.min(MAX_EMU, Math.round(pt * 12700.0)));
    }

    static int eighths(float pt) {
        return Math.max(2, Math.min(96, Math.round(pt * 8f)));
    }

    static String hex(int rgb) {
        return ColourHex.upper(rgb);
    }
}

package stirling.software.officeconvert.model;

import java.text.Normalizer;

/**
 * Composes canonical Hangul jamo sequences (NFD) into syllables (NFC): choseong + jungseong,
 * optionally + jongseong, and an LV syllable + jongseong. Only maximal Hangul runs are
 * normalized, so no other script's text changes; extended jamo, compatibility jamo and
 * incomplete jamo sequences have no syllable form and pass through untouched.
 */
public final class HangulText {

    private HangulText() {}

    public static String compose(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        int n = text.length();
        boolean any = false;
        for (int i = 0; i < n; i++) {
            if (jamo(text.charAt(i))) {
                any = true;
                break;
            }
        }
        if (!any) {
            return text;
        }
        StringBuilder out = null;
        int i = 0;
        while (i < n) {
            char c = text.charAt(i);
            if (hangul(c)) {
                int j = i + 1;
                while (j < n && hangul(text.charAt(j))) {
                    j++;
                }
                if (out == null) {
                    out = new StringBuilder(n);
                    out.append(text, 0, i);
                }
                out.append(Normalizer.normalize(text.substring(i, j), Normalizer.Form.NFC));
                i = j;
            } else {
                if (out != null) {
                    out.append(c);
                }
                i++;
            }
        }
        return out == null ? text : out.toString();
    }

    private static boolean hangul(char c) {
        return jamo(c) || c >= 0xAC00 && c <= 0xD7A3;
    }

    private static boolean jamo(char c) {
        return c >= 0x1100 && c <= 0x11FF || c >= 0xA960 && c <= 0xA97F || c >= 0xD7B0 && c <= 0xD7FF;
    }
}

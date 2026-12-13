package stirling.software.officeconvert.topdf.docx;

import stirling.software.officeconvert.topdf.font.Clusters;

final class Breaks {

    // Kinsoku shori, strict tailoring: these may not start a line. Halfwidth small kana, the
    // halfwidth prolonged sound mark and middle dot, voiced marks, small katakana extensions,
    // small comma/full stop, the two-dot leader and the right single angle quote were missing;
    // U+FF66, U+FE51 and U+3031 stay breakable, as in Chrome strict and LibreOffice.
    // Audit against JIS X 4051 character classes (Annex tables) and a Chrome
    // strict/normal/loose probe added: the missing strict-only Japanese non-starters
    // U+3095/U+3096/U+303B, the hyphen class U+2010/U+2013/U+30A0/U+301C, the dividing
    // punctuation U+203C/U+2047/U+2048/U+2049, the closing double prime U+301E, the
    // combining kana voiced marks U+3099/U+309A, the inseparable lower half U+3035,
    // and the small/vertical presentation forms of the closing punctuation and
    // dividing marks already listed (U+FE10-U+FE19, U+FE36-U+FE48, U+FE54-U+FE5E).
    // U+FF5E, U+2014/U+2015, U+FE30, U+FE45/U+FE46 and U+3031-U+3034 stay breakable:
    // Chrome allows them at a line head under strict, normal and loose alike.
    private static final String NO_BREAK_BEFORE = "!),.:;?]}\u00BB\u2019\u201D\u2026\u2025\u203A\u3001\u3002\u3009\u300B\u300D"
            + "\u300F\u3011\u3015\u3017\u3019\u301B\u301E\u301F\u30FB\u30FC\u309B\u309C\u309D\u309E\u30FD\u30FE\u3005\uFE50\uFE52\uFF01\uFF09\uFF0C"
            + "\uFF0E\uFF1A\uFF1B\uFF1F\uFF3D\uFF5D\uFF60\u3041\u3043\u3045\u3047\u3049\u3063\u3083\u3085\u3087\u308E"
            + "\u30A1\u30A3\u30A5\u30A7\u30A9\u30C3\u30E3\u30E5\u30E7\u30EE\u30F5\u30F6\uFF61\uFF63\uFF64\uFF65\uFF67\uFF68\uFF69\uFF6A\uFF6B\uFF6C"
            + "\uFF6D\uFF6E\uFF6F\uFF70\uFF9E\uFF9F\u31F0\u31F1\u31F2\u31F3\u31F4\u31F5\u31F6\u31F7\u31F8\u31F9\u31FA\u31FB\u31FC\u31FD\u31FE\u31FF"
            + "\u3095\u3096\u303B\u3035\u3099\u309A\u2010\u2013\u30A0\u301C\u203C\u2047\u2048\u2049"
            + "\uFE10\uFE11\uFE12\uFE13\uFE14\uFE15\uFE16\uFE18\uFE19\uFE36\uFE38\uFE3A\uFE3C\uFE3E\uFE40\uFE42\uFE44\uFE48"
            + "\uFE54\uFE55\uFE56\uFE57\uFE5A\uFE5C\uFE5E";

    // Opening punctuation may not end a line. The vertical and small presentation forms
    // (U+FE17, U+FE35-U+FE47, U+FE59-U+FE5D) are the counterparts of the listed brackets.
    private static final String NO_BREAK_AFTER = "([{\u00AB\u2018\u201C\u2039\u3008\u300A\u300C\u300E\u3010\u3014\u3016"
            + "\u3018\u301A\u301D\uFF08\uFF3B\uFF5B\uFF5F\uFF62"
            + "\uFE17\uFE35\uFE37\uFE39\uFE3B\uFE3D\uFE3F\uFE41\uFE43\uFE47\uFE59\uFE5B\uFE5D";

    static boolean noBreakBefore(int codePoint) {
        return NO_BREAK_BEFORE.indexOf(codePoint) >= 0;
    }

    static boolean noBreakAfter(int codePoint) {
        return NO_BREAK_AFTER.indexOf(codePoint) >= 0;
    }

    private Breaks() {}

    static boolean[] compute(String text) {
        int n = text.length();
        boolean[] brk = new boolean[n + 1];
        for (int i = 1; i < n; i++) {
            char prev = text.charAt(i - 1);
            char cur = text.charAt(i);
            brk[i] = between(text, i, prev, cur);
        }
        brk[n] = true;
        boolean[] words = Clusters.dictionaryBreaks(text);
        for (int i = 1; i < n; i++) {
            brk[i] = (brk[i] || words[i]) && !joined(text, i);
        }
        return brk;
    }

    static boolean joined(String text, int i) {
        return Clusters.joined(text, i);
    }

    private static boolean between(String text, int i, char prev, char cur) {
        if (cur == ' ' || cur == '\u3000' && !cjk(prev)) {
            return false;
        }
        if (cur == '\t' || cur == '\n' || prev == '\t' || prev == '\n') {
            return true;
        }
        // An ideographic space is an ideograph, not SP: it falls through to the CJK rule below, so
        // no break follows it before a non-starter (あ　。 stays together, as in both oracles).
        if (prev == ' ' || prev == '\u200B' || prev == '\u00AD') {
            return cur != '\u00A0' && cur != '\u202F';
        }
        if (prev == '\uFFFC' || cur == '\uFFFC') {
            return true;
        }
        if (prev == '-') {
            // Word breaks after a hyphen attached to what precedes it, also inside URLs and before digits
            char before = i >= 2 ? text.charAt(i - 2) : ' ';
            return before != ' ' && before != ' ' && before != '\t' && before != '\n' && before != '('
                    && (before != '-' || Character.isLetterOrDigit(cur)) && cur != '-' && cur != ' '
                    && cur != ' ' && NO_BREAK_BEFORE.indexOf(cur) < 0;
        }
        if (prev == '\u2010' || prev == '\u2012' || prev == '\u2013' || prev == '\u2014' || prev == '\u2015') {
            return NO_BREAK_BEFORE.indexOf(cur) < 0 && cur != ' ';
        }
        if (cjk(prev) || cjk(cur)) {
            if (NO_BREAK_BEFORE.indexOf(cur) >= 0 || NO_BREAK_AFTER.indexOf(prev) >= 0) {
                return false;
            }
            if (cur == '\u00A0' || cur == '\u202F' || prev == '\u00A0') {
                return false;
            }
            return true;
        }
        return false;
    }

    static boolean cjk(char c) {
        return c >= 0x2E80 && c <= 0x9FFF || c >= 0xF900 && c <= 0xFAFF || c >= 0xFF00 && c <= 0xFFEF
                || c >= 0xAC00 && c <= 0xD7AF || c >= 0x3000 && c <= 0x303F || Character.isSurrogate(c);
    }
}

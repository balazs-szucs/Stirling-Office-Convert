package stirling.software.officeconvert.topdf.xlsx;

/**
 * Excel's volatile functions: each recalculation of the workbook can give them a new value, so a converter
 * that does not evaluate formulas keeps the value the file stored for them instead of inventing a fresh one.
 */
final class VolatileFormulas {

    static final String NAMES = "NOW, TODAY, RAND, RANDBETWEEN, OFFSET, INDIRECT";

    private static final String[] FUNCTIONS = {"RANDBETWEEN", "INDIRECT", "OFFSET", "TODAY", "NOW", "RAND"};

    private VolatileFormulas() {}

    /** True when the formula calls one of {@link #NAMES} outside a string literal or a quoted sheet name. */
    static boolean contains(String formula) {
        if (formula == null || formula.isEmpty()) {
            return false;
        }
        int n = formula.length();
        int i = 0;
        while (i < n) {
            char ch = formula.charAt(i);
            if (ch == '"' || ch == '\'') {
                i = quoted(formula, i);
            } else if (Character.isLetter(ch) || ch == '_') {
                int start = i;
                while (i < n && isName(formula.charAt(i))) {
                    i++;
                }
                int open = i;
                while (open < n && Character.isWhitespace(formula.charAt(open))) {
                    open++;
                }
                if (open < n && formula.charAt(open) == '(' && name(formula, start, i)) {
                    return true;
                }
            } else {
                i++;
            }
        }
        return false;
    }

    private static boolean isName(char ch) {
        return Character.isLetterOrDigit(ch) || ch == '_' || ch == '.' || ch == '$';
    }

    private static boolean name(String formula, int start, int end) {
        int from = start;
        // SpreadsheetML spells newer built-ins _xlfn.NAME; the six above are older, but accept the prefix too
        if (formula.regionMatches(true, from, "_xlfn.", 0, 6) && end - from > 6) {
            from += 6;
        }
        for (String fn : FUNCTIONS) {
            if (end - from == fn.length() && formula.regionMatches(true, from, fn, 0, fn.length())) {
                return true;
            }
        }
        return false;
    }

    /** Index past the quoted run starting at {@code at}; a doubled quote inside it is an escaped quote. */
    private static int quoted(String s, int at) {
        char quote = s.charAt(at);
        int i = at + 1;
        while (i < s.length()) {
            if (s.charAt(i) == quote) {
                if (i + 1 < s.length() && s.charAt(i + 1) == quote) {
                    i += 2;
                    continue;
                }
                return i + 1;
            }
            i++;
        }
        return s.length();
    }
}

package stirling.software.officeconvert.topdf.markdown;

import java.util.Locale;
import java.util.Map;

import org.commonmark.node.CustomNode;

/**
 * A heading's anchor id, plus the github-slugger algorithm that generates it: lowercase, drop every
 * character outside letters, marks, decimal/letter numbers, connector punctuation, {@code -} and
 * space, then turn each space into {@code -}. Repeated slugs gain {@code -1}, {@code -2}, … in
 * document order (the first keeps the bare slug, even when it is empty).
 */
final class HeadingId extends CustomNode {

    private String id;

    HeadingId(String id) {
        this.id = id;
    }

    String id() {
        return id;
    }

    void setId(String id) {
        this.id = id;
    }

    static String slug(String text) {
        StringBuilder b = new StringBuilder(text.length());
        String lower = text.toLowerCase(Locale.ROOT);
        for (int i = 0; i < lower.length(); ) {
            int cp = lower.codePointAt(i);
            i += Character.charCount(cp);
            if (cp == ' ') {
                b.append('-');
            } else if (cp == '-' || kept(cp)) {
                b.appendCodePoint(cp);
            }
        }
        return b.toString();
    }

    // github-slugger removes a Unicode blacklist (everything that is not a letter, mark, number or
    // connector punctuation, except '-' and ' '); whitelist the same classes here. The two denied
    // code points are blacklist singletons a category whitelist would otherwise keep.
    private static boolean kept(int cp) {
        if (cp == 0x170D || cp == 0x2017) {
            return false;
        }
        return switch (Character.getType(cp)) {
            case Character.UPPERCASE_LETTER, Character.LOWERCASE_LETTER, Character.TITLECASE_LETTER,
                    Character.MODIFIER_LETTER, Character.OTHER_LETTER, Character.NON_SPACING_MARK,
                    Character.COMBINING_SPACING_MARK, Character.ENCLOSING_MARK, Character.DECIMAL_DIGIT_NUMBER,
                    Character.LETTER_NUMBER, Character.CONNECTOR_PUNCTUATION -> true;
            default -> Character.isAlphabetic(cp);
        };
    }

    /**
     * Registers {@code value} in {@code occurrences} (github-slugger's BananaSlug bookkeeping) and
     * returns the unique form: the value itself, or {@code value-1}, {@code value-2}, … when taken.
     * A reserved value (a slug shaped like a footnote id) is pre-registered so its first use also
     * gains a suffix.
     */
    static String unique(String value, Map<String, Integer> occurrences, boolean reserved) {
        if (reserved) {
            occurrences.putIfAbsent(value, 0);
        }
        String result = value;
        while (occurrences.containsKey(result)) {
            int next = occurrences.get(value) + 1;
            occurrences.put(value, next);
            result = value + '-' + next;
        }
        occurrences.put(result, 0);
        return result;
    }
}

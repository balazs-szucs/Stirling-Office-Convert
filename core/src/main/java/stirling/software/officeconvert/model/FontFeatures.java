package stirling.software.officeconvert.model;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * A CSS {@code font-feature-settings} value: OpenType feature tags and their integer settings
 * ({@code "liga" 1, "kern" 0, "ss01"}), kept in declaration order. A tag with no value is 1, and
 * {@code on}/{@code off} spell 1/0. The stored form carried on a {@link RunStyle} is the same pairs
 * as {@code tag=value} separated by spaces, so it survives the DOCX round trip HTML layout takes.
 */
public final class FontFeatures {

    // Ligature classes, the same bits as topdf's Ligatures (which parses w14:ligatures values)
    public static final int LIGA = 1;

    public static final int CLIG = 2;

    public static final int HLIG = 4;

    public static final int DLIG = 8;

    private static final FontFeatures EMPTY = new FontFeatures(new LinkedHashMap<>());

    private final Map<String, Integer> values;

    private FontFeatures(Map<String, Integer> values) {
        this.values = values;
    }

    public static FontFeatures empty() {
        return EMPTY;
    }

    /** The features in a CSS {@code font-feature-settings} value; empty for {@code normal} and the like. */
    public static FontFeatures parse(String css) {
        if (css == null) {
            return EMPTY;
        }
        String v = css.strip();
        if (v.isEmpty() || v.equalsIgnoreCase("normal") || v.equalsIgnoreCase("initial")
                || v.equalsIgnoreCase("inherit") || v.equalsIgnoreCase("unset")) {
            return EMPTY;
        }
        Map<String, Integer> out = new LinkedHashMap<>();
        for (String part : segments(v)) {
            feature(out, part);
        }
        return out.isEmpty() ? EMPTY : new FontFeatures(out);
    }

    /** The features in stored {@code tag=value} form; empty for null and blank. */
    public static FontFeatures fromStored(String stored) {
        if (stored == null || stored.isBlank()) {
            return EMPTY;
        }
        Map<String, Integer> out = new LinkedHashMap<>();
        for (String pair : stored.strip().split("\\s+")) {
            int eq = pair.indexOf('=');
            if (eq <= 0) {
                continue;
            }
            String tag = tag(pair.substring(0, eq));
            Integer value = integer(pair.substring(eq + 1));
            if (tag != null && value != null) {
                out.put(tag, value);
            }
        }
        return out.isEmpty() ? EMPTY : new FontFeatures(out);
    }

    public boolean isEmpty() {
        return values.isEmpty();
    }

    /** The setting of {@code tag}, or null when the declaration does not mention it. */
    public Integer value(String tag) {
        return values.get(tag == null ? null : tag.toLowerCase(Locale.ROOT));
    }

    public boolean on(String tag) {
        Integer v = value(tag);
        return v != null && v != 0;
    }

    /** These features as one more feature set on top of them: {@code tag} set to {@code value}. */
    public FontFeatures with(String tag, int value) {
        String t = tag(tag);
        if (t == null) {
            return this;
        }
        Map<String, Integer> out = new LinkedHashMap<>(values);
        out.put(t, value);
        return new FontFeatures(out);
    }

    public FontFeatures without(String tag) {
        if (tag == null || !values.containsKey(tag.toLowerCase(Locale.ROOT))) {
            return this;
        }
        Map<String, Integer> out = new LinkedHashMap<>(values);
        out.remove(tag.toLowerCase(Locale.ROOT));
        return new FontFeatures(out);
    }

    /** The ligature classes switched on by explicit tags ({@code liga}, {@code clig}, ...). */
    public int ligatureMask() {
        int mask = 0;
        if (on("liga")) {
            mask |= LIGA;
        }
        if (on("clig")) {
            mask |= CLIG;
        }
        if (on("hlig")) {
            mask |= HLIG;
        }
        if (on("dlig")) {
            mask |= DLIG;
        }
        return mask;
    }

    /**
     * Tags a shaper can apply as single-glyph substitutions: every switched-on tag but the kerning
     * and ligature ones, which shaping handles itself ({@code frac} needs several glyphs, so not here).
     */
    public List<String> substitutionTags() {
        List<String> out = new ArrayList<>();
        for (Map.Entry<String, Integer> e : values.entrySet()) {
            String tag = e.getKey();
            if (e.getValue() == 0 || tag.equals("kern") || tag.equals("liga") || tag.equals("clig")
                    || tag.equals("hlig") || tag.equals("dlig") || tag.equals("frac")) {
                continue;
            }
            out.add(tag);
        }
        return out;
    }

    public Map<String, Integer> values() {
        return Collections.unmodifiableMap(values);
    }

    /** Stored {@code tag=value} form, or null when there are no features to carry. */
    public String stored() {
        if (values.isEmpty()) {
            return null;
        }
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, Integer> e : values.entrySet()) {
            if (sb.length() > 0) {
                sb.append(' ');
            }
            sb.append(e.getKey()).append('=').append(e.getValue());
        }
        return sb.toString();
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof FontFeatures f && values.equals(f.values);
    }

    @Override
    public int hashCode() {
        return values.hashCode();
    }

    @Override
    public String toString() {
        String s = stored();
        return s == null ? "FontFeatures[]" : "FontFeatures[" + s + "]";
    }

    private static void feature(Map<String, Integer> out, String part) {
        List<String> tokens = tokens(part);
        if (tokens.isEmpty()) {
            return;
        }
        String tag = tag(tokens.get(0));
        if (tag == null) {
            return;
        }
        int value = 1;
        if (tokens.size() > 1) {
            String word = tokens.get(1).strip();
            if (word.equalsIgnoreCase("on")) {
                value = 1;
            } else if (word.equalsIgnoreCase("off")) {
                value = 0;
            } else {
                Integer parsed = integer(word);
                if (parsed == null) {
                    return;
                }
                value = parsed;
            }
        }
        out.put(tag, value);
    }

    private static String tag(String raw) {
        if (raw == null) {
            return null;
        }
        String t = raw.strip();
        if (t.length() >= 2 && (t.charAt(0) == '"' || t.charAt(0) == '\'')
                && t.charAt(t.length() - 1) == t.charAt(0)) {
            t = t.substring(1, t.length() - 1);
        }
        t = t.strip().toLowerCase(Locale.ROOT);
        if (t.isEmpty() || t.length() > 4) {
            return null;
        }
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            if (!Character.isLetterOrDigit(c)) {
                return null;
            }
        }
        return t;
    }

    private static Integer integer(String raw) {
        try {
            return Integer.valueOf(raw.strip());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    // Commas that separate features, outside quotes and brackets
    private static List<String> segments(String v) {
        List<String> out = new ArrayList<>();
        int depth = 0;
        int from = 0;
        char quote = 0;
        for (int i = 0; i < v.length(); i++) {
            char c = v.charAt(i);
            if (quote != 0) {
                if (c == '\\') {
                    i++;
                } else if (c == quote) {
                    quote = 0;
                }
            } else if (c == '"' || c == '\'') {
                quote = c;
            } else if (c == '(' || c == '[') {
                depth++;
            } else if ((c == ')' || c == ']') && depth > 0) {
                depth--;
            } else if (c == ',' && depth == 0) {
                out.add(v.substring(from, i));
                from = i + 1;
            }
        }
        out.add(v.substring(from));
        return out;
    }

    // Whitespace-separated pieces, quoted strings kept whole (quotes included, tag() strips them)
    private static List<String> tokens(String part) {
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        char quote = 0;
        for (int i = 0; i < part.length(); i++) {
            char c = part.charAt(i);
            if (quote != 0) {
                cur.append(c);
                if (c == '\\' && i + 1 < part.length()) {
                    cur.append(part.charAt(++i));
                } else if (c == quote) {
                    quote = 0;
                }
            } else if (c == '"' || c == '\'') {
                quote = c;
                cur.append(c);
            } else if (Character.isWhitespace(c)) {
                if (cur.length() > 0) {
                    out.add(cur.toString());
                    cur.setLength(0);
                }
            } else {
                cur.append(c);
            }
        }
        if (cur.length() > 0) {
            out.add(cur.toString());
        }
        return out;
    }
}

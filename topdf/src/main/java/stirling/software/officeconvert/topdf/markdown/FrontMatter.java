package stirling.software.officeconvert.topdf.markdown;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

record FrontMatter(String title, String author, String description, String subtitle, String date, String language,
        String body) {

    private static final int MAX_LINES = 2000;

    private static final Pattern YAML_KEY = Pattern.compile("[A-Za-z0-9_.-]+[ \\t]*:(?:[ \\t].*)?");

    private static final Pattern TOML_KEY = Pattern.compile("(?:[A-Za-z0-9_.\"'-]+[ \\t]*=.*|\\[.*\\]|[\\]}].*)");

    private static final Pattern YAML_ITEM = Pattern.compile("-(?:[ \\t].*)?");

    private static final Pattern YAML_KV = Pattern.compile("([A-Za-z0-9_.-]+)[ \\t]*:(?:[ \\t](.*))?");

    private static final Pattern TOML_KV = Pattern.compile("([A-Za-z0-9_-]+)[ \\t]*=[ \\t]*(.*)");

    static FrontMatter empty(String text) {
        return new FrontMatter(null, null, null, null, null, null, text);
    }

    static FrontMatter of(String text) {
        int offset = text.startsWith("\uFEFF") ? 1 : 0;
        String fence = text.startsWith("---", offset) ? "---" : text.startsWith("+++", offset) ? "+++" : null;
        if (fence == null) {
            return empty(text);
        }
        int lineEnd = lineEnd(text, offset);
        if (!text.substring(offset + fence.length(), lineEnd).isBlank()) {
            return empty(text);
        }
        boolean yaml = fence.equals("---");
        String title = null;
        String author = null;
        String description = null;
        String subtitle = null;
        String date = null;
        String language = null;
        boolean keyed = false;
        int start = next(text, lineEnd);
        for (int at = start, lines = 0; at < text.length() && lines < MAX_LINES; at = next(text, lineEnd), lines++) {
            lineEnd = lineEnd(text, at);
            String line = text.substring(at, lineEnd);
            String trimmed = line.strip();
            if (trimmed.equals(fence) || yaml && trimmed.equals("...")) {
                if (!keyed) {
                    return empty(text);
                }
                return new FrontMatter(title, author, description, subtitle, date, language,
                        text.substring(next(text, lineEnd)));
            }
            if (!trimmed.isEmpty() && !trimmed.startsWith("#")) {
                boolean indented = line.charAt(0) == ' ' || line.charAt(0) == '\t';
                boolean key = (yaml ? YAML_KEY : TOML_KEY).matcher(line).matches();
                if (!key && !(keyed && (indented || yaml && YAML_ITEM.matcher(line).matches()))) {
                    return empty(text);
                }
                keyed |= key;
            }
            Matcher m = (yaml ? YAML_KV : TOML_KV).matcher(line);
            if (!m.matches() || m.group(2) == null && yaml) {
                continue;
            }
            String value = scalar(m.group(2), "author".equals(m.group(1)));
            switch (m.group(1)) {
                case "title" -> {
                    if (title == null) {
                        title = value;
                    }
                }
                case "author" -> {
                    if (author == null) {
                        author = value;
                    }
                }
                case "description" -> {
                    if (description == null) {
                        description = value;
                    }
                }
                case "subtitle" -> {
                    if (subtitle == null) {
                        subtitle = value;
                    }
                }
                case "date" -> {
                    if (date == null) {
                        date = value;
                    }
                }
                case "lang", "language" -> {
                    if (language == null) {
                        language = value;
                    }
                }
                default -> { }
            }
        }
        return empty(text);
    }

    private static int lineEnd(String text, int from) {
        int n = text.indexOf('\n', from);
        int end = n < 0 ? text.length() : n;
        return end > from && text.charAt(end - 1) == '\r' ? end - 1 : end;
    }

    private static int next(String text, int lineEnd) {
        if (lineEnd < text.length() && text.charAt(lineEnd) == '\r') {
            lineEnd++;
        }
        return Math.min(text.length(), lineEnd + 1);
    }

    private static String scalar(String raw, boolean flatten) {
        if (raw == null) {
            return null;
        }
        String v = value(raw.strip());
        if (flatten && v != null && v.startsWith("[") && v.endsWith("]")) {
            StringBuilder joined = new StringBuilder();
            for (String item : v.substring(1, v.length() - 1).split(",")) {
                String part = value(item.strip());
                if (part != null && !part.isEmpty()) {
                    if (!joined.isEmpty()) {
                        joined.append(", ");
                    }
                    joined.append(part);
                }
            }
            v = joined.toString();
        }
        return v == null || v.isBlank() ? null : v;
    }

    private static String value(String v) {
        if (v.isEmpty()) {
            return null;
        }
        char quote = v.charAt(0);
        if (quote == '"' || quote == '\'') {
            StringBuilder b = new StringBuilder();
            for (int i = 1; i < v.length(); i++) {
                char c = v.charAt(i);
                if (c == quote) {
                    return b.toString();
                }
                if (c == '\\' && quote == '"' && i + 1 < v.length()) {
                    char next = v.charAt(++i);
                    b.append(switch (next) {
                        case 'n' -> '\n';
                        case 't' -> '\t';
                        case 'r' -> '\r';
                        default -> next;
                    });
                } else {
                    b.append(c);
                }
            }
            return b.toString();
        }
        int comment = v.indexOf(" #");
        String plain = comment >= 0 ? v.substring(0, comment).strip() : v;
        return plain.isEmpty() || plain.equals("|") || plain.equals(">") ? null : plain;
    }
}

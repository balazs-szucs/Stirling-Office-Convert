package stirling.software.officeconvert.topdf.docx;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.temporal.TemporalAccessor;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

import stirling.software.officeconvert.model.FormField;

// Structured document tag properties: the sdtPr children that decide what a tag shows in print
final class Sdt {

    private Sdt() {}

    static XEl props(XEl sdt) {
        return sdt == null ? null : sdt.child("w:sdtPr");
    }

    static XEl content(XEl sdt) {
        return sdt == null ? null : sdt.child("w:sdtContent");
    }

    // Children are matched by local name: Word writes some in w: and some in w14:
    static XEl child(XEl parent, String wanted) {
        if (parent == null) {
            return null;
        }
        for (XEl k : parent.kids) {
            if (localName(k.name).equals(wanted)) {
                return k;
            }
        }
        return null;
    }

    static boolean has(XEl parent, String wanted) {
        return child(parent, wanted) != null;
    }

    static String localName(String name) {
        int colon = name.indexOf(':');
        return colon < 0 ? name : name.substring(colon + 1);
    }

    static boolean on(XEl e) {
        String v = e.attr("val");
        if (v == null) {
            v = e.attr("w14:val");
        }
        if (v == null) {
            v = e.attr("w:val");
        }
        return Ooxml.flag(v, true) && !"none".equalsIgnoreCase(v == null ? "" : v.strip());
    }

    // The stored content is a placeholder prompt, not a value: it is shown on screen only.
    // A form field this converter wrote carries its display text the same way, tag and all;
    // that text is the field appearance and must print (see DrawingReader.form).
    // Locked content cannot be filled in, so its stored text is final body text, not a
    // prompt awaiting entry: dropping it would lose authored text outright (55966.docx,
    // whose every tag is contentLocked and showingPlcHdr).
    static boolean placeholder(XEl pr) {
        if (formField(pr) || contentLocked(pr)) {
            return false;
        }
        for (String name : new String[] {"showingPlcHdr", "showingPlText"}) {
            XEl e = child(pr, name);
            if (e != null && on(e)) {
                return true;
            }
        }
        return false;
    }

    static boolean formField(XEl pr) {
        XEl tag = child(pr, "tag");
        return tag != null && FormField.fromTag(tag.val()) != null;
    }

    static boolean contentLocked(XEl pr) {
        XEl lock = child(pr, "lock");
        if (lock == null) {
            return false;
        }
        String v = lock.attr("val");
        if (v == null) {
            v = lock.attr("w14:val");
        }
        if (v == null) {
            v = lock.attr("w:val");
        }
        return v != null && "contentLocked".equalsIgnoreCase(v.strip());
    }

    // A date tag displays its bound value through w:dateFormat; the store holds the raw
    // ISO value (2012-01-11T00:00:00), so showing it verbatim loses the formatted text
    // Word cached in the tag (52449.docx). Null when the pattern is unusable, leaving
    // the cached display text to stand; a value that is not a date stands as written.
    static String formatBoundDate(XEl pr, String bound) {
        XEl date = child(pr, "date");
        if (date == null || bound == null) {
            return null;
        }
        XEl format = child(date, "dateFormat");
        String pattern = format == null ? null : format.val();
        if (pattern == null || pattern.isBlank()) {
            return null;
        }
        TemporalAccessor when = parseDate(bound.strip());
        if (when == null) {
            return bound;
        }
        try {
            return DateTimeFormatter.ofPattern(pattern.strip(), Locale.ROOT).format(when);
        } catch (RuntimeException ignored) {
            String translated = pattern.strip().replace("dddd", "EEEE").replace("ddd", "EEE")
                    .replace("tt", "a");
            try {
                return DateTimeFormatter.ofPattern(translated, Locale.ROOT).format(when);
            } catch (RuntimeException ignoredAgain) {
                return null;
            }
        }
    }

    private static TemporalAccessor parseDate(String v) {
        try {
            return OffsetDateTime.parse(v);
        } catch (RuntimeException ignored) {
            // try the next shape
        }
        try {
            return LocalDateTime.parse(v);
        } catch (RuntimeException ignored) {
            // try the next shape
        }
        try {
            return LocalDate.parse(v);
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    static XEl dataBinding(XEl pr) {
        return child(pr, "dataBinding");
    }

    static boolean richText(XEl pr) {
        return has(pr, "richText");
    }

    static boolean checkbox(XEl pr) {
        return has(pr, "checkbox");
    }

    // The w14:checked flag wins, then the w14:state glyph code, then nothing is known
    static Boolean checked(XEl pr) {
        XEl box = child(pr, "checkbox");
        if (box == null) {
            return null;
        }
        XEl seen = child(box, "checked");
        if (seen != null) {
            return on(seen);
        }
        XEl state = child(box, "state");
        if (state == null) {
            return null;
        }
        String v = state.attr("w14:val");
        if (v == null) {
            v = state.attr("val");
        }
        return stateGlyph(v == null ? null : v.strip());
    }

    static Boolean stateGlyph(String v) {
        if (v == null || v.isEmpty()) {
            return null;
        }
        if (v.length() == 1) {
            return glyphState(v);
        }
        try {
            int code = Integer.parseInt(v, 16);
            return switch (code) {
                case 0x2612, 0x2611, 0x2713, 0x2714, 0xF0FE -> Boolean.TRUE;
                case 0x2610, 0xF0A3, 0xF0A8 -> Boolean.FALSE;
                default -> null;
            };
        } catch (NumberFormatException e) {
            return glyphState(v);
        }
    }

    static String glyph(boolean checked) {
        return checked ? "\u2612" : "\u2610";
    }

    // The state shown by stored checkbox text, when that text is a ballot glyph at all
    static Boolean glyphState(String text) {
        if (text == null || text.isEmpty()) {
            return null;
        }
        Boolean seen = null;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            Boolean one = switch (c) {
                case '\u2612', '\u2611', '\u2713', '\u2714', '\uF0FE' -> Boolean.TRUE;
                case '\u2610', '\uF0A3', '\uF0A8' -> Boolean.FALSE;
                default -> null;
            };
            if (one != null) {
                if (seen != null && !seen.equals(one)) {
                    return null;
                }
                seen = one;
            }
        }
        return seen;
    }

    static Boolean boundBoolean(String bound) {
        if (bound == null) {
            return null;
        }
        String v = bound.strip().toLowerCase(Locale.ROOT);
        if (v.isEmpty()) {
            return null;
        }
        Boolean glyph = glyphState(bound);
        if (glyph != null && v.replaceAll("\\s+", "").length() <= 2) {
            return glyph;
        }
        return switch (v) {
            case "true", "1", "yes", "on", "checked", "x" -> Boolean.TRUE;
            case "false", "0", "no", "off", "unchecked" -> Boolean.FALSE;
            default -> null;
        };
    }

    // Stored text plus symbol codes, for deciding whether a checkbox already draws its glyph
    static String storedText(XEl content) {
        if (content == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        collect(content, sb);
        return sb.toString();
    }

    private static void collect(XEl e, StringBuilder sb) {
        for (XEl k : e.kids) {
            if (k.is("w:t")) {
                sb.append(k.text());
            } else if (k.is("w:sym")) {
                String ch = k.attr("char");
                if (ch != null) {
                    try {
                        int code = Integer.parseInt(ch.trim(), 16);
                        if (code > 0 && code <= 0xFFFF) {
                            sb.append((char) code);
                        }
                    } catch (NumberFormatException ignored) {
                        // a symbol we cannot read draws nothing we can name
                    }
                }
            } else {
                collect(k, sb);
            }
        }
    }

    static boolean drawn(XEl content) {
        if (content == null) {
            return false;
        }
        if (!storedText(content).isBlank()) {
            return true;
        }
        return !content.descendants("w:drawing").isEmpty() || !content.descendants("w:pict").isEmpty()
                || !content.descendants("w:object").isEmpty() || !content.descendants("w:sym").isEmpty();
    }
}

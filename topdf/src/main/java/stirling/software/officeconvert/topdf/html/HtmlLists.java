package stirling.software.officeconvert.topdf.html;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;

import org.jsoup.nodes.Element;

import stirling.software.officeconvert.model.Numbering;
import stirling.software.officeconvert.model.Paragraph;

final class HtmlLists {

    private record ListLevel(Numbering.Instance list, int level, boolean bullets) {}

    /** A list item's marker: its numbering reference plus the label text it will draw. */
    record MarkerInfo(Paragraph.ListRef ref, String label) {}

    private final HtmlContext ctx;
    private final Deque<ListLevel> lists = new ArrayDeque<>();
    private final Map<Long, Integer> nextByLevel = new HashMap<>();
    private Element markedItem;
    private MarkerInfo markedInfo;

    HtmlLists(HtmlContext ctx) {
        this.ctx = ctx;
    }

    boolean nested() {
        return !lists.isEmpty();
    }

    void close() {
        lists.pop();
    }

    void open(Element e, String tag, Look look) {
        boolean top = lists.isEmpty();
        Numbering.Instance inst = top ? ctx.numbering().create() : lists.peek().list();
        int level = top ? 0 : Math.min(8, lists.peek().level() + 1);
        String type = listType(e, tag, look);
        boolean bullets = !type.matches("decimal|decimal-leading-zero|lower-alpha|lower-latin|upper-alpha|upper-latin"
                + "|lower-roman|upper-roman|1|a|A|i|I");
        Numbering.Level wanted = level(type, level);
        Numbering.Level defined = inst.definition.levels[level];
        if (defined != null && (!defined.format().equals(wanted.format()) || !defined.text().equals(wanted.text()))) {
            Numbering.Instance own = ctx.numbering().create();
            System.arraycopy(inst.definition.levels, 0, own.definition.levels, 0, level);
            inst = own;
        }
        if (inst.definition.levels[level] == null) {
            inst.definition.levels[level] = wanted;
            if (tag.equals("ol") && e.hasAttr("start")) {
                try {
                    inst.starts[level] = Math.max(0, Math.min(32_767, Integer.parseInt(e.attr("start").strip())));
                } catch (NumberFormatException ignored) {
                    // the list starts at 1
                }
            }
        }
        lists.push(new ListLevel(inst, level, bullets));
    }

    private String listType(Element e, String tag, Look look) {
        String attr = e.attr("type").strip();
        if (!attr.isEmpty()) {
            return attr;
        }
        if (look.listStyle != null) {
            return look.listStyle;
        }
        if (tag.equals("ol")) {
            return "decimal";
        }
        return switch (lists.size() % 3) {
            case 0 -> "disc";
            case 1 -> "circle";
            default -> "square";
        };
    }

    private static Numbering.Level level(String type, int level) {
        String number = "%" + (level + 1) + ".";
        return switch (type) {
            case "decimal", "1" -> new Numbering.Level("decimal", number, null, 36f * (level + 1), 18f);
            case "decimal-leading-zero" -> new Numbering.Level("decimalZero", number, null, 36f * (level + 1), 18f);
            case "lower-alpha", "lower-latin", "a" -> new Numbering.Level("lowerLetter", number, null, 36f * (level + 1), 18f);
            case "upper-alpha", "upper-latin", "A" -> new Numbering.Level("upperLetter", number, null, 36f * (level + 1), 18f);
            case "lower-roman", "i" -> new Numbering.Level("lowerRoman", number, null, 36f * (level + 1), 18f);
            case "upper-roman", "I" -> new Numbering.Level("upperRoman", number, null, 36f * (level + 1), 18f);
            case "circle" -> new Numbering.Level("bullet", "\u25e6", null, 36f * (level + 1), 18f);
            case "square" -> new Numbering.Level("bullet", "\u25aa", null, 36f * (level + 1), 18f);
            case "none" -> new Numbering.Level("none", "", null, 36f * (level + 1), 18f);
            default -> new Numbering.Level("bullet", "\u2022", null, 36f * (level + 1), 18f);
        };
    }

    /** The marker for one item element, formatted with that element's own counter value. */
    MarkerInfo marker(Element item, Look look) {
        if (item == markedItem) {
            return markedInfo;
        }
        markedItem = item;
        ListLevel l = lists.peek();
        if (l == null || "none".equals(look.listStyle)) {
            markedInfo = null;
            return null;
        }
        Numbering.Level def = l.list().definition.levels[l.level()];
        String format = def == null ? "decimal" : def.format();
        long key = (long) l.list().numId << 4 | l.level();
        int n = nextByLevel.getOrDefault(key, l.list().starts[l.level()]);
        nextByLevel.put(key, n + 1);
        markedInfo = new MarkerInfo(new Paragraph.ListRef(l.list().numId, l.level()), label(format, def, n));
        return markedInfo;
    }

    private static String label(String format, Numbering.Level def, int n) {
        return switch (format) {
            case "bullet" -> def == null ? "\u2022" : def.text();
            case "none" -> "";
            case "decimalZero" -> (n >= 0 && n < 10 ? "0" : "") + n + ".";
            case "lowerLetter" -> letters(n, false) + ".";
            case "upperLetter" -> letters(n, true) + ".";
            case "lowerRoman" -> roman(n, false) + ".";
            case "upperRoman" -> roman(n, true) + ".";
            default -> n + ".";
        };
    }

    private static String letters(int n, boolean upper) {
        StringBuilder sb = new StringBuilder();
        int v = Math.max(1, n);
        while (v > 0) {
            v--;
            sb.append((char) ((upper ? 'A' : 'a') + v % 26));
            v /= 26;
        }
        return sb.reverse().toString();
    }

    private static String roman(int n, boolean upper) {
        int[] values = {1000, 900, 500, 400, 100, 90, 50, 40, 10, 9, 5, 4, 1};
        String[] symbols = {"m", "cm", "d", "cd", "c", "xc", "l", "xl", "x", "ix", "v", "iv", "i"};
        StringBuilder sb = new StringBuilder();
        int v = n;
        for (int i = 0; i < values.length; i++) {
            while (v >= values[i]) {
                sb.append(symbols[i]);
                v -= values[i];
            }
        }
        String s = sb.toString();
        return upper ? s.toUpperCase(java.util.Locale.ROOT) : s;
    }
}

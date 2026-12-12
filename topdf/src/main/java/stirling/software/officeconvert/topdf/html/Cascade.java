package stirling.software.officeconvert.topdf.html;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.select.Collector;
import org.jsoup.select.Evaluator;
import org.jsoup.select.QueryParser;

import stirling.software.officeconvert.topdf.io.InterruptibleChars;

/** The declarations each element gets from the document's style sheets, then its own style attribute. Rules are
 * indexed by the id, class or tag their last step needs, as browsers do, so an element is only tested against rules
 * that can match it. */
final class Cascade {

    // Selector work past this much for one document stops matching, each test weighed by cost(selector): the rest
    // of the page keeps the defaults
    private static final long MAX_MATCH_WORK = 10_000_000L;

    private static final Pattern TAG = Pattern.compile("^([a-zA-Z][a-zA-Z0-9-]*)");

    private record Hit(int specificity, int order, Map<String, String> declarations) {}

    private record Compiled(Evaluator evaluator, Hit hit, int cost, long[] above) {}

    private static final int ABOVE_BITS = 512;

    private final Document doc;
    private final Map<String, List<Compiled>> byId = new HashMap<>();
    private final Map<String, List<Compiled>> byClass = new HashMap<>();
    private final Map<String, List<Compiled>> byTag = new HashMap<>();
    private final List<Compiled> anyElement = new ArrayList<>();
    static final String IMAGE_INPUT = "officeconvert.imageInput";

    private final Map<Element, List<Hit>> hits = new IdentityHashMap<>();
    private final Map<Element, long[]> ancestry = new IdentityHashMap<>();
    private final Map<String, String> page = new HashMap<>();
    private final Map<String, Map<String, String>> margins = new HashMap<>();
    private final Map<String, Map<String, String>> importantMargins = new HashMap<>();
    private final Map<String, Map<String, Map<String, String>>> sidedMargins = new HashMap<>();

    private static final Pattern SIDED_MARGIN = Pattern.compile("@margin-(first|left|right) (\\S+)");
    private final Map<String, Map<String, String>> named = new HashMap<>();
    // The !important halves of the default and named @page declarations, kept apart so a sided
    // declaration can be ranked against them (importance outranks specificity, as in CSS)
    private final Map<String, String> pageImportant = new HashMap<>();
    private final Map<String, Map<String, String>> namedImportant = new HashMap<>();
    private int pageOrder;
    private final Map<String, Integer> namedOrder = new HashMap<>();
    // Sided @page declarations, keyed <name>|<pseudo,...> (name empty for an unnamed page)
    private final Map<String, Map<String, String>> sidedPage = new HashMap<>();
    private final Map<String, Map<String, String>> sidedPageImportant = new HashMap<>();
    private final Map<String, Integer> sidedPageOrder = new HashMap<>();
    private boolean sidedGeometry;
    private long work;
    private long forgotten;
    private final Set<Evaluator> tested = Collections.newSetFromMap(new IdentityHashMap<>());
    private boolean rulesLeftOut;

    private static final long FORGET_EVERY = 250_000;

    static final String LEFT_OUT_WARNING = "Some style rules were left out: the style sheets hold more than "
            + Css.MAX_RULES + " rules or " + (Cascade.MAX_SHEET_CHARS >> 20) + " MB, or need too much matching";
    private final Set<String> sheets = new HashSet<>();
    private final List<WebFonts.Face> faces = new ArrayList<>();
    private final List<Generated.Rule> pseudoRules = new ArrayList<>();
    private final Map<Element, Map<String, String>> generated = new IdentityHashMap<>();
    private long sheetChars;

    private static final long MAX_SHEET_CHARS = 8L << 20;

    private static final int MAX_NAMED_PAGES = 64;

    private static final Pattern GENERATED = Pattern.compile("(.*?)::?(before|after)\\s*", Pattern.CASE_INSENSITIVE
            | Pattern.DOTALL);

    /** {@code viewportPx} is the width media queries see, the page's text width in CSS pixels. */
    Cascade(Document doc, float viewportPx) {
        this(doc, viewportPx, new Linked(null));
    }

    Cascade(Document doc, float viewportPx, Linked linked) {
        this.doc = doc;
        List<Css.Rule> rules = new ArrayList<>();
        for (Element sheet : doc.select("style, link")) {
            if (!Media.matches(sheet.attr("media"), viewportPx)) {
                continue;
            }
            int before = rules.size();
            String base = linked.base();
            if (sheet.normalName().equals("style")) {
                String text = budgeted(sheet.data());
                if (text != null) {
                    Css.rules(imported(text, linked.base(), linked, viewportPx, 0), rules, viewportPx);
                }
            } else if (stylesheet(sheet) && !linked.none()) {
                String ref = linked.resolve(linked.base(), sheet.attr("href"));
                String text = sheet(ref, linked);
                if (text != null) {
                    base = ref;
                    Css.rules(imported(text, ref, linked, viewportPx, 0), rules, viewportPx);
                }
            }
            for (int k = before; k < rules.size(); k++) {
                if (rules.get(k).selector().equals("@font-face") && faces.size() < WebFonts.MAX_FACES) {
                    faces.add(new WebFonts.Face(rules.get(k).declarations(), base));
                }
            }
        }
        rulesLeftOut |= rules.size() >= Css.MAX_RULES;
        int order = 0;
        for (Css.Rule rule : rules) {
            order++;
            positions |= positioning(rule.declarations());
            for (Map.Entry<String, String> d : rule.declarations().entrySet()) {
                hyphenates |= d.getKey().endsWith("hyphens") && d.getValue().strip().equalsIgnoreCase("auto");
            }
            strings |= rule.declarations().containsKey("string-set")
                    || rule.declarations().containsKey(Css.IMPORTANT_MARK + "string-set");
            Matcher sided = SIDED_MARGIN.matcher(rule.selector());
            if (sided.matches()) {
                Map<String, String> box = sidedMargins.computeIfAbsent(sided.group(1), k -> new HashMap<>())
                        .computeIfAbsent(sided.group(2), k -> new HashMap<>());
                put(box, rule.declarations(), false);
                put(box, rule.declarations(), true);
                continue;
            }
            if (rule.selector().startsWith("@margin ")) {
                String box = rule.selector().substring(8);
                put(margins.computeIfAbsent(box, k -> new HashMap<>()), rule.declarations(), false);
                put(importantMargins.computeIfAbsent(box, k -> new HashMap<>()), rule.declarations(), true);
                continue;
            }
            if ("@font-face".equals(rule.selector())) {
                continue;
            }
            if ("@page".equals(rule.selector())) {
                put(page, rule.declarations(), false);
                put(page, rule.declarations(), true);
                put(pageImportant, rule.declarations(), true);
                pageOrder = order;
                continue;
            }
            if (rule.selector().startsWith("@page-side ")) {
                String key = rule.selector().substring(11);
                if (sidedPage.size() < MAX_NAMED_PAGES || sidedPage.containsKey(key)) {
                    put(sidedPage.computeIfAbsent(key, k -> new HashMap<>()), rule.declarations(), false);
                    put(sidedPageImportant.computeIfAbsent(key, k -> new HashMap<>()), rule.declarations(), true);
                    sidedPageOrder.put(key, order);
                    for (String prop : rule.declarations().keySet()) {
                        String bare = prop.startsWith(Css.IMPORTANT_MARK) ? prop.substring(1) : prop;
                        if (bare.equals("size") || bare.startsWith("margin")) {
                            sidedGeometry = true;
                        }
                    }
                }
                continue;
            }
            if (rule.selector().startsWith("@page ")) {
                if (named.size() < MAX_NAMED_PAGES || named.containsKey(rule.selector().substring(6))) {
                    String pageName = rule.selector().substring(6);
                    Map<String, String> own = named.computeIfAbsent(pageName, k -> new HashMap<>());
                    put(own, rule.declarations(), false);
                    put(own, rule.declarations(), true);
                    put(namedImportant.computeIfAbsent(pageName, k -> new HashMap<>()), rule.declarations(), true);
                    namedOrder.put(pageName, order);
                }
                continue;
            }
            Matcher pseudo = GENERATED.matcher(rule.selector());
            if (pseudo.matches()) {
                String base = pseudo.group(1).isBlank() ? "*" : usable(pseudo.group(1).strip());
                if (base != null && pseudoRules.size() < Generated.MAX_RULES) {
                    try {
                        pseudoRules.add(new Generated.Rule(QueryParser.parse(base),
                                pseudo.group(2).toLowerCase(Locale.ROOT), specificity(base), order,
                                rule.declarations()));
                    } catch (RuntimeException e) {
                        continue;
                    }
                }
                continue;
            }
            String selector = usable(rule.selector());
            if (selector == null) {
                continue;
            }
            Evaluator evaluator;
            try {
                evaluator = QueryParser.parse(selector);
            } catch (RuntimeException e) {
                continue;
            }
            index(selector, new Compiled(evaluator, new Hit(specificity(selector), order, rule.declarations()),
                    cost(selector), above(selector)));
        }
        importantMargins.forEach((box, d) -> margins.get(box).putAll(d));
    }

    private boolean positions;

    private boolean strings;

    private boolean hyphenates;

    boolean hyphenates() {
        return hyphenates || !doc.select("[style*=hyphens]").isEmpty();
    }

    private boolean stringsChecked;

    boolean setsStrings() {
        if (!strings && !stringsChecked) {
            stringsChecked = true;
            for (Element e : doc.select("[style]")) {
                Map<String, String> d = inline(e.attr("style"));
                if (d.containsKey("string-set") || d.containsKey(Css.IMPORTANT_MARK + "string-set")) {
                    strings = true;
                    break;
                }
            }
        }
        return strings;
    }

    private static boolean positioning(Map<String, String> d) {
        for (Map.Entry<String, String> e : d.entrySet()) {
            String k = e.getKey().startsWith(Css.IMPORTANT_MARK) ? e.getKey().substring(1) : e.getKey();
            if (k.equals("position") || k.equals("transform") || k.startsWith("--")
                    && e.getValue().toLowerCase(Locale.ROOT).matches(".*\\b(absolute|fixed)\\b.*")) {
                return true;
            }
        }
        return false;
    }

    boolean positions() {
        if (!positionsChecked) {
            positionsChecked = true;
            positions |= !doc.select("[style*=position], [style*=transform], [style*=POSITION]").isEmpty();
        }
        return positions;
    }

    private boolean positionsChecked;

    private static boolean stylesheet(Element link) {
        boolean sheet = false;
        for (String r : link.attr("rel").toLowerCase(Locale.ROOT).split("\\s+")) {
            if (r.equals("alternate")) {
                return false;
            }
            sheet |= r.equals("stylesheet");
        }
        return sheet;
    }

    private static final int MAX_IMPORT_DEPTH = 8;

    private static final Pattern IMPORT = Pattern.compile(
            "@import\\s*(?:url\\(\\s*(?:\"([^\"]*)\"|'([^']*)'|([^)\\s]*))\\s*\\)|\"([^\"]*)\"|'([^']*)')([^;]*);",
            Pattern.CASE_INSENSITIVE);

    private static final Pattern CHARSET = Pattern.compile("@charset\\s*\"[^\"]*\"\\s*;", Pattern.CASE_INSENSITIVE);

    private String imported(String sheet, String base, Linked linked, float viewportPx, int depth) {
        if (linked.none() || !sheet.toLowerCase(Locale.ROOT).contains("@import")) {
            return sheet;
        }
        String s = Css.stripComments(sheet);
        StringBuilder out = new StringBuilder(s.length());
        int i = 0;
        CharSequence chars = InterruptibleChars.of(s);
        Matcher cs = CHARSET.matcher(chars);
        Matcher m = IMPORT.matcher(chars);
        while (true) {
            while (i < s.length() && Character.isWhitespace(s.charAt(i))) {
                i++;
            }
            cs.region(i, s.length());
            if (cs.lookingAt()) {
                i = cs.end();
                continue;
            }
            m.region(i, s.length());
            if (!m.lookingAt()) {
                break;
            }
            i = m.end();
            String target = null;
            for (int g = 1; g <= 5 && target == null; g++) {
                target = m.group(g);
            }
            String media = m.group(6).strip();
            if (depth >= MAX_IMPORT_DEPTH || !Media.matches(media, viewportPx)) {
                continue;
            }
            String text = sheet(linked.resolve(base, target), linked);
            if (text != null) {
                out.append(imported(text, linked.resolve(base, target), linked, viewportPx, depth + 1)).append('\n');
            }
        }
        return out.append(s, i, s.length()).toString();
    }

    private String budgeted(String text) {
        long room = MAX_SHEET_CHARS - sheetChars;
        if (room <= 0) {
            rulesLeftOut |= !text.isBlank();
            return null;
        }
        long used = 0;
        int i = 0;
        Matcher m = DATA_URL.matcher(InterruptibleChars.of(text));
        while (i < text.length()) {
            boolean data = m.find(i);
            int plain = data ? m.end() : text.length();
            if (used + plain - i > room) {
                sheetChars += room;
                rulesLeftOut = true;
                return text.substring(0, (int) (i + room - used));
            }
            used += plain - i;
            if (!data) {
                break;
            }
            int close = m.group(1).isEmpty() ? text.indexOf(')', plain) : text.indexOf(m.group(1), plain);
            i = close < 0 ? text.length() : close;
        }
        sheetChars += used;
        return text;
    }

    private static final Pattern DATA_URL = Pattern.compile("url\\(\\s*([\"']?)data:", Pattern.CASE_INSENSITIVE);

    private String sheet(String ref, Linked linked) {
        if (ref == null || !sheets.add(ref) || sheetChars >= MAX_SHEET_CHARS) {
            return null;
        }
        String text = linked.text(ref);
        if (text == null) {
            return null;
        }
        sheetChars += text.length();
        return sheetChars > MAX_SHEET_CHARS ? null : rebased(text, ref);
    }

    private static final Pattern SCHEME = Pattern.compile("^[a-zA-Z][a-zA-Z0-9+.-]*:.*", Pattern.DOTALL);

    // url( value ) by hand: a regex rescans to the next quote or ')' from every url(, quadratic in url(url(url(
    static String rebased(String sheet, String ref) {
        if (sheet.indexOf('(') < 0) {
            return sheet;
        }
        int n = sheet.length();
        StringBuilder out = new StringBuilder(n);
        int copied = 0;
        int stop = -1;
        for (int at = urlOpen(sheet, 0); at >= 0; at = urlOpen(sheet, at)) {
            int i = spaces(sheet, at + 4);
            char quote = i < n && (sheet.charAt(i) == '"' || sheet.charAt(i) == '\'') ? sheet.charAt(i) : 0;
            int from = quote == 0 ? i : i + 1;
            if (stop < from) {
                stop = from;
                while (stop < n && "\"')".indexOf(sheet.charAt(stop)) < 0) {
                    stop++;
                }
            }
            if (stop >= n) {
                break;
            }
            int close = quote == 0 ? stop : sheet.charAt(stop) == quote ? spaces(sheet, stop + 1) : n;
            if (close >= n || sheet.charAt(close) != ')') {
                at++;
                continue;
            }
            String v = sheet.substring(from, stop).strip();
            if (!v.isEmpty() && !v.startsWith("#") && !SCHEME.matcher(v).matches()) {
                String resolved = HtmlRefs.resolve(ref, v);
                if (resolved != null && resolved.indexOf('"') < 0 && resolved.indexOf('\\') < 0) {
                    out.append(sheet, copied, at).append("url(\"")
                            .append(SCHEME.matcher(resolved).matches() ? resolved : "/" + resolved).append("\")");
                    copied = close + 1;
                }
            }
            at = close + 1;
        }
        return copied == 0 ? sheet : out.append(sheet, copied, n).toString();
    }

    private static int urlOpen(String s, int from) {
        for (int p = s.indexOf('(', from + 3); p >= 0; p = s.indexOf('(', p + 1)) {
            if (s.regionMatches(true, p - 3, "url", 0, 3)) {
                return p - 3;
            }
        }
        return -1;
    }

    private static int spaces(String s, int i) {
        while (i < s.length() && " \t\n\u000B\f\r".indexOf(s.charAt(i)) >= 0) {
            i++;
        }
        return i;
    }

    // Filed under what the selector's last compound step needs: its id, else a class, else its tag
    private void index(String selector, Compiled c) {
        String last = lastCompound(selector.strip());
        String id = ident(last, '#');
        if (id != null) {
            byId.computeIfAbsent(id, k -> new ArrayList<>()).add(c);
            return;
        }
        String name = ident(last, '.');
        if (name != null) {
            byClass.computeIfAbsent(fold(name), k -> new ArrayList<>()).add(c);
            return;
        }
        Matcher m = TAG.matcher(last);
        if (m.find()) {
            byTag.computeIfAbsent(m.group(1).toLowerCase(Locale.ROOT), k -> new ArrayList<>()).add(c);
            return;
        }
        anyElement.add(c);
    }

    static String lastCompound(String s) {
        int start = 0;
        int depth = 0;
        char quote = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\') {
                i = escapeEnd(s, i) - 1;
            } else if (quote != 0) {
                if (c == quote) {
                    quote = 0;
                }
            } else if (c == '"' || c == '\'') {
                quote = c;
            } else if (c == '(' || c == '[') {
                depth++;
            } else if ((c == ')' || c == ']') && depth > 0) {
                depth--;
            } else if (depth == 0 && (space(c) || c == '>' || c == '+' || c == '~')) {
                start = i + 1;
            }
        }
        return s.substring(start);
    }

    static String ident(String compound, char marker) {
        int depth = 0;
        char quote = 0;
        for (int i = 0; i < compound.length(); i++) {
            char c = compound.charAt(i);
            if (c == '\\') {
                i = escapeEnd(compound, i) - 1;
            } else if (quote != 0) {
                if (c == quote) {
                    quote = 0;
                }
            } else if (c == '"' || c == '\'') {
                quote = c;
            } else if (c == '(' || c == '[') {
                depth++;
            } else if ((c == ')' || c == ']') && depth > 0) {
                depth--;
            } else if (depth == 0 && c == marker) {
                String name = identAt(compound, i + 1);
                if (!name.isEmpty()) {
                    return name;
                }
            }
        }
        return null;
    }

    private static String identAt(String s, int at) {
        StringBuilder b = new StringBuilder();
        int i = at;
        while (i < s.length()) {
            char c = s.charAt(i);
            if (c == '\\') {
                int end = escapeEnd(s, i);
                b.appendCodePoint(escaped(s, i, end));
                i = end;
            } else if (name(c) || c >= 0x80) {
                b.append(c);
                i++;
            } else {
                break;
            }
        }
        return b.toString();
    }

    private static int escapeEnd(String s, int slash) {
        int i = slash + 1;
        if (i >= s.length()) {
            return i;
        }
        if (Character.digit(s.charAt(i), 16) < 0) {
            return i + 1;
        }
        int hex = 0;
        while (i < s.length() && hex < 6 && Character.digit(s.charAt(i), 16) >= 0) {
            i++;
            hex++;
        }
        if (i < s.length() && space(s.charAt(i))) {
            i++;
        }
        return i;
    }

    private static int escaped(String s, int slash, int end) {
        if (slash + 1 >= s.length()) {
            return 0xFFFD;
        }
        char first = s.charAt(slash + 1);
        if (Character.digit(first, 16) < 0) {
            return first;
        }
        int code = 0;
        for (int i = slash + 1; i < end && Character.digit(s.charAt(i), 16) >= 0; i++) {
            code = code * 16 + Character.digit(s.charAt(i), 16);
        }
        return code == 0 || code > Character.MAX_CODE_POINT || Character.isSurrogate((char) code) && code <= 0xFFFF
                ? 0xFFFD : code;
    }

    static int cost(String selector) {
        String s = selector.strip();
        int cost = 1;
        int depth = 0;
        boolean gap = true;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (depth == 0 && (c == ':' || c == '[')) {
                cost++;
            }
            if (c == '(' || c == '[') {
                depth++;
            } else if ((c == ')' || c == ']') && depth > 0) {
                depth--;
            } else if (depth == 0) {
                boolean combinator = c == ' ' || c == '>' || c == '+' || c == '~';
                if (combinator && !gap) {
                    cost++;
                }
                gap = combinator;
            }
        }
        return cost;
    }

    static long[] above(String selector) {
        String s = selector.strip();
        long[] bits = null;
        List<String> keys = new ArrayList<>();
        StringBuilder open = new StringBuilder();
        char combinator = 0;
        boolean fresh = true;
        int i = 0;
        while (i < s.length()) {
            char c = s.charAt(i);
            if (c == '\\' || c == '"' || c == '\'' || c == ',' || c > '~' || c < ' ' && !space(c)) {
                break;
            }
            if (!open.isEmpty()) {
                if (c == '(' || c == '[') {
                    open.append(c);
                } else if (c == ')' || c == ']') {
                    if (open.charAt(open.length() - 1) != (c == ')' ? '(' : '[')) {
                        break;
                    }
                    open.setLength(open.length() - 1);
                }
                i++;
                continue;
            }
            if (space(c) || c == '>' || c == '+' || c == '~') {
                if (!space(c) && combinator != 0 && combinator != ' ') {
                    break;
                }
                if (!space(c) || combinator == 0) {
                    combinator = space(c) ? ' ' : c;
                }
                i++;
                continue;
            }
            if (combinator != 0) {
                if (combinator == ' ' || combinator == '>') {
                    for (String key : keys) {
                        if (bits == null) {
                            bits = new long[ABOVE_BITS / 64];
                        }
                        set(bits, key);
                    }
                }
                keys.clear();
                combinator = 0;
                fresh = true;
            }
            if (c == '(' || c == '[') {
                open.append(c);
                i++;
            } else if (c == '*' && fresh) {
                i++;
            } else if (c == '.' || c == '#') {
                int end = ident(s, i + 1);
                if (end == i + 1) {
                    break;
                }
                keys.add(c + fold(s.substring(i + 1, end)));
                i = end;
            } else if (c == ':') {
                i = ident(s, i + 1 < s.length() && s.charAt(i + 1) == ':' ? i + 2 : i + 1);
            } else if (fresh && ident(s, i) > i) {
                keys.add("<" + fold(s.substring(i, ident(s, i))));
                i = ident(s, i);
            } else {
                break;
            }
            fresh = false;
        }
        return i < s.length() && s.indexOf(',', i) >= 0 ? null : bits;
    }

    private static boolean space(char c) {
        return c == ' ' || c == '\t' || c == '\n' || c == '\r' || c == '\f';
    }

    private static int ident(String s, int i) {
        while (i < s.length() && name(s.charAt(i))) {
            i++;
        }
        return i;
    }

    private static boolean name(int c) {
        return c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z' || c >= '0' && c <= '9' || c == '_' || c == '-';
    }

    private static int fold(int c) {
        return Character.toLowerCase(Character.toUpperCase(c));
    }

    private static String fold(String s) {
        StringBuilder b = new StringBuilder(s.length());
        s.codePoints().forEach(c -> b.appendCodePoint(fold(c)));
        return b.toString();
    }

    private static void set(long[] bits, String key) {
        int h = (key.hashCode() * 0x9E3779B9 >>> 16) & (ABOVE_BITS - 1);
        bits[h >>> 6] |= 1L << (h & 63);
    }

    long[] ancestry(Element e) {
        Deque<Element> todo = new ArrayDeque<>();
        long[] known = null;
        for (Element p = e.parent(); p != null; p = p.parent()) {
            known = ancestry.get(p);
            if (known != null) {
                break;
            }
            todo.push(p);
        }
        long[] bits = known == null ? new long[ABOVE_BITS / 64] : known;
        while (!todo.isEmpty()) {
            Element p = todo.pop();
            bits = bits.clone();
            set(bits, "<" + fold(p.normalName()));
            if (!p.id().isEmpty()) {
                set(bits, "#" + fold(p.id()));
            }
            StringBuilder c = new StringBuilder();
            String classes = p.attributes().getIgnoreCase("class") + " ";
            for (int k = 0; k < classes.length(); k = classes.offsetByCodePoints(k, 1)) {
                int f = fold(classes.codePointAt(k));
                if (name(f)) {
                    c.appendCodePoint(f);
                } else if (!c.isEmpty()) {
                    set(bits, "." + c);
                    c.setLength(0);
                }
            }
            ancestry.put(p, bits);
        }
        return bits;
    }

    static boolean within(long[] need, long[] have) {
        for (int i = 0; i < need.length; i++) {
            if ((need[i] & have[i]) != need[i]) {
                return false;
            }
        }
        return true;
    }

    private List<Hit> hits(Element e) {
        List<Hit> found = hits.get(e);
        if (found != null) {
            return found;
        }
        found = new ArrayList<>(4);
        boolean input = e.attributes().userData(IMAGE_INPUT) != null;
        if (work < MAX_MATCH_WORK) {
            long[] above = ancestry(e);
            if (input) {
                e.tagName("input");
            }
            try {
                test(e, above, byId.get(e.id()), found);
                Set<String> classes = e.classNames();
                // Each rule sits in one bucket, so only two classes folding alike could test a rule twice
                Set<String> seen = classes.size() > 1 ? new HashSet<>() : null;
                for (String c : classes) {
                    String key = fold(c);
                    List<Compiled> rules = byClass.get(key);
                    if (seen == null || seen.add(key)) {
                        test(e, above, rules, found);
                    } else if (rules != null && !rules.isEmpty()) {
                        long left = work + rules.size();
                        work = left <= MAX_MATCH_WORK ? left : Math.max(work, MAX_MATCH_WORK) + 1;
                    }
                }
                test(e, above, byTag.get(e.normalName()), found);
                test(e, above, anyElement, found);
            } finally {
                if (input) {
                    e.tagName("img");
                }
            }
            found.sort(Comparator.comparingInt(Hit::specificity).thenComparingInt(Hit::order));
            if (work - forgotten >= FORGET_EVERY) {
                forget();
            }
        }
        hits.put(e, found);
        return found;
    }

    private void forget() {
        Element blank = new Element("i");
        for (Evaluator ev : tested) {
            try {
                Collector.findFirst(ev, blank);
            } catch (RuntimeException ignored) {
            }
        }
        tested.clear();
        forgotten = work;
    }

    boolean leftOutRules() {
        return rulesLeftOut || work > MAX_MATCH_WORK;
    }

    private void test(Element e, long[] above, List<Compiled> rules, List<Hit> found) {
        if (rules == null) {
            return;
        }
        for (Compiled c : rules) {
            if (c.above() != null && !within(c.above(), above)) {
                if (++work > MAX_MATCH_WORK) {
                    return;
                }
                continue;
            }
            work += c.cost();
            if (work > MAX_MATCH_WORK) {
                return;
            }
            tested.add(c.evaluator());
            try {
                if (c.evaluator().matches(doc, e)) {
                    found.add(c.hit());
                }
            } catch (RuntimeException ignored) {
                // a selector jsoup cannot test on this element matches nothing
            }
        }
    }

    // Only structural pseudo-classes: text and regex ones (:matches, :contains, a deep :has) cost per element
    // and could be made to backtrack, and state ones (:hover) never match a printed page
    private static String usable(String selector) {
        if (selector.indexOf(':') < 0 && selector.indexOf('[') < 0) {
            return selector;
        }
        // nothing on a printed page is hovered, focused or visited, so :not() of those always holds
        String s = wordAttributes(NOT_STATE.matcher(selector.replace(":link", "")).replaceAll(""));
        if (s == null || s.contains("::")) {
            return null;
        }
        // :has of one child compound costs a pass over the children, so layouts chosen by child count still match
        Matcher m = PSEUDO.matcher(CHILD_HAS.matcher(QUOTED.matcher(s).replaceAll("")).replaceAll(" $1"));
        while (m.find()) {
            if (!STRUCTURAL.contains(m.group(1).toLowerCase(Locale.ROOT))) {
                return null;
            }
        }
        return s;
    }

    // a colon escaped in a class name (.md\\:flex) or quoted in an attribute value is not a pseudo-class
    private static final Pattern NOT_STATE = Pattern.compile(
            ":not[(][ ]*:(hover|focus|focus-visible|focus-within|active|visited|target|checked)[ ]*[)]");

    private static String wordAttributes(String selector) {
        Matcher m = WORD_ATTRIBUTE.matcher(selector);
        StringBuilder out = new StringBuilder();
        while (m.find()) {
            String value = m.group(2).strip();
            if (value.length() >= 2 && (value.charAt(0) == '"' || value.charAt(0) == '\'')
                    && value.charAt(value.length() - 1) == value.charAt(0)) {
                value = value.substring(1, value.length() - 1);
            }
            if (!WORD.matcher(value).matches()) {
                return null;
            }
            value = value.replace(".", "\\.").replace(":", "\\:");
            m.appendReplacement(out, Matcher.quoteReplacement("[" + m.group(1).strip() + "~=(^|\\s)" + value + "(\\s|$)]"));
        }
        m.appendTail(out);
        return out.toString();
    }

    private static final Pattern WORD_ATTRIBUTE = Pattern.compile("\\[([^\\[\\]~|^$*=]+)~=([^\\[\\]]*)\\]");
    private static final Pattern WORD = Pattern.compile("[-_A-Za-z0-9][-_A-Za-z0-9:/.@]*");

    private static final Pattern PSEUDO = Pattern.compile("(?<!\\\\):([a-zA-Z-]+)");
    private static final Pattern QUOTED = Pattern.compile("\"[^\"]*\"|'[^']*'");
    private static final Pattern CHILD_HAS = Pattern.compile(
            ":has[(][ ]*>[ ]*((?:[^\\s>+~,()]|[(][^()]{0,40}[)]){1,200})[ ]*[)]");

    private static final Set<String> STRUCTURAL = Set.of("root", "first-child", "last-child", "only-child",
            "first-of-type", "last-of-type", "only-of-type", "nth-child", "nth-last-child", "nth-of-type",
            "nth-last-of-type", "empty", "not", "is", "where");

    private static int specificity(String selector) {
        int ids = 0;
        int classes = 0;
        int tags = 0;
        boolean word = false;
        for (int i = 0; i < selector.length(); i++) {
            char c = selector.charAt(i);
            if (c == '\\') {
                i++;
                continue;
            }
            if (c == '[') {
                classes++;
                word = true;
                char quote = 0;
                for (i++; i < selector.length(); i++) {
                    char a = selector.charAt(i);
                    if (a == '\\') {
                        i++;
                    } else if (quote != 0) {
                        quote = a == quote ? 0 : quote;
                    } else if (a == '"' || a == '\'') {
                        quote = a;
                    } else if (a == ']') {
                        break;
                    }
                }
                continue;
            }
            if (c == '#') {
                ids++;
                word = true;
            } else if (c == '.' || c == '[' || c == ':') {
                classes++;
                word = true;
            } else if (Character.isLetter(c) || c == '*') {
                if (!word && c != '*') {
                    tags++;
                }
                word = true;
            } else if (c == ' ' || c == '>' || c == '+' || c == '~') {
                word = false;
            }
        }
        return ids * 10_000 + classes * 100 + tags;
    }

    /** The cascaded declarations of {@code e}: rules by specificity then order, then the style attribute. */
    Map<String, String> declared(Element e) {
        Map<String, String> own = generated.get(e);
        if (own != null) {
            Map<String, String> out = new HashMap<>();
            put(out, own, false);
            put(out, own, true);
            return out;
        }
        Map<String, String> out = new HashMap<>();
        Presentation.apply(e, out);
        List<Hit> list = hits(e);
        Map<String, String> inline = e.hasAttr("style") ? inline(e.attr("style")) : Map.of();
        // Normal rules, then the style attribute, then !important rules, then an !important style attribute
        if (list != null) {
            for (Hit h : list) {
                put(out, h.declarations(), false);
            }
        }
        put(out, inline, false);
        if (list != null) {
            for (Hit h : list) {
                put(out, h.declarations(), true);
            }
        }
        put(out, inline, true);
        return out;
    }

    private static final int MAX_STYLES = 20_000;

    private final Map<String, Map<String, String>> styles = new HashMap<>();

    private Map<String, String> inline(String style) {
        Map<String, String> known = styles.get(style);
        if (known != null) {
            return known;
        }
        Map<String, String> parsed = Collections.unmodifiableMap(Css.declarations(style));
        if (styles.size() < MAX_STYLES) {
            styles.put(style, parsed);
        }
        return parsed;
    }

    private static void put(Map<String, String> out, Map<String, String> declared, boolean important) {
        for (Map.Entry<String, String> d : declared.entrySet()) {
            boolean marked = d.getKey().startsWith(Css.IMPORTANT_MARK);
            if (marked == important) {
                String key = marked ? d.getKey().substring(1) : d.getKey();
                Css.resetBorderSide(out, key);
                if (key.startsWith("margin")) {
                    if (!key.equals("margin-bottom")) {
                        out.remove(Presentation.DEFAULT_TOP);
                    }
                    if (!key.equals("margin-top")) {
                        out.remove(Presentation.DEFAULT_BOTTOM);
                    }
                }
                out.put(key, d.getValue());
            }
        }
    }

    Map<String, String> page() {
        return page;
    }

    List<WebFonts.Face> faces() {
        return faces;
    }

    List<Generated.Rule> pseudoRules() {
        return pseudoRules;
    }

    void match(Element e) {
        hits(e);
    }

    void generated(Element e, Map<String, String> declarations) {
        generated.put(e, declarations);
    }

    Map<String, Map<String, String>> margins() {
        return margins;
    }

    Map<String, Map<String, String>> margins(String... sides) {
        Map<String, Map<String, String>> out = new HashMap<>();
        margins.forEach((box, d) -> out.put(box, new HashMap<>(d)));
        for (String side : sides) {
            sidedMargins.getOrDefault(side, Map.of())
                    .forEach((box, d) -> out.computeIfAbsent(box, k -> new HashMap<>()).putAll(d));
        }
        return out;
    }

    boolean styledPages(String side) {
        return sidedMargins.containsKey(side);
    }

    /** Whether an @page:first/:left/:right rule declares page geometry (a size, or margins). */
    boolean sidedPages() {
        return sidedGeometry;
    }

    /** Whether the page asks for its own paper (a size, or named pages), in which case it is printed as it asks. */
    boolean declaresPages() {
        return page.containsKey("size") || !named.isEmpty() || sidedGeometry;
    }

    /** A named page's declarations over the default page's, or null when no @page has that name. */
    Map<String, String> page(String name) {
        Map<String, String> own = named.get(name);
        if (own == null) {
            return null;
        }
        Map<String, String> out = new HashMap<>(page);
        out.putAll(own);
        return out;
    }

    // One declaration competing for a property: importance, then specificity, then rule order
    private record Bid(String value, boolean important, int named, int first, int side, int order) {}

    private static void bid(Map<String, Bid> best, Map<String, String> declared, boolean important, int namedSpec,
            int firstSpec, int sideSpec, int order) {
        if (declared == null) {
            return;
        }
        for (Map.Entry<String, String> d : declared.entrySet()) {
            Bid next = new Bid(d.getValue(), important, namedSpec, firstSpec, sideSpec, order);
            Bid held = best.get(d.getKey());
            if (held == null || wins(next, held)) {
                best.put(d.getKey(), next);
            }
        }
    }

    private static boolean wins(Bid a, Bid b) {
        if (a.important() != b.important()) {
            return a.important();
        }
        if (a.named() != b.named()) {
            return a.named() > b.named();
        }
        if (a.first() != b.first()) {
            return a.first() > b.first();
        }
        if (a.side() != b.side()) {
            return a.side() > b.side();
        }
        return a.order() > b.order();
    }

    /** The declarations for page {@code index} (0-based) of the group named {@code name} (empty):
     * the default and named @page declarations under any sided declarations matching this page
     * (:first is page 0 only, :left the even-numbered pages, :right the odd ones, page 1 included).
     * Each property comes from its winning declaration. Null when no @page has that name. */
    Map<String, String> page(String name, int index) {
        if (!name.isEmpty() && !named.containsKey(name)) {
            return null;
        }
        Map<String, Bid> best = new HashMap<>();
        Map<String, String> plainPage = new HashMap<>(page);
        plainPage.keySet().removeAll(pageImportant.keySet());
        bid(best, plainPage, false, 0, 0, 0, pageOrder);
        bid(best, pageImportant, true, 0, 0, 0, pageOrder);
        if (!name.isEmpty()) {
            Map<String, String> ownImportant = namedImportant.getOrDefault(name, Map.of());
            Map<String, String> plainOwn = new HashMap<>(named.get(name));
            plainOwn.keySet().removeAll(ownImportant.keySet());
            int order = namedOrder.getOrDefault(name, 0);
            bid(best, plainOwn, false, 1, 0, 0, order);
            bid(best, ownImportant, true, 1, 0, 0, order);
        }
        for (Map.Entry<String, Map<String, String>> sided : sidedPage.entrySet()) {
            String key = sided.getKey();
            int bar = key.indexOf('|');
            String sidedName = key.substring(0, bar);
            if (!sidedName.isEmpty() && !sidedName.equals(name)) {
                continue;
            }
            List<String> pseudos = List.of(key.substring(bar + 1).split(","));
            boolean matches = true;
            for (String pseudo : pseudos) {
                matches &= switch (pseudo) {
                    case "first" -> index == 0;
                    case "left" -> index % 2 == 1;
                    case "right" -> index % 2 == 0;
                    default -> false;
                };
            }
            if (!matches) {
                continue;
            }
            int firstSpec = pseudos.contains("first") ? 1 : 0;
            int sideSpec = pseudos.contains("left") || pseudos.contains("right") ? 1 : 0;
            int namedSpec = sidedName.isEmpty() ? 0 : 1;
            int order = sidedPageOrder.getOrDefault(key, 0);
            bid(best, sided.getValue(), false, namedSpec, firstSpec, sideSpec, order);
            bid(best, sidedPageImportant.get(key), true, namedSpec, firstSpec, sideSpec, order);
        }
        Map<String, String> out = new HashMap<>();
        best.forEach((k, v) -> out.put(k, v.value()));
        return out;
    }
}

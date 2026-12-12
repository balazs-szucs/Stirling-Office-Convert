package stirling.software.officeconvert.topdf.xlsx;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

import org.apache.poi.ss.util.NumberComparer;

final class CfFormula {

    interface Cells {
        /** The stored value, not the formatted one; null for an empty cell, an empty text for "". */
        CellText at(int row, int col);
    }

    interface Node {
        Object eval(Context c);
    }

    record Context(int dRow, int dCol, int row, int col, Cells cells, Work work) {}

    /**
     * Work one caller lets formulas spend, shared by every {@link #test} given it: one unit per cell read and per
     * character of text read or built. A test that would overspend returns null, like any other formula that cannot
     * be evaluated, and every test after it does too.
     */
    static final class Work {

        private long left;

        Work(long units) {
            left = units;
        }

        boolean spent() {
            return left <= 0;
        }

        void charge(long units) {
            left -= units;
            if (left < 0) {
                throw new Unsupported();
            }
        }
    }

    private record Ref(int row, int col, boolean absRow, boolean absCol) {

        int r(Context c) {
            return absRow ? row : Math.floorMod(row + c.dRow(), ROWS);
        }

        int c(Context c) {
            return absCol ? col : Math.floorMod(col + c.dCol(), COLS);
        }
    }

    private record Range(Ref from, Ref to) {}

    private static final Object BLANK = new Object();

    private static final int MAX_CELLS = 2_000;

    /** Excel's longest text value: a formula whose text would grow past it is a #VALUE! error there too. */
    static final int MAX_TEXT = 32_767;

    private static final long ONE_TEST_WORK = 10_000_000;

    private static final int MAX_DEPTH = 64;

    private static final int ROWS = 1_048_576;

    private static final int COLS = 16_384;

    private static final Pattern DECIMAL = Pattern.compile("[+-]?+(?>\\d++\\.?+\\d*+|\\.\\d++)(?>[eE][+-]?+\\d++)?+");

    private static final class Unsupported extends RuntimeException {
        Unsupported() {
            super(null, null, false, false);
        }
    }

    private final String src;

    private int at;

    private int depth;

    private CfFormula(String src) {
        this.src = src;
    }

    static Node parse(String formula) {
        if (formula == null || formula.length() > 4096) {
            return null;
        }
        CfFormula p = new CfFormula(formula.strip().startsWith("=") ? formula.strip().substring(1) : formula.strip());
        try {
            Node n = p.comparison();
            p.space();
            return p.at == p.src.length() ? n : null;
        } catch (Unsupported | IndexOutOfBoundsException | NumberFormatException e) {
            return null;
        }
    }

    static Boolean test(Node node, int anchorRow, int anchorCol, int row, int col, Cells cells) {
        return test(node, anchorRow, anchorCol, row, col, cells, new Work(ONE_TEST_WORK));
    }

    static Double number(Node node, int anchorRow, int anchorCol, Cells cells) {
        return number(node, anchorRow, anchorCol, cells, new Work(ONE_TEST_WORK));
    }

    /** The node's numeric value at the anchor cell itself, or null when it cannot be evaluated to a number. */
    static Double number(Node node, int anchorRow, int anchorCol, Cells cells, Work work) {
        if (work.spent()) {
            return null;
        }
        try {
            Context ctx = new Context(0, 0, anchorRow, anchorCol, cells, work);
            double d = number(value(node.eval(ctx), ctx));
            return Double.isFinite(d) ? d : null;
        } catch (Unsupported | ArithmeticException e) {
            return null;
        }
    }

    static Boolean test(Node node, int anchorRow, int anchorCol, int row, int col, Cells cells, Work work) {
        if (work.spent()) {
            return null;
        }
        try {
            Context ctx = new Context(row - anchorRow, col - anchorCol, row, col, cells, work);
            Object v = value(node.eval(ctx), ctx);
            if (v instanceof Boolean b) {
                return b;
            }
            if (v instanceof Double d) {
                return d != 0;
            }
            return false;
        } catch (Unsupported | ArithmeticException e) {
            return null;
        }
    }

    private Node comparison() {
        Node left = concat();
        space();
        for (String op : new String[] {"<>", "<=", ">=", "=", "<", ">"}) {
            if (src.startsWith(op, at)) {
                at += op.length();
                Node right = concat();
                return c -> compare(op, value(left.eval(c), c), value(right.eval(c), c));
            }
        }
        return left;
    }

    private Node concat() {
        Node left = additive();
        space();
        while (at < src.length() && src.charAt(at) == '&') {
            at++;
            Node l = left;
            Node r = additive();
            left = c -> {
                String a = text(l, c);
                String b = text(r, c);
                if (a.length() + b.length() > MAX_TEXT) {
                    throw new Unsupported();
                }
                c.work().charge(a.length() + b.length());
                return a + b;
            };
            space();
        }
        return left;
    }

    private Node additive() {
        Node left = multiplicative();
        space();
        while (at < src.length() && (src.charAt(at) == '+' || src.charAt(at) == '-')) {
            char op = src.charAt(at++);
            Node l = left;
            Node r = multiplicative();
            left = c -> op == '+' ? number(value(l.eval(c), c)) + number(value(r.eval(c), c))
                    : number(value(l.eval(c), c)) - number(value(r.eval(c), c));
            space();
        }
        return left;
    }

    private Node multiplicative() {
        Node left = unary();
        space();
        while (at < src.length() && (src.charAt(at) == '*' || src.charAt(at) == '/')) {
            char op = src.charAt(at++);
            Node l = left;
            Node r = unary();
            left = c -> {
                double a = number(value(l.eval(c), c));
                double b = number(value(r.eval(c), c));
                if (op == '/' && b == 0) {
                    throw new ArithmeticException();
                }
                return op == '*' ? a * b : a / b;
            };
            space();
        }
        return left;
    }

    private Node unary() {
        space();
        if (src.charAt(at) == '-') {
            at++;
            Node n = unary();
            return c -> -number(value(n.eval(c), c));
        }
        if (src.charAt(at) == '+') {
            at++;
            return unary();
        }
        return primary();
    }

    private Node primary() {
        space();
        if (++depth > MAX_DEPTH) {
            throw new Unsupported();
        }
        try {
            char ch = src.charAt(at);
            if (ch == '(') {
                at++;
                Node n = comparison();
                expect(')');
                return n;
            }
            if (ch == '"') {
                StringBuilder b = new StringBuilder();
                at++;
                while (true) {
                    char k = src.charAt(at++);
                    if (k == '"') {
                        if (at < src.length() && src.charAt(at) == '"') {
                            b.append('"');
                            at++;
                            continue;
                        }
                        break;
                    }
                    b.append(k);
                }
                String s = b.toString();
                return c -> s;
            }
            if (Character.isDigit(ch) || ch == '.') {
                int start = at;
                while (at < src.length() && (Character.isDigit(src.charAt(at)) || src.charAt(at) == '.'
                        || src.charAt(at) == 'E' || src.charAt(at) == 'e')) {
                    at++;
                    if ((src.charAt(at - 1) == 'E' || src.charAt(at - 1) == 'e') && at + 1 < src.length()
                            && (src.charAt(at) == '+' || src.charAt(at) == '-')
                            && Character.isDigit(src.charAt(at + 1))) {
                        at++;
                    }
                }
                double d = Double.parseDouble(src.substring(start, at));
                return c -> d;
            }
            int start = at;
            while (at < src.length() && (Character.isLetterOrDigit(src.charAt(at)) || src.charAt(at) == '$'
                    || src.charAt(at) == '_' || src.charAt(at) == '.')) {
                at++;
            }
            String word = src.substring(start, at);
            if (word.isEmpty()) {
                throw new Unsupported();
            }
            space();
            if (at < src.length() && src.charAt(at) == '(') {
                at++;
                return function(word.toUpperCase(Locale.ROOT), arguments());
            }
            if (word.equalsIgnoreCase("TRUE") || word.equalsIgnoreCase("FALSE")) {
                boolean b = word.equalsIgnoreCase("TRUE");
                return c -> b;
            }
            Ref from = ref(word);
            if (at < src.length() && src.charAt(at) == ':') {
                at++;
                space();
                int s2 = at;
                while (at < src.length() && (Character.isLetterOrDigit(src.charAt(at)) || src.charAt(at) == '$')) {
                    at++;
                }
                Range range = new Range(from, ref(src.substring(s2, at)));
                return c -> range;
            }
            return c -> from;
        } finally {
            depth--;
        }
    }

    private List<Node> arguments() {
        List<Node> args = new ArrayList<>();
        space();
        if (src.charAt(at) == ')') {
            at++;
            return args;
        }
        while (true) {
            args.add(comparison());
            space();
            char k = src.charAt(at++);
            if (k == ')') {
                return args;
            }
            if (k != ',') {
                throw new Unsupported();
            }
        }
    }

    private static Ref ref(String word) {
        int i = 0;
        boolean absCol = false;
        boolean absRow = false;
        if (i < word.length() && word.charAt(i) == '$') {
            absCol = true;
            i++;
        }
        int colStart = i;
        while (i < word.length() && Character.isLetter(word.charAt(i))) {
            i++;
        }
        if (i == colStart || i - colStart > 3) {
            throw new Unsupported();
        }
        int col = 0;
        for (int k = colStart; k < i; k++) {
            col = col * 26 + (Character.toUpperCase(word.charAt(k)) - 'A' + 1);
        }
        if (i < word.length() && word.charAt(i) == '$') {
            absRow = true;
            i++;
        }
        if (i == word.length()) {
            throw new Unsupported();
        }
        int row = Integer.parseInt(word.substring(i));
        if (row < 1 || row > ROWS || col > COLS) {
            throw new Unsupported();
        }
        return new Ref(row - 1, col - 1, absRow, absCol);
    }

    private Node function(String name, List<Node> args) {
        return switch (name) {
            case "AND", "OR" -> c -> {
                boolean and = name.equals("AND");
                boolean any = false;
                boolean result = and;
                for (Node a : args) {
                    Object raw = a.eval(c);
                    boolean referenced = raw instanceof Ref || raw instanceof Range;
                    for (Object v : flatten(raw, c)) {
                        if (v == BLANK || referenced && v instanceof String) {
                            continue;
                        }
                        any = true;
                        boolean b = truth(v instanceof String s ? logical(s) : v);
                        result = and ? result && b : result || b;
                    }
                }
                if (!any) {
                    throw new Unsupported();
                }
                return result;
            };
            case "NOT" -> c -> !truth(value(arg(args, 0).eval(c), c));
            case "IF" -> c -> truth(value(arg(args, 0).eval(c), c))
                    ? args.size() > 1 ? value(args.get(1).eval(c), c) : Boolean.TRUE
                    : args.size() > 2 ? value(args.get(2).eval(c), c) : Boolean.FALSE;
            case "TRUE" -> c -> true;
            case "FALSE" -> c -> false;
            case "ISBLANK" -> c -> value(arg(args, 0).eval(c), c) == BLANK;
            case "ISNUMBER" -> c -> value(arg(args, 0).eval(c), c) instanceof Double;
            case "ISTEXT" -> c -> value(arg(args, 0).eval(c), c) instanceof String;
            case "ISLOGICAL" -> c -> value(arg(args, 0).eval(c), c) instanceof Boolean;
            case "ISEVEN", "ISODD" -> c -> {
                long n = (long) Math.floor(Math.abs(number(value(arg(args, 0).eval(c), c))));
                return (n % 2 == 0) == name.equals("ISEVEN");
            };
            case "MOD" -> c -> {
                double a = number(value(arg(args, 0).eval(c), c));
                double b = number(value(arg(args, 1).eval(c), c));
                if (b == 0) {
                    throw new ArithmeticException();
                }
                return a - b * Math.floor(a / b);
            };
            case "ROW", "COLUMN" -> c -> {
                boolean row = name.equals("ROW");
                if (args.isEmpty()) {
                    return (double) ((row ? c.row() : c.col()) + 1);
                }
                Object v = args.get(0).eval(c);
                Ref r = v instanceof Range range ? range.from() : v instanceof Ref ref ? ref : null;
                if (r == null) {
                    throw new Unsupported();
                }
                return (double) ((row ? r.r(c) : r.c(c)) + 1);
            };
            case "LEN" -> c -> (double) text(arg(args, 0), c).length();
            case "LEFT", "RIGHT" -> c -> {
                String s = text(arg(args, 0), c);
                int n = args.size() > 1 ? (int) number(value(args.get(1).eval(c), c)) : 1;
                if (n < 0) {
                    throw new Unsupported();
                }
                n = Math.min(s.length(), n);
                return name.equals("LEFT") ? s.substring(0, n) : s.substring(s.length() - n);
            };
            case "MID" -> c -> {
                String s = text(arg(args, 0), c);
                int from = (int) number(value(arg(args, 1).eval(c), c)) - 1;
                int n = (int) number(value(arg(args, 2).eval(c), c));
                if (from < 0 || n < 0) {
                    throw new Unsupported();
                }
                return from >= s.length() ? "" : s.substring(from, from + Math.min(n, s.length() - from));
            };
            case "UPPER" -> c -> text(arg(args, 0), c).toUpperCase(Locale.ROOT);
            case "LOWER" -> c -> text(arg(args, 0), c).toLowerCase(Locale.ROOT);
            case "TRIM" -> c -> text(arg(args, 0), c).strip().replaceAll(" +", " ");
            case "ABS" -> c -> Math.abs(number(value(arg(args, 0).eval(c), c)));
            case "INT" -> c -> Math.floor(number(value(arg(args, 0).eval(c), c)));
            case "SUM" -> c -> {
                double total = 0;
                for (Node a : args) {
                    Object raw = a.eval(c);
                    if (!(raw instanceof Ref || raw instanceof Range)) {
                        Object v = value(raw, c);
                        total += v == BLANK ? 0 : number(v);
                        continue;
                    }
                    for (Object v : flatten(raw, c)) {
                        if (v instanceof Double d) {
                            total += d;
                        }
                    }
                }
                return total;
            };
            case "MIN", "MAX" -> c -> {
                List<Double> ns = new ArrayList<>();
                collect(args, c, ns);
                if (ns.isEmpty()) {
                    return 0.0;
                }
                double r = name.equals("MIN") ? Double.POSITIVE_INFINITY : Double.NEGATIVE_INFINITY;
                for (double d : ns) {
                    r = name.equals("MIN") ? Math.min(r, d) : Math.max(r, d);
                }
                return r;
            };
            case "MEDIAN" -> c -> {
                List<Double> ns = new ArrayList<>();
                collect(args, c, ns);
                if (ns.isEmpty()) {
                    throw new Unsupported();
                }
                ns.sort(null);
                int m = ns.size() / 2;
                return ns.size() % 2 == 1 ? ns.get(m) : (ns.get(m - 1) + ns.get(m)) / 2;
            };
            case "PERCENTILE", "PERCENTILE.INC" -> c -> {
                if (args.size() < 2) {
                    throw new Unsupported();
                }
                List<Double> ns = new ArrayList<>();
                collect(List.of(args.get(0)), c, ns);
                if (ns.isEmpty()) {
                    throw new Unsupported();
                }
                double k = number(value(args.get(1).eval(c), c));
                if (!(k >= 0 && k <= 1)) {
                    throw new Unsupported();
                }
                ns.sort(null);
                double pos = k * (ns.size() - 1);
                int lo = (int) Math.floor(pos);
                int hi = Math.min(ns.size() - 1, lo + 1);
                return ns.get(lo) + (ns.get(hi) - ns.get(lo)) * (pos - lo);
            };
            default -> throw new Unsupported();
        };
    }

    /** The numbers an aggregate sees: coerced direct arguments, and numbers only from cells they reference. */
    private static void collect(List<Node> args, Context c, List<Double> out) {
        for (Node a : args) {
            Object raw = a.eval(c);
            if (!(raw instanceof Ref || raw instanceof Range)) {
                Object v = value(raw, c);
                if (v != BLANK) {
                    out.add(number(v));
                }
                continue;
            }
            for (Object v : flatten(raw, c)) {
                if (v instanceof Double d && Double.isFinite(d)) {
                    out.add(d);
                }
            }
        }
    }

    private static Node arg(List<Node> args, int i) {
        if (i >= args.size()) {
            throw new Unsupported();
        }
        return args.get(i);
    }

    private static List<Object> flatten(Object v, Context c) {
        if (!(v instanceof Range r)) {
            return List.of(value(v, c));
        }
        int r1 = Math.min(r.from().r(c), r.to().r(c));
        int r2 = Math.max(r.from().r(c), r.to().r(c));
        int c1 = Math.min(r.from().c(c), r.to().c(c));
        int c2 = Math.max(r.from().c(c), r.to().c(c));
        long size = (long) (r2 - r1 + 1) * (c2 - c1 + 1);
        if (size > MAX_CELLS) {
            throw new Unsupported();
        }
        c.work().charge(size);
        List<Object> out = new ArrayList<>();
        for (int row = r1; row <= r2; row++) {
            for (int col = c1; col <= c2; col++) {
                out.add(cell(row, col, c));
            }
        }
        return out;
    }

    private static Object value(Object v, Context c) {
        if (v instanceof Ref r) {
            return cell(r.r(c), r.c(c), c);
        }
        if (v instanceof Range) {
            throw new Unsupported();
        }
        if (v instanceof Double d && !Double.isFinite(d)) {
            throw new ArithmeticException();
        }
        if (v instanceof String s) {
            c.work().charge(s.length());
        }
        return v;
    }

    private static Boolean logical(String s) {
        if (s.equalsIgnoreCase("TRUE") || s.equalsIgnoreCase("FALSE")) {
            return s.equalsIgnoreCase("TRUE");
        }
        throw new Unsupported();
    }

    private static Object cell(int row, int col, Context c) {
        if (row < 0 || col < 0 || c == null) {
            throw new Unsupported();
        }
        CellText t = c.cells().at(row, col);
        if (t == null) {
            c.work().charge(1);
            return BLANK;
        }
        if (t.kind() == CellText.Kind.NUMBER) {
            c.work().charge(1);
            return t.number();
        }
        String plain = t.plain();
        c.work().charge(1 + plain.length());
        return switch (t.kind()) {
            case BOOLEAN -> "TRUE".equalsIgnoreCase(plain.strip());
            case ERROR -> throw new Unsupported();
            default -> plain;
        };
    }

    private static boolean truth(Object v) {
        if (v instanceof Boolean b) {
            return b;
        }
        if (v instanceof Double d) {
            return d != 0;
        }
        if (v == BLANK) {
            return false;
        }
        throw new Unsupported();
    }

    private static double number(Object v) {
        if (v instanceof Double d) {
            return d;
        }
        if (v instanceof Boolean b) {
            return b ? 1 : 0;
        }
        if (v == BLANK) {
            return 0;
        }
        String s = ((String) v).strip();
        if (!DECIMAL.matcher(s).matches()) {
            throw new Unsupported();
        }
        return Double.parseDouble(s);
    }

    /** {@code n}'s value as text, charged for its length: every text function reads its argument whole. */
    private static String text(Node n, Context c) {
        String s = text(value(n.eval(c), c));
        c.work().charge(s.length());
        return s;
    }

    private static String text(Object v) {
        if (v == BLANK) {
            return "";
        }
        if (v instanceof Boolean b) {
            return b ? "TRUE" : "FALSE";
        }
        if (v instanceof Double d) {
            return d == Math.rint(d) && Math.abs(d) < 1e15 ? Long.toString(d.longValue()) : d.toString();
        }
        return (String) v;
    }

    private static boolean compare(String op, Object a, Object b) {
        if (a == BLANK) {
            a = b instanceof String ? "" : b instanceof Boolean ? Boolean.FALSE : 0.0;
        }
        if (b == BLANK) {
            b = a instanceof String ? "" : a instanceof Boolean ? Boolean.FALSE : 0.0;
        }
        int cmp;
        if (a instanceof Double x && b instanceof Double y) {
            cmp = NumberComparer.compare(x, y);
        } else if (a instanceof String x && b instanceof String y) {
            cmp = x.compareToIgnoreCase(y);
        } else if (a instanceof Boolean x && b instanceof Boolean y) {
            cmp = Boolean.compare(x, y);
        } else {
            cmp = Integer.compare(rank(a), rank(b));
        }
        return switch (op) {
            case "=" -> cmp == 0;
            case "<>" -> cmp != 0;
            case "<" -> cmp < 0;
            case ">" -> cmp > 0;
            case "<=" -> cmp <= 0;
            default -> cmp >= 0;
        };
    }

    private static int rank(Object v) {
        return v instanceof Double ? 0 : v instanceof String ? 1 : 2;
    }

    private void space() {
        while (at < src.length() && Character.isWhitespace(src.charAt(at))) {
            at++;
        }
    }

    private void expect(char ch) {
        space();
        if (src.charAt(at++) != ch) {
            throw new Unsupported();
        }
    }
}

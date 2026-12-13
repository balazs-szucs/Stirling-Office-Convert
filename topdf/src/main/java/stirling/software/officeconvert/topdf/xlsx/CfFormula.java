package stirling.software.officeconvert.topdf.xlsx;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.Month;
import java.time.format.TextStyle;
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

    /** An error Excel itself would report (#VALUE!, #DIV/0!, #N/A, ...), as opposed to a formula this evaluator
     * cannot attempt at all ({@link Unsupported}). IFERROR and friends catch the former only, so an overspent
     * work budget or an unsupported construct is never silently turned into a fallback value. */
    private enum Err {
        VALUE,
        DIV0,
        NA,
        REF,
        NUM
    }

    private static final class ExcelError extends RuntimeException {

        private final Err err;

        ExcelError(Err err) {
            super(null, null, false, false);
            this.err = err;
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
        } catch (Unsupported | ExcelError | IndexOutOfBoundsException | NumberFormatException e) {
            return null;
        }
    }

    static Boolean test(Node node, int anchorRow, int anchorCol, int row, int col, Cells cells) {
        return test(node, anchorRow, anchorCol, row, col, cells, new Work(ONE_TEST_WORK));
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
        } catch (Unsupported | ExcelError | ArithmeticException e) {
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
                    throw new ExcelError(Err.VALUE);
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
        Node left = power();
        space();
        while (at < src.length() && (src.charAt(at) == '*' || src.charAt(at) == '/')) {
            char op = src.charAt(at++);
            Node l = left;
            Node r = power();
            left = c -> {
                double a = number(value(l.eval(c), c));
                double b = number(value(r.eval(c), c));
                if (op == '/' && b == 0) {
                    throw new ExcelError(Err.DIV0);
                }
                return op == '*' ? a * b : a / b;
            };
            space();
        }
        return left;
    }

    private Node power() {
        Node left = unary();
        space();
        while (at < src.length() && src.charAt(at) == '^') {
            at++;
            Node l = left;
            Node r = unary();
            left = c -> pow(number(value(l.eval(c), c)), number(value(r.eval(c), c)));
            space();
        }
        return left;
    }

    private static double pow(double a, double b) {
        double v = Math.pow(a, b);
        if (!Double.isFinite(v)) {
            throw new ExcelError(Err.NUM);
        }
        return v;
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
        Node n = primary();
        space();
        while (at < src.length() && src.charAt(at) == '%') {
            at++;
            Node base = n;
            n = c -> number(value(base.eval(c), c)) / 100.0;
            space();
        }
        return n;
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
                    throw new ExcelError(Err.DIV0);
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
                    throw new ExcelError(Err.VALUE);
                }
                n = Math.min(s.length(), n);
                return name.equals("LEFT") ? s.substring(0, n) : s.substring(s.length() - n);
            };
            case "MID" -> c -> {
                String s = text(arg(args, 0), c);
                int from = (int) number(value(arg(args, 1).eval(c), c)) - 1;
                int n = (int) number(value(arg(args, 2).eval(c), c));
                if (from < 0 || n < 0) {
                    throw new ExcelError(Err.VALUE);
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
            case "IFERROR" -> c -> {
                try {
                    return value(arg(args, 0).eval(c), c);
                } catch (ExcelError | ArithmeticException e) {
                    return value(arg(args, 1).eval(c), c);
                }
            };
            case "IFNA" -> c -> {
                try {
                    return value(arg(args, 0).eval(c), c);
                } catch (ExcelError e) {
                    if (e.err != Err.NA) {
                        throw e;
                    }
                    return value(arg(args, 1).eval(c), c);
                }
            };
            case "ISERROR" -> c -> {
                try {
                    value(arg(args, 0).eval(c), c);
                    return false;
                } catch (ExcelError | ArithmeticException e) {
                    return true;
                }
            };
            case "ISNA" -> c -> {
                try {
                    value(arg(args, 0).eval(c), c);
                    return false;
                } catch (ExcelError e) {
                    return e.err == Err.NA;
                }
            };
            case "ISERR" -> c -> {
                try {
                    value(arg(args, 0).eval(c), c);
                    return false;
                } catch (ExcelError e) {
                    return e.err != Err.NA;
                } catch (ArithmeticException e) {
                    return true;
                }
            };
            case "NA" -> c -> {
                throw new ExcelError(Err.NA);
            };
            case "IFS" -> c -> {
                for (int i = 0; i < args.size(); i += 2) {
                    if (i + 1 >= args.size()) {
                        throw new ExcelError(Err.VALUE);
                    }
                    if (truth(value(args.get(i).eval(c), c))) {
                        return value(args.get(i + 1).eval(c), c);
                    }
                }
                throw new ExcelError(Err.NA);
            };
            case "POWER" -> c -> pow(numArg(args, 0, c), numArg(args, 1, c));
            case "SQRT" -> c -> {
                double v = numArg(args, 0, c);
                if (v < 0) {
                    throw new ExcelError(Err.NUM);
                }
                return Math.sqrt(v);
            };
            case "EXP" -> c -> {
                double v = Math.exp(numArg(args, 0, c));
                if (!Double.isFinite(v)) {
                    throw new ExcelError(Err.NUM);
                }
                return v;
            };
            case "LN", "LOG10" -> c -> {
                double v = numArg(args, 0, c);
                if (v <= 0) {
                    throw new ExcelError(Err.NUM);
                }
                return name.equals("LN") ? Math.log(v) : Math.log10(v);
            };
            case "LOG" -> c -> {
                double v = numArg(args, 0, c);
                double base = args.size() > 1 ? numArg(args, 1, c) : 10;
                if (v <= 0 || base <= 0 || base == 1) {
                    throw new ExcelError(Err.NUM);
                }
                return Math.log(v) / Math.log(base);
            };
            case "ROUND", "ROUNDDOWN", "ROUNDUP" -> c -> {
                double v = numArg(args, 0, c);
                int digits = args.size() > 1 ? intArg(args, 1, c) : 0;
                RoundingMode mode = switch (name) {
                    case "ROUNDDOWN" -> RoundingMode.DOWN;
                    case "ROUNDUP" -> RoundingMode.UP;
                    default -> RoundingMode.HALF_UP;
                };
                return rounded(v, digits, mode);
            };
            case "MIN", "MAX", "AVERAGE" -> c -> {
                List<Double> nums = strictNumbers(args, c);
                if (nums.isEmpty()) {
                    if (name.equals("AVERAGE")) {
                        throw new ExcelError(Err.DIV0);
                    }
                    return 0.0;
                }
                double result = name.equals("MAX") ? Double.NEGATIVE_INFINITY : Double.POSITIVE_INFINITY;
                double sum = 0;
                for (double d : nums) {
                    result = name.equals("MAX") ? Math.max(result, d) : Math.min(result, d);
                    sum += d;
                }
                return name.equals("AVERAGE") ? sum / nums.size() : result;
            };
            case "COUNT" -> c -> (double) countNumbers(args, c);
            case "COUNTA" -> c -> {
                long n = 0;
                for (Node a : args) {
                    Object raw = a.eval(c);
                    if (raw instanceof Ref || raw instanceof Range) {
                        for (Object v : flatten(raw, c)) {
                            if (v != BLANK) {
                                n++;
                            }
                        }
                    } else if (value(raw, c) != BLANK) {
                        n++;
                    }
                }
                return (double) n;
            };
            case "COUNTBLANK" -> c -> {
                long n = 0;
                for (Node a : args) {
                    for (Object v : flatten(a.eval(c), c)) {
                        if (v == BLANK || (v instanceof String s && s.isEmpty())) {
                            n++;
                        }
                    }
                }
                return (double) n;
            };
            case "COUNTIF" -> c -> {
                List<Object> cells = flatten(arg(args, 0).eval(c), c);
                Object crit = value(arg(args, 1).eval(c), c);
                long n = 0;
                for (Object v : cells) {
                    if (matchesCriteria(v, crit)) {
                        n++;
                    }
                }
                return (double) n;
            };
            case "SUMIF" -> c -> {
                List<Object> critCells = flatten(arg(args, 0).eval(c), c);
                Object crit = value(arg(args, 1).eval(c), c);
                List<Object> sumCells = args.size() > 2 ? flatten(args.get(2).eval(c), c) : critCells;
                if (sumCells.size() != critCells.size()) {
                    throw new ExcelError(Err.VALUE);
                }
                double total = 0;
                for (int i = 0; i < critCells.size(); i++) {
                    if (matchesCriteria(critCells.get(i), crit) && sumCells.get(i) instanceof Double d) {
                        total += d;
                    }
                }
                return total;
            };
            case "MATCH" -> c -> {
                Object key = value(arg(args, 0).eval(c), c);
                List<Object> vec = vector(arg(args, 1).eval(c), c);
                int type = args.size() > 2 ? intArg(args, 2, c) : 1;
                int pos;
                if (type == 0) {
                    pos = exactPos(vec, key, false);
                } else if (type == 1) {
                    pos = approxPos(vec, key, false);
                } else if (type == -1) {
                    pos = approxPos(vec, key, true);
                } else {
                    throw new ExcelError(Err.VALUE);
                }
                if (pos < 0) {
                    throw new ExcelError(Err.NA);
                }
                return (double) (pos + 1);
            };
            case "INDEX" -> c -> {
                List<List<Object>> g = grid(arg(args, 0).eval(c), c);
                int row;
                int col;
                if (args.size() < 3) {
                    int only = intArg(args, 1, c);
                    if (g.size() == 1 && g.get(0).size() > 1) {
                        row = 1;
                        col = only;
                    } else if (g.get(0).size() == 1) {
                        row = only;
                        col = 1;
                    } else {
                        throw new Unsupported();
                    }
                } else {
                    row = intArg(args, 1, c);
                    col = intArg(args, 2, c);
                }
                if (row == 0 || col == 0) {
                    throw new Unsupported();
                }
                if (row < 1 || row > g.size() || col < 1 || col > g.get(0).size()) {
                    throw new ExcelError(Err.REF);
                }
                return g.get(row - 1).get(col - 1);
            };
            case "VLOOKUP", "HLOOKUP" -> c -> {
                Object key = value(arg(args, 0).eval(c), c);
                List<List<Object>> g = grid(arg(args, 1).eval(c), c);
                int idx = intArg(args, 2, c);
                boolean vertical = name.equals("VLOOKUP");
                int across = vertical ? g.get(0).size() : g.size();
                if (idx < 1) {
                    throw new ExcelError(Err.VALUE);
                }
                if (idx > across) {
                    throw new ExcelError(Err.REF);
                }
                boolean approx = args.size() > 3 ? boolArg(args, 3, c) : true;
                List<Object> head = new ArrayList<>();
                for (List<Object> line : g) {
                    head.add(vertical ? line.get(0) : line.get(0));
                }
                if (!vertical) {
                    head = new ArrayList<>(g.get(0));
                }
                int pos = approx ? approxPos(head, key, false) : exactPos(head, key, false);
                if (pos < 0) {
                    throw new ExcelError(Err.NA);
                }
                return vertical ? g.get(pos).get(idx - 1) : g.get(idx - 1).get(pos);
            };
            case "LOOKUP" -> c -> {
                Object key = value(arg(args, 0).eval(c), c);
                if (args.size() < 3) {
                    List<List<Object>> g = grid(arg(args, 1).eval(c), c);
                    boolean searchRow = g.size() == 1 || g.get(0).size() > g.size();
                    List<Object> vec = searchRow ? new ArrayList<>(g.get(0)) : columnOf(g, 0);
                    int pos = approxPos(vec, key, false);
                    if (pos < 0) {
                        throw new ExcelError(Err.NA);
                    }
                    return searchRow ? g.get(g.size() - 1).get(pos) : g.get(pos).get(g.get(0).size() - 1);
                }
                List<Object> searchVec = vector(arg(args, 1).eval(c), c);
                List<Object> resultVec = flatten(args.get(2).eval(c), c);
                int pos = approxPos(searchVec, key, false);
                if (pos < 0) {
                    throw new ExcelError(Err.NA);
                }
                if (resultVec.size() == 1) {
                    return resultVec.get(0);
                }
                if (resultVec.size() != searchVec.size()) {
                    throw new ExcelError(Err.VALUE);
                }
                return resultVec.get(pos);
            };
            case "XLOOKUP" -> c -> {
                Object key = value(arg(args, 0).eval(c), c);
                List<List<Object>> lg = grid(arg(args, 1).eval(c), c);
                List<Object> lookVec = vectorFromGrid(lg);
                List<List<Object>> rg = grid(arg(args, 2).eval(c), c);
                int matchMode = args.size() > 3 + 1 ? intArg(args, 4, c) : 0;
                int searchMode = args.size() > 5 ? intArg(args, 5, c) : 1;
                if (searchMode == 2 || searchMode == -2) {
                    throw new Unsupported();
                }
                if (searchMode != 1 && searchMode != -1) {
                    throw new ExcelError(Err.VALUE);
                }
                boolean fromEnd = searchMode == -1;
                int pos = switch (matchMode) {
                    case 0, 2 -> exactPos(lookVec, key, fromEnd);
                    case -1 -> exactOrNext(lookVec, key, fromEnd, false);
                    case 1 -> exactOrNext(lookVec, key, fromEnd, true);
                    default -> throw new ExcelError(Err.VALUE);
                };
                if (pos < 0) {
                    if (args.size() > 3) {
                        return value(args.get(3).eval(c), c);
                    }
                    throw new ExcelError(Err.NA);
                }
                if (rg.size() == lookVec.size() && rg.get(0).size() == 1) {
                    return rg.get(pos).get(0);
                }
                if (rg.size() == 1 && rg.get(0).size() == lookVec.size()) {
                    return rg.get(0).get(pos);
                }
                if (lookVec.size() == 1 && rg.size() == 1 && rg.get(0).size() == 1) {
                    return rg.get(0).get(0);
                }
                throw new ExcelError(Err.VALUE);
            };
            case "FIND", "SEARCH" -> c -> {
                String find = text(arg(args, 0), c);
                String within = text(arg(args, 1), c);
                int start = args.size() > 2 ? intArg(args, 2, c) : 1;
                if (start < 1) {
                    throw new ExcelError(Err.VALUE);
                }
                int at = name.equals("FIND") ? within.indexOf(find, start - 1)
                        : searchWithin(within, find, start - 1);
                if (at < 0 || start - 1 > within.length()) {
                    throw new ExcelError(Err.VALUE);
                }
                return (double) (at + 1);
            };
            case "EXACT" -> c -> text(arg(args, 0), c).equals(text(arg(args, 1), c));
            case "SUBSTITUTE" -> c -> {
                String s = text(arg(args, 0), c);
                String old = text(arg(args, 1), c);
                String repl = text(arg(args, 2), c);
                if (old.isEmpty()) {
                    return s;
                }
                String result;
                if (args.size() > 3) {
                    int nth = intArg(args, 3, c);
                    if (nth < 1) {
                        throw new ExcelError(Err.VALUE);
                    }
                    result = s;
                    int from = 0;
                    int seen = 0;
                    int at;
                    while ((at = result.indexOf(old, from)) >= 0 && ++seen < nth) {
                        from = at + Math.max(1, old.length());
                    }
                    if (seen == nth && at >= 0) {
                        result = result.substring(0, at) + repl + result.substring(at + old.length());
                    } else if (seen < nth) {
                        result = s;
                    }
                } else {
                    result = s.replace(old, repl);
                }
                if (result.length() > MAX_TEXT) {
                    throw new ExcelError(Err.VALUE);
                }
                return result;
            };
            case "REPLACE" -> c -> {
                String s = text(arg(args, 0), c);
                int from = intArg(args, 1, c) - 1;
                int n = intArg(args, 2, c);
                String repl = text(arg(args, 3), c);
                if (from < 0 || n < 0) {
                    throw new ExcelError(Err.VALUE);
                }
                int lo = Math.min(from, s.length());
                int hi = n >= s.length() - lo ? s.length() : lo + n;
                String result = s.substring(0, lo) + repl + s.substring(hi);
                if (result.length() > MAX_TEXT) {
                    throw new ExcelError(Err.VALUE);
                }
                return result;
            };
            case "CONCAT" -> c -> {
                StringBuilder b = new StringBuilder();
                for (Node a : args) {
                    for (Object v : flatten(a.eval(c), c)) {
                        b.append(text(v));
                        if (b.length() > MAX_TEXT) {
                            throw new ExcelError(Err.VALUE);
                        }
                    }
                }
                return b.toString();
            };
            case "CONCATENATE" -> c -> {
                StringBuilder b = new StringBuilder();
                for (Node a : args) {
                    Object raw = a.eval(c);
                    if (raw instanceof Range) {
                        throw new Unsupported();
                    }
                    b.append(text(value(raw, c)));
                    if (b.length() > MAX_TEXT) {
                        throw new ExcelError(Err.VALUE);
                    }
                }
                return b.toString();
            };
            case "TEXTJOIN" -> c -> {
                String delim = text(arg(args, 0), c);
                boolean ignoreEmpty = boolArg(args, 1, c);
                StringBuilder b = new StringBuilder();
                boolean first = true;
                for (int i = 2; i < args.size(); i++) {
                    for (Object v : flatten(args.get(i).eval(c), c)) {
                        String piece = text(v);
                        if (ignoreEmpty && piece.isEmpty()) {
                            continue;
                        }
                        if (!first) {
                            b.append(delim);
                        }
                        b.append(piece);
                        first = false;
                        if (b.length() > MAX_TEXT) {
                            throw new ExcelError(Err.VALUE);
                        }
                    }
                }
                return b.toString();
            };
            case "VALUE" -> c -> {
                Object v = value(arg(args, 0).eval(c), c);
                if (v instanceof Double d) {
                    return d;
                }
                if (!(v instanceof String s)) {
                    throw new ExcelError(Err.VALUE);
                }
                String t = s.strip();
                boolean percent = t.endsWith("%");
                Double parsed = parseDecimal(percent ? t.substring(0, t.length() - 1).strip() : t);
                if (parsed == null) {
                    throw new ExcelError(Err.VALUE);
                }
                return percent ? parsed / 100.0 : parsed;
            };
            case "TEXT" -> c -> {
                Object raw = value(arg(args, 0).eval(c), c);
                if (raw instanceof Boolean) {
                    throw new ExcelError(Err.VALUE);
                }
                double v = raw == BLANK ? 0 : number(raw);
                String fmt = text(arg(args, 1), c);
                String result = formatTextValue(v, fmt);
                if (result.length() > MAX_TEXT) {
                    throw new ExcelError(Err.VALUE);
                }
                c.work().charge(result.length());
                return result;
            };
            case "DATE" -> c -> {
                int y = intArg(args, 0, c);
                int m = intArg(args, 1, c);
                int d = intArg(args, 2, c);
                if (y >= 0 && y <= 1899) {
                    y += 1900;
                }
                if (y < 1900 || y > 9999 || Math.abs(m) > 120_000 || Math.abs(d) > 40_000_000) {
                    throw new ExcelError(Err.NUM);
                }
                try {
                    LocalDate date = LocalDate.of(y, 1, 1).plusMonths(m - 1L).plusDays(d - 1L);
                    if (date.getYear() > 9999) {
                        throw new ExcelError(Err.NUM);
                    }
                    return (double) (date.toEpochDay() - EXCEL_EPOCH.toEpochDay());
                } catch (java.time.DateTimeException e) {
                    throw new ExcelError(Err.NUM);
                }
            };
            case "YEAR", "MONTH", "DAY" -> c -> {
                int[] ymd = serialYmd(numArg(args, 0, c));
                return (double) (name.equals("YEAR") ? ymd[0] : name.equals("MONTH") ? ymd[1] : ymd[2]);
            };
            case "WEEKDAY" -> c -> {
                double serial = numArg(args, 0, c);
                int type = args.size() > 1 ? intArg(args, 1, c) : 1;
                LocalDate date = serialDateTime(serial).toLocalDate();
                DayOfWeek dow = date.getDayOfWeek();
                return switch (type) {
                    case 1 -> (double) (dow.getValue() % 7 + 1);
                    case 2 -> (double) dow.getValue();
                    case 3 -> (double) (dow.getValue() - 1);
                    default -> throw new ExcelError(Err.VALUE);
                };
            };
            case "HOUR", "MINUTE", "SECOND" -> c -> {
                double serial = numArg(args, 0, c);
                if (serial < 0) {
                    throw new ExcelError(Err.NUM);
                }
                double frac = serial - Math.floor(serial);
                double unit = name.equals("HOUR") ? 24 : name.equals("MINUTE") ? 1440 : 86400;
                long total = (long) Math.floor(frac * unit + 1e-9);
                return (double) (name.equals("HOUR") ? total : total % 60);
            };
            case "TIME" -> c -> {
                long total = (long) intArg(args, 0, c) * 3600L + (long) intArg(args, 1, c) * 60L + intArg(args, 2, c);
                if (total < 0) {
                    throw new ExcelError(Err.NUM);
                }
                return (total % 86400L) / 86400.0;
            };
            default -> throw new Unsupported();
        };
    }

    private static Node arg(List<Node> args, int i) {
        if (i >= args.size()) {
            throw new Unsupported();
        }
        return args.get(i);
    }

    private static double numArg(List<Node> args, int i, Context c) {
        return number(value(arg(args, i).eval(c), c));
    }

    private static int intArg(List<Node> args, int i, Context c) {
        return (int) numArg(args, i, c);
    }

    private static boolean boolArg(List<Node> args, int i, Context c) {
        return boolValue(value(arg(args, i).eval(c), c));
    }

    private static boolean boolValue(Object v) {
        if (v instanceof Boolean b) {
            return b;
        }
        if (v instanceof Double d) {
            return d != 0;
        }
        if (v == BLANK) {
            return false;
        }
        return logical((String) v);
    }

    private static double rounded(double v, int digits, RoundingMode mode) {
        if (digits > 300) {
            return v;
        }
        if (digits < -300) {
            digits = -300;
        }
        return BigDecimal.valueOf(v).setScale(digits, mode).doubleValue();
    }

    /** Numbers for the strict aggregations (SUM's rule): direct arguments coerced, referenced non-numbers ignored. */
    private static List<Double> strictNumbers(List<Node> args, Context c) {
        List<Double> out = new ArrayList<>();
        for (Node a : args) {
            Object raw = a.eval(c);
            if (raw instanceof Ref || raw instanceof Range) {
                for (Object v : flatten(raw, c)) {
                    if (v instanceof Double d) {
                        out.add(d);
                    }
                }
            } else {
                Object v = value(raw, c);
                if (v != BLANK) {
                    out.add(number(v));
                }
            }
        }
        return out;
    }

    private static long countNumbers(List<Node> args, Context c) {
        long n = 0;
        for (Node a : args) {
            Object raw = a.eval(c);
            if (raw instanceof Ref || raw instanceof Range) {
                for (Object v : flatten(raw, c)) {
                    if (v instanceof Double) {
                        n++;
                    }
                }
            } else {
                Object v = value(raw, c);
                if (v instanceof Double || v instanceof Boolean) {
                    n++;
                } else if (v instanceof String s && parseDecimal(s) != null) {
                    n++;
                }
            }
        }
        return n;
    }

    private static List<List<Object>> grid(Object v, Context c) {
        if (!(v instanceof Range r)) {
            return List.of(List.of(value(v, c)));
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
        List<List<Object>> out = new ArrayList<>();
        for (int row = r1; row <= r2; row++) {
            List<Object> line = new ArrayList<>();
            for (int col = c1; col <= c2; col++) {
                line.add(cell(row, col, c));
            }
            out.add(line);
        }
        return out;
    }

    private static List<Object> columnOf(List<List<Object>> g, int col) {
        List<Object> out = new ArrayList<>();
        for (List<Object> line : g) {
            out.add(line.get(col));
        }
        return out;
    }

    private static List<Object> vectorFromGrid(List<List<Object>> g) {
        if (g.size() == 1) {
            return new ArrayList<>(g.get(0));
        }
        if (g.get(0).size() == 1) {
            return columnOf(g, 0);
        }
        throw new ExcelError(Err.VALUE);
    }

    private static List<Object> vector(Object v, Context c) {
        return vectorFromGrid(grid(v, c));
    }

    private static int approxPos(List<Object> vec, Object key, boolean smallestAtLeast) {
        int pos = -1;
        for (int i = 0; i < vec.size(); i++) {
            if (smallestAtLeast ? compare(">=", vec.get(i), key) : compare("<=", vec.get(i), key)) {
                pos = i;
            }
        }
        return pos;
    }

    private static int exactPos(List<Object> vec, Object key, boolean fromEnd) {
        if (fromEnd) {
            for (int i = vec.size() - 1; i >= 0; i--) {
                if (matchesExact(key, vec.get(i))) {
                    return i;
                }
            }
        } else {
            for (int i = 0; i < vec.size(); i++) {
                if (matchesExact(key, vec.get(i))) {
                    return i;
                }
            }
        }
        return -1;
    }

    private static int exactOrNext(List<Object> vec, Object key, boolean fromEnd, boolean nextLarger) {
        int exact = exactPos(vec, key, fromEnd);
        if (exact >= 0) {
            return exact;
        }
        int best = -1;
        for (int i = 0; i < vec.size(); i++) {
            Object v = vec.get(i);
            boolean candidate = nextLarger ? compare(">", v, key) : compare("<", v, key);
            if (!candidate) {
                continue;
            }
            if (best < 0 || (nextLarger ? compare("<", v, vec.get(best)) : compare(">", v, vec.get(best)))) {
                best = i;
            }
        }
        return best;
    }

    private static boolean matchesExact(Object key, Object v) {
        if (key instanceof String ks && v instanceof String vs && hasWildcard(ks)) {
            return wildcardMatch(ks, vs);
        }
        return compare("=", key, v);
    }

    private static boolean hasWildcard(String s) {
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch == '~') {
                i++;
            } else if (ch == '*' || ch == '?') {
                return true;
            }
        }
        return false;
    }

    private static boolean wildcardMatch(String pattern, String text) {
        StringBuilder re = new StringBuilder();
        for (int i = 0; i < pattern.length(); i++) {
            char ch = pattern.charAt(i);
            if (ch == '*') {
                re.append(".*");
            } else if (ch == '?') {
                re.append('.');
            } else if (ch == '~' && i + 1 < pattern.length()) {
                re.append(Pattern.quote(String.valueOf(pattern.charAt(++i))));
            } else {
                re.append(Pattern.quote(String.valueOf(ch)));
            }
        }
        return Pattern.compile(re.toString(), Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE | Pattern.DOTALL)
                .matcher(text)
                .matches();
    }

    private static int searchWithin(String within, String find, int from) {
        if (from > within.length()) {
            return -1;
        }
        if (!hasWildcard(find)) {
            for (int i = from; i <= within.length() - find.length(); i++) {
                if (within.regionMatches(true, i, find, 0, find.length())) {
                    return i;
                }
            }
            return find.isEmpty() ? from : -1;
        }
        StringBuilder re = new StringBuilder();
        for (int i = 0; i < find.length(); i++) {
            char ch = find.charAt(i);
            if (ch == '*') {
                re.append(".*");
            } else if (ch == '?') {
                re.append('.');
            } else if (ch == '~' && i + 1 < find.length()) {
                re.append(Pattern.quote(String.valueOf(find.charAt(++i))));
            } else {
                re.append(Pattern.quote(String.valueOf(ch)));
            }
        }
        java.util.regex.Matcher m = Pattern.compile(re.toString(),
                Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE | Pattern.DOTALL)
                .matcher(within.substring(from));
        return m.find() ? from + m.start() : -1;
    }

    private static Double parseDecimal(String s) {
        String t = s.strip();
        if (!DECIMAL.matcher(t).matches()) {
            return null;
        }
        try {
            return Double.parseDouble(t);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** COUNTIF/SUMIF criteria, the common subset: an optional comparison, then a number, a boolean or text
     * (with {@code *}, {@code ?} and {@code ~} wildcards). Blank cells match only the empty criteria. */
    private static boolean matchesCriteria(Object cell, Object crit) {
        if (crit == BLANK) {
            return cell == BLANK || (cell instanceof String s && s.isEmpty());
        }
        if (crit instanceof Double || crit instanceof Boolean) {
            return cell != BLANK && compare("=", cell, crit);
        }
        String s = (String) crit;
        String op = "";
        int oplen = 0;
        if (s.startsWith(">=") || s.startsWith("<=") || s.startsWith("<>")) {
            op = s.substring(0, 2);
            oplen = 2;
        } else if (!s.isEmpty() && "<>=".indexOf(s.charAt(0)) >= 0) {
            op = s.substring(0, 1);
            oplen = 1;
        }
        String rest = s.substring(oplen);
        if (op.isEmpty()) {
            if (rest.isEmpty()) {
                return cell == BLANK || (cell instanceof String cs && cs.isEmpty());
            }
            if (cell instanceof String cs) {
                return wildcardMatch(rest, cs);
            }
            if (cell instanceof Double d) {
                Double parsed = parseDecimal(rest);
                return parsed != null && compare("=", d, parsed);
            }
            if (cell instanceof Boolean b) {
                if (rest.equalsIgnoreCase("TRUE")) {
                    return b;
                }
                if (rest.equalsIgnoreCase("FALSE")) {
                    return !b;
                }
            }
            return false;
        }
        if (rest.isEmpty()) {
            if (op.equals("=")) {
                return cell == BLANK || (cell instanceof String cs && cs.isEmpty());
            }
            if (op.equals("<>")) {
                return !(cell == BLANK || (cell instanceof String cs && cs.isEmpty()));
            }
            return false;
        }
        Object operand;
        Double parsed = parseDecimal(rest);
        if (parsed != null) {
            operand = parsed;
        } else if (rest.equalsIgnoreCase("TRUE")) {
            operand = Boolean.TRUE;
        } else if (rest.equalsIgnoreCase("FALSE")) {
            operand = Boolean.FALSE;
        } else {
            operand = rest;
        }
        if (cell == BLANK) {
            return false;
        }
        boolean sameKind = (cell instanceof Double && operand instanceof Double)
                || (cell instanceof String && operand instanceof String)
                || (cell instanceof Boolean && operand instanceof Boolean);
        if (!sameKind) {
            return op.equals("<>");
        }
        return compare(op, cell, operand);
    }

    private static final LocalDate EXCEL_EPOCH = LocalDate.of(1899, 12, 30);

    private static int[] serialYmd(double serial) {
        if (serial < 1 || serial > 2958465.999999) {
            throw new ExcelError(Err.NUM);
        }
        long day = (long) Math.floor(serial);
        if (day == 60) {
            return new int[] {1900, 2, 29};
        }
        LocalDate d = day < 60 ? LocalDate.of(1899, 12, 31).plusDays(day) : EXCEL_EPOCH.plusDays(day);
        return new int[] {d.getYear(), d.getMonthValue(), d.getDayOfMonth()};
    }

    private static LocalDateTime serialDateTime(double serial) {
        if (serial >= 0 && serial < 1) {
            long secs = Math.round(serial * 86400);
            if (secs >= 86400) {
                secs -= 86400;
            }
            return LocalDate.of(1899, 12, 31).atTime((int) (secs / 3600), (int) ((secs % 3600) / 60), (int) (secs % 60));
        }
        int[] ymd = serialYmd(serial);
        LocalDate date = ymd[0] == 1900 && ymd[1] == 2 && ymd[2] == 29
                ? LocalDate.of(1900, 2, 28)
                : LocalDate.of(ymd[0], ymd[1], ymd[2]);
        double frac = serial - Math.floor(serial);
        long secs = Math.round(frac * 86400);
        if (secs >= 86400) {
            date = date.plusDays(1);
            secs -= 86400;
        }
        return date.atTime((int) (secs / 3600), (int) ((secs % 3600) / 60), (int) (secs % 60));
    }

    private static String formatTextValue(double v, String fmt) {
        List<String> sections = formatSections(fmt);
        String sec;
        boolean autoSign = false;
        if (sections.size() == 1) {
            sec = sections.get(0);
            autoSign = v < 0;
        } else if (sections.size() == 2) {
            sec = v < 0 ? sections.get(1) : sections.get(0);
        } else {
            sec = v > 0 ? sections.get(0) : v < 0 ? sections.get(1) : sections.get(2);
        }
        if (sec.contains("[")) {
            throw new Unsupported();
        }
        if (isDateFormat(sec)) {
            if (v < 0) {
                throw new ExcelError(Err.NUM);
            }
            return formatDate(Math.abs(v), sec);
        }
        String rendered = formatNumericSection(Math.abs(v), sec);
        return autoSign && v != 0 ? "-" + rendered : rendered;
    }

    private static List<String> formatSections(String fmt) {
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < fmt.length(); i++) {
            char ch = fmt.charAt(i);
            if (ch == '"') {
                if (quoted && i + 1 < fmt.length() && fmt.charAt(i + 1) == '"') {
                    cur.append("\"\"");
                    i++;
                    continue;
                }
                quoted = !quoted;
                cur.append(ch);
            } else if (ch == ';' && !quoted) {
                out.add(cur.toString());
                cur.setLength(0);
            } else {
                cur.append(ch);
            }
        }
        out.add(cur.toString());
        return out;
    }

    private static String unquoted(String sec) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < sec.length(); i++) {
            char ch = sec.charAt(i);
            if (ch == '"') {
                i++;
                while (i < sec.length() && sec.charAt(i) != '"') {
                    i++;
                }
            } else if (ch == '\\') {
                i++;
            } else if (ch == '_') {
                i++;
            } else {
                b.append(ch);
            }
        }
        return b.toString();
    }

    private static boolean isDateFormat(String sec) {
        String plain = unquoted(sec);
        for (int i = 0; i < plain.length(); i++) {
            char ch = Character.toLowerCase(plain.charAt(i));
            if (ch == 'y' || ch == 'd' || ch == 'h' || ch == 's' || ch == 'm') {
                return true;
            }
        }
        return false;
    }

    private static String formatDate(double serial, String sec) {
        LocalDateTime dt = serialDateTime(serial);
        String plainUpper = unquoted(sec).toUpperCase(Locale.ROOT);
        boolean hasAmPm = plainUpper.contains("AM/PM") || plainUpper.contains("A/P");
        StringBuilder out = new StringBuilder();
        boolean lastHour = false;
        for (int i = 0; i < sec.length();) {
            char ch = sec.charAt(i);
            if (ch == '"') {
                i++;
                while (i < sec.length()) {
                    char k = sec.charAt(i++);
                    if (k == '"') {
                        if (i < sec.length() && sec.charAt(i) == '"') {
                            out.append('"');
                            i++;
                            continue;
                        }
                        break;
                    }
                    out.append(k);
                }
                continue;
            }
            if (ch == '\\' && i + 1 < sec.length()) {
                out.append(sec.charAt(i + 1));
                i += 2;
                continue;
            }
            if (ch == '_') {
                out.append(' ');
                i += 2;
                continue;
            }
            if (ch == '*') {
                throw new Unsupported();
            }
            if (sec.regionMatches(true, i, "AM/PM", 0, 5)) {
                out.append(dt.getHour() < 12 ? "AM" : "PM");
                i += 5;
                lastHour = false;
                continue;
            }
            if (sec.regionMatches(true, i, "A/P", 0, 3)) {
                out.append(dt.getHour() < 12 ? "A" : "P");
                i += 3;
                lastHour = false;
                continue;
            }
            if (Character.isLetter(ch)) {
                char kind = Character.toLowerCase(ch);
                int j = i;
                while (j < sec.length() && Character.toLowerCase(sec.charAt(j)) == kind) {
                    j++;
                }
                int run = j - i;
                switch (kind) {
                    case 'y' -> out.append(run >= 3 ? padLeft(dt.getYear(), 4)
                            : run == 2 ? padLeft(dt.getYear() % 100, 2) : String.valueOf(dt.getYear() % 100));
                    case 'm' -> {
                        boolean minutes = lastHour
                                || sec.regionMatches(true, j, ":s", 0, 2);
                        if (minutes) {
                            out.append(run >= 2 ? padLeft(dt.getMinute(), 2) : String.valueOf(dt.getMinute()));
                        } else if (run >= 4) {
                            out.append(Month.of(dt.getMonthValue())
                                    .getDisplayName(TextStyle.FULL, Locale.ENGLISH));
                        } else if (run == 3) {
                            out.append(Month.of(dt.getMonthValue())
                                    .getDisplayName(TextStyle.SHORT, Locale.ENGLISH));
                        } else {
                            out.append(run >= 2 ? padLeft(dt.getMonthValue(), 2)
                                    : String.valueOf(dt.getMonthValue()));
                        }
                    }
                    case 'd' -> {
                        if (run >= 4) {
                            out.append(dt.getDayOfWeek().getDisplayName(TextStyle.FULL, Locale.ENGLISH));
                        } else if (run == 3) {
                            out.append(dt.getDayOfWeek().getDisplayName(TextStyle.SHORT, Locale.ENGLISH));
                        } else {
                            out.append(run >= 2 ? padLeft(dt.getDayOfMonth(), 2)
                                    : String.valueOf(dt.getDayOfMonth()));
                        }
                    }
                    case 'h' -> {
                        int hour = hasAmPm ? (dt.getHour() + 11) % 12 + 1 : dt.getHour();
                        out.append(run >= 2 ? padLeft(hour, 2) : String.valueOf(hour));
                    }
                    case 's' -> out.append(run >= 2 ? padLeft(dt.getSecond(), 2) : String.valueOf(dt.getSecond()));
                    default -> out.append(sec, i, j);
                }
                lastHour = kind == 'h';
                i = j;
                continue;
            }
            out.append(ch);
            i++;
        }
        return out.toString();
    }

    private static String padLeft(int value, int width) {
        String s = String.valueOf(value);
        return s.length() >= width ? s : "0".repeat(width - s.length()) + s;
    }

    private record NumParts(String prefix, String core, String suffix) {}

    private static NumParts parseNumericSection(String sec) {
        StringBuilder prefix = new StringBuilder();
        StringBuilder core = new StringBuilder();
        StringBuilder suffix = new StringBuilder();
        int state = 0;
        for (int i = 0; i < sec.length();) {
            char ch = sec.charAt(i);
            StringBuilder target = state == 0 ? prefix : state == 1 ? core : suffix;
            if (ch == '"') {
                if (state == 1) {
                    throw new Unsupported();
                }
                target = state == 0 ? prefix : suffix;
                i++;
                while (i < sec.length()) {
                    char k = sec.charAt(i++);
                    if (k == '"') {
                        if (i < sec.length() && sec.charAt(i) == '"') {
                            target.append('"');
                            i++;
                            continue;
                        }
                        break;
                    }
                    target.append(k);
                }
                continue;
            }
            if (ch == '\\' && i + 1 < sec.length()) {
                state = appendLiteralTo(state, prefix, core, suffix, sec.charAt(i + 1), sec, i);
                i += 2;
                continue;
            }
            if (ch == '_') {
                state = appendLiteralTo(state, prefix, core, suffix, ' ', sec, i);
                i += 2;
                continue;
            }
            if (ch == '*' || ch == '?') {
                throw new Unsupported();
            }
            boolean coreChar = ch == '0' || ch == '#' || ch == ',' || ch == '.' || ch == '%'
                    || ((ch == 'E' || ch == 'e') && core.length() > 0)
                    || ((ch == '+' || ch == '-') && core.length() > 0
                            && (core.charAt(core.length() - 1) == 'E' || core.charAt(core.length() - 1) == 'e'));
            if (ch == '0' || ch == '#') {
                if (state == 2) {
                    throw new Unsupported();
                }
                state = 1;
                core.append(ch);
            } else if (state == 1 && coreChar) {
                core.append(ch);
            } else {
                if (state == 1) {
                    state = 2;
                }
                target = state == 0 ? prefix : suffix;
                target.append(ch);
            }
            i++;
        }
        return new NumParts(prefix.toString(), core.toString(), suffix.toString());
    }

    private static int appendLiteralTo(int state, StringBuilder prefix, StringBuilder core,
            StringBuilder suffix, char literal, String sec, int at) {
        if (state == 1) {
            throw new Unsupported();
        }
        (state == 0 ? prefix : suffix).append(literal);
        return state;
    }

    private static String formatNumericSection(double absValue, String sec) {
        NumParts parts = parseNumericSection(sec);
        String core = parts.core();
        if (core.isEmpty()) {
            return parts.prefix() + parts.suffix();
        }
        double v = absValue;
        long percents = core.chars().filter(ch -> ch == '%').count();
        if (percents > 0) {
            v *= Math.pow(100, percents);
            if (!Double.isFinite(v)) {
                throw new ExcelError(Err.NUM);
            }
            core = core.replace("%", "");
        }
        int eAt = -1;
        for (int i = 0; i < core.length(); i++) {
            if (core.charAt(i) == 'E' || core.charAt(i) == 'e') {
                eAt = i;
                break;
            }
        }
        if (eAt < 0) {
            return parts.prefix() + formatCoreUnsigned(v, core) + "%".repeat(Math.toIntExact(percents))
                    + parts.suffix();
        }
        String mantPat = core.substring(0, eAt);
        String expPat = core.substring(eAt + 1);
        char eChar = core.charAt(eAt);
        boolean expSign = expPat.startsWith("+");
        String expDigits = expPat.replace("+", "").replace("-", "");
        int expWidth = Math.max(1, (int) expDigits.chars().filter(ch -> ch == '0').count());
        int exp = v == 0 ? 0 : (int) Math.floor(Math.log10(v));
        double mant = v == 0 ? 0 : v / Math.pow(10, exp);
        String mantStr = formatCoreUnsigned(mant, mantPat);
        Double mantVal = parseDecimal(mantStr.replace(",", ""));
        if (mantVal != null && mantVal >= 10) {
            exp++;
            mantStr = formatCoreUnsigned(mant / 10, mantPat);
        }
        String expStr = (exp < 0 ? "-" : expSign ? "+" : "") + padLeft(Math.abs(exp), expWidth);
        return parts.prefix() + mantStr + eChar + expStr + "%".repeat(Math.toIntExact(percents)) + parts.suffix();
    }

    private static String formatCoreUnsigned(double v, String core) {
        String[] pieces = core.split("\\.", -1);
        if (pieces.length > 2) {
            throw new Unsupported();
        }
        String intPat = pieces[0];
        String fracPat = pieces.length > 1 ? pieces[1] : "";
        if (fracPat.contains(",")) {
            throw new Unsupported();
        }
        boolean grouping = intPat.contains(",");
        String plain = BigDecimal.valueOf(v).setScale(fracPat.length(), RoundingMode.HALF_UP).toPlainString();
        String intPart;
        String fracPart = "";
        int dot = plain.indexOf('.');
        if (dot >= 0) {
            intPart = plain.substring(0, dot);
            fracPart = plain.substring(dot + 1);
        } else {
            intPart = plain;
        }
        int minInt = (int) intPat.chars().filter(ch -> ch == '0').count();
        if (intPart.length() < minInt) {
            intPart = "0".repeat(minInt - intPart.length()) + intPart;
        }
        if (grouping) {
            StringBuilder grouped = new StringBuilder();
            for (int i = 0; i < intPart.length(); i++) {
                if (i > 0 && (intPart.length() - i) % 3 == 0) {
                    grouped.append(',');
                }
                grouped.append(intPart.charAt(i));
            }
            intPart = grouped.toString();
        }
        if (minInt == 0 && intPart.equals("0")) {
            intPart = "";
        }
        int mandatory = fracPat.lastIndexOf('0') + 1;
        while (fracPart.length() > mandatory && fracPart.endsWith("0")) {
            fracPart = fracPart.substring(0, fracPart.length() - 1);
        }
        return core.contains(".") ? intPart + "." + fracPart : intPart;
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
            throw new ExcelError(Err.NUM);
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
        throw new ExcelError(Err.VALUE);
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
            case ERROR -> throw new ExcelError(plain.toUpperCase(Locale.ROOT).contains("N/A") ? Err.NA : Err.VALUE);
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
            throw new ExcelError(Err.VALUE);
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

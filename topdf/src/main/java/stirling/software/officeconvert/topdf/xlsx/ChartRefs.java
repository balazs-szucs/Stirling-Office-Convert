package stirling.software.officeconvert.topdf.xlsx;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import stirling.software.officeconvert.topdf.RenderJob;
import stirling.software.officeconvert.topdf.docx.Charts;

// The stored cell values behind a chart's series references. Parts written by Excel carry cached values in the
// chart itself; generators such as openpyxl leave only the reference, so the values are read from the cells of
// the worksheets being converted (external workbooks are never followed).
final class ChartRefs {

    private static final int MAX_POINTS = 4096;

    private static final int MAX_CELLS = 100_000;

    private static final Pattern CELL = Pattern.compile("\\$?([A-Za-z]+)\\$?(\\d+)");

    private final RenderJob job;

    private final SharedStrings strings;

    private final Map<String, String> parts = new HashMap<>();

    private final Map<String, Map<Long, String>> sheets = new HashMap<>();

    private final Set<String> failed = new HashSet<>();

    private int cells;

    ChartRefs(Book book) {
        this.job = book.job();
        this.strings = book.workbook().strings;
        for (WorkbookModel.SheetRef r : book.workbook().sheets) {
            if (r.part() != null) {
                parts.putIfAbsent(r.name().toLowerCase(Locale.ROOT), r.part());
            }
        }
    }

    Charts.RefResolver forSheet(String host) {
        return new Resolver(this, host);
    }

    record Resolver(ChartRefs owner, String host) implements Charts.RefResolver {

        @Override
        public List<String> resolve(String formula) {
            return owner.resolve(formula, host);
        }
    }

    // The values of one range or cell of a chart reference such as 'Data'!$B$2:$B$5, in reading order
    List<String> resolve(String formula, String host) {
        if (formula == null) {
            return List.of();
        }
        String f = formula.strip();
        if (f.startsWith("=")) {
            f = f.substring(1).strip();
        }
        String sheet = host;
        String range = f;
        int bang = bang(f);
        if (bang >= 0) {
            String before = f.substring(0, bang).strip();
            // An external workbook and a reference spanning several sheets have no values here
            if (before.contains("[") || before.contains(":") || before.contains("]")) {
                return List.of();
            }
            sheet = name(before);
            range = f.substring(bang + 1);
        }
        if (sheet == null) {
            return List.of();
        }
        String part = parts.get(sheet.toLowerCase(Locale.ROOT));
        if (part == null) {
            return List.of();
        }
        int[] rangeOf = range(range);
        if (rangeOf == null) {
            return List.of();
        }
        Map<Long, String> values = sheet(part);
        if (values == null) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        for (int row = rangeOf[0]; row <= rangeOf[1]; row++) {
            for (int col = rangeOf[2]; col <= rangeOf[3]; col++) {
                if (out.size() >= MAX_POINTS) {
                    return out;
                }
                out.add(values.getOrDefault(key(row, col), ""));
            }
        }
        return out;
    }

    // The last '!' outside a quoted sheet name, or -1 when the reference carries no sheet
    private static int bang(String f) {
        int at = -1;
        boolean quoted = false;
        for (int i = 0; i < f.length(); i++) {
            char c = f.charAt(i);
            if (c == '\'') {
                if (quoted && i + 1 < f.length() && f.charAt(i + 1) == '\'') {
                    i++;
                } else {
                    quoted = !quoted;
                }
            } else if (c == '!' && !quoted) {
                at = i;
            }
        }
        return at;
    }

    private static String name(String before) {
        String s = before.strip();
        if (s.length() >= 2 && s.startsWith("'") && s.endsWith("'")) {
            s = s.substring(1, s.length() - 1).replace("''", "'");
        }
        return s.strip();
    }

    // First row, last row, first column and last column of a plain range, or null for anything else
    private static int[] range(String range) {
        String r = range.strip().replace("$", "");
        if (r.contains(",") || r.contains(" ") || r.contains("(") || r.isEmpty()) {
            return null;
        }
        String[] ends = r.split(":");
        if (ends.length < 1 || ends.length > 2) {
            return null;
        }
        int[] a = cell(ends[0]);
        int[] b = ends.length == 2 ? cell(ends[1]) : a;
        if (a == null || b == null) {
            return null;
        }
        return new int[] {Math.min(a[0], b[0]), Math.max(a[0], b[0]), Math.min(a[1], b[1]), Math.max(a[1], b[1])};
    }

    private static int[] cell(String s) {
        Matcher m = CELL.matcher(s.strip());
        if (!m.matches()) {
            return null;
        }
        int col = WorksheetReader.column(m.group(1), -1);
        int row;
        try {
            row = Integer.parseInt(m.group(2)) - 1;
        } catch (NumberFormatException e) {
            return null;
        }
        return col >= 0 && col < Columns.MAX && row >= 0 && row < Grid.MAX_ROWS ? new int[] {row, col} : null;
    }

    private Map<Long, String> sheet(String part) {
        Map<Long, String> done = sheets.get(part);
        if (done != null) {
            return done;
        }
        if (failed.contains(part)) {
            return null;
        }
        Map<Long, String> values = new HashMap<>();
        try {
            WorksheetReader reader = new WorksheetReader(() -> job.zip().open(part));
            reader.rows(row -> {
                for (RawRow.Cell c : row.cells()) {
                    if (cells >= MAX_CELLS) {
                        return;
                    }
                    String text = text(c);
                    if (!text.isEmpty()) {
                        values.put(key(row.index(), c.col()), text);
                        cells++;
                    }
                }
            }, job);
        } catch (InterruptedIOException e) {
            Thread.currentThread().interrupt();
            failed.add(part);
            return null;
        } catch (IOException | RuntimeException e) {
            failed.add(part);
            return null;
        }
        sheets.put(part, values);
        return values;
    }

    private String text(RawRow.Cell c) {
        if (c.inline() != null) {
            return c.inline().plain();
        }
        String v = c.value();
        if (v == null) {
            return "";
        }
        if ("s".equals(c.type())) {
            try {
                return strings.get(Integer.parseInt(v.strip())).plain();
            } catch (NumberFormatException e) {
                return "";
            }
        }
        if ("b".equals(c.type())) {
            String t = v.strip();
            return "1".equals(t) || "true".equalsIgnoreCase(t) ? "TRUE" : "FALSE";
        }
        return v;
    }

    private static long key(int row, int col) {
        return (long) row << 32 | col & 0xFFFF_FFFFL;
    }
}

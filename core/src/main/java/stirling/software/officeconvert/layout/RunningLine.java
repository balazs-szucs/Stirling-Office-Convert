package stirling.software.officeconvert.layout;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class RunningLine {

    private static final Pattern DIGITS = Pattern.compile("[0-9]+");

    public final String signature;
    public final boolean top;
    public final float baseline;
    final Map<Integer, Line> occurrences = new HashMap<>();
    int buried;
    public int[] pageOffsets = new int[0];
    public boolean[] totalPages = new boolean[0];

    RunningLine(String signature, boolean top, float baseline) {
        this.signature = signature;
        this.top = top;
        this.baseline = baseline;
    }

    public Line sample() {
        return occurrences.get(samplePage());
    }

    public int samplePage() {
        int bestPage = Integer.MAX_VALUE;
        int actual = 0;
        for (Integer k : occurrences.keySet()) {
            int p = k == 0 ? Integer.MAX_VALUE - 1 : k;
            if (p < bestPage) {
                bestPage = p;
                actual = k;
            }
        }
        return actual;
    }

    public boolean onPage(int page) {
        return occurrences.containsKey(page);
    }

    public Set<Integer> pages() {
        return occurrences.keySet();
    }

    void resolveNumbers(int pageCount) {
        int runs = countRuns(sample().text());
        pageOffsets = new int[runs];
        totalPages = new boolean[runs];
        boolean[] allTotal = new boolean[runs];
        int[] seen = new int[runs];
        for (int k = 0; k < runs; k++) {
            Integer offset = null;
            boolean consistent = true;
            boolean total = true;
            for (Map.Entry<Integer, Line> e : occurrences.entrySet()) {
                Integer v = runValue(e.getValue().text(), k);
                if (v == null) {
                    consistent = false;
                    total = false;
                    break;
                }
                seen[k]++;
                int off = v - e.getKey();
                if (offset == null) {
                    offset = off;
                } else if (offset != off) {
                    consistent = false;
                }
                if (v != pageCount) {
                    total = false;
                }
            }
            allTotal[k] = total;
            pageOffsets[k] = consistent && seen[k] >= 2 && offset != null && !letterBounded(sample().text(), k)
                    ? offset : Integer.MIN_VALUE;
        }
        for (int k = 0; k < runs; k++) {
            totalPages[k] = allTotal[k] && seen[k] >= 2 && k > 0
                    && pageOffsets[k - 1] != Integer.MIN_VALUE && !letterBounded(sample().text(), k);
        }
    }

    private static boolean letterBounded(String text, int k) {
        Matcher m = DIGITS.matcher(text);
        int i = 0;
        while (m.find()) {
            if (i++ == k) {
                boolean before = m.start() > 0 && Character.isLetter(text.charAt(m.start() - 1));
                boolean after = m.end() < text.length() && Character.isLetter(text.charAt(m.end()));
                return before || after;
            }
        }
        return false;
    }

    void resolveLonePage() {
        int runs = countRuns(sample().text());
        pageOffsets = new int[runs];
        totalPages = new boolean[runs];
        for (int k = 0; k < runs; k++) {
            pageOffsets[k] = k == 0 ? 1 : Integer.MIN_VALUE;
            totalPages[k] = k == 1;
        }
    }

    private static int countRuns(String text) {
        Matcher m = DIGITS.matcher(text);
        int n = 0;
        while (m.find()) {
            n++;
        }
        return n;
    }

    private static Integer runValue(String text, int k) {
        Matcher m = DIGITS.matcher(text);
        int i = 0;
        while (m.find()) {
            if (i++ == k) {
                try {
                    return Integer.parseInt(m.group());
                } catch (NumberFormatException e) {
                    return null;
                }
            }
        }
        return null;
    }
}

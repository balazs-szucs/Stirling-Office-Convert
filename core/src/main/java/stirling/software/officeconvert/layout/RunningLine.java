package stirling.software.officeconvert.layout;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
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
    public boolean[] sectionPages = new boolean[0];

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
        sectionPages = new boolean[runs];
        List<Integer> pages = new ArrayList<>(occurrences.keySet());
        Collections.sort(pages);
        for (int k = 0; k < runs; k++) {
            Integer offset = null;
            boolean consistent = true;
            boolean allTotal = true;
            int seen = 0;
            boolean missing = false;
            List<int[]> byPage = new ArrayList<>();
            for (Integer page : pages) {
                Integer v = runValue(occurrences.get(page).text(), k);
                if (v == null) {
                    consistent = false;
                    allTotal = false;
                    missing = true;
                    break;
                }
                seen++;
                byPage.add(new int[] {page, v});
                int off = v - page;
                if (offset == null) {
                    offset = off;
                } else if (offset != off) {
                    consistent = false;
                }
                if (v != pageCount) {
                    allTotal = false;
                }
            }
            pageOffsets[k] = consistent && seen >= 2 && offset != null ? offset : Integer.MIN_VALUE;
            totalPages[k] = allTotal && seen >= 2;
            // Only a count that changes block by block to each block's own length is a section count.
            // A number that merely stays constant (a chapter, year or short total) is not: constant
            // values cannot be told apart from a count repeated on every page.
            sectionPages[k] = !missing && !consistent && !allTotal && seen >= 2 && isSectionCounts(byPage);
        }
    }

    private static boolean isSectionCounts(List<int[]> byPage) {
        if (byPage.size() < 2) {
            return false;
        }
        int groups = 0;
        int start = 0;
        while (start < byPage.size()) {
            int end = start;
            while (end + 1 < byPage.size() && byPage.get(end + 1)[1] == byPage.get(start)[1]
                    && byPage.get(end + 1)[0] == byPage.get(end)[0] + 1) {
                end++;
            }
            if (byPage.get(start)[1] != byPage.get(end)[0] - byPage.get(start)[0] + 1) {
                return false;
            }
            groups++;
            start = end + 1;
        }
        return groups >= 2;
    }

    void resolveLonePage() {
        int runs = countRuns(sample().text());
        pageOffsets = new int[runs];
        totalPages = new boolean[runs];
        sectionPages = new boolean[runs];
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

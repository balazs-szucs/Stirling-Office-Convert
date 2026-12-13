package stirling.software.officeconvert.topdf.text;

import java.io.IOException;
import java.io.Reader;
import java.io.StringReader;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Sniffs the delimiter and quote character of a delimited-text sample.
 *
 * <p>The file extension supplies a hint (comma for {@code .csv}, tab for {@code .tsv}); the hint wins whenever
 * it parses the sample into a consistent table, so text fields that merely contain another candidate character
 * keep their usual reading. Only a candidate that parses more consistently than the hint, or that parses into
 * columns where the hint finds a single column, replaces it. A single-quote dialect is recognised only when
 * at least two fields are cleanly single-quoted and the double-quote reading finds fewer, so ordinary
 * apostrophes in names stay plain text.
 */
final class CsvDialect {

    record Dialect(char separator, char quote) {}

    private record Stats(int scored, int modalCols, int modalFreq, int quoted) {

        double ratio() {
            return scored == 0 ? 0 : (double) modalFreq / scored;
        }

        boolean strong() {
            return scored > 0 && modalCols >= 2 && modalFreq >= Math.min(scored, 2) && ratio() >= 0.5;
        }
    }

    private record Candidate(Dialect dialect, Stats stats) {}

    private static final char[] SEPARATORS = {',', ';', '\t', '|'};

    private static final int MAX_SAMPLE_CHARS = 1 << 16;

    private static final int MAX_SAMPLE_ROWS = 50;

    private CsvDialect() {}

    static Dialect sniff(Path source, TextEncoding encoding, char hint) throws IOException {
        StringBuilder sample = new StringBuilder(MAX_SAMPLE_CHARS);
        char[] buf = new char[1 << 13];
        try (Reader in = encoding.open(source)) {
            while (sample.length() < MAX_SAMPLE_CHARS) {
                int n = in.read(buf, 0, Math.min(buf.length, MAX_SAMPLE_CHARS - sample.length()));
                if (n <= 0) {
                    break;
                }
                sample.append(buf, 0, n);
            }
        }
        return sniff(sample.toString(), hint);
    }

    static Dialect sniff(String sample, char hint) {
        char fallback = contains(hint) ? hint : ',';
        List<Candidate> candidates = new ArrayList<>();
        for (char sep : SEPARATORS) {
            Candidate candidate = candidate(sample, sep);
            if (candidate.stats().strong()) {
                candidates.add(candidate);
            }
        }
        if (candidates.isEmpty()) {
            return new Dialect(fallback, '"');
        }
        candidates.sort((a, b) -> {
            int byRatio = Double.compare(b.stats().ratio(), a.stats().ratio());
            if (byRatio != 0) {
                return byRatio;
            }
            boolean aHint = a.dialect().separator() == fallback;
            boolean bHint = b.dialect().separator() == fallback;
            if (aHint != bHint) {
                return aHint ? -1 : 1;
            }
            int byQuoted = Integer.compare(b.stats().quoted(), a.stats().quoted());
            if (byQuoted != 0) {
                return byQuoted;
            }
            int byCols = Integer.compare(b.stats().modalCols(), a.stats().modalCols());
            if (byCols != 0) {
                return byCols;
            }
            int byFreq = Integer.compare(b.stats().modalFreq(), a.stats().modalFreq());
            if (byFreq != 0) {
                return byFreq;
            }
            return Character.compare(a.dialect().separator(), b.dialect().separator());
        });
        return candidates.get(0).dialect();
    }

    private static Candidate candidate(String sample, char sep) {
        Stats doubleQuoted = stats(sample, sep, '"');
        Stats singleQuoted = stats(sample, sep, '\'');
        boolean preferSingle = singleQuoted.strong() && singleQuoted.quoted() >= 2
                && singleQuoted.quoted() > doubleQuoted.quoted()
                && singleQuoted.ratio() >= doubleQuoted.ratio();
        return preferSingle ? new Candidate(new Dialect(sep, '\''), singleQuoted)
                : new Candidate(new Dialect(sep, '"'), doubleQuoted);
    }

    private static Stats stats(String sample, char sep, char quote) {
        CsvReader reader = new CsvReader(new StringReader(sample), sep, quote);
        List<String> row = new ArrayList<>();
        Map<Integer, Integer> freq = new HashMap<>();
        int scored = 0;
        try {
            while (reader.next(row)) {
                if (row.size() == 1 && row.get(0).isEmpty()) {
                    continue;
                }
                scored++;
                freq.merge(row.size(), 1, Integer::sum);
                if (scored >= MAX_SAMPLE_ROWS) {
                    break;
                }
            }
        } catch (IOException ignored) {
            // A StringReader cannot fail; the catch only satisfies the checked exception.
        }
        int modalCols = 0;
        int modalFreq = 0;
        for (Map.Entry<Integer, Integer> e : freq.entrySet()) {
            if (e.getValue() > modalFreq || (e.getValue() == modalFreq && e.getKey() > modalCols)) {
                modalFreq = e.getValue();
                modalCols = e.getKey();
            }
        }
        return new Stats(scored, modalCols, modalFreq, reader.quotedFields());
    }

    private static boolean contains(char sep) {
        for (char candidate : SEPARATORS) {
            if (candidate == sep) {
                return true;
            }
        }
        return false;
    }
}

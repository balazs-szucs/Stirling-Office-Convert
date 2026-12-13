package stirling.software.officeconvert.topdf.docx;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

// Liang patterns from the bundled Hyphen dictionaries (BSD-style licence beside them in hyph/)
final class Hyphenator {

    // One immutable instance per bundled dictionary, built at most once per language
    // per JVM and shared by every conversion. Safe for parallel conversions: the
    // pattern map is never mutated after construction and cached points arrays are
    // stored once and handed out as clones.
    private static final Map<String, Hyphenator> LOADED = new ConcurrentHashMap<>();

    private static final AtomicInteger LOADS = new AtomicInteger();

    private static final AtomicInteger COMPUTED = new AtomicInteger();

    // Cap on the per-word points cache so a long-lived JVM cannot grow it without bound;
    // past the cap points are computed uncached, with identical results.
    private static final int MAX_CACHED_WORDS = 8192;

    private final Map<String, byte[]> patterns;

    private final int left;

    private final int right;

    private final int longest;

    private final ConcurrentHashMap<String, int[]> pointsCache = new ConcurrentHashMap<>();

    private Hyphenator(String resource) {
        Map<String, byte[]> loaded = new HashMap<>();
        int lo = 2;
        int hi = 3;
        int max = 0;
        try (InputStream in = Hyphenator.class.getResourceAsStream("hyph/" + resource + ".dic")) {
            if (in == null) {
                throw new IOException("missing hyphenation patterns " + resource);
            }
            BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            r.readLine();
            for (String line = r.readLine(); line != null; line = r.readLine()) {
                line = line.strip();
                if (line.isEmpty() || line.startsWith("%")) {
                    continue;
                }
                if (line.startsWith("LEFTHYPHENMIN ")) {
                    lo = Integer.parseInt(line.substring(14).strip());
                } else if (line.startsWith("RIGHTHYPHENMIN ")) {
                    hi = Integer.parseInt(line.substring(15).strip());
                } else if (!Character.isUpperCase(line.charAt(0))) {
                    max = Math.max(max, add(loaded, line));
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        patterns = Map.copyOf(loaded);
        left = lo;
        right = hi;
        longest = max;
        LOADS.incrementAndGet();
    }

    private static int add(Map<String, byte[]> patterns, String pattern) {
        StringBuilder letters = new StringBuilder();
        byte[] values = new byte[pattern.length() + 1];
        for (int i = 0; i < pattern.length(); i++) {
            char c = pattern.charAt(i);
            if (c >= '0' && c <= '9') {
                values[letters.length()] = (byte) (c - '0');
            } else {
                letters.append(c);
            }
        }
        byte[] v = new byte[letters.length() + 1];
        System.arraycopy(values, 0, v, 0, v.length);
        patterns.put(letters.toString(), v);
        return letters.length();
    }

    static Hyphenator forLanguage(String lang) {
        String l = lang == null ? "en-us" : lang.toLowerCase(Locale.ROOT).replace('_', '-');
        if (!l.equals("en") && !l.startsWith("en-")) {
            return null;
        }
        boolean british = l.startsWith("en-gb") || l.startsWith("en-au") || l.startsWith("en-nz")
                || l.startsWith("en-ie") || l.startsWith("en-za") || l.startsWith("en-in");
        return LOADED.computeIfAbsent(british ? "en_GB" : "en_US", Hyphenator::new);
    }

    static int loadCount() {
        return LOADS.get();
    }

    static int pointsComputed() {
        return COMPUTED.get();
    }

    // Offsets inside the word where a hyphen may go, in ascending order
    int[] points(String word) {
        int n = word.length();
        if (n < left + right) {
            return new int[0];
        }
        String lower = word.toLowerCase(Locale.ROOT);
        if (lower.length() > 64 || pointsCache.size() >= MAX_CACHED_WORDS
                && !pointsCache.containsKey(lower)) {
            COMPUTED.incrementAndGet();
            return compute(lower);
        }
        int[] cached = pointsCache.computeIfAbsent(lower, k -> {
            COMPUTED.incrementAndGet();
            return compute(k);
        });
        return cached.clone();
    }

    private int[] compute(String lower) {
        int n = lower.length();
        String w = "." + lower + ".";
        byte[] best = new byte[w.length() + 1];
        for (int i = 0; i < w.length(); i++) {
            for (int j = i + 1; j <= Math.min(w.length(), i + longest); j++) {
                byte[] v = patterns.get(w.substring(i, j));
                if (v != null) {
                    for (int k = 0; k < v.length; k++) {
                        best[i + k] = (byte) Math.max(best[i + k], v[k]);
                    }
                }
            }
        }
        int count = 0;
        int[] out = new int[n];
        for (int p = left; p <= n - right; p++) {
            if ((best[p + 1] & 1) == 1) {
                out[count++] = p;
            }
        }
        int[] trimmed = new int[count];
        System.arraycopy(out, 0, trimmed, 0, count);
        return trimmed;
    }
}

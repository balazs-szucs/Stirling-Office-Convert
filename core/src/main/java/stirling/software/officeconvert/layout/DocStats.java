package stirling.software.officeconvert.layout;

import java.io.InterruptedIOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import stirling.software.officeconvert.extract.FontInfo;
import stirling.software.officeconvert.extract.PageData;
import stirling.software.officeconvert.extract.PdfOutline;
import stirling.software.officeconvert.model.Scripts;

public final class DocStats {

    public record Tier(float size, boolean bold, int lines, int firstPage, int lastPage, boolean label, boolean oneText) {

        // A document title starts on the first page and is either there alone or repeated word for word; chapter titles differ.
        public boolean openingOnly() {
            return firstPage == 0 && (lastPage == 0 || oneText);
        }
    }

    private static final java.util.regex.Pattern LABEL = java.util.regex.Pattern.compile(
            "(?i)(chapter|part|appendix|book|lecture|unit|kapitel|chapitre|cap[ií]tulo|capitolo|hoofdstuk|rozdzia[lł])\\s+([0-9]{1,3}|[ivxlc]{1,7}|[a-z])\\.?");

    private final Map<Float, Integer> sizeChars = new HashMap<>();
    private final Map<FontInfo, Integer> fontChars = new HashMap<>();
    private final Map<Float, Map<Float, Integer>> pitches = new HashMap<>();
    private final Map<String, Integer> tierLines = new HashMap<>();
    private final Map<String, Integer> tierFirstPage = new HashMap<>();
    private final Map<String, Integer> tierLastPage = new HashMap<>();
    private final Map<String, Integer> tierLabels = new HashMap<>();
    private final Map<String, Set<String>> tierTexts = new HashMap<>();
    private final Map<String, Integer> tierChars = new HashMap<>();
    private Map<String, Integer> outlineLevels = Map.of();
    private final PageFrames frames = new PageFrames();
    final HeaderFooter headerFooter = new HeaderFooter();
    private int totalChars;
    private int boldChars;

    private int wrappedLines;
    private int hyphenatedLines;

    public boolean autoHyphenated() {
        return hyphenatedLines >= 3 && hyphenatedLines > wrappedLines * 0.02f;
    }

    private final Set<String> compounds = new HashSet<>();
    private final Set<String> words = new HashSet<>();

    public boolean keepsHyphen(CharSequence before, String next) {
        int end = before.length() - 1;
        int start = end;
        while (start > 0 && wordChar(before.charAt(start - 1))) {
            start--;
        }
        String head = before.subSequence(start, end).toString();
        int stop = 0;
        while (stop < next.length() && wordChar(next.charAt(stop))) {
            stop++;
        }
        String tail = next.substring(0, stop);
        if (head.indexOf('-') >= 0 || tail.indexOf('-') > 0 && tail.indexOf('-') < tail.length() - 1) {
            return true;
        }
        String h = head.toLowerCase(Locale.ROOT);
        String t = tail.toLowerCase(Locale.ROOT);
        return compounds.contains(h + "-" + t) || h.length() >= PART && t.length() >= PART && words.contains(h)
                && words.contains(t) && !words.contains(h + t);
    }

    private void addWord(String text, boolean inside) {
        int a = 0;
        int b = text.length();
        while (a < b && !Character.isLetterOrDigit(text.charAt(a))) {
            a++;
        }
        while (b > a && !Character.isLetterOrDigit(text.charAt(b - 1))) {
            b--;
        }
        String w = text.substring(a, b).toLowerCase(Locale.ROOT);
        if (w.indexOf('-') > 0) {
            if (compounds.size() < MAX_WORDS) {
                compounds.add(w);
            }
        } else if (inside && !w.isEmpty() && words.size() < MAX_WORDS) {
            words.add(w);
        }
    }

    private static boolean wordChar(char c) {
        return Character.isLetterOrDigit(c) || c == '-';
    }

    private static final int MAX_WORDS = 200_000;

    private static final int PART = 4;

    public float bodySize = 11f;
    public FontInfo bodyFont = FontInfo.DEFAULT;
    public boolean bodyBold;
    public List<Tier> tiers = List.of();

    private final Map<String, int[]> fontUse = new HashMap<>();

    /** Seeds heading detection from the PDF outline; must be set before the pages are sampled. */
    public void outline(List<PdfOutline.Entry> entries) {
        if (entries == null || entries.isEmpty()) {
            outlineLevels = Map.of();
            headerFooter.outlined(List.of());
            return;
        }
        Map<String, Integer> byKey = new HashMap<>();
        for (PdfOutline.Entry entry : entries) {
            for (String key : PdfOutline.keys(entry)) {
                byKey.merge(key, entry.level(), Math::min);
            }
        }
        outlineLevels = byKey;
        headerFooter.outlined(entries);
    }

    /** The outline level (1-6) of an entry whose title matches this text on this page, or 0. */
    public int outlineLevel(int page, CharSequence text) {
        if (page < 0 || outlineLevels.isEmpty() || text == null) {
            return 0;
        }
        for (String key : PdfOutline.queryKeys(page, text)) {
            Integer level = outlineLevels.get(key);
            if (level != null) {
                return level;
            }
        }
        return 0;
    }

    public boolean usedOnlyAlone(FontInfo font) {
        int[] u = fontUse.get(font.postScriptName());
        return u == null || u[1] >= 0.9f * u[0];
    }

    public final Scripts.Profile scripts = new Scripts.Profile();

    public void add(PageData page, List<Line> segments) throws InterruptedIOException {
        try {
            headerFooter.addPage(page, segments);
        } catch (Polls.Stopped s) {
            throw s.stop();
        }
        for (Line l : segments) {
            for (int wi = 0; wi < l.words.size(); wi++) {
                Word w = l.words.get(wi);
                scripts.add(w.text);
                addWord(w.text, wi > 0 && wi + 1 < l.words.size());
                for (stirling.software.officeconvert.extract.Glyph g : w.glyphs) {
                    int[] u = fontUse.computeIfAbsent(g.font.postScriptName(), k -> new int[2]);
                    u[0]++;
                    if (w.text.length() <= 2) {
                        u[1]++;
                    }
                }
            }
        }
        for (Line l : segments) {
            sizeChars.merge(l.size, l.chars, Integer::sum);
            fontChars.merge(l.font, l.chars, Integer::sum);
            totalChars += l.chars;
            if (l.bold) {
                boldChars += l.chars;
            }
            String key = tierKey(l.size, l.bold);
            tierLines.merge(key, 1, Integer::sum);
            tierChars.merge(key, l.chars, Integer::sum);
            tierFirstPage.merge(key, page.index(), Math::min);
            tierLastPage.merge(key, page.index(), Math::max);
            Set<String> texts = tierTexts.computeIfAbsent(key, k -> new HashSet<>());
            if (texts.size() < 2) {
                texts.add(l.text().strip());
            }
            if (LABEL.matcher(l.text().strip()).matches()) {
                tierLabels.merge(key, 1, Integer::sum);
            }
        }
        float minX = Float.MAX_VALUE;
        float maxRight = -Float.MAX_VALUE;
        for (Line l : segments) {
            minX = Math.min(minX, l.x);
            maxRight = Math.max(maxRight, l.right);
        }
        float wrapZone = 0.12f * (maxRight - minX);
        List<Line> sorted = new ArrayList<>(segments);
        sorted.sort(Comparator.comparingDouble((Line l) -> Math.round(l.x)).thenComparingDouble(l -> l.baseline));
        for (int i = 1; i < sorted.size(); i++) {
            Line a = sorted.get(i - 1);
            Line b = sorted.get(i);
            if (Math.abs(a.x - b.x) > 2f || Math.abs(a.size - b.size) > 0.3f
                    || a.right < maxRight - wrapZone || a.words.size() < 4 && !LineTraits.unspaced(a)) {
                continue;
            }
            float pitch = b.baseline - a.baseline;
            if (pitch > a.size * 0.8f && pitch < a.size * (tall(a) ? TALL_PITCH : 2.6f)) {
                pitches.computeIfAbsent(a.size, k -> new HashMap<>())
                        .merge(Math.round(pitch * 4f) / 4f, 1, Integer::sum);
                wrappedLines++;
                String last = a.words.getLast().text;
                String next = b.words.getFirst().text;
                if (last.length() > 2 && last.endsWith("-") && Character.isLetter(last.charAt(last.length() - 2))
                        && Character.isLowerCase(next.charAt(0))) {
                    hyphenatedLines++;
                }
            }
        }
        frames.add(page, segments);
    }

    private static final float TALL_PITCH = 3.6f;

    private static boolean tall(Line l) {
        for (Word w : l.words) {
            int cp = w.text.isEmpty() ? 0 : w.text.codePointAt(0);
            Character.UnicodeScript s = Character.UnicodeScript.of(cp);
            if (s == Character.UnicodeScript.TIBETAN || s == Character.UnicodeScript.MYANMAR) {
                return true;
            }
        }
        return false;
    }

    public PageFrame frame(float width, float height) {
        return frames.frame(width, height);
    }

    private static String tierKey(float size, boolean bold) {
        return size + (bold ? "b" : "r");
    }

    public void finish(int pageCount) {
        if (!sizeChars.isEmpty()) {
            bodySize = Line.mode(sizeChars, 11f);
        }
        if (!fontChars.isEmpty()) {
            Map<FontInfo, Integer> bodyFonts = new HashMap<>();
            fontChars.forEach(bodyFonts::put);
            bodyFont = Line.mode(bodyFonts, FontInfo.DEFAULT);
        }
        bodyBold = totalChars > 0 && boldChars * 2 > totalChars;
        headerFooter.finish(pageCount);
        frames.compute(headerFooter, size -> lineHeightFor((float) size));

        List<Tier> candidates = new ArrayList<>();
        for (Map.Entry<String, Integer> e : tierLines.entrySet()) {
            String key = e.getKey();
            boolean bold = key.endsWith("b");
            float size = Float.parseFloat(key.substring(0, key.length() - 1));
            int chars = tierChars.get(key);
            boolean bigger = size >= bodySize * 1.12f;
            boolean boldBody = bold && !bodyBold && size > bodySize - 0.6f;
            if ((bigger || boldBody) && chars < totalChars * 0.25f) {
                candidates.add(new Tier(size, bold, e.getValue(), tierFirstPage.get(key), tierLastPage.get(key),
                        tierLabels.getOrDefault(key, 0).equals(e.getValue()), tierTexts.get(key).size() == 1));
            }
        }
        candidates.sort(
                Comparator.comparingDouble((Tier t) -> -t.size()).thenComparing(t -> !t.bold()));
        List<Tier> kept = new ArrayList<>();
        int headings = 0;
        for (Tier t : candidates) {
            if (t.label()) {
                kept.add(t);
            } else if (headings < 6) {
                kept.add(t);
                headings++;
            }
        }
        tiers = kept;
    }

    public Tier tierFor(float size, boolean bold) {
        for (Tier t : tiers) {
            if (Math.abs(t.size() - size) < 0.3f && t.bold() == bold) {
                return t;
            }
        }
        return null;
    }

    public int headingLevel(float size, boolean bold) {
        for (int i = 0; i < tiers.size(); i++) {
            Tier t = tiers.get(i);
            if (Math.abs(t.size() - size) < 0.3f && t.bold() == bold) {
                return levelOf(i);
            }
        }
        if (size >= bodySize * 1.12f) {
            int level = 1;
            for (Tier t : tiers) {
                if (t.size() > size + 0.3f) {
                    level++;
                }
            }
            return Math.min(level, 6);
        }
        return 0;
    }

    // Levels count only real heading tiers; a "Chapter 3" label tier shares the level of the chapter title tier.
    private int levelOf(int index) {
        int level = 0;
        for (int i = 0; i <= index; i++) {
            if (!tiers.get(i).label() || i == index && level == 0) {
                level++;
            }
        }
        return Math.max(1, level);
    }

    public static final float WORD_BASELINE = 0.8f;

    public float lineHeightFor(float size) {
        return Math.clamp(pitchFor(size), size * 0.95f, size * 1.25f);
    }

    public float pitchFor(float size) {
        Map<Float, Integer> p = pitches.get(size);
        if (p != null && sampleCount(p) >= 2) {
            return Line.mode(p, size * 1.2f);
        }
        Map<Float, Integer> body = pitches.get(bodySize);
        if (body != null && sampleCount(body) >= 3) {
            float ratio = Line.mode(body, bodySize * 1.2f) / bodySize;
            return size * Math.min(ratio, 1.5f);
        }
        return size * 1.2f;
    }

    private static int sampleCount(Map<Float, Integer> p) {
        int n = 0;
        for (int v : p.values()) {
            n += v;
        }
        return n;
    }

    public HeaderFooter headerFooterInfo() {
        return headerFooter;
    }

    public TreeMap<Float, Integer> sizes() {
        return new TreeMap<>(sizeChars);
    }
}

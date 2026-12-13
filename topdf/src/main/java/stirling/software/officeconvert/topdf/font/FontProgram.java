package stirling.software.officeconvert.topdf.font;

import java.awt.Font;
import java.awt.FontFormatException;
import java.awt.Shape;
import java.awt.font.FontRenderContext;
import java.awt.geom.Rectangle2D;
import java.io.ByteArrayInputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.lang.ref.SoftReference;
import java.nio.file.Files;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReferenceArray;

import org.apache.fontbox.ttf.CmapLookup;
import org.apache.fontbox.ttf.CmapSubtable;
import org.apache.fontbox.ttf.GlyphData;
import org.apache.fontbox.ttf.GlyphSubstitutionTable;
import org.apache.fontbox.ttf.GlyphTable;
import org.apache.fontbox.ttf.HeaderTable;
import org.apache.fontbox.ttf.HorizontalHeaderTable;
import org.apache.fontbox.ttf.HorizontalMetricsTable;
import org.apache.fontbox.ttf.KerningSubtable;
import org.apache.fontbox.ttf.KerningTable;
import org.apache.fontbox.ttf.OS2WindowsMetricsTable;
import org.apache.fontbox.ttf.OTFParser;
import org.apache.fontbox.ttf.PostScriptTable;
import org.apache.fontbox.ttf.TTFParser;
import org.apache.fontbox.ttf.TTFTable;
import org.apache.fontbox.ttf.TrueTypeCollection;
import org.apache.fontbox.ttf.TrueTypeFont;
import org.apache.fontbox.ttf.model.GsubData;
import org.apache.fontbox.ttf.model.ScriptFeature;
import org.apache.pdfbox.io.RandomAccessReadBuffer;
import org.apache.pdfbox.io.RandomAccessReadBufferedFile;

final class FontProgram {

    private static final int DIRECT = 0x250;

    private static final int PUNCTUATION = 0x2000;

    private static final int PUNCTUATION_END = 0x20D0;

    private static final int PAGE_BITS = 8;

    private static final int PAGES = 0x10000 >> PAGE_BITS;

    private final FontEntry entry;

    private final FontMetrics metrics;

    private final int[] codePoints;

    private final int[] glyphs;

    private final int[] advances;

    private final int[] direct;

    private final int[] punctuation;

    private final AtomicReferenceArray<char[]> pages = new AtomicReferenceArray<>(PAGES);

    private final boolean symbol;

    private final KerningSubtable kerning;

    private final boolean notdefInk;

    private final GposKerning gpos;

    private volatile int[] reverse;

    private volatile Object awt;

    private final Map<Integer, float[]> inks = new ConcurrentHashMap<>();

    private final AtomicReferenceArray<int[]> hinted = new AtomicReferenceArray<>(401);

    private final AtomicInteger hintedSizes = new AtomicInteger();

    private final Map<Integer, Font> pixelFonts = new ConcurrentHashMap<>();

    static final long MAX_WHOLE_BYTES = 64L << 20;

    private static final long GPOS_BYTES = 8L << 20;

    // Office kerns with kern tables only; these metric clones carry their original's kern table as GPOS pairs
    private static final Set<String> GPOS_CLONES = Set.of("Carlito", "Caladea");

    private FontProgram(FontEntry entry, TrueTypeFont ttf) throws IOException {
        this.entry = entry;
        HeaderTable head = ttf.getHeader();
        HorizontalHeaderTable hhea = ttf.getHorizontalHeader();
        OS2WindowsMetricsTable os2 = ttf.getOS2Windows();
        PostScriptTable post = ttf.getPostScript();
        int upm = head.getUnitsPerEm();
        if (upm < 16 || upm > 16384) {
            upm = 1000;
        }
        int numGlyphs = Math.max(1, ttf.getNumberOfGlyphs());
        HorizontalMetricsTable hmtx = ttf.getHorizontalMetrics();
        advances = new int[numGlyphs];
        for (int g = 0; g < numGlyphs; g++) {
            advances[g] = Math.max(0, hmtx.getAdvanceWidth(g));
        }
        CmapLookup cmap = ttf.getUnicodeCmapLookup(false);
        if (cmap == null) {
            throw new IOException("no character map");
        }
        symbol = cmap instanceof CmapSubtable s && s.getPlatformId() == 3 && s.getPlatformEncodingId() == 0;
        long[] pairs = new long[Math.min(numGlyphs * 2, 1 << 20)];
        int n = 0;
        for (int g = 1; g < numGlyphs; g++) {
            List<Integer> codes = cmap.getCharCodes(g);
            if (codes == null) {
                continue;
            }
            for (int cp : codes) {
                if (cp < 0 || cp > Character.MAX_CODE_POINT) {
                    continue;
                }
                if (n == pairs.length) {
                    pairs = Arrays.copyOf(pairs, pairs.length * 2);
                }
                pairs[n++] = (long) cp << 32 | g;
            }
        }
        Arrays.sort(pairs, 0, n);
        int[] cps = new int[n];
        int[] gids = new int[n];
        int m = 0;
        for (int i = 0; i < n; i++) {
            int cp = (int) (pairs[i] >>> 32);
            if (m > 0 && cps[m - 1] == cp) {
                continue;
            }
            cps[m] = cp;
            gids[m] = cmap.getGlyphId(cp);
            if (gids[m] > 0 && gids[m] < numGlyphs) {
                m++;
            }
        }
        codePoints = Arrays.copyOf(cps, m);
        glyphs = Arrays.copyOf(gids, m);
        direct = new int[DIRECT];
        for (int cp = 0; cp < DIRECT; cp++) {
            direct[cp] = search(cp);
        }
        punctuation = new int[PUNCTUATION_END - PUNCTUATION];
        for (int cp = PUNCTUATION; cp < PUNCTUATION_END; cp++) {
            punctuation[cp - PUNCTUATION] = search(cp);
        }
        kerning = kerning(ttf);
        notdefInk = notdefInk(ttf);
        gpos = kerning == null && GPOS_CLONES.contains(entry.family()) ? gpos(ttf) : null;
        int typoAsc = os2 == null ? hhea.getAscender() : os2.getTypoAscender();
        int typoDesc = os2 == null ? hhea.getDescender() : os2.getTypoDescender();
        int typoGap = os2 == null ? hhea.getLineGap() : os2.getTypoLineGap();
        int winAsc = os2 == null ? hhea.getAscender() : os2.getWinAscent();
        int winDesc = os2 == null ? -hhea.getDescender() : os2.getWinDescent();
        boolean useTypo = os2 != null && (os2.getFsSelection() & 0x80) != 0;
        int capHeight = os2 != null && os2.getVersion() >= 2 ? os2.getCapHeight() : 0;
        int xHeight = os2 != null && os2.getVersion() >= 2 ? os2.getHeight() : 0;
        if (capHeight <= 0) {
            capHeight = Math.round(0.7f * upm);
        }
        if (xHeight <= 0) {
            xHeight = Math.round(0.5f * upm);
        }
        int ulPos = post == null ? 0 : post.getUnderlinePosition();
        int ulThick = post == null ? 0 : post.getUnderlineThickness();
        if (ulThick <= 0) {
            ulThick = Math.max(1, upm / 20);
            ulPos = -upm / 10;
        }
        int stPos = os2 == null ? 0 : os2.getStrikeoutPosition();
        int stSize = os2 == null ? 0 : os2.getStrikeoutSize();
        if (stSize <= 0) {
            stSize = ulThick;
            stPos = Math.round(xHeight / 2f + stSize / 2f);
        }
        metrics = new FontMetrics(upm, hhea.getAscender(), hhea.getDescender(), hhea.getLineGap(), typoAsc, typoDesc,
                typoGap, useTypo, winAsc, winDesc, capHeight, xHeight, ulPos, ulThick, stPos, stSize,
                post == null ? 0 : post.getItalicAngle(), post != null && post.getIsFixedPitch() != 0, head.getXMin(),
                head.getYMin(), head.getXMax(), head.getYMax());
    }

    static FontProgram load(FontEntry entry) throws IOException {
        try (Opened opened = open(entry)) {
            return new FontProgram(entry, opened.font());
        }
    }

    record Opened(TrueTypeFont font, Closeable owner, String pooled, long bytes) implements Closeable {
        @Override
        public void close() throws IOException {
            if (pooled == null || !idle(this)) {
                owner.close();
            }
        }
    }

    // Parsed system fonts are lent to one conversion at a time and kept for the next, instead of parsed again
    static final int POOL_FONTS = 64;

    static final long POOL_BYTES = 64L << 20;

    static final long POOL_FILE_BYTES = 32L << 20;

    private record Idle(SoftReference<Opened> font, long bytes) {}

    private static final Map<String, Idle> IDLE = new LinkedHashMap<>(64, 0.75f, true);

    private static long idleBytes;

    private static boolean idle(Opened o) {
        List<Opened> evicted = new ArrayList<>();
        synchronized (IDLE) {
            Idle there = IDLE.get(o.pooled());
            if (there != null && there.font().get() != null) {
                return false;
            }
            if (there != null) {
                idleBytes -= there.bytes();
            }
            IDLE.put(o.pooled(), new Idle(new SoftReference<>(o), o.bytes()));
            idleBytes += o.bytes();
            Iterator<Idle> it = IDLE.values().iterator();
            while ((IDLE.size() > POOL_FONTS || idleBytes > POOL_BYTES) && it.hasNext()) {
                Idle old = it.next();
                it.remove();
                idleBytes -= old.bytes();
                Opened font = old.font().get();
                if (font != null && font != o) {
                    evicted.add(font);
                }
            }
            if (!IDLE.containsKey(o.pooled())) {
                return false;
            }
        }
        for (Opened old : evicted) {
            try {
                old.owner().close();
            } catch (IOException ignored) {
                // in-memory fonts hold nothing that needs closing
            }
        }
        return true;
    }

    private static Opened take(String key) {
        synchronized (IDLE) {
            Idle idle = IDLE.remove(key);
            if (idle == null) {
                return null;
            }
            idleBytes -= idle.bytes();
            return idle.font().get();
        }
    }

    private static String poolKey(FontEntry entry) {
        if (entry.data() != null && FontLibrary.bundled(entry)) {
            return "bundled:" + entry.postScriptName() + "#" + entry.index();
        }
        if (entry.data() != null || entry.file() == null) {
            return null;
        }
        try {
            BasicFileAttributes file = Files.readAttributes(entry.file(), BasicFileAttributes.class);
            return entry.file().toAbsolutePath() + "#" + entry.index() + "#" + file.size() + "#"
                    + file.lastModifiedTime().to(TimeUnit.NANOSECONDS) + "#" + file.fileKey();
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    private static byte[] poolable(FontEntry entry) {
        if (entry.file() == null) {
            return entry.data();
        }
        try {
            return Files.size(entry.file()) > POOL_FILE_BYTES ? null : Files.readAllBytes(entry.file());
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    static Opened open(FontEntry entry) throws IOException {
        String key = poolKey(entry);
        Opened reused = key == null ? null : take(key);
        if (reused != null) {
            return reused;
        }
        byte[] bytes = entry.postScript() ? FontScanner.metricsOnly(entry) : key == null ? null : poolable(entry);
        byte[] data = bytes != null ? bytes : entry.data();
        TrueTypeFont ttf;
        Closeable owner;
        if (entry.postScript()) {
            ttf = new OTFParser().parse(new RandomAccessReadBuffer(bytes));
            owner = ttf;
        } else if (entry.index() < 0) {
            ttf = data != null ? new TTFParser().parse(new RandomAccessReadBuffer(data))
                    : new TTFParser().parse(new RandomAccessReadBufferedFile(entry.file().toFile()));
            owner = ttf;
        } else {
            TrueTypeCollection ttc = data != null ? new TrueTypeCollection(new ByteArrayInputStream(data))
                    : new TrueTypeCollection(entry.file().toFile());
            try {
                ttf = entry.postScriptName() == null ? null : ttc.getFontByName(entry.postScriptName());
                if (ttf == null) {
                    TrueTypeFont[] found = new TrueTypeFont[1];
                    int[] at = {0};
                    ttc.processAllFonts(f -> {
                        if (at[0]++ == entry.index()) {
                            found[0] = f;
                        }
                    });
                    ttf = found[0];
                }
                if (ttf == null) {
                    throw new IOException("face " + entry.index() + " is missing from the collection");
                }
            } catch (IOException | RuntimeException e) {
                ttc.close();
                throw e;
            }
            owner = ttc;
        }
        ttf.setEnableGsub(false);
        return bytes == null || key == null ? new Opened(ttf, owner, null, 0)
                : new Opened(ttf, owner, key, bytes.length);
    }

    FontEntry entry() {
        return entry;
    }

    // Some fonts (Liberation Serif) leave .notdef empty, so a missing character would not show at all
    boolean notdefInk() {
        return notdefInk;
    }

    private static boolean notdefInk(TrueTypeFont ttf) {
        try {
            GlyphTable glyf = ttf.getGlyph();
            GlyphData notdef = glyf == null ? null : glyf.getGlyph(0);
            return notdef == null || notdef.getDescription().getContourCount() != 0;
        } catch (IOException | RuntimeException e) {
            return true;
        }
    }

    FontMetrics metrics() {
        return metrics;
    }

    boolean symbol() {
        return symbol;
    }

    int glyph(int codePoint) {
        int g = lookup(codePoint);
        if (g == 0 && symbol && codePoint >= 0x20 && codePoint <= 0xFF) {
            g = search(0xF000 + codePoint);
        }
        return g;
    }

    private int lookup(int codePoint) {
        if (codePoint >= 0 && codePoint < DIRECT) {
            return direct[codePoint];
        }
        if (codePoint >= PUNCTUATION && codePoint < PUNCTUATION_END) {
            return punctuation[codePoint - PUNCTUATION];
        }
        if (codePoint >= 0 && codePoint < 0x10000) {
            return page(codePoint >> PAGE_BITS)[codePoint & ((1 << PAGE_BITS) - 1)];
        }
        return search(codePoint);
    }

    private char[] page(int index) {
        char[] page = pages.getAcquire(index);
        if (page == null) {
            page = new char[1 << PAGE_BITS];
            int first = index << PAGE_BITS;
            int i = Arrays.binarySearch(codePoints, first);
            for (i = i < 0 ? -i - 1 : i; i < codePoints.length && codePoints[i] < first + page.length; i++) {
                page[codePoints[i] - first] = (char) glyphs[i];
            }
            pages.setRelease(index, page);
        }
        return page;
    }

    int encode(int codePoint) {
        if (lookup(codePoint) > 0) {
            return codePoint;
        }
        return symbol && codePoint >= 0x20 && codePoint <= 0xFF ? 0xF000 + codePoint : codePoint;
    }

    int glyphCount() {
        return advances.length;
    }

    int codePointOf(int glyph) {
        int[] r = reverse;
        if (r == null) {
            r = new int[advances.length];
            for (int i = codePoints.length - 1; i >= 0; i--) {
                int g = glyphs[i];
                if (g < r.length && (r[g] == 0 || !compatibility(codePoints[i]) || compatibility(r[g]))) {
                    r[g] = codePoints[i];
                }
            }
            reverse = r;
        }
        return glyph > 0 && glyph < r.length ? r[glyph] : 0;
    }

    private static boolean compatibility(int cp) {
        return cp >= 0x2E80 && cp <= 0x2FDF || cp >= 0xF900 && cp <= 0xFAFF || cp >= 0x2F800 && cp <= 0x2FA1F;
    }

    Font awtFont() {
        Object known = awt;
        if (known == null) {
            Object made;
            try {
                Font f = createAwtFont();
                made = f == null ? Boolean.FALSE : f.deriveFont((float) metrics.unitsPerEm());
            } catch (IOException | FontFormatException | RuntimeException | LinkageError | InternalError e) {
                made = Boolean.FALSE;
            }
            awt = made;
            known = made;
        }
        return known instanceof Font f ? f : null;
    }

    private Font createAwtFont() throws IOException, FontFormatException {
        if (symbol) {
            return null;
        }
        if (entry.file() != null && entry.index() < 0) {
            if (java.io.File.separatorChar != '\\') {
                return Font.createFont(Font.TRUETYPE_FONT, entry.file().toFile());
            }
            try (InputStream in = Files.newInputStream(entry.file())) {
                return Font.createFont(Font.TRUETYPE_FONT, in);
            }
        }
        if (entry.file() != null) {
            Font[] faces;
            if (java.io.File.separatorChar != '\\') {
                faces = Font.createFonts(entry.file().toFile());
            } else {
                try (InputStream in = Files.newInputStream(entry.file())) {
                    faces = Font.createFonts(in);
                }
            }
            for (Font f : faces) {
                if (entry.postScriptName() != null && entry.postScriptName().equals(f.getPSName())) {
                    return f;
                }
            }
            return entry.index() < faces.length ? faces[entry.index()] : null;
        }
        if (FontLibrary.bundled(entry)) {
            try (InputStream in = new ByteArrayInputStream(entry.data())) {
                return Font.createFont(Font.TRUETYPE_FONT, in);
            }
        }
        return null;
    }

    Shape glyphOutline(int glyph) {
        Font f = glyph > 0 && glyph < advances.length ? awtFont() : null;
        if (f == null) {
            return null;
        }
        try {
            return f.createGlyphVector(new FontRenderContext(null, false, true), new int[] {glyph}).getGlyphOutline(0);
        } catch (RuntimeException | InternalError e) {
            return null;
        }
    }

    float[] inkBounds(int glyph) {
        float[] box = glyphBox(glyph);
        return box == null ? null : new float[] {box[0], box[2]};
    }

    // The outline's box {x0, y0, x1, y1} in font units with y up, or null for an empty glyph
    float[] glyphBox(int glyph) {
        if (glyph <= 0 || glyph >= advances.length) {
            return null;
        }
        float[] known = inks.get(glyph);
        if (known != null) {
            return known.length == 0 ? null : known;
        }
        float[] made = new float[0];
        Font f = awtFont();
        if (f != null) {
            try {
                Rectangle2D r = f.createGlyphVector(new FontRenderContext(null, false, true), new int[] {glyph})
                        .getGlyphOutline(0).getBounds2D();
                if (r.getWidth() > 0) {
                    made = new float[] {(float) r.getMinX(), (float) -r.getMaxY(), (float) r.getMaxX(),
                            (float) -r.getMinY()};
                }
            } catch (RuntimeException | InternalError e) {
                made = new float[0];
            }
        }
        if (inks.size() < 65_536) {
            inks.put(glyph, made);
        }
        return made.length == 0 ? null : made;
    }

    int hintedAdvance(int glyph, int ppem) {
        if (glyph < 0 || glyph >= advances.length || ppem < 1 || ppem > 400) {
            return -1;
        }
        int[] row = hinted.get(ppem);
        if (row == null && hintedSizes.get() < 64) {
            int[] fresh = new int[advances.length];
            Arrays.fill(fresh, Integer.MIN_VALUE);
            if (hinted.compareAndSet(ppem, null, fresh)) {
                hintedSizes.incrementAndGet();
            }
            row = hinted.get(ppem);
        }
        if (row != null && row[glyph] != Integer.MIN_VALUE) {
            return row[glyph];
        }
        int made = -1;
        Font f = pixelFont(ppem);
        if (f != null) {
            try {
                float adv = f.createGlyphVector(new FontRenderContext(null, false, false), new int[] {glyph})
                        .getGlyphMetrics(0).getAdvanceX();
                made = Float.isFinite(adv) && adv >= 0 ? Math.round(adv) : -1;
            } catch (RuntimeException | InternalError e) {
                made = -1;
            }
        }
        if (row != null) {
            row[glyph] = made;
        }
        return made;
    }

    private Font pixelFont(int ppem) {
        Font known = pixelFonts.get(ppem);
        Font base = known != null || pixelFonts.size() >= 64 ? null : awtFont();
        if (base != null) {
            known = base.deriveFont((float) ppem);
            pixelFonts.put(ppem, known);
        }
        return known;
    }

    byte[] whole() throws IOException {
        return FontScanner.whole(entry, MAX_WHOLE_BYTES);
    }

    int advanceOfGlyph(int glyph) {
        return glyph >= 0 && glyph < advances.length ? advances[glyph] : advances[0];
    }

    int kerning(int leftGlyph, int rightGlyph) {
        if (kerning == null && gpos != null) {
            return gpos.kerning(leftGlyph, rightGlyph);
        }
        if (kerning == null || leftGlyph <= 0 || rightGlyph <= 0) {
            return 0;
        }
        try {
            return kerning.getKerning(leftGlyph, rightGlyph);
        } catch (RuntimeException e) {
            return 0;
        }
    }

    private volatile Object pairs;

    int pairKerning(int leftGlyph, int rightGlyph) {
        if (kerning != null || gpos != null) {
            return kerning(leftGlyph, rightGlyph);
        }
        Object p = pairs;
        if (p == null) {
            synchronized (this) {
                p = pairs;
                if (p == null) {
                    GposKerning loaded = null;
                    if (!entry.postScript()) {
                        try (Opened o = open(entry)) {
                            loaded = gpos(o.font());
                        } catch (IOException | RuntimeException e) {
                            loaded = null;
                        }
                    }
                    p = loaded == null ? Boolean.FALSE : loaded;
                    pairs = p;
                }
            }
        }
        return p instanceof GposKerning g ? g.kerning(leftGlyph, rightGlyph) : 0;
    }

    private volatile Map<List<Integer>, List<int[]>> ligatureTable;

    private volatile int ligatureLongest;

    // Ligature substitutions by component glyph sequence; each entry is {Ligatures mask bit, ligature glyph}
    Map<List<Integer>, List<int[]>> ligatures() {
        Map<List<Integer>, List<int[]>> known = ligatureTable;
        if (known == null) {
            synchronized (this) {
                known = ligatureTable;
                if (known == null) {
                    known = buildLigatures();
                    ligatureTable = known;
                }
            }
        }
        return known;
    }

    int ligatureLongest() {
        ligatures();
        return ligatureLongest;
    }

    int ligatureGlyph(List<Integer> sequence, int mask) {
        List<int[]> entries = ligatures().get(sequence);
        if (entries == null) {
            return 0;
        }
        for (int[] e : entries) {
            if ((e[0] & mask) != 0) {
                return e[1];
            }
        }
        return 0;
    }

    boolean containsLigature(int[] glyphs, int mask) {
        Map<List<Integer>, List<int[]>> table = ligatures();
        if (table.isEmpty() || mask == 0) {
            return false;
        }
        int max = ligatureLongest;
        for (int i = 0; i + 1 < glyphs.length; i++) {
            for (int len = Math.min(max, glyphs.length - i); len >= 2; len--) {
                if (ligatureGlyph(sequence(glyphs, i, len), mask) > 0) {
                    return true;
                }
            }
        }
        return false;
    }

    private static List<Integer> sequence(int[] glyphs, int from, int length) {
        List<Integer> seq = new ArrayList<>(length);
        for (int i = from; i < from + length; i++) {
            seq.add(glyphs[i]);
        }
        return seq;
    }

    private Map<List<Integer>, List<int[]>> buildLigatures() {
        Map<List<Integer>, List<int[]>> table = new LinkedHashMap<>();
        try {
            gsubLigatures(table);
        } catch (IOException | RuntimeException | LinkageError | InternalError ignored) {
            // a font whose GSUB cannot be read still offers its cmap and glyph names below
        }
        cmapLigatures(table);
        try {
            namedLigatures(table);
        } catch (IOException | RuntimeException | LinkageError | InternalError ignored) {
            // the cmap entries above are the floor
        }
        int longest = 0;
        Map<List<Integer>, List<int[]>> frozen = new LinkedHashMap<>();
        for (Map.Entry<List<Integer>, List<int[]>> e : table.entrySet()) {
            longest = Math.max(longest, e.getKey().size());
            frozen.put(e.getKey(), Collections.unmodifiableList(e.getValue()));
        }
        ligatureLongest = longest;
        return Collections.unmodifiableMap(frozen);
    }

    private void putLigature(Map<List<Integer>, List<int[]>> table, List<Integer> sequence, int bit, int glyph) {
        if (glyph <= 0 || glyph >= glyphCount() || sequence.size() < 2 || sequence.size() > 8) {
            return;
        }
        for (int g : sequence) {
            if (g <= 0 || g >= glyphCount()) {
                return;
            }
        }
        List<int[]> entries = table.computeIfAbsent(List.copyOf(sequence), k -> new ArrayList<>());
        for (int[] e : entries) {
            if (e[0] == bit) {
                return;
            }
        }
        entries.add(new int[] {bit, glyph});
    }

    // GSUB ligature lookups (type 4) of the Latin and default scripts, by OpenType feature
    private void gsubLigatures(Map<List<Integer>, List<int[]>> table) throws IOException {
        if (entry.postScript()) {
            return;
        }
        Object[][] features = {
            {"liga", Ligatures.STANDARD},
            {"clig", Ligatures.CONTEXTUAL},
            {"hlig", Ligatures.HISTORICAL},
            {"dlig", Ligatures.DISCRETIONARY},
        };
        try (Opened opened = open(entry)) {
            GlyphSubstitutionTable gsub = opened.font().getGsub();
            if (gsub == null) {
                return;
            }
            for (String script : new String[] {"latn", "DFLT"}) {
                GsubData data;
                try {
                    data = gsub.getGsubData(script);
                } catch (RuntimeException | LinkageError e) {
                    continue;
                }
                if (data == null) {
                    continue;
                }
                for (Object[] f : features) {
                    String tag = (String) f[0];
                    int bit = (Integer) f[1];
                    try {
                        if (!data.isFeatureSupported(tag)) {
                            continue;
                        }
                        ScriptFeature feature = data.getFeature(tag);
                        if (feature == null) {
                            continue;
                        }
                        for (List<Integer> seq : feature.getAllGlyphIdsForSubstitution()) {
                            if (seq == null || seq.size() < 2) {
                                continue;
                            }
                            Integer glyph = feature.getReplacementForGlyphs(seq);
                            if (glyph != null) {
                                putLigature(table, seq, bit, glyph);
                            }
                        }
                    } catch (RuntimeException | LinkageError ignored) {
                        // one unreadable feature must not lose the rest
                    }
                }
            }
        }
    }

    // The Unicode ligature block: many fonts carry fi and fl only there, with no GSUB rule for them
    private void cmapLigatures(Map<List<Integer>, List<int[]>> table) {
        Object[][] forms = {
            {"ff", 0xFB00, Ligatures.STANDARD},
            {"fi", 0xFB01, Ligatures.STANDARD},
            {"fl", 0xFB02, Ligatures.STANDARD},
            {"ffi", 0xFB03, Ligatures.STANDARD},
            {"ffl", 0xFB04, Ligatures.STANDARD},
            {"\u017Ft", 0xFB05, Ligatures.HISTORICAL},
            {"st", 0xFB06, Ligatures.DISCRETIONARY},
        };
        for (Object[] form : forms) {
            int glyph = glyph((Integer) form[1]);
            if (glyph > 0) {
                putLetters(table, (String) form[0], (Integer) form[2], glyph);
            }
        }
    }

    // Ligature glyphs known only by name (fi, f_i, f_f_i, ...), as in fonts without a cmap ligature
    private void namedLigatures(Map<List<Integer>, List<int[]>> table) throws IOException {
        if (entry.postScript()) {
            return;
        }
        try (Opened opened = open(entry)) {
            PostScriptTable post = opened.font().getPostScript();
            String[] names = post == null ? null : post.getGlyphNames();
            if (names == null) {
                return;
            }
            int count = Math.min(names.length, glyphCount());
            for (int g = 1; g < count; g++) {
                String name = names[g];
                if (name == null || name.startsWith("glyph") || name.startsWith("uni") || name.startsWith("u")) {
                    continue;
                }
                int dot = name.indexOf('.');
                String base = (dot > 0 ? name.substring(0, dot) : name).replace("_", "");
                int bit;
                String letters;
                switch (base) {
                    case "ff", "fi", "fl", "ffi", "ffl" -> {
                        bit = Ligatures.STANDARD;
                        letters = base;
                    }
                    case "st" -> {
                        bit = Ligatures.DISCRETIONARY;
                        letters = base;
                    }
                    case "longst" -> {
                        bit = Ligatures.HISTORICAL;
                        letters = "\u017Ft";
                    }
                    default -> {
                        continue;
                    }
                }
                putLetters(table, letters, bit, g);
            }
        }
    }

    private void putLetters(Map<List<Integer>, List<int[]>> table, String letters, int bit, int glyph) {
        List<Integer> seq = new ArrayList<>(letters.codePointCount(0, letters.length()));
        for (int i = 0; i < letters.length(); ) {
            int cp = letters.codePointAt(i);
            int component = glyph(cp);
            if (component <= 0) {
                return;
            }
            seq.add(component);
            i += Character.charCount(cp);
        }
        putLigature(table, seq, bit, glyph);
    }

    private final Map<String, Map<Integer, Integer>> featureCache = new LinkedHashMap<>();

    // Glyph-name suffixes a feature's variants are filed under, beyond the tag itself
    private static final Map<String, List<String>> FEATURE_SUFFIXES = Map.ofEntries(
            Map.entry("onum", List.of("onum", "oldstyle", "osf")),
            Map.entry("lnum", List.of("lnum", "lining")),
            Map.entry("pnum", List.of("pnum", "prop")),
            Map.entry("tnum", List.of("tnum", "tabular")),
            Map.entry("smcp", List.of("smcp", "sc", "smallcaps")),
            Map.entry("c2sc", List.of("c2sc", "sc", "smallcaps")),
            Map.entry("sups", List.of("sups", "superior")),
            Map.entry("subs", List.of("subs", "inferior")),
            Map.entry("zero", List.of("zero", "slashed")),
            Map.entry("salt", List.of("salt", "alt")));

    /**
     * Single-glyph substitutions of one OpenType feature ({@code onum}, {@code ss01}, ...): source
     * glyph id to variant glyph id, from the font's GSUB single-substitution lookups of the Latin and
     * default scripts, filled out with variants known only by glyph name ({@code one.onum} and the
     * like). Empty when the font offers nothing for the tag.
     */
    Map<Integer, Integer> featureSubstitutions(String tag) {
        synchronized (featureCache) {
            Map<Integer, Integer> known = featureCache.get(tag);
            if (known == null) {
                known = buildFeatureSubstitutions(tag);
                featureCache.put(tag, known);
            }
            return known;
        }
    }

    private Map<Integer, Integer> buildFeatureSubstitutions(String tag) {
        Map<Integer, Integer> out = new LinkedHashMap<>();
        try {
            gsubSingles(out, tag);
        } catch (IOException | RuntimeException | LinkageError | InternalError ignored) {
            // a font whose GSUB cannot be read still offers its glyph names below
        }
        try {
            namedSingles(out, tag);
        } catch (IOException | RuntimeException | LinkageError | InternalError ignored) {
            // the GSUB entries above are the floor
        }
        out.entrySet().removeIf(e -> e.getKey().equals(e.getValue()));
        return Collections.unmodifiableMap(out);
    }

    // GSUB single substitutions (type 1) of one feature, for the Latin and default scripts
    private void gsubSingles(Map<Integer, Integer> out, String tag) throws IOException {
        if (entry.postScript()) {
            return;
        }
        try (Opened opened = open(entry)) {
            GlyphSubstitutionTable gsub = opened.font().getGsub();
            if (gsub == null) {
                return;
            }
            for (String script : new String[] {"latn", "DFLT"}) {
                GsubData data;
                try {
                    data = gsub.getGsubData(script);
                } catch (RuntimeException | LinkageError e) {
                    continue;
                }
                if (data == null) {
                    continue;
                }
                try {
                    if (!data.isFeatureSupported(tag)) {
                        continue;
                    }
                    ScriptFeature feature = data.getFeature(tag);
                    if (feature == null) {
                        continue;
                    }
                    for (List<Integer> seq : feature.getAllGlyphIdsForSubstitution()) {
                        if (seq == null || seq.size() != 1) {
                            continue;
                        }
                        Integer source = seq.get(0);
                        Integer variant = feature.getReplacementForGlyphs(seq);
                        if (source != null && variant != null && variant > 0 && variant < glyphCount()
                                && source > 0 && source < glyphCount()) {
                            out.putIfAbsent(source, variant);
                        }
                    }
                } catch (RuntimeException | LinkageError ignored) {
                    // one unreadable feature must not lose the rest
                }
            }
        }
    }

    // Variants filed by glyph name: the base glyph's name plus a suffix naming the feature
    private void namedSingles(Map<Integer, Integer> out, String tag) throws IOException {
        if (entry.postScript()) {
            return;
        }
        List<String> suffixes = FEATURE_SUFFIXES.getOrDefault(tag, List.of(tag));
        try (Opened opened = open(entry)) {
            PostScriptTable post = opened.font().getPostScript();
            String[] names = post == null ? null : post.getGlyphNames();
            if (names == null) {
                return;
            }
            int count = Math.min(names.length, glyphCount());
            Map<String, Integer> byName = new LinkedHashMap<>();
            for (int g = 1; g < count; g++) {
                if (names[g] != null) {
                    byName.putIfAbsent(names[g], g);
                }
            }
            for (int g = 1; g < count; g++) {
                String name = names[g];
                if (name == null) {
                    continue;
                }
                int dot = name.indexOf('.');
                String base = dot > 0 ? name.substring(0, dot) : name;
                for (String suffix : suffixes) {
                    Integer variant = byName.get(base + "." + suffix);
                    if (variant != null) {
                        out.putIfAbsent(g, variant);
                        break;
                    }
                }
            }
        }
    }

    private volatile int[] scripts;

    int[] scriptOffsets() {
        int[] out = scripts;
        if (out == null) {
            out = new int[2];
            if (!entry.postScript()) {
                try (Opened o = open(entry)) {
                    OS2WindowsMetricsTable os2 = o.font().getOS2Windows();
                    if (os2 != null) {
                        out[0] = os2.getSubscriptYOffset();
                        out[1] = os2.getSuperscriptYOffset();
                    }
                } catch (IOException | RuntimeException e) {
                    out = new int[2];
                }
            }
            scripts = out;
        }
        return out;
    }

    private static GposKerning gpos(TrueTypeFont ttf) {
        try {
            TTFTable t = ttf.getTableMap().get("GPOS");
            return t == null || t.getLength() > GPOS_BYTES ? null : GposKerning.of(ttf.getTableBytes(t));
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    private static KerningSubtable kerning(TrueTypeFont ttf) {
        try {
            KerningTable kern = ttf.getKerning();
            return kern == null ? null : kern.getHorizontalKerningSubtable();
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    private int search(int codePoint) {
        int i = Arrays.binarySearch(codePoints, codePoint);
        return i >= 0 ? glyphs[i] : 0;
    }
}

package stirling.software.officeconvert.topdf.font;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.FileVisitOption;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.SortedSet;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ForkJoinPool;
import java.util.regex.Pattern;

import org.apache.pdfbox.pdmodel.PDDocument;

public final class FontLibrary {

    public static final int MAX_DOCUMENT_FONT_BYTES = 32 << 20;

    public static final int MAX_DOCUMENT_FONTS = 64;

    private static final int MAX_FILES = 50_000;

    private static final int MAX_DEPTH = 16;

    private static final long MAX_FONT_FILE = 256L << 20;

    private static final int FALLBACK_LOADS = 48;

    private static final int SCAN_THREADS = Math.max(1, Math.min(8, Runtime.getRuntime().availableProcessors()));

    private static final Pattern SPACES = Pattern.compile("\\s+");

    private static final Object SYSTEM_LOCK = new Object();

    private static volatile FontLibrary system;

    private static final int MAX_FACES = 4096;

    private static final Lru<List<Path>, FontLibrary> DIRS = new Lru<>(16);

    private static final Lru<List<Path>, FontLibrary> WITH_SYSTEM = new Lru<>(16);

    private final List<FontEntry> entries;

    private final List<FontEntry> usable;

    private final Map<String, List<FontEntry>> legacy = new HashMap<>();

    private final Map<String, List<FontEntry>> typographic = new HashMap<>();

    private final Map<String, FontEntry> names = new HashMap<>();

    private final Map<String, String> substitutions;

    private final Map<String, Float> widthScales;

    private final Map<String, byte[]> panoses;

    // Keys come from documents, so these are bounded: a host converting forever must not keep every name it saw
    private final Lru<String, Optional<FontFace>> faces = new Lru<>(MAX_FACES);

    private final Lru<Long, Optional<FontFace>> fallbacks = new Lru<>(MAX_FACES);

    private volatile Optional<ColorEmoji> colorEmoji;

    // Font files the scan could not read, and when they are tried again
    private Scan scan;

    private volatile long rescanAt = Failures.NEVER;

    private FontLibrary base;

    private FontLibrary(List<FontEntry> entries) {
        this(entries, Map.of(), Map.of());
    }

    private FontLibrary(List<FontEntry> entries, Map<String, String> substitutions, Map<String, Float> widthScales) {
        this(entries, substitutions, widthScales, Map.of());
    }

    private FontLibrary(List<FontEntry> entries, Map<String, String> substitutions,
            Map<String, Float> widthScales, Map<String, byte[]> panoses) {
        this.substitutions = Map.copyOf(substitutions);
        this.widthScales = Map.copyOf(widthScales);
        Map<String, byte[]> copied = new HashMap<>();
        panoses.forEach((family, digits) -> copied.put(family, digits.clone()));
        this.panoses = Collections.unmodifiableMap(copied);
        List<FontEntry> all = new ArrayList<>(entries);
        for (FontEntry e : Bundled.ENTRIES) {
            if (!all.contains(e)) {
                all.add(e);
            }
        }
        this.entries = List.copyOf(all);
        List<FontEntry> ok = new ArrayList<>();
        for (FontEntry e : this.entries) {
            for (String name : e.legacyFamilies()) {
                legacy.computeIfAbsent(normalize(name), k -> new ArrayList<>()).add(e);
            }
            for (String name : e.typographicFamilies()) {
                typographic.computeIfAbsent(normalize(name), k -> new ArrayList<>()).add(e);
            }
            names.putIfAbsent(normalize(e.fullName()), e);
            if (e.postScriptName() != null) {
                names.putIfAbsent(normalize(e.postScriptName()), e);
            }
            if (e.unusable() == null && !e.failedForGood()) {
                ok.add(e);
            }
        }
        ok.sort(Comparator.comparingInt(e -> (e.italic() ? 2 : 0) + (e.bold() ? 1 : 0)));
        this.usable = Collections.unmodifiableList(ok);
    }

    public static FontLibrary system() {
        FontLibrary lib = system;
        if (lib == null || lib.stale()) {
            synchronized (SYSTEM_LOCK) {
                lib = system;
                if (lib == null) {
                    lib = scanned(scanDirs(systemFontDirs()), null);
                    system = lib;
                } else if (lib.stale()) {
                    lib = lib.rescanned(null);
                    system = lib;
                }
            }
        }
        return lib;
    }

    static FontLibrary of(List<FontEntry> entries, Map<String, String> substitutions,
            Map<String, Float> widthScales) {
        return new FontLibrary(entries, substitutions, widthScales);
    }

    static FontLibrary of(List<FontEntry> entries, Map<String, String> substitutions,
            Map<String, Float> widthScales, Map<String, byte[]> panoses) {
        return new FontLibrary(entries, substitutions, widthScales, panoses);
    }

    /** The PANOSE-1 digits a document declares for {@code family}, or null when none were supplied. */
    public byte[] panose(String family) {
        byte[] digits = family == null ? null : panoses.get(normalize(family));
        return digits == null ? null : digits.clone();
    }

    List<FontEntry> entries() {
        return entries;
    }

    public float widthScale(String family) {
        Float k = family == null ? null : widthScales.get(normalize(family));
        return k == null ? 0 : k;
    }

    public static FontLibrary of(List<Path> dirs) {
        List<Path> key = key(dirs);
        FontLibrary lib = DIRS.get(key);
        if (lib == null || lib.stale()) {
            lib = lib == null ? scanned(scanDirs(key), null) : lib.rescanned(null);
            DIRS.put(key, lib);
        }
        return lib;
    }

    public static FontLibrary withSystem(List<Path> extraDirs) {
        List<Path> key = key(extraDirs);
        if (key.isEmpty()) {
            return system();
        }
        FontLibrary base = system();
        FontLibrary lib = WITH_SYSTEM.get(key);
        if (lib == null || lib.stale() || lib.base != base) {
            lib = lib == null ? scanned(scanDirs(key), base) : lib.rescanned(base);
            WITH_SYSTEM.put(key, lib);
        }
        return lib;
    }

    private static FontLibrary scanned(Scan scan, FontLibrary base) {
        List<FontEntry> all = new ArrayList<>(scan.entries());
        if (base != null) {
            all.addAll(base.entries);
        }
        FontLibrary lib = new FontLibrary(all);
        lib.scan = scan;
        lib.base = base;
        lib.rescanAt = scan.unread().isEmpty() ? Failures.NEVER : Failures.retryAt();
        return lib;
    }

    // Reads again only the files that failed, keeping the faces already found
    private FontLibrary rescanned(FontLibrary newBase) {
        Scan again = scanFiles(scan.unread());
        if (again.entries().isEmpty() && newBase == base) {
            // Nothing new: keep this library and its caches rather than rebuild it every minute
            rescanAt = again.unread().isEmpty() ? Failures.NEVER : Failures.retryAt();
            return this;
        }
        List<FontEntry> found = new ArrayList<>(scan.entries());
        found.addAll(again.entries());
        return scanned(new Scan(found, again.unread()), newBase);
    }

    private boolean stale() {
        return Failures.due(rescanAt);
    }

    public FontLibrary withFonts(List<byte[]> fontData) {
        Objects.requireNonNull(fontData, "fontData");
        List<FontEntry> all = new ArrayList<>();
        int faces = 0;
        for (byte[] data : fontData) {
            Objects.requireNonNull(data, "font data");
            if (data.length > MAX_DOCUMENT_FONT_BYTES || faces >= MAX_DOCUMENT_FONTS) {
                continue;
            }
            for (FontEntry e : FontScanner.scan(data.clone())) {
                if (faces++ < MAX_DOCUMENT_FONTS) {
                    all.add(e);
                }
            }
        }
        if (all.isEmpty()) {
            return this;
        }
        all.addAll(entries);
        return new FontLibrary(all, substitutions, widthScales, panoses);
    }

    public static FontFace documentFont(byte[] data) {
        Objects.requireNonNull(data, "data");
        if (data.length > MAX_DOCUMENT_FONT_BYTES) {
            return null;
        }
        for (FontEntry e : FontScanner.scan(data.clone())) {
            if (!e.usable()) {
                continue;
            }
            try {
                return new FontFace(e.program(), e.family(), false, false, null);
            } catch (IOException | RuntimeException x) {
                continue;
            }
        }
        return null;
    }

    public static List<Path> systemFontDirs() {
        List<Path> dirs = new ArrayList<>();
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        String home = System.getProperty("user.home");
        if (os.contains("win")) {
            String windows = firstSet(System.getenv("WINDIR"), System.getenv("SystemRoot"), "C:\\Windows");
            dirs.add(Path.of(windows, "Fonts"));
            String local = System.getenv("LOCALAPPDATA");
            if (local != null && !local.isBlank()) {
                dirs.add(Path.of(local, "Microsoft", "Windows", "Fonts"));
                dirs.add(Path.of(local, "Microsoft", "FontCache", "4", "CloudFonts"));
            }
        } else if (os.contains("mac") || os.contains("darwin")) {
            dirs.add(Path.of("/System/Library/Fonts"));
            dirs.add(Path.of("/Library/Fonts"));
            if (home != null) {
                dirs.add(Path.of(home, "Library", "Fonts"));
            }
        } else {
            dirs.add(Path.of("/usr/share/fonts"));
            dirs.add(Path.of("/usr/local/share/fonts"));
            if (home != null) {
                dirs.add(Path.of(home, ".fonts"));
                String data = System.getenv("XDG_DATA_HOME");
                dirs.add(data != null && !data.isBlank() ? Path.of(data, "fonts") : Path.of(home, ".local", "share", "fonts"));
            }
        }
        return dirs;
    }

    public boolean isEmpty() {
        return usable.isEmpty();
    }

    int cachedFaces() {
        return faces.size() + fallbacks.size();
    }

    public int size() {
        return usable.size();
    }

    public SortedSet<String> families() {
        SortedSet<String> out = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        for (FontEntry e : usable) {
            out.add(e.family());
        }
        return Collections.unmodifiableSortedSet(out);
    }

    private static final int MAX_KEYS = 1024;

    private static final int MAX_KEY_LENGTH = 256;

    private final Map<String, String[]> keys = new ConcurrentHashMap<>();

    private String key(String family, boolean bold, boolean italic) {
        String[] known = keys.get(family);
        int slot = (bold ? 2 : 0) + (italic ? 1 : 0);
        if (known != null) {
            return known[slot];
        }
        String n = normalize(family);
        String[] made = new String[4];
        for (int i = 0; i < 4; i++) {
            made[i] = "f\u0000" + n + '\u0000' + (i >> 1) + (i & 1);
        }
        if (family.length() <= MAX_KEY_LENGTH && keys.size() < MAX_KEYS) {
            keys.putIfAbsent(family, made);
        }
        return made[slot];
    }

    public FontFace find(String family, boolean bold, boolean italic) {
        Objects.requireNonNull(family, "family");
        String key = key(family, bold, italic);
        Optional<FontFace> known = faces.get(key);
        if (known == null) {
            long misses = Failures.misses();
            known = remember(faces, key, Optional.of(resolve(family, bold, italic)), misses);
        }
        return known.get();
    }

    public FontFace exact(String family, boolean bold, boolean italic) {
        Objects.requireNonNull(family, "family");
        String key = "e\u0000" + normalize(family) + '\u0000' + (bold ? 1 : 0) + (italic ? 1 : 0);
        Optional<FontFace> known = faces.get(key);
        if (known == null) {
            long misses = Failures.misses();
            known = remember(faces, key, Optional.ofNullable(lookup(family, bold, italic)), misses);
        }
        return known.orElse(null);
    }

    public FontFace fallback(int codePoint, boolean bold, boolean italic) {
        long key = (long) codePoint << 2 | (bold ? 2 : 0) | (italic ? 1 : 0);
        Optional<FontFace> known = fallbacks.get(key);
        if (known != null) {
            return known.orElse(null);
        }
        long misses = Failures.misses();
        FontFace found = null;
        FontFace light = null;
        List<Object> lights = new ArrayList<>();
        for (String family : Substitutes.script(codePoint)) {
            List<FontEntry> entries = candidates(family, bold, italic);
            if (codePoint > 0xFF && entries.stream().noneMatch(e -> e.mayCover(codePoint))) {
                continue;
            }
            if (!entries.isEmpty() && entries.stream().allMatch(e -> Weights.tooLight(null, e.weight()))) {
                lights.add(family);
                continue;
            }
            FontFace f = exact(family, bold, italic);
            if (f != null && f.covers(codePoint)) {
                if (Weights.tooLight(null, f)) {
                    lights.add(f);
                    continue;
                }
                found = f;
                break;
            }
        }
        if (found == null) {
            for (Object l : lights) {
                FontFace f = l instanceof FontFace face ? face : exact((String) l, bold, italic);
                if (f != null && f.covers(codePoint)) {
                    light = f;
                    break;
                }
            }
        }
        if (found == null) {
            int loads = 0;
            for (FontEntry e : usable) {
                if (!e.mayCover(codePoint)) {
                    continue;
                }
                FontFace f = face(e, e.family(), bold, italic, null);
                if (f != null && f.covers(codePoint)) {
                    if (!Weights.tooLight(null, f)) {
                        found = f;
                        break;
                    }
                    light = light == null ? f : light;
                }
                if (++loads >= FALLBACK_LOADS) {
                    break;
                }
            }
        }
        if (found == null) {
            found = light;
        }
        remember(fallbacks, key, Optional.ofNullable(found), misses);
        return found;
    }

    /**
     * A face for a character the face {@code like} lacks. For Arabic and Hebrew it is drawn as wide as the family
     * {@code like} stands for draws those scripts on Windows (Arial, Times New Roman, Calibri and so on).
     */
    public FontFace fallback(int codePoint, FontFace like) {
        Objects.requireNonNull(like, "like");
        FontFace symbol = SymbolFonts.code(codePoint) >= 0 ? symbolFallback(codePoint, like) : null;
        if (symbol != null) {
            return symbol;
        }
        FontFace f = fallback(codePoint, like.boldStyle(), like.italicStyle());
        if (f == null) {
            return null;
        }
        OfficeFonts.Style widths = like.officeWidths();
        if (widths != null && widths.advance(codePoint) >= 0 && !f.emulated() && !f.symbolStandIn()) {
            return officeWidths(f, like, widths);
        }
        String sample = ScriptWidths.sample(codePoint);
        boolean scalable = sample != null && !f.emulated() && !f.symbolStandIn()
                && ScriptWidths.average(like.requestedFamily(), sample) > 0;
        float stroke = Weights.thinStroke(like.requestedFamily(), like.boldStyle(), f);
        if (!scalable && stroke == 0) {
            return f;
        }
        String key = "s\u0000" + (scalable ? sample.length() : 0) + '\u0000' + normalize(like.requestedFamily())
                + '\u0000' + f.program().entry().describe() + (f.syntheticBold() ? 2 : 0)
                + (f.syntheticItalic() ? 1 : 0) + '\u0000' + stroke;
        Optional<FontFace> known = faces.get(key);
        if (known == null) {
            float k = scalable
                    ? ScriptWidths.scale(like.requestedFamily(), f.program(), sample, like.boldStyle()) : 0;
            FontFace scaled = k <= 0 ? f
                    : new FontFace(f.program(), f.requestedFamily(), f.syntheticBold(), f.syntheticItalic(), f.note(),
                            null, null, k);
            known = Optional.of(stroke > 0 ? scaled.withEmbolden(stroke) : scaled);
            Optional<FontFace> raced = faces.putIfAbsent(key, known);
            known = raced == null ? known : raced;
        }
        return known.get();
    }

    private FontFace symbolFallback(int codePoint, FontFace like) {
        if ((codePoint < 0xF020 || codePoint > 0xF0FF) && !like.symbolStandIn()) {
            return null;
        }
        String family = SymbolFonts.known(like.requestedFamily()) ? like.requestedFamily() : "Symbol";
        int[] candidates = SymbolFonts.table(family)[SymbolFonts.code(codePoint)];
        if (candidates == null) {
            return null;
        }
        String key = "y\u0000" + normalize(family) + '\u0000' + codePoint + '\u0000' + like.boldStyle()
                + like.italicStyle() + '\u0000' + like.program().entry().describe();
        Optional<FontFace> known = faces.get(key);
        if (known == null) {
            long misses = Failures.misses();
            FontFace found = null;
            for (int cp : candidates) {
                FontFace f = like.program().glyph(cp) > 0 ? like : fallback(cp, like.boldStyle(), like.italicStyle());
                if (f != null && f.covers(cp)) {
                    SymbolFonts.Remap remap = SymbolFonts.remap(family, f.program());
                    found = remap == null ? null : new FontFace(f.program(), family, f.syntheticBold(),
                            f.syntheticItalic(), null, remap, null, 1);
                    if (found != null && found.covers(codePoint)) {
                        break;
                    }
                    found = null;
                }
            }
            known = remember(faces, key, Optional.ofNullable(found), misses);
        }
        return known.orElse(null);
    }

    private FontFace officeWidths(FontFace f, FontFace like, OfficeFonts.Style widths) {
        String key = "w\u0000" + normalize(like.requestedFamily()) + '\u0000' + like.boldStyle() + like.italicStyle()
                + '\u0000' + f.program().entry().describe() + (f.syntheticBold() ? 2 : 0) + (f.syntheticItalic() ? 1 : 0);
        Optional<FontFace> known = faces.get(key);
        if (known == null) {
            known = Optional.of(new FontFace(f.program(), f.requestedFamily(), f.syntheticBold(), f.syntheticItalic(),
                    f.note(), null, widths, 1));
            Optional<FontFace> raced = faces.putIfAbsent(key, known);
            known = raced == null ? known : raced;
        }
        return known.get();
    }

    public static boolean officeFont(String family) {
        return OfficeFonts.style(family, false, false) != null || OfficeFonts.style(english(family), false, false) != null
                || ScriptWidths.average(family, ScriptWidths.ARABIC) > 0
                || ScriptWidths.average(family, ScriptWidths.HEBREW) > 0;
    }

    public static int symbolUnicode(String family, int code) {
        int c = SymbolFonts.code(code);
        int[] cps = c < 0 || !SymbolFonts.known(family) ? null : SymbolFonts.table(family)[c];
        return cps == null || cps.length == 0 ? -1 : cps[0];
    }

    public static boolean drawsScript(String family, int codePoint) {
        String sample = ScriptWidths.sample(codePoint);
        return sample != null && ScriptWidths.average(family, sample) > 0;
    }

    public ColorEmoji colorEmoji() {
        Optional<ColorEmoji> known = colorEmoji;
        if (known == null) {
            ColorEmoji found = null;
            boolean pending = false;
            for (FontEntry e : entries) {
                if (e.file() != null && e.offset() == 0 && !e.usable() && e.family() != null
                        && normalize(e.family()).contains("emoji")) {
                    found = ColorEmoji.open(e.file());
                    if (found != null) {
                        break;
                    }
                    Long retry = ColorEmoji.retryAt(e.file());
                    pending |= retry == null || retry != Failures.NEVER;
                }
            }
            known = Optional.ofNullable(found);
            // A miss is kept only when no emoji file is waiting to be read again
            if (found != null || !pending) {
                colorEmoji = known;
            }
        }
        return known.orElse(null);
    }

    public List<FontRun> runs(String text, FontFace primary) {
        Objects.requireNonNull(text, "text");
        Objects.requireNonNull(primary, "primary");
        List<FontRun> out = new ArrayList<>();
        FontFace current = null;
        int start = 0;
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            FontFace face;
            if (primary.covers(cp) || FontFace.ignorable(cp) || cp == FontFace.SOFT_HYPHEN) {
                face = primary;
            } else if (current != null && (mark(cp) || current != primary && common(cp)) && current.covers(cp)) {
                face = current;
            } else {
                FontFace f = fallback(cp, primary);
                face = f == null ? primary : f;
            }
            if (current == null) {
                current = face;
            } else if (!face.equals(current)) {
                out.add(new FontRun(current, start, i, text.substring(start, i)));
                current = face;
                start = i;
            }
            i += Character.charCount(cp);
        }
        if (current != null) {
            out.add(new FontRun(current, start, text.length(), text.substring(start)));
        }
        return out;
    }

    /** Families drawn in place of a well-known one that is not installed (Liberation Sans for Arial); empty for
     * a family the converter knows nothing about. */
    public static List<String> lookAlikes(String family) {
        return List.copyOf(Substitutes.table(family));
    }

    public static List<String> standIns(String family) {
        List<String> chain = new ArrayList<>(Substitutes.table(family));
        chain.addAll(Substitutes.generic(family));
        return chain;
    }

    public static String english(String family) {
        String e = FontNames.english(family);
        return e == null ? family : e;
    }

    public static String normalize(String name) {
        String n = Normalizer.normalize(name, Normalizer.Form.NFKC).strip().toLowerCase(Locale.ROOT);
        return plainSpaces(n) ? n : SPACES.matcher(n).replaceAll(" ");
    }

    private static boolean plainSpaces(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == 0x09 || c == 0x0A || c == 0x0B || c == 0x0C || c == 0x0D
                    || c == ' ' && i + 1 < s.length() && s.charAt(i + 1) == ' ') {
                return false;
            }
        }
        return true;
    }

    private FontFace resolve(String family, boolean bold, boolean italic) {
        FontFace mapped = mapped(family, bold, italic);
        if (mapped != null) {
            return mapped;
        }
        FontFace face = exact(family, bold, italic);
        if (face != null) {
            return Weights.emboldenedIfThin(face, family, bold);
        }
        FontNames.Alias alias = FontNames.alias(family);
        String base = alias == null ? family : alias.family();
        boolean b = bold || alias != null && alias.bold() || Weights.of(family) >= 600;
        boolean i = italic || alias != null && alias.italic();
        if (alias != null) {
            FontFace f = exact(base, b, i);
            if (f != null) {
                return Weights.emboldened(new FontFace(f.program(), family, f.syntheticBold(), f.syntheticItalic(),
                        null, SymbolFonts.remap(base, f.program()), null, 1), family, bold);
            }
        }
        String why = unavailable(family);
        Set<String> tried = new LinkedHashSet<>();
        List<String> chain = new ArrayList<>(Substitutes.table(family));
        chain.addAll(Substitutes.table(base));
        if (Substitutes.eastAsian(family)) {
            chain.addAll(Substitutes.generic(family));
        }
        chain.addAll(Substitutes.generic(base));
        FontFace light = null;
        FontFace winner = null;
        int winnerAt = -1;
        for (int at = 0; at < chain.size() && winner == null; at++) {
            String candidate = chain.get(at);
            if (!tried.add(normalize(candidate))) {
                continue;
            }
            FontFace f = exact(candidate, b, i);
            if (f == null) {
                continue;
            }
            if (light == null && Weights.tooLight(family, f)) {
                light = f;
            } else if (light == null || !Weights.tooLight(family, f) && sameScripts(light, f)) {
                winner = f;
                winnerAt = at;
            }
        }
        if (winner == null && light != null) {
            return substitute(light, family, base, alias, why, b, i, bold);
        }
        if (winner != null) {
            FontFace best = cloneTieBreak(winner, winnerAt, chain, tried, family, base, alias, b, i);
            return substitute(best, family, base, alias, why, b, i, bold);
        }
        FontFace last = lastResort(b, i);
        return Weights.emboldened(standIn(last, family, base, b, i, why + "; using " + last.family()), family, bold);
    }

    private FontFace substitute(FontFace f, String family, String base, FontNames.Alias alias, String why, boolean b,
            boolean i, boolean bold) {
        String note = cloneOf(family, base, alias, f) ? null : why + "; using " + f.family();
        return Weights.emboldened(standIn(f, family, base, b, i, note), family, bold);
    }

    private static boolean cloneOf(String family, String base, FontNames.Alias alias, FontFace f) {
        int named = alias != null && alias.bold() ? 700 : Weights.of(base);
        return Substitutes.metricClone(family, f)
                || Weights.of(family) == named && Substitutes.metricClone(base, f);
    }

    // Among metric clones of the missing family the name chain has already spoken; PANOSE, when the document
    // declared some for the family and the clones carry some of their own, only chooses between those clones
    private FontFace cloneTieBreak(FontFace winner, int winnerAt, List<String> chain, Set<String> tried,
            String family, String base, FontNames.Alias alias, boolean b, boolean i) {
        byte[] wanted = panoses.get(normalize(family));
        if (wanted == null && !base.equals(family)) {
            wanted = panoses.get(normalize(base));
        }
        if (wanted == null || !cloneOf(family, base, alias, winner)) {
            return winner;
        }
        FontFace best = winner;
        int bestDistance = Panose.distance(wanted, winner.program().entry().panose());
        for (int at = winnerAt + 1; at < chain.size(); at++) {
            String candidate = chain.get(at);
            if (!tried.add(normalize(candidate))) {
                continue;
            }
            FontFace f = exact(candidate, b, i);
            if (f == null || Weights.tooLight(family, f) || !cloneOf(family, base, alias, f)) {
                continue;
            }
            int distance = Panose.distance(wanted, f.program().entry().panose());
            if (distance < bestDistance) {
                best = f;
                bestDistance = distance;
            }
        }
        return best;
    }

    private static boolean sameScripts(FontFace light, FontFace f) {
        for (int sample : new int[] {0x4E00, 0x3042, 0xAC00}) {
            if (light.covers(sample) && !f.covers(sample)) {
                return false;
            }
        }
        return true;
    }

    public String substitute(String family) {
        Objects.requireNonNull(family, "family");
        return substitutions.get(normalize(family));
    }

    private FontFace mapped(String family, boolean bold, boolean italic) {
        String target = substitutions.get(normalize(family));
        FontFace f = target == null ? null : exact(target, bold, italic);
        if (f == null) {
            return null;
        }
        return Weights.emboldened(standIn(f, family, family, bold, italic, null), family, bold);
    }

    private FontFace standIn(FontFace f, String family, String base, boolean bold, boolean italic, String note) {
        float k = widthScale(family);
        if (k <= 0) {
            return officeStandIn(f, family, base, bold, italic, note);
        }
        return new FontFace(f.program(), family, f.syntheticBold(), f.syntheticItalic(), note,
                SymbolFonts.remap(base, f.program()), null, k);
    }

    // A stand-in draws symbol fonts with Unicode look-alikes and keeps a missing Office font's widths and lines
    private static FontFace officeStandIn(FontFace f, String family, String base, boolean bold, boolean italic,
            String note) {
        SymbolFonts.Remap symbols = SymbolFonts.remap(base, f.program());
        String metrics = OfficeFonts.style(family, bold, italic) != null ? family : base;
        OfficeFonts.Style original = symbols == null ? OfficeFonts.style(metrics, bold, italic) : null;
        OfficeFonts.Style widths = original != null && !OfficeFonts.compatible(metrics, f.family()) ? original : null;
        float stretch = 1;
        if (widths != null) {
            float own = OfficeFonts.prose(f.program());
            stretch = own > 0 ? Math.max(0.7f, Math.min(1.3f, widths.average() / own)) : 1;
        }
        FontFace face = new FontFace(f.program(), family, f.syntheticBold(), f.syntheticItalic(), note, symbols,
                widths, stretch, original);
        float[] scripts = symbols == null ? ScriptWidths.scales(family, base, f.program(), bold) : null;
        return scripts == null ? face : face.withScripts(scripts);
    }

    public FontFace lastResort(boolean bold, boolean italic) {
        for (FontEntry e : Bundled.ENTRIES) {
            FontFace f = face(e, e.family(), bold, italic, null);
            if (f != null) {
                return f;
            }
        }
        throw new IllegalStateException("The font bundled with PDFBox (" + Bundled.RESOURCE + ") cannot be read");
    }

    private FontFace lookup(String family, boolean bold, boolean italic) {
        String n = normalize(family);
        byte[] wanted = panoses.get(n);
        for (List<FontEntry> group : groups(n)) {
            for (FontEntry e : ranked(group, bold, italic, wanted)) {
                FontFace f = face(e, family, bold, italic, null);
                if (f != null) {
                    return f;
                }
            }
        }
        return null;
    }

    private List<FontEntry> candidates(String family, boolean bold, boolean italic) {
        List<FontEntry> out = new ArrayList<>();
        byte[] wanted = panoses.get(normalize(family));
        for (List<FontEntry> group : groups(normalize(family))) {
            out.addAll(ranked(group, bold, italic, wanted));
        }
        return out;
    }

    private List<List<FontEntry>> groups(String n) {
        List<List<FontEntry>> out = new ArrayList<>();
        List<FontEntry> l = legacy.get(n);
        if (l != null) {
            out.add(l);
        }
        List<FontEntry> t = typographic.get(n);
        if (t != null) {
            out.add(t);
        }
        FontEntry named = names.get(n);
        if (named != null) {
            out.add(List.of(named));
        }
        return out;
    }

    private String unavailable(String family) {
        for (List<FontEntry> group : groups(normalize(family))) {
            for (FontEntry e : group) {
                if (e.unusable() != null) {
                    return family + " is installed but " + e.unusable();
                }
            }
            if (!group.isEmpty()) {
                return family + " is installed but could not be read";
            }
        }
        return family + " is not installed";
    }

    private static List<FontEntry> ranked(List<FontEntry> group, boolean bold, boolean italic, byte[] wanted) {
        List<FontEntry> ok = new ArrayList<>();
        for (FontEntry e : group) {
            if (e.usable()) {
                ok.add(e);
            } else if (e.unusable() == null && !e.failedForGood()) {
                Failures.missed();
            }
        }
        int target = bold ? 700 : 400;
        // Style and weight first; PANOSE distance only separates faces those rules left tied (and is a
        // no-op, all faces scoring alike, when no PANOSE was supplied for the family)
        ok.sort(Comparator.comparingInt((FontEntry e) -> (e.italic() != italic ? 10_000 : 0)
                        + (bold && e.weight() < 600 ? 1_000 : 0) + (!bold && e.weight() >= 600 ? 1_000 : 0)
                        + Math.abs(e.weight() - target))
                .thenComparingInt(e -> Panose.distance(wanted, e.panose())));
        return ok;
    }

    private static FontFace face(FontEntry e, String requested, boolean bold, boolean italic, String note) {
        try {
            FontProgram p = e.program();
            return new FontFace(p, requested, bold && !e.bold(), italic && !e.italic(), note);
        } catch (IOException ex) {
            if (!e.failedForGood()) {
                Failures.missed();
            }
            return null;
        }
    }

    // Keeps a lookup's answer unless it skipped a font that may load next time
    private static <K> Optional<FontFace> remember(Lru<K, Optional<FontFace>> cache, K key, Optional<FontFace> found,
            long misses) {
        if (Failures.misses() != misses) {
            return found;
        }
        Optional<FontFace> raced = cache.putIfAbsent(key, found);
        return raced == null ? found : raced;
    }

    private static boolean common(int cp) {
        try {
            Character.UnicodeScript script = Character.UnicodeScript.of(cp);
            return script == Character.UnicodeScript.COMMON || script == Character.UnicodeScript.INHERITED;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static boolean mark(int cp) {
        int type = Character.getType(cp);
        return type == Character.NON_SPACING_MARK || type == Character.COMBINING_SPACING_MARK
                || type == Character.ENCLOSING_MARK;
    }

    private static List<Path> key(List<Path> dirs) {
        Objects.requireNonNull(dirs, "dirs");
        List<Path> out = new ArrayList<>();
        for (Path d : dirs) {
            out.add(Objects.requireNonNull(d, "font folder").toAbsolutePath().normalize());
        }
        return List.copyOf(new LinkedHashSet<>(out));
    }

    record Scan(List<FontEntry> entries, List<Path> unread) {}

    static Scan scanDirs(List<Path> dirs) {
        Map<Path, Boolean> files = new LinkedHashMap<>();
        for (Path dir : dirs) {
            collect(dir, files);
        }
        return scanFiles(new ArrayList<>(files.keySet()));
    }

    static Scan scanFiles(List<Path> list) {
        if (list.isEmpty()) {
            return new Scan(List.of(), List.of());
        }
        List<List<FontEntry>> scanned;
        // Its own pool: the reads block, and the host's common pool is not ours to stall
        try (ForkJoinPool pool = new ForkJoinPool(SCAN_THREADS)) {
            scanned = pool.submit(() -> list.parallelStream().map(FontScanner::scanFile).toList()).join();
        }
        List<FontEntry> out = new ArrayList<>();
        List<Path> unread = new ArrayList<>();
        for (int i = 0; i < scanned.size(); i++) {
            if (scanned.get(i) == null) {
                if (Files.exists(list.get(i))) {
                    unread.add(list.get(i));
                }
            } else {
                out.addAll(scanned.get(i));
            }
        }
        return new Scan(out, unread);
    }

    private static void collect(Path dir, Map<Path, Boolean> files) {
        if (!Files.isDirectory(dir)) {
            return;
        }
        List<Path> found = new ArrayList<>();
        try {
            Files.walkFileTree(dir, EnumSet.of(FileVisitOption.FOLLOW_LINKS), MAX_DEPTH, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                    if (files.size() + found.size() >= MAX_FILES) {
                        return FileVisitResult.TERMINATE;
                    }
                    if (attrs.isRegularFile() && attrs.size() > 12 && attrs.size() <= MAX_FONT_FILE && font(file)) {
                        found.add(file.toAbsolutePath().normalize());
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFileFailed(Path file, IOException e) {
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException | RuntimeException e) {
            return;
        } finally {
            Collections.sort(found);
            for (Path f : found) {
                files.putIfAbsent(f, Boolean.TRUE);
            }
        }
    }

    private static boolean font(Path file) {
        String name = file.getFileName().toString().toLowerCase(Locale.ROOT);
        return name.endsWith(".ttf") || name.endsWith(".ttc") || name.endsWith(".otf") || name.endsWith(".otc");
    }

    static boolean bundled(FontEntry entry) {
        return Bundled.ENTRIES.contains(entry);
    }

    private static final class Bundled {

        static final String RESOURCE = "/org/apache/pdfbox/resources/ttf/LiberationSans-Regular.ttf";

        static final List<FontEntry> ENTRIES = load();

        private static List<FontEntry> load() {
            try (InputStream in = PDDocument.class.getResourceAsStream(RESOURCE)) {
                return in == null ? List.of() : List.copyOf(FontScanner.scan(in.readNBytes(MAX_DOCUMENT_FONT_BYTES)));
            } catch (IOException e) {
                return List.of();
            }
        }
    }

    private static String firstSet(String... values) {
        for (String v : values) {
            if (v != null && !v.isBlank()) {
                return v;
            }
        }
        return values[values.length - 1];
    }
}

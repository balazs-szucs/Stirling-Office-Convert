package stirling.software.officeconvert.extract;

import java.io.IOException;
import java.lang.ref.WeakReference;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.WeakHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.IntFunction;

import org.apache.fontbox.ttf.CmapSubtable;
import org.apache.fontbox.ttf.CmapTable;
import org.apache.fontbox.ttf.GlyphData;
import org.apache.fontbox.ttf.PostScriptTable;
import org.apache.fontbox.ttf.TrueTypeFont;
import org.apache.fontbox.ttf.WGL4Names;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.font.PDCIDFontType2;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDTrueTypeFont;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.apache.pdfbox.pdmodel.font.encoding.GlyphList;
import org.apache.pdfbox.text.TextPosition;

final class UnicodeRecovery {

    private static final int[][] UNICODE_CMAPS = {
        {CmapTable.PLATFORM_WINDOWS, CmapTable.ENCODING_WIN_UNICODE_BMP},
        {CmapTable.PLATFORM_WINDOWS, CmapTable.ENCODING_WIN_UNICODE_FULL},
        {CmapTable.PLATFORM_UNICODE, CmapTable.ENCODING_UNICODE_2_0_BMP},
        {CmapTable.PLATFORM_UNICODE, CmapTable.ENCODING_UNICODE_2_0_FULL},
        {CmapTable.PLATFORM_UNICODE, CmapTable.ENCODING_UNICODE_1_1}
    };

    private static final int MAX_LOOKUPS = 64;

    // Counts embedded-program lookups built so far; tests use the delta to prove a font is built once
    static final AtomicLong LOOKUP_BUILDS = new AtomicLong();

    static long lookupBuilds() {
        return LOOKUP_BUILDS.get();
    }

    // Lookups shared across font instances, readers and passes on the same loaded font objects,
    // scoped to the document that owns the font dictionary: the map key is the font dictionary
    // held weakly, and the entry confirms the dictionary's encoding, descendant, CIDToGIDMap and
    // embedded program objects (all by identity, names by value) through weak references, so
    // replacing any of them misses the cache instead of reusing a stale program reading. When a
    // document is dropped its entries become unreachable together with it; nothing here keeps a
    // closed conversion's fonts (or the parsed programs anchored to them) alive.
    private static final Map<COSDictionary, SharedEntry> SHARED =
            Collections.synchronizedMap(new WeakHashMap<>());

    private record SharedEntry(WeakReference<COSBase> encoding,
            WeakReference<COSBase> descendant, WeakReference<COSBase> cidToGid,
            WeakReference<COSBase> program, Lookup lookup) {

        static SharedEntry of(Key key, Lookup lookup) {
            return new SharedEntry(weak(key.encoding()), weak(key.descendant()), weak(key.cidToGid()),
                    weak(key.program()), lookup);
        }

        boolean matches(Key key) {
            return Objects.equals(encoding.get(), key.encoding())
                    && Objects.equals(descendant.get(), key.descendant())
                    && Objects.equals(cidToGid.get(), key.cidToGid())
                    && Objects.equals(program.get(), key.program());
        }

        private static WeakReference<COSBase> weak(COSBase base) {
            return new WeakReference<>(base);
        }
    }

    record Key(COSDictionary font, COSBase encoding, COSBase descendant, COSBase cidToGid, COSBase program) {

        static Key of(COSDictionary dict) {
            COSBase encoding = dict.getDictionaryObject(COSName.ENCODING);
            COSBase descendant = null;
            COSBase cidToGid = null;
            COSArray descendants = dict.getCOSArray(COSName.DESCENDANT_FONTS);
            if (descendants != null && descendants.size() > 0) {
                COSBase first = descendants.getObject(0);
                if (first instanceof COSDictionary desc) {
                    descendant = desc;
                    cidToGid = desc.getDictionaryObject(COSName.CID_TO_GID_MAP);
                }
            }
            COSDictionary holder = descendant instanceof COSDictionary desc ? desc : dict;
            COSBase program = null;
            if (holder.getDictionaryObject(COSName.FONT_DESC) instanceof COSDictionary descriptor) {
                program = descriptor.getDictionaryObject(COSName.FONT_FILE2);
                if (program == null) {
                    program = descriptor.getDictionaryObject(COSName.FONT_FILE3);
                }
                if (program == null) {
                    program = descriptor.getDictionaryObject(COSName.FONT_FILE);
                }
            }
            return new Key(dict, encoding, descendant, cidToGid, program);
        }
    }

    static Lookup shared(PDFont font) {
        Key key;
        COSDictionary dict;
        try {
            dict = font.getCOSObject();
            key = Key.of(dict);
        } catch (RuntimeException e) {
            return Lookup.of(font);
        }
        synchronized (SHARED) {
            SharedEntry entry = SHARED.get(dict);
            if (entry != null && entry.matches(key)) {
                entry.lookup().rebind(font);
                return entry.lookup();
            }
            Lookup lookup = Lookup.of(font);
            if (lookup != null) {
                SHARED.put(dict, SharedEntry.of(key, lookup));
            }
            return lookup;
        }
    }

    private final FontResolver fonts;
    private final Map<COSDictionary, Lookup> lookups = new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<COSDictionary, Lookup> eldest) {
            return size() > MAX_LOOKUPS;
        }
    };

    private final Map<COSDictionary, Optional<CollectionText>> collections = new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<COSDictionary, Optional<CollectionText>> eldest) {
            return size() > MAX_LOOKUPS;
        }
    };

    UnicodeRecovery(FontResolver fonts) {
        this.fonts = fonts;
    }

    String text(TextPosition tp, String unicode) {
        if (unicode == null || tp.getCharacterCodes().length != 1) {
            return unicode;
        }
        if (tp.getFont() instanceof PDType0Font t0) {
            Optional<CollectionText> known = collections.get(t0.getCOSObject());
            if (known == null) {
                known = Optional.ofNullable(CollectionText.of(t0));
                collections.put(t0.getCOSObject(), known);
            }
            String collected = known.isPresent() ? known.get().text(tp.getCharacterCodes()[0], unicode) : null;
            if (collected != null) {
                return collected;
            }
        }
        boolean pua = privateUse(unicode);
        boolean mark = !pua && unicode.codePointCount(0, unicode.length()) == 1;
        if (!pua && !mark) {
            return unicode;
        }
        PDFont font = tp.getFont();
        FontInfo info = fonts.resolve(font);
        if (pua && (info.symbolic() || info.substituted())) {
            return unicode;
        }
        Lookup lookup = lookups.get(font.getCOSObject());
        if (lookup == null) {
            lookup = shared(font);
            if (lookup == null) {
                return unicode;
            }
            lookups.put(font.getCOSObject(), lookup);
        }
        int code = tp.getCharacterCodes()[0];
        if (mark) {
            String drawn = lookup.encoded(code, unicode);
            if (!drawn.isEmpty()) {
                return drawn;
            }
            return !Character.isWhitespace(unicode.codePointAt(0)) && lookup.blank(code) ? " " : unicode;
        }
        String found = lookup.text(code);
        return found == null ? unicode : found;
    }

    static boolean privateUse(String s) {
        if (s == null || s.isEmpty()) {
            return false;
        }
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < 0xE000 || c > 0xF8FF) {
                return false;
            }
        }
        return true;
    }

    static IntFunction<String> programText(PDFont font) {
        Lookup lookup = shared(font);
        return lookup == null ? null : lookup::text;
    }

    static Map<Integer, String> programText(PDType0Font font, int codes) {
        Lookup lookup = shared(font);
        Map<Integer, String> out = new java.util.TreeMap<>();
        if (lookup == null) {
            return out;
        }
        for (int code = 1; code < codes; code++) {
            String text = lookup.text(code);
            if (text != null && !text.isEmpty() && !privateUse(text) && !Character.isISOControl(text.codePointAt(0))) {
                out.put(code, text);
            }
        }
        return out;
    }

    // The font instance is held weakly (rebound on each cache hit): a shared lookup must not pin
    // the document whose font dictionary keys its cache entry.
    private record Lookup(AtomicReference<WeakReference<PDFont>> held,
            TrueTypeFont ttf, CmapSubtable cmap, PostScriptTable post,
            boolean standardOrder, Map<Integer, Boolean> blanks, Map<Integer, String> drawn) {

        static Lookup of(PDFont font) {
            try {
                TrueTypeFont ttf = trueType(font);
                if (ttf == null) {
                    return null;
                }
                Lookup lookup = new Lookup(new AtomicReference<>(
                        new WeakReference<>(font)), ttf, unicodeCmap(ttf), ttf.getPostScript(),
                        standardOrder(ttf), new HashMap<>(), new HashMap<>());
                LOOKUP_BUILDS.incrementAndGet();
                return lookup;
            } catch (IOException | RuntimeException e) {
                return null;
            }
        }

        private PDFont heldFont() {
            WeakReference<PDFont> ref = held.get();
            return ref == null ? null : ref.get();
        }

        synchronized void rebind(PDFont font) {
            if (heldFont() == null) {
                held.set(new WeakReference<>(font));
            }
        }

        // A shared lookup serves fonts from concurrent conversions, so its memo maps and the
        // lazily parsed font tables are only touched under this monitor.
        synchronized String encoded(int code, String unicode) {
            String known = drawn.get(code);
            if (known == null) {
                known = encode(code, unicode);
                drawn.put(code, known);
            }
            return known;
        }

        private String encode(int c, String unicode) {
            try {
                PDFont font = heldFont();
                if (font instanceof PDType0Font t0 && cmap != null) {
                    return composite(t0, c, unicode);
                }
                if (!(font instanceof PDTrueTypeFont tt) || cmap == null || tt.getEncoding() == null) {
                    return "";
                }
                String name = tt.getEncoding().getName(c);
                String u = name == null ? null : GlyphList.getAdobeGlyphList().toUnicode(name);
                if (u == null || u.codePointCount(0, u.length()) != 1 || presentationForm(u.codePointAt(0))) {
                    return "";
                }
                int gid = tt.codeToGID(c);
                if (gid <= 0 || unicode.equals(glyphName(gid))) {
                    return "";
                }
                return cmap.getGlyphId(u.codePointAt(0)) == gid ? u : "";
            } catch (IOException | RuntimeException e) {
                return "";
            }
        }

        private String glyphName(int gid) {
            String name = post == null ? null : post.getName(gid);
            return name == null ? null : GlyphList.getAdobeGlyphList().toUnicode(name);
        }

        private String composite(PDType0Font t0, int code, String unicode) throws IOException {
            int gid = t0.codeToGID(code);
            int said = cmap.getGlyphId(unicode.codePointAt(0));
            if (gid <= 0 || said <= 0 || said == gid) {
                return "";
            }
            List<Integer> own = cmap.getCharCodes(gid);
            if (own == null || own.isEmpty()) {
                return "";
            }
            int cp = own.getFirst();
            return Character.isLetterOrDigit(cp) && !presentationForm(cp) && unshaped(cp) && unshaped(unicode.codePointAt(0))
                    ? Character.toString(cp) : "";
        }

        private static boolean unshaped(int cp) {
            Character.UnicodeScript script = Character.UnicodeScript.of(cp);
            return script == Character.UnicodeScript.LATIN || script == Character.UnicodeScript.GREEK
                    || script == Character.UnicodeScript.CYRILLIC || script == Character.UnicodeScript.COMMON;
        }

        private static boolean presentationForm(int cp) {
            return cp >= 0xFB00 && cp <= 0xFDFF || cp >= 0xFE70 && cp <= 0xFEFF;
        }

        synchronized boolean blank(int code) {
            Boolean known = blanks.get(code);
            if (known == null) {
                known = isBlank(code);
                blanks.put(code, known);
            }
            return known;
        }

        private boolean isBlank(int c) {
            try {
                int gid = gid(c);
                if (gid <= 0 || ttf.getGlyph() == null) {
                    return false;
                }
                GlyphData data = ttf.getGlyph().getGlyph(gid);
                return data == null || data.getPath().getPathIterator(null).isDone();
            } catch (IOException | RuntimeException e) {
                return false;
            }
        }

        private int gid(int code) throws IOException {
            PDFont font = heldFont();
            if (font instanceof PDType0Font t0) {
                return t0.codeToGID(code);
            }
            return font instanceof PDTrueTypeFont tt ? tt.codeToGID(code) : -1;
        }

        synchronized String text(int code) {
            try {
                int gid = gid(code);
                if (gid <= 0) {
                    return null;
                }
                if (cmap != null) {
                    List<Integer> codes = cmap.getCharCodes(gid);
                    if (codes != null && !codes.isEmpty()) {
                        return Character.toString(codes.getFirst());
                    }
                }
                String name = post == null ? null : post.getName(gid);
                if ((name == null || name.startsWith("glyph")) && standardOrder && gid < WGL4Names.NUMBER_OF_MAC_GLYPHS) {
                    name = WGL4Names.getGlyphName(gid);
                }
                String text = name == null ? null : GlyphList.getAdobeGlyphList().toUnicode(name);
                return text == null || privateUse(text) ? null : text;
            } catch (IOException | RuntimeException e) {
                return null;
            }
        }

        private static TrueTypeFont trueType(PDFont font) throws IOException {
            if (font instanceof PDTrueTypeFont tt && tt.isEmbedded()) {
                return tt.getTrueTypeFont();
            }
            if (font instanceof PDType0Font t0 && t0.getDescendantFont() instanceof PDCIDFontType2 cid && t0.isEmbedded()) {
                return cid.getTrueTypeFont();
            }
            return null;
        }

        private static CmapSubtable unicodeCmap(TrueTypeFont ttf) throws IOException {
            CmapTable table = ttf.getCmap();
            if (table == null) {
                return null;
            }
            for (int[] id : UNICODE_CMAPS) {
                CmapSubtable sub = table.getSubtable(id[0], id[1]);
                if (sub != null) {
                    return sub;
                }
            }
            return null;
        }

        private static boolean standardOrder(TrueTypeFont ttf) throws IOException {
            if (ttf.getNumberOfGlyphs() < WGL4Names.NUMBER_OF_MAC_GLYPHS || ttf.getGlyph() == null) {
                return false;
            }
            GlyphData space = ttf.getGlyph().getGlyph(3);
            float em = ttf.getAdvanceWidth(3) / (float) ttf.getUnitsPerEm();
            return (space == null || space.getNumberOfContours() == 0) && em > 0.2f && em < 0.45f;
        }
    }
}

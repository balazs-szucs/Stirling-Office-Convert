package stirling.software.officeconvert.extract;

import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.function.IntFunction;

import org.apache.fontbox.cff.CFFCharset;
import org.apache.fontbox.cff.CFFFont;
import org.apache.fontbox.ttf.CmapSubtable;
import org.apache.fontbox.ttf.CmapTable;
import org.apache.fontbox.ttf.GlyphData;
import org.apache.fontbox.ttf.PostScriptTable;
import org.apache.fontbox.ttf.TrueTypeFont;
import org.apache.fontbox.ttf.WGL4Names;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.pdmodel.font.PDCIDFontType0;
import org.apache.pdfbox.pdmodel.font.PDCIDFontType2;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDTrueTypeFont;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.apache.pdfbox.pdmodel.font.PDType1CFont;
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
        // Symbolic families (Symbol, Wingdings, ...) use PUA codes genuinely.
        // Substituted families (TeX engines, non-office faces) must still
        // recover from the embedded program: pdfTeX/XeTeX/LuaTeX subsets map
        // glyphs without a glyphtounicode/cmap entry to PUA in ToUnicode,
        // and the embedded cmap/charset names are the only reading left.
        if (pua && info.symbolic()) {
            return unicode;
        }
        Lookup lookup = lookups.get(font.getCOSObject());
        if (lookup == null) {
            lookup = Lookup.of(font);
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
        // Code-point based: TeX engines also use the supplementary PUA planes
        // (U+F0000..) for unmapped glyphs, which arrive as surrogate pairs.
        for (int i = 0; i < s.length(); ) {
            int cp = s.codePointAt(i);
            if (!isPrivateUse(cp)) {
                return false;
            }
            i += Character.charCount(cp);
        }
        return true;
    }

    private static boolean isPrivateUse(int cp) {
        return cp >= 0xE000 && cp <= 0xF8FF
                || cp >= 0xF0000 && cp <= 0xFFFFD
                || cp >= 0x100000 && cp <= 0x10FFFD;
    }

    static IntFunction<String> programText(PDFont font) {
        Lookup lookup = Lookup.of(font);
        return lookup == null ? null : lookup::text;
    }

    static Map<Integer, String> programText(PDType0Font font, int codes) {
        Lookup lookup = Lookup.of(font);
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

    private record Lookup(PDFont font, TrueTypeFont ttf, CmapSubtable cmap, PostScriptTable post,
            boolean standardOrder, Map<Integer, Boolean> blanks, Map<Integer, String> drawn,
            CFFCharset cff, Map<String, Integer> cffByName) {

        static Lookup of(PDFont font) {
            try {
                TrueTypeFont ttf = trueType(font);
                if (ttf != null) {
                    return new Lookup(font, ttf, unicodeCmap(ttf), ttf.getPostScript(),
                            standardOrder(ttf), new HashMap<>(), new HashMap<>(), null, null);
                }
                // Bare CFF programs (CIDFontType0C subsets from TeX engines,
                // name-keyed Type1C): the charset names are the only glyph
                // identity left when ToUnicode maps to PUA or is absent.
                // CID-keyed charsets name glyphs cidXXXXX, which yields no
                // reading and correctly falls back to the text map.
                CFFFont cffFont = cffFont(font);
                if (cffFont == null || cffFont.getCharset() == null) {
                    return null;
                }
                CFFCharset charset = cffFont.getCharset();
                Map<String, Integer> byName = font instanceof PDType1CFont ? byName(charset, cffFont) : null;
                return new Lookup(font, null, null, null, false, new HashMap<>(), new HashMap<>(),
                        charset, byName);
            } catch (IOException | RuntimeException e) {
                return null;
            }
        }

        private static Map<String, Integer> byName(CFFCharset charset, CFFFont cffFont) {
            Map<String, Integer> byName = new HashMap<>();
            int glyphs = cffFont.getNumCharStrings();
            for (int gid = 0; gid < glyphs; gid++) {
                String name = charset.getNameForGID(gid);
                if (name != null) {
                    byName.putIfAbsent(name, gid);
                }
            }
            return byName;
        }

        private static CFFFont cffFont(PDFont font) {
            if (font instanceof PDType0Font t0 && t0.isEmbedded()
                    && t0.getDescendantFont() instanceof PDCIDFontType0 cid && cid.isEmbedded()) {
                return cid.getCFFFont();
            }
            if (font instanceof PDType1CFont t1 && t1.isEmbedded()) {
                return t1.getCFFType1Font();
            }
            return null;
        }

        String encoded(int code, String unicode) {
            String known = drawn.get(code);
            if (known == null) {
                known = encode(code, unicode);
                drawn.put(code, known);
            }
            return known;
        }

        private String encode(int c, String unicode) {
            try {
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

        boolean blank(int code) {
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
                if (ttf == null || gid <= 0 || ttf.getGlyph() == null) {
                    return false;
                }
                GlyphData data = ttf.getGlyph().getGlyph(gid);
                return data == null || data.getPath().getPathIterator(null).isDone();
            } catch (IOException | RuntimeException e) {
                return false;
            }
        }

        private int gid(int code) throws IOException {
            return gidFor(code);
        }

        private int gidFor(int code) throws IOException {
            if (font instanceof PDType0Font t0) {
                return t0.codeToGID(code);
            }
            if (font instanceof PDType1CFont t1) {
                if (cffByName == null) {
                    return -1;
                }
                String name = t1.codeToName(code);
                Integer gid = name == null ? null : cffByName.get(name);
                return gid == null ? -1 : gid;
            }
            return ((PDTrueTypeFont) font).codeToGID(code);
        }

        String text(int code) {
            try {
                int gid = gidFor(code);
                if (gid <= 0) {
                    return null;
                }
                if (cmap != null) {
                    List<Integer> codes = cmap.getCharCodes(gid);
                    if (codes != null && !codes.isEmpty() && !isPrivateUse(codes.getFirst())) {
                        return Character.toString(codes.getFirst());
                    }
                    // A cmap that only offers PUA (symbol/icon faces) carries
                    // no reading; fall through to the glyph name.
                }
                String name = cff != null ? cff.getNameForGID(gid)
                        : post == null ? null : post.getName(gid);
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

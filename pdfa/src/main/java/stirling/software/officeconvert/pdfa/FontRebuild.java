package stirling.software.officeconvert.pdfa;

import java.awt.geom.AffineTransform;
import java.awt.geom.GeneralPath;
import java.io.IOException;
import java.io.OutputStream;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import org.apache.fontbox.ttf.TTFParser;
import org.apache.fontbox.ttf.TrueTypeFont;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSFloat;
import org.apache.pdfbox.cos.COSInteger;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.font.PDCIDFont;
import org.apache.pdfbox.pdmodel.font.PDCIDFontType2;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDFontDescriptor;
import org.apache.pdfbox.pdmodel.font.PDSimpleFont;
import org.apache.pdfbox.pdmodel.font.PDTrueTypeFont;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.apache.pdfbox.pdmodel.font.PDVectorFont;
import org.apache.pdfbox.io.RandomAccessReadBuffer;

import stirling.software.officeconvert.extract.CidLookup;
import stirling.software.officeconvert.extract.PdfFiles;

final class FontRebuild {

    enum Mode {
        OWN,
        SUBSTITUTE
    }

    private final PDDocument doc;

    private final PdfALevel level;

    private final boolean hinting;

    private FontRebuild(PDDocument doc, PdfALevel level, boolean hinting) {
        this.doc = doc;
        this.level = level;
        this.hinting = hinting;
    }

    /** What a rebuild says about itself; {@code missing} counts characters drawn as empty glyphs. */
    record Rebuilt(String note, int missing, int invented) {}

    static Rebuilt rebuild(PDDocument doc, PDFont font, Set<Integer> codes, Mode mode, GlyphSource substitute,
            PdfALevel level, int bytesPerCode) throws IOException {
        return new FontRebuild(doc, level, true).run(font, codes, mode, substitute, bytesPerCode);
    }

    static Rebuilt substitute(PDDocument doc, PDFont font, Set<Integer> codes, GlyphSource substitute,
            PdfALevel level, int bytesPerCode, boolean hinting) throws IOException {
        return new FontRebuild(doc, level, hinting).run(font, codes, Mode.SUBSTITUTE, substitute, bytesPerCode);
    }

    private Rebuilt run(PDFont font, Set<Integer> codes, Mode mode, GlyphSource substitute, int bytesPerCode)
            throws IOException {
        String original = font.getName();
        boolean type0 = font instanceof PDType0Font;
        PDCIDFont cid = type0 ? ((PDType0Font) font).getDescendantFont() : null;
        // PDFBox cannot read CFF2 outlines in an OpenType program and loads a substitute
        // glyf font in their place, so ownTrueType would return that substitute. For
        // CFF2 programs the embedded program converts to glyf outlines (WebFonts) and
        // those are the font's own, so they take precedence over the loaded TrueType font.
        TrueTypeFont own = null;
        boolean convertedOwn = false;
        if (mode == Mode.OWN && TrueTypeSanity.cff2Outlines(font.getFontDescriptor())) {
            own = convertedOwnFont(font);
            convertedOwn = own != null;
        }
        if (mode == Mode.OWN && own == null) {
            own = ownTrueType(font);
        }
        TrueTypeWriter w;
        if (mode == Mode.SUBSTITUTE) {
            w = substitute.copies() ? new TrueTypeWriter(substitute.font())
                    : new TrueTypeWriter(substitute.font().getUnitsPerEm());
        } else if (own != null) {
            w = new TrueTypeWriter(own);
        } else {
            w = new TrueTypeWriter(1000);
        }
        if (!hinting) {
            w.dropHinting();
        }
        double scale = w.unitsPerEm() / 1000.0;
        FontProgram type1 = mode == Mode.OWN && own == null ? unloadedType1(font) : null;
        AffineTransform type1Em = type1 == null ? null : unitsOf(type1, w.unitsPerEm());
        TreeMap<Integer, Integer> slots = new TreeMap<>();
        TreeMap<Integer, String> unicode = new TreeMap<>();
        TreeMap<Integer, Float> widths = new TreeMap<>();
        int missing = 0;
        int invented = 0;
        boolean standIn = UnicodeGuess.standIn(font);
        for (int code : codes) {
            PdfFiles.stopIfInterrupted();
            int key = type0 ? CidLookup.cid((PDType0Font) font, code) : code;
            int inherited = type0 ? cid.codeToCID(code) : code;
            String text = UnicodeGuess.of(font, code, type0 ? bytesPerCode : 1);
            if (!ToUnicodeWriter.valid(text) || ToUnicodeWriter.privateUse(text)) {
                String s = ToUnicodeWriter.symbol(text, original, code);
                text = s != null ? s : text;
            }
            String mapped = standIn ? UnicodeGuess.text(font, code, type0 ? bytesPerCode : 1) : text;
            boolean guessed = standIn && ToUnicodeWriter.valid(text) && !text.isBlank() && !ToUnicodeWriter.valid(mapped);
            if (guessed) {
                missing++;
            }
            if (usable(mapped)) {
                unicode.put(code, UnicodeGuess.searchable(font, code, mapped));
            } else if (level.unicode()) {
                String e = UnicodeGuess.extracted(font, code);
                boolean known = usable(e) || e != null && !level.tagged();
                invented += known ? 0 : 1;
                unicode.put(code, known ? e : ToUnicodeWriter.unknown(code, level));
            }
            if (slots.containsKey(key)) {
                continue;
            }
            float width = font.getWidth(code);
            widths.put(code, width);
            int advance = (int) Math.round(width * scale);
            int slot;
            if (mode == Mode.SUBSTITUTE) {
                String name = font instanceof PDSimpleFont s && s.getEncoding() != null ? s.getEncoding().getName(code) : null;
                int gid = substitute.glyph(code, name, text);
                if (gid > 0 && substitute.copies()) {
                    slot = w.addCopy(gid, advance);
                } else {
                    GeneralPath p = gid > 0 ? substitute.outline(gid, w.unitsPerEm()) : null;
                    p = p != null ? p : substitute.fallback(text, w.unitsPerEm());
                    slot = p != null ? w.addOutline(p, advance) : w.addEmpty(advance);
                    // A character nothing could name is lost just the same, so it counts
                    if (p == null && !guessed && (text == null || !text.isBlank())) {
                        missing++;
                    }
                }
            } else if (own != null) {
                int gid = convertedOwn ? convertedGid(font, code, text, own) : ownGid(font, code);
                slot = w.addCopy(gid > 0 && gid < own.getNumberOfGlyphs() ? gid : 0, advance);
            } else if (type1 != null) {
                int gid = type0 ? type1.gidForCid(key) : type1.gid(encodingName(font, code));
                GeneralPath p = gid > 0 && gid < type1.count() ? type1.path(gid, type1Em) : null;
                slot = p == null ? w.addEmpty(advance) : w.addOutline(p, advance);
            } else {
                GeneralPath p = font instanceof PDVectorFont v ? v.getNormalizedPath(code) : null;
                slot = p == null ? w.addEmpty(advance) : w.addOutline(p, advance);
            }
            slots.put(key, slot);
            if (inherited != key && inherited > 0) {
                slots.putIfAbsent(inherited, slot);
            }
        }
        String base = cleanName(type0 ? cid.getBaseFont() : font.getName());
        String name = tag(slots, base) + base;
        TreeMap<Integer, Integer> cmap = new TreeMap<>();
        if (!type0) {
            for (Map.Entry<Integer, Integer> e : slots.entrySet()) {
                cmap.put(0xF000 + e.getKey(), e.getValue());
            }
        }
        byte[] program = w.build(base, cmap, 0);
        COSStream file = doc.getDocument().createCOSStream();
        try (OutputStream out = file.createOutputStream(COSName.FLATE_DECODE)) {
            out.write(program);
        }
        file.setInt(COSName.LENGTH1, program.length);
        COSDictionary fd = descriptor(font.getFontDescriptor(), name, file, w, mode == Mode.SUBSTITUTE ? substitute.font() : own);
        if (type0) {
            updateCid((PDType0Font) font, cid, name, fd, slots);
        } else {
            updateSimple(font, name, fd, codes, widths);
        }
        if (!unicode.isEmpty()) {
            font.getCOSObject().setItem(COSName.TO_UNICODE, ToUnicodeWriter.preserve(doc, unicode, font, type0 ? bytesPerCode : 1));
        }
        String note = mode == Mode.SUBSTITUTE ? cleanName(original) + " as " + substitute.description()
                : null;
        if (missing > 0 && note != null) {
            note += ", " + missing + (missing == 1 ? " character" : " characters") + " not in it";
        }
        return new Rebuilt(note, missing, invented);
    }

    private boolean usable(String text) {
        return ToUnicodeWriter.valid(text) && !(level.tagged() && ToUnicodeWriter.privateUse(text));
    }

    private static FontProgram unloadedType1(PDFont font) throws IOException {
        PDFontDescriptor fd = font.getFontDescriptor();
        if (font.isEmbedded() || fd == null || fd.getFontFile() == null) {
            return null;
        }
        try {
            COSStream s = fd.getFontFile().getCOSObject();
            byte[] data = Decoded.bytes(s, FontProgramBounds.MAX_BYTES, "A font program");
            WebFonts.FontKind kind = WebFonts.sniff(data);
            if (kind == WebFonts.FontKind.TRUETYPE) {
                return null;
            }
            boolean cff = kind == WebFonts.FontKind.CFF;
            FontProgram program = FontProgram.read(data, cff ? kind : WebFonts.FontKind.TYPE1,
                    cff ? -1 : s.getInt(COSName.LENGTH1), cff ? -1 : s.getInt(COSName.LENGTH2));
            program.checkExpansion();
            return program;
        } catch (IOException | RuntimeException e) {
            Decoded.rethrowFatal(e instanceof IOException io ? io : new IOException(e));
            PdfFiles.stopIfInterrupted();
            return null;
        }
    }

    private static AffineTransform unitsOf(FontProgram program, int unitsPerEm) {
        AffineTransform t = AffineTransform.getScaleInstance(unitsPerEm / (double) WebFonts.UNITS_PER_EM,
                unitsPerEm / (double) WebFonts.UNITS_PER_EM);
        t.concatenate(program.toEm());
        return t;
    }

    private static String encodingName(PDFont font, int code) {
        return font instanceof PDSimpleFont s && s.getEncoding() != null ? s.getEncoding().getName(code) : null;
    }

    private static TrueTypeFont ownTrueType(PDFont font) {
        TrueTypeFont t = null;
        if (font instanceof PDTrueTypeFont tt) {
            t = tt.getTrueTypeFont();
        } else if (font instanceof PDType0Font t0 && t0.getDescendantFont() instanceof PDCIDFontType2 c2) {
            t = c2.getTrueTypeFont();
        }
        try {
            return t != null && t.getTableMap().get("glyf") != null && t.getIndexToLocation() != null ? t : null;
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    // The font's own OpenType program converted to glyf outlines, for programs PDFBox
    // cannot draw itself (CFF2). Only SFNT programs with a CFF2 table qualify; every
    // other program keeps its existing outline path. Null when not convertible here.
    private static TrueTypeFont convertedOwnFont(PDFont font) throws IOException {
        PDFontDescriptor fd = font.getFontDescriptor();
        if (fd == null) {
            return null;
        }
        var stream = fd.getFontFile3() != null ? fd.getFontFile3() : fd.getFontFile2();
        if (stream == null) {
            return null;
        }
        byte[] data;
        try {
            data = Decoded.bytes(stream.getCOSObject(), FontProgramBounds.MAX_BYTES, "A font program");
        } catch (IOException | RuntimeException e) {
            PdfFiles.stopIfInterrupted();
            return null;
        }
        if (WebFonts.sniff(data) != WebFonts.FontKind.TRUETYPE || !hasTable(data, "CFF2")) {
            return null;
        }
        try {
            TrueTypeFont parsed = new TTFParser(true)
                    .parse(new RandomAccessReadBuffer(WebFonts.toTrueType(font)));
            return parsed.getTableMap().get("glyf") != null ? parsed : null;
        } catch (IOException | RuntimeException e) {
            PdfFiles.stopIfInterrupted();
            return null;
        }
    }

    private static boolean hasTable(byte[] sfnt, String tag) {
        if (sfnt.length < 12) {
            return false;
        }
        int count = ((sfnt[4] & 0xFF) << 8) | (sfnt[5] & 0xFF);
        if (count == 0 || 12 + 16L * count > sfnt.length) {
            return false;
        }
        for (int i = 0; i < count; i++) {
            int at = 12 + 16 * i;
            if (sfnt[at] == tag.charAt(0) && sfnt[at + 1] == tag.charAt(1)
                    && sfnt[at + 2] == tag.charAt(2) && sfnt[at + 3] == tag.charAt(3)) {
                return true;
            }
        }
        return false;
    }

    // Glyph ids in a converted program follow the converted font's own cmap; a composite
    // font falls back to its CID, which for an OpenType program is the glyph id itself
    // (an OpenType CFF2 table carries no charset of its own).
    private static int convertedGid(PDFont font, int code, String text, TrueTypeFont own) throws IOException {
        if (text != null && text.codePointCount(0, text.length()) == 1) {
            var cmap = own.getUnicodeCmapLookup();
            int gid = cmap == null ? 0 : cmap.getGlyphId(text.codePointAt(0));
            if (gid > 0 && gid < own.getNumberOfGlyphs()) {
                return gid;
            }
        }
        if (font instanceof PDType0Font t0) {
            int cid = CidLookup.cid(t0, code);
            return cid >= 0 && cid < own.getNumberOfGlyphs() ? cid : 0;
        }
        return 0;
    }

    private static int ownGid(PDFont font, int code) throws IOException {
        if (font instanceof PDTrueTypeFont tt) {
            return tt.codeToGID(code);
        }
        return ((PDType0Font) font).codeToGID(code);
    }

    private void updateSimple(PDFont font, String name, COSDictionary fd, Set<Integer> codes, Map<Integer, Float> widths)
            throws IOException {
        COSDictionary dict = font.getCOSObject();
        int first = codes.isEmpty() ? 32 : Integer.MAX_VALUE;
        int last = codes.isEmpty() ? 32 : Integer.MIN_VALUE;
        for (int c : codes) {
            first = Math.min(first, c);
            last = Math.max(last, c);
        }
        COSArray w = new COSArray();
        for (int c = first; c <= last; c++) {
            Float v = widths.get(c);
            float width = v != null ? v : font.getWidth(c);
            w.add(width == Math.rint(width) ? COSInteger.get((long) width) : new COSFloat(width));
        }
        dict.setItem(COSName.SUBTYPE, COSName.TRUE_TYPE);
        dict.setName(COSName.BASE_FONT, name);
        dict.removeItem(COSName.ENCODING);
        dict.setInt(COSName.FIRST_CHAR, first);
        dict.setInt(COSName.LAST_CHAR, last);
        dict.setItem(COSName.WIDTHS, w);
        dict.setItem(COSName.FONT_DESC, fd);
    }

    private void updateCid(PDType0Font font, PDCIDFont cid, String name, COSDictionary fd, TreeMap<Integer, Integer> slots)
            throws IOException {
        COSDictionary d = cid.getCOSObject();
        d.setItem(COSName.SUBTYPE, COSName.CID_FONT_TYPE2);
        d.setName(COSName.BASE_FONT, name);
        d.setItem(COSName.FONT_DESC, fd);
        int max = slots.isEmpty() ? 0 : slots.lastKey();
        byte[] map = new byte[(max + 1) * 2];
        for (Map.Entry<Integer, Integer> e : slots.entrySet()) {
            map[2 * e.getKey()] = (byte) (e.getValue() >> 8);
            map[2 * e.getKey() + 1] = (byte) (int) e.getValue();
        }
        COSStream s = doc.getDocument().createCOSStream();
        try (OutputStream out = s.createOutputStream(COSName.FLATE_DECODE)) {
            out.write(map);
        }
        d.setItem(COSName.CID_TO_GID_MAP, s);
        font.getCOSObject().setName(COSName.BASE_FONT, name);
        if (level.part() == 1) {
            byte[] bits = new byte[max / 8 + 1];
            bits[0] |= (byte) 0x80;
            for (int c : slots.keySet()) {
                bits[c / 8] |= (byte) (1 << (7 - c % 8));
            }
            COSStream set = doc.getDocument().createCOSStream();
            try (OutputStream out = set.createOutputStream(COSName.FLATE_DECODE)) {
                out.write(bits);
            }
            fd.setItem(COSName.CID_SET, set);
        }
    }

    private COSDictionary descriptor(PDFontDescriptor old, String name, COSStream file, TrueTypeWriter w,
            TrueTypeFont metrics) throws IOException {
        COSDictionary fd = new COSDictionary();
        if (old != null) {
            for (Map.Entry<COSName, ?> e : old.getCOSObject().entrySet()) {
                fd.setItem(e.getKey(), old.getCOSObject().getItem(e.getKey()));
            }
        }
        for (COSName k : new COSName[] {COSName.FONT_FILE, COSName.FONT_FILE2, COSName.FONT_FILE3, COSName.CHAR_SET,
                COSName.CID_SET}) {
            fd.removeItem(k);
        }
        fd.setItem(COSName.TYPE, COSName.FONT_DESC);
        fd.setName(COSName.FONT_NAME, name);
        fd.setItem(COSName.FONT_FILE2, file);
        int flags = old == null ? 0 : old.getFlags();
        flags = (flags | 4) & ~32;
        fd.setInt(COSName.FLAGS, flags);
        double k = metrics == null ? 1 : 1000.0 / metrics.getUnitsPerEm();
        if (fd.getDictionaryObject(COSName.FONT_BBOX) == null) {
            COSArray box = new COSArray();
            if (metrics != null && metrics.getHeader() != null) {
                box.add(COSInteger.get(Math.round(metrics.getHeader().getXMin() * k)));
                box.add(COSInteger.get(Math.round(metrics.getHeader().getYMin() * k)));
                box.add(COSInteger.get(Math.round(metrics.getHeader().getXMax() * k)));
                box.add(COSInteger.get(Math.round(metrics.getHeader().getYMax() * k)));
            } else {
                for (int v : new int[] {-200, -300, 1200, 1000}) {
                    box.add(COSInteger.get(v));
                }
            }
            fd.setItem(COSName.FONT_BBOX, box);
        }
        if (fd.getDictionaryObject(COSName.ITALIC_ANGLE) == null) {
            fd.setInt(COSName.ITALIC_ANGLE, 0);
        }
        boolean hhea = metrics != null && metrics.getHorizontalHeader() != null;
        if (fd.getDictionaryObject(COSName.ASCENT) == null) {
            fd.setInt(COSName.ASCENT, hhea ? (int) Math.round(metrics.getHorizontalHeader().getAscender() * k) : 800);
        }
        if (fd.getDictionaryObject(COSName.DESCENT) == null) {
            fd.setInt(COSName.DESCENT, hhea ? (int) Math.round(metrics.getHorizontalHeader().getDescender() * k) : -200);
        }
        if (fd.getDictionaryObject(COSName.CAP_HEIGHT) == null) {
            fd.setInt(COSName.CAP_HEIGHT, 700);
        }
        if (fd.getDictionaryObject(COSName.STEM_V) == null) {
            fd.setInt(COSName.STEM_V, 80);
        }
        return fd;
    }

    static String cleanName(String name) {
        String n = name == null ? "Font" : name.replaceFirst("^[A-Z]{6}\\+", "");
        n = n.replaceAll("[^!-~]", "").replaceAll("[\\[\\](){}<>/%#]", "");
        if (n.length() > 100) {
            n = n.substring(0, 100);
        }
        return n.isEmpty() ? "Font" : n;
    }

    private static String tag(TreeMap<Integer, Integer> slots, String base) {
        long h = (slots.hashCode() * 31L + base.hashCode()) & 0x7FFFFFFFL;
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < 6; i++) {
            b.append((char) ('A' + h % 26));
            h /= 26;
        }
        return b.append('+').toString();
    }
}

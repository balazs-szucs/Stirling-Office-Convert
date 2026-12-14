package stirling.software.officeconvert.pdfa;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import org.apache.fontbox.cff.CFFCIDFont;
import org.apache.fontbox.cff.CFFFont;
import org.apache.fontbox.cff.CFFType1Font;
import org.apache.fontbox.ttf.CmapSubtable;
import org.apache.fontbox.ttf.CmapTable;
import org.apache.fontbox.ttf.IndexToLocationTable;
import org.apache.fontbox.ttf.TrueTypeFont;
import org.apache.fontbox.type1.Type1Font;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.font.PDCIDFont;
import org.apache.pdfbox.pdmodel.font.PDCIDFontType0;
import org.apache.pdfbox.pdmodel.font.PDCIDFontType2;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDFontDescriptor;
import org.apache.pdfbox.pdmodel.font.PDSimpleFont;
import org.apache.pdfbox.pdmodel.font.PDTrueTypeFont;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.apache.pdfbox.pdmodel.font.PDType1CFont;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.encoding.GlyphList;

final class FontCheck {

    enum Verdict {
        OK,
        REBUILD,
        SUBSTITUTE
    }

    private FontCheck() {}

    static Verdict check(PDFont font, Set<Integer> codes, PdfALevel level) {
        try {
            if (font instanceof PDType0Font t0) {
                PDCIDFont cid = t0.getDescendantFont();
                if (cid == null || !embedded(cid.getFontDescriptor()) || t0.isDamaged() || isDamaged(cid)) {
                    return Verdict.SUBSTITUTE;
                }
                if (!TrueTypeSanity.sane(cid.getFontDescriptor())
                        || level.part() == 1 && TrueTypeSanity.cffOutlines(cid.getFontDescriptor())) {
                    return Verdict.REBUILD;
                }
                COSBase encoding = t0.getCOSObject().getDictionaryObject(COSName.ENCODING);
                if (cid instanceof PDCIDFontType0 && CMapFixer.maxCid(encoding) > CMapFixer.MAX_CID) {
                    return Verdict.REBUILD;
                }
                return verdict(font, codes);
            }
            if (!(font instanceof PDSimpleFont simple)) {
                return Verdict.OK;
            }
            if (!embedded(font.getFontDescriptor()) || font.isDamaged()) {
                return Verdict.SUBSTITUTE;
            }
            if (font instanceof PDTrueTypeFont tt && (!TrueTypeSanity.sane(tt.getFontDescriptor())
                    || level.part() == 1 && TrueTypeSanity.cffOutlines(tt.getFontDescriptor())
                    || !trueTypeEncodingOk(tt, simple, level))) {
                return Verdict.REBUILD;
            }
            return verdict(font, codes);
        } catch (IOException | RuntimeException e) {
            return Verdict.SUBSTITUTE;
        }
    }

    static boolean embedded(PDFontDescriptor fd) {
        return fd != null && (fd.getFontFile() != null || fd.getFontFile2() != null || fd.getFontFile3() != null);
    }

    static boolean isDamaged(PDCIDFont cid) {
        return cid instanceof PDCIDFontType2 t2 ? t2.isDamaged() : cid instanceof PDCIDFontType0 t0 && t0.isDamaged();
    }

    // A program with no glyph for a used code cannot be rebuilt from itself:
    // REBUILD copies blank slots and strict readers (e-readers) draw nothing
    // while extraction keeps working. Substitution supplies real outlines;
    // width-only damage stays a rebuild, which copies the program's outlines.
    private static Verdict verdict(PDFont font, Set<Integer> codes) throws IOException {
        if (glyphsAndWidths(font, codes)) {
            return Verdict.OK;
        }
        for (int code : codes) {
            if (code != 0 && !present(font, code)) {
                return Verdict.SUBSTITUTE;
            }
        }
        return Verdict.REBUILD;
    }

    private static boolean glyphsAndWidths(PDFont font, Set<Integer> codes) throws IOException {
        StrictGlyphs strict = null;
        if (font instanceof PDTrueTypeFont tt) {
            PDFontDescriptor fd = tt.getFontDescriptor();
            strict = StrictGlyphs.of(tt.getCOSObject(), fd != null && fd.isSymbolic(), tt.getTrueTypeFont());
            if (strict == null) {
                return false;
            }
        }
        for (int code : codes) {
            if (!present(font, code)) {
                return false;
            }
            if (strict != null && strict.gid(code) != ((PDTrueTypeFont) font).codeToGID(code)) {
                return false;
            }
            float dict = font.getWidth(code);
            double program = programWidth(font, code);
            if (!(Math.abs(dict - program) <= 1)) {
                return false;
            }
            if (font instanceof PDType1Font && !(font instanceof PDType1CFont) && Math.abs(dict - (long) program) > 1) {
                return false;
            }
        }
        return true;
    }

    static double programWidth(PDFont font, int code) throws IOException {
        Double exact = null;
        List<Number> matrix = null;
        if (font instanceof PDType1CFont c) {
            CFFType1Font cff = c.getCFFType1Font();
            exact = type2Width(cff.getCharStringBytes(), cff.nameToGID(c.codeToName(code)), cff.getPrivateDict());
            matrix = cff.getFontMatrix();
        } else if (font instanceof PDType1Font t1 && t1.getType1Font() != null) {
            Type1Font type1 = t1.getType1Font();
            exact = Type1Width.of(type1.getCharStringsDict().get(t1.codeToName(code)));
            matrix = type1.getFontMatrix();
        } else if (font instanceof PDType0Font t0 && t0.getDescendantFont() instanceof PDCIDFontType0 c0
                && c0.getCFFFont() instanceof CFFCIDFont cid) {
            int gid = c0.codeToGID(code);
            int fd = cid.getFdSelect() == null ? 0 : cid.getFdSelect().getFDIndex(gid);
            List<Map<String, Object>> privates = cid.getPrivDicts();
            exact = fd < 0 || fd >= privates.size() ? null : type2Width(cid.getCharStringBytes(), gid, privates.get(fd));
            matrix = cid.getFontMatrix();
            List<Map<String, Object>> dicts = cid.getFontDicts();
            Object own = fd >= 0 && fd < dicts.size() ? dicts.get(fd).get("FontMatrix") : null;
            Object first = dicts.isEmpty() ? null : dicts.get(0).get("FontMatrix");
            if (exact != null && !Objects.equals(own, first)) {
                return Double.NaN;
            }
        }
        if (exact == null || matrix == null || matrix.isEmpty()) {
            return font.getWidthFromFont(code);
        }
        double scale = matrix.get(0).doubleValue();
        return (float) scale == 0.001f ? exact : exact * scale * 1000;
    }

    private static Double type2Width(List<byte[]> charStrings, int gid, Map<String, Object> priv) {
        if (gid < 0 || gid >= charStrings.size() || priv == null) {
            return null;
        }
        Double operand = Type2Width.operand(charStrings.get(gid));
        if (operand == null) {
            return null;
        }
        return Double.isNaN(operand) ? number(priv.get("defaultWidthX")) : number(priv.get("nominalWidthX")) + operand;
    }

    private static double number(Object o) {
        return o instanceof Number n ? n.doubleValue() : 0;
    }

    static boolean present(PDFont font, int code) throws IOException {
        if (font instanceof PDTrueTypeFont tt) {
            int gid = tt.codeToGID(code);
            TrueTypeFont ttf = tt.getTrueTypeFont();
            return gid > 0 && ttf != null && gid < ttf.getNumberOfGlyphs()
                    && outlinePresent(ttf, gid, spaceLike(tt, code, ttf, gid));
        }
        if (font instanceof PDType1Font t1) {
            String name = t1.codeToName(code);
            return !".notdef".equals(name) && t1.hasGlyph(name);
        }
        if (font instanceof PDType1CFont c) {
            String name = c.codeToName(code);
            return !".notdef".equals(name) && c.hasGlyph(name);
        }
        if (font instanceof PDType0Font t0) {
            PDCIDFont cid = t0.getDescendantFont();
            if (cid instanceof PDCIDFontType2 t2) {
                int gid = t2.codeToGID(code);
                TrueTypeFont ttf = t2.getTrueTypeFont();
                return gid > 0 && ttf != null && gid < ttf.getNumberOfGlyphs()
                        && outlinePresent(ttf, gid, spaceLike(t0, code, ttf, gid));
            }
            if (cid instanceof PDCIDFontType0 c0) {
                int gid = c0.codeToGID(code);
                CFFFont cff = c0.getCFFFont();
                return gid > 0 && cff != null && gid < cff.getNumCharStrings();
            }
        }
        return false;
    }

    // An empty glyf slot still has a gid, cmap entry and advance width, so
    // range and width checks pass while strict readers draw nothing: that is
    // how a broken subset ships a used glyph. Space is the one legitimate
    // empty outline. Programs without glyf/loca (CFF outlines) have no slot
    // lengths to judge by and keep the range verdict.
    private static boolean outlinePresent(TrueTypeFont ttf, int gid, boolean spaceLike) throws IOException {
        IndexToLocationTable loca = ttf.getIndexToLocation();
        long[] offsets = loca == null ? null : loca.getOffsets();
        if (offsets == null || gid + 1 >= offsets.length) {
            return true;
        }
        return spaceLike || offsets[gid + 1] > offsets[gid];
    }

    private static boolean spaceLike(PDTrueTypeFont tt, int code, TrueTypeFont ttf, int gid) throws IOException {
        try {
            if (tt.getEncoding() != null && "space".equals(tt.getEncoding().getName(code))) {
                return true;
            }
        } catch (RuntimeException e) {
            // fall through to the unicode/cmap checks
        }
        return blankLike(tt, code, ttf, gid);
    }

    private static boolean spaceLike(PDType0Font t0, int code, TrueTypeFont ttf, int gid) throws IOException {
        return blankLike(t0, code, ttf, gid);
    }

    // Blank codepoints legitimately ship empty outlines: spaces, zero-width
    // joiners, variation selectors. Rebuilt symbolic fonts map codes through
    // a PUA cmap (F000+code) with no Encoding, so space is only visible via
    // ToUnicode or the (3,x) cmap reverse mapping.
    private static boolean blankLike(PDFont font, int code, TrueTypeFont ttf, int gid) throws IOException {
        try {
            String u = font.toUnicode(code);
            if (u != null && u.codePoints().allMatch(cp -> blankOk(cp))) {
                return true;
            }
        } catch (RuntimeException e) {
            // fall through to the cmap check
        }
        CmapTable cmap = ttf.getCmap();
        if (cmap == null) {
            return false;
        }
        for (CmapSubtable sub : cmap.getCmaps()) {
            List<Integer> codes = sub.getCharCodes(gid);
            if (codes != null) {
                for (int cp : codes) {
                    if (blankOk(cp)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private static boolean blankOk(int cp) {
        return cp == 0x20 || cp == 0xA0 || cp == 0xAD || cp == 0x180E || cp == 0x202F || cp == 0x205F
                || cp == 0x2060 || cp == 0x3000 || cp == 0xFEFF || cp >= 0x2000 && cp <= 0x200F
                || cp >= 0xFE00 && cp <= 0xFE0F || cp >= 0xE0100 && cp <= 0xE01EF;
    }

    private static boolean trueTypeEncodingOk(PDTrueTypeFont tt, PDSimpleFont simple, PdfALevel level)
            throws IOException {
        COSDictionary dict = tt.getCOSObject();
        PDFontDescriptor fd = tt.getFontDescriptor();
        boolean symbolic = fd != null && fd.isSymbolic();
        CmapTable cmap = tt.getTrueTypeFont().getCmap();
        CmapSubtable[] subs = cmap == null ? new CmapSubtable[0] : cmap.getCmaps();
        COSBase enc = dict.getDictionaryObject(COSName.ENCODING);
        if (symbolic) {
            if (enc != null) {
                return false;
            }
            if (subs.length == 1 && level.part() < 4) {
                return true;
            }
            return level.part() > 1 && (cmap.getSubtable(3, 0) != null
                    || level.part() == 4 && cmap.getSubtable(1, 0) != null);
        }
        if (cmap == null || cmap.getSubtable(3, 1) == null && cmap.getSubtable(1, 0) == null) {
            return false;
        }
        if (enc instanceof COSName n) {
            return COSName.WIN_ANSI_ENCODING.equals(n) || COSName.MAC_ROMAN_ENCODING.equals(n);
        }
        if (level.part() == 1 || !(enc instanceof COSDictionary d)) {
            return false;
        }
        COSBase base = d.getDictionaryObject(COSName.BASE_ENCODING);
        if (!(COSName.WIN_ANSI_ENCODING.equals(base) || COSName.MAC_ROMAN_ENCODING.equals(base))) {
            return false;
        }
        COSArray diff = ContentGraph.array(d.getDictionaryObject(COSName.DIFFERENCES));
        if (diff == null) {
            return true;
        }
        if (cmap.getSubtable(3, 1) == null) {
            return false;
        }
        for (int i = 0; i < diff.size(); i++) {
            if (diff.getObject(i) instanceof COSName g && GlyphList.getAdobeGlyphList().toUnicode(g.getName()) == null) {
                return false;
            }
        }
        return simple.getEncoding() != null;
    }
}

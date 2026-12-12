package stirling.software.officeconvert.extract;

import java.util.Locale;
import java.util.regex.Pattern;
import java.util.Map;
import java.util.WeakHashMap;

import org.apache.fontbox.ttf.NamingTable;
import org.apache.fontbox.ttf.TrueTypeFont;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.pdmodel.font.PDCIDFont;
import org.apache.pdfbox.pdmodel.font.PDCIDFontType2;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDFontDescriptor;
import org.apache.pdfbox.pdmodel.font.PDTrueTypeFont;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.apache.pdfbox.pdmodel.font.PDType3Font;
public final class FontResolver {

    private final Map<COSDictionary, FontInfo> cache = new WeakHashMap<>();
    private COSDictionary lastFont;
    private FontInfo lastInfo;
    private final UnmappedGlyphs unmapped = new UnmappedGlyphs(TextPositions.GLYPHS);
    private Boolean namelessSerif;

    UnmappedGlyphs unmapped() {
        return unmapped;
    }

    public FontInfo resolve(PDFont font) {
        if (font == null) {
            return FontInfo.DEFAULT;
        }
        COSDictionary key = font.getCOSObject();
        if (key == lastFont) {
            return lastInfo;
        }
        FontInfo info = cache.get(key);
        if (info == null) {
            info = compute(font);
            cache.put(key, info);
        }
        lastFont = key;
        lastInfo = info;
        return info;
    }

    private static final Pattern WEB_MATH = Pattern.compile("(mathjax|katex|mjxtex|mjxzero|mjxc-tex).*");

    private FontInfo compute(PDFont font) {
        String ps = FontNames.stripSubset(font.getName());
        if (ps == null) {
            ps = "";
        }
        PDFontDescriptor fd = font.getFontDescriptor();
        if (ps.isBlank() && font instanceof PDType3Font && fd != null && fd.getFontName() != null) {
            String described = FontNames.stripSubset(fd.getFontName());
            if (described != null && WEB_MATH.matcher(described.toLowerCase(Locale.ROOT)).matches()) {
                ps = described;
            }
        }
        String style = FontNames.stylePart(ps);
        if (style.isEmpty()) {
            style = FontNames.camelStyle(ps);
        }
        String lowerPs = ps.toLowerCase(Locale.ROOT);

        String candidate = null;
        if (fd != null && fd.getFontFamily() != null && isSane(fd.getFontFamily())) {
            candidate = fd.getFontFamily();
        }
        if (candidate == null) {
            candidate = embeddedFamily(font);
        }
        String family = FontNames.family(candidate, ps);
        boolean unnamed = family == null || family.isBlank() || font instanceof PDType3Font && ps.isBlank();
        if (unnamed) {
            family = fd != null && fd.isFixedPitch() ? "Courier New" : "Times New Roman";
        }

        boolean bold = FontNames.styleIsBold(style) || texBold(lowerPs);
        boolean italic = FontNames.styleIsItalic(style) || texItalic(lowerPs);
        if (fd != null) {
            bold |= fd.isForceBold() || fd.getFontWeight() >= 600;
            italic |= !texSymbols(ps, family) && (fd.isItalic() || Math.abs(fd.getItalicAngle()) > 4);
        }
        String lowerFamily = family.toLowerCase(Locale.ROOT);
        if (lowerFamily.contains("black") || lowerFamily.contains("bold")) {
            bold = true;
        }
        Boolean embeddedBold = embeddedBold(font);
        if (embeddedBold != null) {
            bold = embeddedBold;
        }
        boolean ocrFont = lowerPs.startsWith("glyphless");
        boolean mono = !ocrFont && (FontNames.looksMono(family) || fd != null && fd.isFixedPitch());
        boolean symbolic = FontNames.isSymbolFamily(family);
        mono |= !ocrFont && !symbolic && (unnamed || placeholder(lowerPs)) && GlyphShapes.fixedPitch(font);
        boolean serif = !mono && (FontNames.looksSerif(family) || fd != null && fd.isSerif());
        boolean substituted = FontNames.isTexFont(ps) && !"Cambria Math".equals(family);
        if (!symbolic && (unnamed || !FontNames.isOfficeFont(family))) {
            Boolean shapes = mono || italic || ocrFont || FontNames.isTexFont(ps) ? null : GlyphShapes.serifs(font);
            if (unnamed) {
                shapes = shapes != null ? (namelessSerif = shapes) : namelessSerif;
            }
            if (shapes == null && !mono && TexControlCodes.pkFont(font)) {
                shapes = true;
            }
            serif = shapes != null ? shapes : serif;
            boolean narrow = !mono && !serif && GlyphShapes.condensed(font, bold);
            family = mono ? "Courier New" : serif ? "Times New Roman" : narrow ? "Arial Narrow" : "Arial";
            substituted = true;
        }
        boolean exact = !substituted && !symbolic && font.isEmbedded() && FontNames.isOfficeFont(family);
        return new FontInfo(family, bold, italic, serif, mono, symbolic, ps, substituted, FontNames.isSmallCaps(ps),
                FontNames.isIconFont(ps), exact);
    }

    private static boolean placeholder(String ps) {
        return ps.replace("cairofont", "").replace("font", "").replaceAll("[^a-z]", "").length() < 3;
    }

    private static boolean texSymbols(String ps, String family) {
        return FontNames.isTexFont(ps) && "Cambria Math".equals(family);
    }

    private static boolean texBold(String ps) {
        return ps.matches("adv[a-z]*[0-9a-f]+\\.(b|bi|ib)") || ps.matches("(cm|ec|sf|tc)(bx|b|ssbx|ssdc)[a-z]*[0-9]*")
                || ps.startsWith("cmbx");
    }

    private static boolean texItalic(String ps) {
        return ps.matches("adv[a-z]*[0-9a-f]+\\.(i|bi|ib)") || ps.matches("(cm|ec|sf|tc)(ti|sl|mi|bxti|bxsl|itt|ssi|u)[0-9]*")
                || ps.matches("cmmib?[0-9]*");
    }

    private static boolean isSane(String name) {
        if (name.length() < 2 || name.length() > 64) {
            return false;
        }
        int letters = 0;
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (Character.isLetter(c)) {
                letters++;
            } else if (c != ' ' && c != '-' && !Character.isDigit(c)) {
                return false;
            }
        }
        return letters >= 2;
    }

    /**
     * Bold-ness of the embedded font program itself, or {@code null} when no
     * TrueType program with an OS/2 table is embedded (or the program is a
     * variable font, whose OS/2 weight describes only the default instance).
     * Renderers paint the embedded outlines, so when this is known it wins
     * over the font dictionary's name, {@code /FontWeight} and
     * {@code /ForceBold}: a regular program under a "Bold" dictionary entry
     * must not be re-drawn bold (and vice versa).
     */
    public static Boolean embeddedBold(PDFont font) {
        try {
            TrueTypeFont ttf = embeddedTtf(font);
            if (ttf == null || ttf.getTableMap().containsKey("fvar")) {
                return null;
            }
            var os2 = ttf.getOS2Windows();
            if (os2 != null && os2.getWeightClass() > 0) {
                return os2.getWeightClass() >= 600;
            }
            var head = ttf.getHeader();
            return head == null ? null : (head.getMacStyle() & 1) != 0;
        } catch (Exception e) {
            return null;
        }
    }

    private static TrueTypeFont embeddedTtf(PDFont font) throws java.io.IOException {
        if (font == null || !font.isEmbedded()) {
            return null;
        }
        if (font instanceof PDTrueTypeFont tt) {
            return tt.getTrueTypeFont();
        }
        if (font instanceof PDType0Font t0) {
            PDCIDFont cid = t0.getDescendantFont();
            if (cid instanceof PDCIDFontType2 cid2) {
                return cid2.getTrueTypeFont();
            }
        }
        return null;
    }

    private static String embeddedFamily(PDFont font) {
        try {
            TrueTypeFont ttf = embeddedTtf(font);
            if (ttf == null) {
                return null;
            }
            NamingTable naming = ttf.getNaming();
            if (naming == null) {
                return null;
            }
            String family = naming.getFontFamily();
            return family != null && isSane(family) ? family : null;
        } catch (Exception e) {
            return null;
        }
    }
}

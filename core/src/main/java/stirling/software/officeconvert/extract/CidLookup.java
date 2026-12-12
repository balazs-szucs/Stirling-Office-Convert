package stirling.software.officeconvert.extract;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

import org.apache.fontbox.cmap.CMap;
import org.apache.fontbox.cmap.CMapParser;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.io.RandomAccessReadBuffer;
import org.apache.pdfbox.pdmodel.font.PDCIDFont;
import org.apache.pdfbox.pdmodel.font.PDCIDSystemInfo;
import org.apache.pdfbox.pdmodel.font.PDType0Font;

public final class CidLookup {

    private static final Map<String, Optional<CMap>> OWN_ENTRIES = new ConcurrentHashMap<>();

    private CidLookup() {}

    public static int cid(PDType0Font font, int code) {
        int inherited = font.codeToCID(code);
        if (!(font.getCOSObject().getDictionaryObject(COSName.ENCODING) instanceof COSName name)) {
            return inherited;
        }
        CMap own = OWN_ENTRIES.computeIfAbsent(name.getName(), CidLookup::ownEntries).orElse(null);
        if (own == null) {
            return inherited;
        }
        int length = code > 0xFFFFFF ? 4 : code > 0xFFFF ? 3 : code > 0xFF ? 2 : 1;
        int cid = own.toCID(code, length);
        return cid > 0 ? cid : inherited;
    }

    private static final Set<String> CJK_ORDERINGS = Set.of("GB1", "CNS1", "Japan1", "Korea1");

    private static final Map<String, Optional<CMap>> UCS2_ENTRIES = new ConcurrentHashMap<>();

    /**
     * Predefined-CMap fallback for Type0/CID fonts with no ToUnicode mapping: the selected
     * character collection (see {@code ordering}) fixes each CID's Unicode value, so the bundled
     * {@code Adobe-<Ordering>-UCS2} CMap answers directly. PDFBox only loads that map when a
     * {@code Adobe-<Ordering>-<Supplement>} CMap exists in its resources; newer supplements
     * (e.g. Adobe-GB1-6 in XeLaTeX/Hiragino PDFs) miss and leave {@code getCMapUCS2()} null,
     * which drops every CJK glyph. The supplement is therefore ignored here.
     */
    public static String predefined(PDType0Font font, int code) {
        try {
            String ordering = ordering(font);
            if (ordering == null) {
                return null;
            }
            CMap ucs2 = UCS2_ENTRIES.computeIfAbsent(ordering, CidLookup::ucs2).orElse(null);
            if (ucs2 == null) {
                return null;
            }
            int cid = cid(font, code);
            if (cid <= 0) {
                return null;
            }
            String t = ucs2.toUnicode(cid);
            return t == null || t.indexOf('\uFFFD') >= 0 || !pairedSurrogates(t) ? null : t;
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static final Pattern UNICODE_NAME =
            Pattern.compile("Uni(GB|JIS|KS|CNS)[A-Za-z0-9]*-(UCS2|UTF16)(-HW)?-[HV]");

    private static final Pattern ADOBE_NAME = Pattern.compile("Adobe-(GB1|CNS1|Japan1|Korea1)-\\d+");

    /**
     * Collection selection for the predefined UCS2 map. A collection-explicit Encoding name
     * (a {@code UniGB/UniJIS/UniKS/UniCNS} Unicode CMap or an {@code Adobe-<Ordering>-<Supplement>}
     * CMap) outranks the descendant CIDSystemInfo: that Encoding presupposes its own collection
     * when it maps codes to CIDs, so a descendant ROS that disagrees is the lying party (MuPDF
     * reads such pairs through the descendant and emits wrong-collection text, poppler drops
     * them). Otherwise the descendant ROS wins, then the Encoding CMap's own ROS.
     */
    private static String ordering(PDType0Font font) {
        String named = namedOrdering(font.getCOSObject().getNameAsString(COSName.ENCODING));
        if (named != null) {
            return named;
        }
        PDCIDFont descendant = font.getDescendantFont();
        PDCIDSystemInfo info = descendant == null ? null : descendant.getCIDSystemInfo();
        if (info != null && "Adobe".equals(info.getRegistry()) && CJK_ORDERINGS.contains(info.getOrdering())) {
            return info.getOrdering();
        }
        CMap encoding = font.getCMap();
        return encoding != null && "Adobe".equals(encoding.getRegistry())
                && CJK_ORDERINGS.contains(encoding.getOrdering()) ? encoding.getOrdering() : null;
    }

    private static String namedOrdering(String name) {
        if (name == null) {
            return null;
        }
        var uni = UNICODE_NAME.matcher(name);
        if (uni.matches()) {
            return switch (uni.group(1)) {
                case "GB" -> "GB1";
                case "JIS" -> "Japan1";
                case "KS" -> "Korea1";
                default -> "CNS1";
            };
        }
        var adobe = ADOBE_NAME.matcher(name);
        return adobe.matches() ? adobe.group(1) : null;
    }

    private static Optional<CMap> ucs2(String ordering) {
        try {
            return Optional.of(new CMapParser().parsePredefined("Adobe-" + ordering + "-UCS2"));
        } catch (IOException | RuntimeException e) {
            return Optional.empty();
        }
    }

    private static final Pattern UNICODE_CMAP = Pattern.compile("Uni[A-Za-z0-9]+-(UCS2|UTF16)(-HW)?-[HV]");

    /** Unicode CMaps carry the text in the code itself; the CID round trip would lose some of it. */
    public static String text(PDType0Font font, int code) {
        String cmap = font.getCOSObject().getNameAsString(COSName.ENCODING);
        String t;
        if (cmap != null && UNICODE_CMAP.matcher(cmap).matches()) {
            t = (code & 0xFFFF0000) == 0 ? String.valueOf((char) code)
                    : new String(new char[] {(char) (code >>> 16), (char) code});
            if (privateUse(t)) {
                String collected = predefined(font, code);
                if (collected == null && font.getCMapUCS2() != null) {
                    collected = font.getCMapUCS2().toUnicode(cid(font, code));
                }
                t = collected != null && !privateUse(collected) ? collected : t;
            }
        } else {
            t = predefined(font, code);
            if (t == null) {
                try {
                    t = font.getCMapUCS2() != null ? font.getCMapUCS2().toUnicode(cid(font, code))
                            : font.toUnicode(code);
                } catch (RuntimeException e) {
                    return null;
                }
            }
        }
        return t == null || t.indexOf('\uFFFD') >= 0 || !pairedSurrogates(t) ? null : t;
    }

    private static boolean privateUse(String t) {
        int cp = t.codePointAt(0);
        return t.length() == Character.charCount(cp) && Character.getType(cp) == Character.PRIVATE_USE;
    }

    private static boolean pairedSurrogates(String t) {
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            if (Character.isHighSurrogate(c) && i + 1 < t.length() && Character.isLowSurrogate(t.charAt(i + 1))) {
                i++;
            } else if (Character.isSurrogate(c)) {
                return false;
            }
        }
        return true;
    }

    /**
     * A selected Adobe CJK collection (see {@code ordering}) fixes each CID's meaning, so its
     * UCS2 map is the spec's own answer.
     */
    public static boolean adobe(PDType0Font font) {
        return ordering(font) != null;
    }

    static Optional<CMap> ownEntries(String name) {
        if (name.contains("/") || name.contains("..") || name.startsWith("Identity-")) {
            return Optional.empty();
        }
        try (InputStream in = CMap.class.getResourceAsStream("/org/apache/fontbox/cmap/" + name)) {
            if (in == null) {
                return Optional.empty();
            }
            String text = new String(in.readAllBytes(), StandardCharsets.ISO_8859_1);
            if (!text.contains("usecmap")) {
                return Optional.empty();
            }
            String alone = text.replaceAll("/[^\\s/]+\\s+usecmap", "");
            return Optional.of(new CMapParser().parse(
                    new RandomAccessReadBuffer(alone.getBytes(StandardCharsets.ISO_8859_1))));
        } catch (IOException | RuntimeException e) {
            return Optional.empty();
        }
    }
}

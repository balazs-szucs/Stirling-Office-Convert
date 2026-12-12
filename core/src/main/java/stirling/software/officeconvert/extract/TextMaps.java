package stirling.software.officeconvert.extract;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HexFormat;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSObject;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.font.PDCIDFontType2;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDFontFactory;
import org.apache.pdfbox.pdmodel.font.PDType0Font;

final class TextMaps {

    private static final Log LOG = LogFactory.getLog(TextMaps.class);
    private static final int MAX_DEPTH = 6;
    private static final int MAX_CODES = 0x10000;
    private static final int BLOCK = 100;
    private static final HexFormat HEX = HexFormat.of().withUpperCase();

    private TextMaps() {}

    static void seed(PDDocument doc) {
        Set<COSDictionary> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        for (PDPage page : doc.getPages()) {
            try {
                PDResources resources = page.getResources();
                visit(doc, resources == null ? null : resources.getCOSObject(), seen, 0);
                appearances(doc, page, seen);
            } catch (RuntimeException e) {
                LOG.debug("Page resources left as they are", e);
            }
        }
    }

    private static void appearances(PDDocument doc, PDPage page, Set<COSDictionary> seen) {
        COSArray annots = page.getCOSObject().getCOSArray(COSName.ANNOTS);
        if (annots == null) {
            return;
        }
        for (int i = 0; i < annots.size(); i++) {
            if (!(annots.getObject(i) instanceof COSDictionary annot)
                    || !(annot.getDictionaryObject(COSName.AP) instanceof COSDictionary ap)) {
                continue;
            }
            COSBase normal = ap.getDictionaryObject(COSName.N);
            if (normal instanceof COSStream stream) {
                visit(doc, stream.getCOSDictionary(COSName.RESOURCES), seen, 1);
            } else if (normal instanceof COSDictionary states) {
                for (COSName state : states.keySet()) {
                    if (states.getDictionaryObject(state) instanceof COSStream stream) {
                        visit(doc, stream.getCOSDictionary(COSName.RESOURCES), seen, 1);
                    }
                }
            }
        }
    }

    private static void visit(PDDocument doc, COSDictionary resources, Set<COSDictionary> seen, int depth) {
        if (resources == null || depth > MAX_DEPTH || !seen.add(resources)) {
            return;
        }
        COSDictionary fonts = resources.getCOSDictionary(COSName.FONT);
        if (fonts != null) {
            for (COSName name : fonts.keySet()) {
                COSBase item = fonts.getItem(name);
                COSBase base = item instanceof COSObject o ? o.getObject() : item;
                if (base instanceof COSDictionary font && seen.add(font)) {
                    seed(doc, item, font);
                }
            }
        }
        for (COSName kind : new COSName[] {COSName.XOBJECT, COSName.PATTERN}) {
            COSDictionary children = resources.getCOSDictionary(kind);
            if (children == null) {
                continue;
            }
            for (COSName name : children.keySet()) {
                if (children.getDictionaryObject(name) instanceof COSDictionary child) {
                    visit(doc, child.getCOSDictionary(COSName.RESOURCES), seen, depth + 1);
                }
            }
        }
    }

    private static void seed(PDDocument doc, COSBase ref, COSDictionary dict) {
        if (!COSName.TYPE0.equals(dict.getCOSName(COSName.SUBTYPE))) {
            return;
        }
        COSName encoding = dict.getCOSName(COSName.ENCODING);
        if (!COSName.IDENTITY_H.equals(encoding) && !COSName.IDENTITY_V.equals(encoding)) {
            return;
        }
        try {
            PDFont font = PDFontFactory.createFont(dict);
            if (!(font instanceof PDType0Font t0) || !t0.isEmbedded() || !(t0.getDescendantFont() instanceof PDCIDFontType2 cid)
                    || cid.getTrueTypeFont() == null) {
                return;
            }
            Map<Integer, String> program = UnicodeRecovery.programText(t0, codes(cid));
            if (program.isEmpty()) {
                return;
            }
            Map<Integer, String> text = dict.containsKey(COSName.TO_UNICODE)
                    ? repaired(t0, program, codes(cid))
                    : program;
            if (text == null || text.isEmpty()) {
                return;
            }
            COSStream map = doc.getDocument().createCOSStream();
            try (OutputStream out = map.createOutputStream()) {
                out.write(cmap(text).getBytes(StandardCharsets.US_ASCII));
            }
            dict.setItem(COSName.TO_UNICODE, map);
            if (ref instanceof COSObject indirect && doc.getResourceCache() != null) {
                doc.getResourceCache().put(indirect, (PDFont) null);
            }
        } catch (IOException | RuntimeException e) {
            LOG.debug("No text map read from the font program", e);
        }
    }

    /**
     * A present {@code /ToUnicode} is normally trusted, but some producers (XeLaTeX/xdvipdfmx
     * pipelines in particular) ship one that maps the Latin range to private-use, control or
     * systematically shifted code points while the embedded program still knows the glyphs.
     * Entries with unusable destinations (private-use, control, replacement) are traded
     * for the program's text. Wholesale replacement needs stronger evidence, graded by
     * where the program text came from: a cmap carried by the font condemns a map that
     * disagrees on half the shared codes, while inferred names condemn only a map that
     * disagrees almost everywhere inside the ASCII core of the standard order. Codes the
     * program cannot name (for example CJK glyphs past the standard Latin order) always
     * keep their existing destination.
     */
    private static Map<Integer, String> repaired(PDType0Font t0, Map<Integer, String> program, int codes)
            throws IOException {
        // Read the map from its stream rather than through the font object: a font
        // created or cached earlier may carry a map generated at load time, not the
        // stream now declared. If the stream cannot be read, the existing map is left
        // untouched: replacing a map we cannot see with program guesses would lose
        // every code the program cannot name.
        COSBase tu = t0.getCOSObject().getDictionaryObject(COSName.TO_UNICODE);
        if (!(tu instanceof COSStream stream)) {
            return null;
        }
        org.apache.fontbox.cmap.CMap existing;
        try (java.io.InputStream in = stream.createInputStream()) {
            existing = new org.apache.fontbox.cmap.CMapParser().parse(
                    new org.apache.pdfbox.io.RandomAccessReadBuffer(in.readAllBytes()));
        } catch (RuntimeException e) {
            LOG.debug("Existing text map left as it is", e);
            return null;
        }
        Map<Integer, String> merged = new java.util.TreeMap<>();
        for (int code = 1; code < codes; code++) {
            String dest = existing.toUnicode(code);
            if (dest != null && !dest.isEmpty()) {
                merged.put(code, dest);
            }
        }
        int overlap = 0;
        int agree = 0;
        boolean coreOrder = true;
        Map<Integer, String> fixes = new java.util.TreeMap<>();
        for (Map.Entry<Integer, String> e : program.entrySet()) {
            String dest = merged.get(e.getKey());
            if (dest == null) {
                continue;
            }
            overlap++;
            if (dest.equals(e.getValue())) {
                agree++;
            } else if (unusable(dest)) {
                fixes.put(e.getKey(), e.getValue());
            }
            if (coreOrder) {
                int gid = t0.codeToGID(e.getKey());
                coreOrder = gid > 0 && gid < 128;
            }
        }
        // Wholesale replacement needs wholesale evidence. A cmap inside the program is
        // the font's own statement, so disagreement on half the shared codes condemns
        // the map. Glyph names and the standard order are inferences: fonts whose order
        // merely looks standard past the ASCII core, and identity maps written over
        // Unicode codes, both disagree with them while being right, so there the map is
        // condemned only by near-total disagreement inside that core.
        boolean systematic = UnicodeRecovery.programFromCmap(t0)
                ? overlap >= 8 && agree * 2 < overlap
                : overlap >= 16 && agree * 10 <= overlap && coreOrder;
        if (systematic) {
            merged.putAll(program);
            return merged;
        }
        if (fixes.isEmpty()) {
            return null;
        }
        merged.putAll(fixes);
        return merged;
    }

    private static boolean unusable(String dest) {
        if (dest.isEmpty() || dest.indexOf('\uFFFD') >= 0 || UnicodeRecovery.privateUse(dest)) {
            return true;
        }
        int cp = dest.codePointAt(0);
        return Character.isISOControl(cp) && cp != '\t';
    }

    private static int codes(PDCIDFontType2 cid) throws IOException {
        COSBase map = cid.getCOSObject().getDictionaryObject(COSName.CID_TO_GID_MAP);
        if (map instanceof COSStream stream) {
            try (java.io.InputStream in = stream.createInputStream()) {
                return Math.min(MAX_CODES, in.readAllBytes().length / 2);
            }
        }
        return Math.min(MAX_CODES, cid.getTrueTypeFont().getNumberOfGlyphs());
    }

    private static String cmap(Map<Integer, String> text) {
        StringBuilder sb = new StringBuilder("/CIDInit /ProcSet findresource begin\n12 dict begin\nbegincmap\n")
                .append("/CIDSystemInfo << /Registry (Adobe) /Ordering (UCS) /Supplement 0 >> def\n")
                .append("/CMapName /Adobe-Identity-UCS def\n/CMapType 2 def\n")
                .append("1 begincodespacerange\n<0000> <FFFF>\nendcodespacerange\n");
        int left = text.size();
        int inBlock = 0;
        for (Map.Entry<Integer, String> e : text.entrySet()) {
            if (inBlock == 0) {
                sb.append(Math.min(BLOCK, left)).append(" beginbfchar\n");
            }
            sb.append('<').append(HEX.toHexDigits((char) e.getKey().intValue())).append("> <");
            for (char c : e.getValue().toCharArray()) {
                sb.append(HEX.toHexDigits(c));
            }
            sb.append(">\n");
            left--;
            if (++inBlock == BLOCK || left == 0) {
                sb.append("endbfchar\n");
                inBlock = 0;
            }
        }
        return sb.append("endcmap\nCMapName currentdict /CMap defineresource pop\nend\nend\n").toString();
    }
}

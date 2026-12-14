package stirling.software.officeconvert.extract;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.lang.ref.WeakReference;
import java.util.Collections;
import java.util.HexFormat;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.atomic.AtomicLong;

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

    // Synthesized text maps by font identity (see UnicodeRecovery.Key), shared across readers and
    // passes on the same loaded font objects and scoped to the owning document: the map key is the
    // font dictionary held weakly, with the key's other components confirmed weakly (see
    // UnicodeRecovery), so entries die with their document instead of pinning it. An empty string
    // marks a scan that found no usable text, so such a font is not rescanned on every pass.
    private static final Map<COSDictionary, SeededEntry> SEEDED =
            Collections.synchronizedMap(new WeakHashMap<>());

    private record SeededEntry(WeakReference<COSBase> encoding, WeakReference<COSBase> descendant,
            WeakReference<COSBase> cidToGid, WeakReference<COSBase> program, String map) {

        static SeededEntry of(UnicodeRecovery.Key key, String map) {
            return new SeededEntry(weak(key.encoding()), weak(key.descendant()), weak(key.cidToGid()),
                    weak(key.program()), map);
        }

        boolean matches(UnicodeRecovery.Key key) {
            return Objects.equals(encoding.get(), key.encoding())
                    && Objects.equals(descendant.get(), key.descendant())
                    && Objects.equals(cidToGid.get(), key.cidToGid())
                    && Objects.equals(program.get(), key.program());
        }

        private static WeakReference<COSBase> weak(COSBase base) {
            return new WeakReference<>(base);
        }
    }

    // Counts full seed scans run; tests use the delta to prove a font is scanned once
    static final AtomicLong SEED_BUILDS = new AtomicLong();

    static long seedBuilds() {
        return SEED_BUILDS.get();
    }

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
        if (!COSName.TYPE0.equals(dict.getCOSName(COSName.SUBTYPE)) || dict.containsKey(COSName.TO_UNICODE)) {
            return;
        }
        COSName encoding = dict.getCOSName(COSName.ENCODING);
        if (!COSName.IDENTITY_H.equals(encoding) && !COSName.IDENTITY_V.equals(encoding)) {
            return;
        }
        UnicodeRecovery.Key key = null;
        try {
            key = UnicodeRecovery.Key.of(dict);
        } catch (RuntimeException e) {
            LOG.debug("No text map cache key for the font", e);
        }
        try {
            String seenMap = null;
            if (key != null) {
                synchronized (SEEDED) {
                    SeededEntry seen = SEEDED.get(dict);
                    if (seen != null && seen.matches(key)) {
                        seenMap = seen.map();
                    }
                }
            }
            if (seenMap != null) {
                if (!seenMap.isEmpty()) {
                    writeTextMap(doc, ref, dict, seenMap);
                }
                return;
            }
            PDFont font = PDFontFactory.createFont(dict);
            if (!(font instanceof PDType0Font t0) || !t0.isEmbedded() || !(t0.getDescendantFont() instanceof PDCIDFontType2 cid)
                    || cid.getTrueTypeFont() == null) {
                return;
            }
            SEED_BUILDS.incrementAndGet();
            Map<Integer, String> text = UnicodeRecovery.programText(t0, codes(cid));
            String built = text.isEmpty() ? "" : cmap(text);
            if (key != null) {
                synchronized (SEEDED) {
                    SEEDED.put(dict, SeededEntry.of(key, built));
                }
            }
            if (!built.isEmpty()) {
                writeTextMap(doc, ref, dict, built);
            }
        } catch (IOException | RuntimeException e) {
            LOG.debug("No text map read from the font program", e);
        }
    }

    private static void writeTextMap(PDDocument doc, COSBase ref, COSDictionary dict, String cmap) throws IOException {
        COSStream map = doc.getDocument().createCOSStream();
        try (OutputStream out = map.createOutputStream()) {
            out.write(cmap.getBytes(StandardCharsets.US_ASCII));
        }
        dict.setItem(COSName.TO_UNICODE, map);
        if (ref instanceof COSObject indirect && doc.getResourceCache() != null) {
            doc.getResourceCache().put(indirect, (PDFont) null);
        }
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

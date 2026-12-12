package stirling.software.officeconvert.extract;

import java.util.ArrayDeque;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;

import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSNumber;
import org.apache.pdfbox.cos.COSString;
import org.apache.pdfbox.pdmodel.PDDocument;

/**
 * Alternative text by marked-content id, read from the structure tree. A tagged PDF
 * (the form Adobe Acrobat writes: Tags panel, Figure element, Alternate Text) keeps
 * the text on the Figure structure element's /Alt entry and refers to the painted
 * image only by MCID, so the content stream alone cannot recover it. The walk mirrors
 * the pdfa module's StructTree: /Alt (else /ActualText) of the element owning an
 * MCID, inherited from ancestors when the element itself carries none; keyed by the
 * page dictionary the MCID belongs to. Elements are accepted whatever their role
 * type: a role-mapped Figure is the norm, but an /Alt on the owning element is the
 * producer's statement about that content either way.
 */
final class FigureAlts {

    private static final COSName ALT = COSName.getPDFName("Alt");

    private static final COSName MCR = COSName.getPDFName("MCR");

    private static final int MAX_VISITS = 1_000_000;

    private FigureAlts() {}

    static Map<COSDictionary, Map<Integer, String>> read(PDDocument document) {
        try {
            return walk(document);
        } catch (RuntimeException e) {
            // A malformed structure tree costs the alt texts, never the conversion
            return Map.of();
        }
    }

    private static Map<COSDictionary, Map<Integer, String>> walk(PDDocument document) {
        var root = document.getDocumentCatalog().getStructureTreeRoot();
        if (root == null) {
            return Map.of();
        }
        Map<COSDictionary, Map<Integer, String>> out = new IdentityHashMap<>();
        Set<COSBase> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        // Entries: {node, owning element, page, inherited alt}
        Deque<Object[]> stack = new ArrayDeque<>();
        stack.push(new Object[] {root.getCOSObject().getDictionaryObject(COSName.K), null, null, null});
        int visits = 0;
        while (!stack.isEmpty() && visits++ < MAX_VISITS) {
            Object[] top = stack.pop();
            COSBase b = (COSBase) top[0];
            COSDictionary parent = (COSDictionary) top[1];
            COSDictionary page = (COSDictionary) top[2];
            String inherited = (String) top[3];
            if (b instanceof COSArray a) {
                if (!seen.add(a)) {
                    continue;
                }
                for (int i = a.size() - 1; i >= 0; i--) {
                    stack.push(new Object[] {a.getObject(i), parent, page, inherited});
                }
                continue;
            }
            if (b instanceof COSNumber n && parent != null && page != null) {
                String alt = text(parent, ALT);
                if (alt == null) {
                    alt = text(parent, COSName.ACTUAL_TEXT);
                }
                if (alt == null) {
                    alt = inherited;
                }
                if (alt != null) {
                    out.computeIfAbsent(page, p -> new HashMap<>()).putIfAbsent(n.intValue(), alt);
                }
                continue;
            }
            if (!(b instanceof COSDictionary d) || !seen.add(d)) {
                continue;
            }
            COSDictionary pg = d.getDictionaryObject(COSName.PG) instanceof COSDictionary p ? p : null;
            COSDictionary here = pg != null ? pg : page;
            if (MCR.equals(d.getCOSName(COSName.TYPE))) {
                if (parent != null && here != null && d.getDictionaryObject(COSName.MCID) instanceof COSNumber n) {
                    String alt = text(parent, ALT);
                    if (alt == null) {
                        alt = text(parent, COSName.ACTUAL_TEXT);
                    }
                    if (alt == null) {
                        alt = inherited;
                    }
                    if (alt != null) {
                        out.computeIfAbsent(here, p -> new HashMap<>()).putIfAbsent(n.intValue(), alt);
                    }
                }
                continue;
            }
            if (d.getDictionaryObject(COSName.S) == null) {
                continue;
            }
            String own = text(d, ALT);
            if (own == null) {
                own = text(d, COSName.ACTUAL_TEXT);
            }
            COSBase k = d.getDictionaryObject(COSName.K);
            if (k != null) {
                stack.push(new Object[] {k, d, here, own != null ? own : inherited});
            }
        }
        return out;
    }

    private static String text(COSDictionary d, COSName key) {
        return d.getDictionaryObject(key) instanceof COSString s && !s.getString().strip().isEmpty()
                ? s.getString().strip()
                : null;
    }
}

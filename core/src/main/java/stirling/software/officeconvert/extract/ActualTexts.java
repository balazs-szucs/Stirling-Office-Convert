package stirling.software.officeconvert.extract;

import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;

import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSInteger;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSObject;
import org.apache.pdfbox.pdmodel.PDDocument;

final class ActualTexts {

    private static final int MAX_VISITED = 200_000;

    private static final int MAX_DEPTH = 64;

    private ActualTexts() {}

    static Map<COSDictionary, Map<Integer, String>> of(PDDocument doc) {
        Map<COSDictionary, Map<Integer, String>> out = new HashMap<>();
        try {
            COSDictionary catalog = doc.getDocumentCatalog().getCOSObject();
            COSBase rootBase = catalog.getDictionaryObject(COSName.STRUCT_TREE_ROOT);
            if (!(rootBase instanceof COSDictionary root)) {
                return out;
            }
            Set<COSDictionary> seen = Collections.newSetFromMap(new IdentityHashMap<>());
            walk(root.getDictionaryObject(COSName.K), null, null, out, seen, 0);
        } catch (RuntimeException e) {
        }
        return out;
    }

    private static void walk(
            COSBase node,
            String actual,
            COSDictionary page,
            Map<COSDictionary, Map<Integer, String>> out,
            Set<COSDictionary> seen,
            int depth) {
        if (node == null || depth > MAX_DEPTH || seen.size() > MAX_VISITED) {
            return;
        }
        if (node instanceof COSInteger mcid) {
            put(out, page, mcid.intValue(), actual);
            return;
        }
        if (node instanceof COSArray array) {
            for (COSBase kid : array) {
                walk(kid, actual, page, out, seen, depth + 1);
            }
            return;
        }
        if (node instanceof COSObject ref) {
            walk(ref.getObject(), actual, page, out, seen, depth + 1);
            return;
        }
        if (!(node instanceof COSDictionary dict)) {
            return;
        }
        if (!seen.add(dict)) {
            return;
        }
        String text = dict.getString(COSName.ACTUAL_TEXT);
        if (text == null) {
            text = actual;
        }
        COSDictionary pg = pageOf(dict, page);
        if (COSName.MCR.equals(dict.getCOSName(COSName.TYPE))) {
            put(out, pg, dict.getInt(COSName.MCID), text);
            return;
        }
        walk(dict.getDictionaryObject(COSName.K), text, pg, out, seen, depth + 1);
    }

    private static COSDictionary pageOf(COSDictionary dict, COSDictionary inherited) {
        COSBase base = dict.getDictionaryObject(COSName.PG);
        if (base instanceof COSObject ref) {
            base = ref.getObject();
        }
        return base instanceof COSDictionary pg ? pg : inherited;
    }

    private static void put(
            Map<COSDictionary, Map<Integer, String>> out, COSDictionary page, int mcid, String actual) {
        if (page == null || mcid < 0 || actual == null) {
            return;
        }
        out.computeIfAbsent(page, p -> new HashMap<>()).putIfAbsent(mcid, actual);
    }
}

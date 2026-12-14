package stirling.software.officeconvert.lineart;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.Collections;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.Set;

import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSObject;
import org.apache.pdfbox.pdmodel.PDDocument;

final class Signed {

    private static final COSName BYTE_RANGE = COSName.getPDFName("ByteRange");

    private Signed() {}

    /**
     * True when any dictionary reachable from the trailer is a signature dictionary, including
     * signature dictionaries no form field or {@code /Perms} entry owns (orphans, {@code /DSS}
     * entries, document timestamps): rewriting the file would leave their {@code /ByteRange} stale.
     */
    static boolean is(PDDocument document) throws IOException {
        Set<COSBase> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        Deque<COSBase> stack = new ArrayDeque<>();
        stack.push(document.getDocument().getTrailer());
        while (!stack.isEmpty()) {
            COSBase base = stack.pop();
            if (base instanceof COSObject reference) {
                base = reference.getObject();
            }
            if (base == null || !(base instanceof COSDictionary || base instanceof COSArray) || !seen.add(base)) {
                continue;
            }
            LineArt.checkpoint();
            if (base instanceof COSDictionary dict) {
                if (signature(dict)) {
                    return true;
                }
                for (COSBase value : dict.getValues()) {
                    if (value != null) {
                        stack.push(value);
                    }
                }
            } else {
                for (COSBase entry : (COSArray) base) {
                    if (entry != null) {
                        stack.push(entry);
                    }
                }
            }
        }
        return false;
    }

    private static boolean signature(COSDictionary dict) {
        return COSName.SIG.equals(dict.getCOSName(COSName.TYPE))
                || COSName.DOC_TIME_STAMP.equals(dict.getCOSName(COSName.TYPE)) || dict.containsKey(BYTE_RANGE);
    }
}

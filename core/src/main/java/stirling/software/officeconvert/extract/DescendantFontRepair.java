package stirling.software.officeconvert.extract;

import java.util.ArrayDeque;
import java.util.Collections;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.Set;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSObject;
import org.apache.pdfbox.pdmodel.DefaultResourceCache;
import org.apache.pdfbox.pdmodel.PDDocument;

/** A Type0 font whose descendant font object was deleted (or blanked) cannot be built at all: PDFBox refuses it with */
final class DescendantFontRepair {

    private static final Log LOG = LogFactory.getLog(DescendantFontRepair.class);

    private DescendantFontRepair() {}

    static void run(PDDocument doc) {
        Set<COSBase> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        Deque<COSBase> todo = new ArrayDeque<>();
        todo.push(doc.getDocument().getTrailer());
        int repaired = 0;
        while (!todo.isEmpty()) {
            COSBase next = todo.pop();
            if (next instanceof COSObject reference) {
                try {
                    next = reference.getObject();
                } catch (RuntimeException e) {
                    continue;
                }
            }
            if (next == null || !seen.add(next)) {
                continue;
            }
            if (next instanceof COSArray array) {
                for (int i = 0; i < array.size(); i++) {
                    todo.push(array.get(i));
                }
            } else if (next instanceof COSDictionary dictionary) {
                if (substitute(dictionary)) {
                    repaired++;
                }
                todo.addAll(dictionary.getValues());
            }
        }
        if (repaired > 0) {
            doc.setResourceCache(new DefaultResourceCache());
            LOG.debug("Substituted a stand-in descendant for " + repaired + " Type0 font(s)"
                    + " whose descendant font object is gone");
        }
    }

    private static boolean substitute(COSDictionary font) {
        if (!COSName.TYPE0.equals(font.getCOSName(COSName.SUBTYPE))
                || font.getDictionaryObject(COSName.TO_UNICODE) == null) {
            return false;
        }
        COSArray descendants = font.getCOSArray(COSName.DESCENDANT_FONTS);
        if (descendants != null && descendants.size() != 0
                && descendants.getObject(0) instanceof COSDictionary) {
            return false;
        }
        COSDictionary descendant = new COSDictionary();
        descendant.setItem(COSName.TYPE, COSName.FONT);
        descendant.setItem(COSName.SUBTYPE, COSName.CID_FONT_TYPE2);
        COSBase baseFont = font.getItem(COSName.BASE_FONT);
        descendant.setItem(COSName.BASE_FONT,
                baseFont instanceof COSName ? baseFont : COSName.getPDFName("Fallback"));
        COSDictionary systemInfo = new COSDictionary();
        systemInfo.setString(COSName.REGISTRY, "Adobe");
        systemInfo.setString(COSName.ORDERING, "Identity");
        systemInfo.setInt(COSName.SUPPLEMENT, 0);
        descendant.setItem(COSName.getPDFName("CIDSystemInfo"), systemInfo);
        descendant.setInt(COSName.DW, 1000);
        if (descendants == null || descendants.size() == 0) {
            descendants = new COSArray();
            descendants.add(descendant);
            font.setItem(COSName.DESCENDANT_FONTS, descendants);
        } else {
            descendants.set(0, descendant);
        }
        return true;
    }
}

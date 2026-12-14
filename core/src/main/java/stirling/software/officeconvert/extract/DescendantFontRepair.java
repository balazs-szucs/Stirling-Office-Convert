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

    // Counts whole-graph walks run; tests use the delta to prove healthy documents never walk.
    static final java.util.concurrent.atomic.AtomicLong WALKS = new java.util.concurrent.atomic.AtomicLong();

    static void run(PDDocument doc) {
        if (!type0LoadFailureVisible(doc)) {
            return;
        }
        WALKS.incrementAndGet();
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

    /**
     * Whether a Type0 font reachable from some page's resources would fail to load: it carries a
     * ToUnicode (so its text is recoverable) but its descendant font is absent or blanked, which
     * is exactly what PDFBox refuses to build. The whole object graph is walked only when this
     * probe fires; fonts reachable only outside page/form resources (for example an AcroForm
     * default-resources font) do not trigger the walk, a documented residual of the gate.
     */
    private static boolean type0LoadFailureVisible(PDDocument doc) {
        try {
            Set<COSDictionary> seen = Collections.newSetFromMap(new IdentityHashMap<>());
            Deque<COSDictionary> todo = new ArrayDeque<>();
            for (org.apache.pdfbox.pdmodel.PDPage page : doc.getPages()) {
                if (page.getResources() != null) {
                    todo.push(page.getResources().getCOSObject());
                }
            }
            while (!todo.isEmpty()) {
                COSDictionary resources = todo.pop();
                if (resources == null || !seen.add(resources)) {
                    continue;
                }
                if (resources.getDictionaryObject(COSName.FONT) instanceof COSDictionary fonts) {
                    for (COSBase font : fonts.getValues()) {
                        if (font instanceof COSObject ref) {
                            font = ref.getObject();
                        }
                        if (font instanceof COSDictionary dict && needsSubstitute(dict)) {
                            return true;
                        }
                    }
                }
                for (COSName category : new COSName[] {COSName.XOBJECT, COSName.PATTERN}) {
                    if (resources.getDictionaryObject(category) instanceof COSDictionary entries) {
                        for (COSBase entry : entries.getValues()) {
                            if (entry instanceof COSObject ref) {
                                entry = ref.getObject();
                            }
                            if (entry instanceof COSDictionary dict
                                    && dict.getDictionaryObject(COSName.RESOURCES) instanceof COSDictionary nested) {
                                todo.push(nested);
                            }
                        }
                    }
                }
            }
            return false;
        } catch (RuntimeException e) {
            // The probe itself could not walk the page tree (broken tree, encryption quirks):
            // fall back to the repair walk this gate exists to avoid on healthy documents.
            return true;
        }
    }

    private static boolean needsSubstitute(COSDictionary font) {
        if (!COSName.TYPE0.equals(font.getCOSName(COSName.SUBTYPE))
                || font.getDictionaryObject(COSName.TO_UNICODE) == null) {
            return false;
        }
        COSArray descendants = font.getCOSArray(COSName.DESCENDANT_FONTS);
        return descendants == null || descendants.size() == 0
                || !(descendants.getObject(0) instanceof COSDictionary);
    }

    private static boolean substitute(COSDictionary font) {
        if (!needsSubstitute(font)) {
            return false;
        }
        COSArray descendants = font.getCOSArray(COSName.DESCENDANT_FONTS);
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

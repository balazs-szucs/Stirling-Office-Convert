package stirling.software.officeconvert.optimize;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSObject;

import stirling.software.officeconvert.extract.PdfFiles;

/**
 * Lists widget fields missing from the AcroForm {@code /Fields} list, in place
 * before the rewrite indexes the document. Page-tree shape, counts and types
 * are left to the rewrite's own page-tree repair, which replaces missing or
 * looping entries with blank pages to meet the declared count. Documents the
 * rewrite refuses (signed) are copied from the original bytes by the caller,
 * so in-memory edits cannot leak into output.
 */
final class StructureRepair {

    private static final int MAX_DEPTH = 64;

    private static final COSName WIDGET = COSName.getPDFName("Widget");

    private static final COSName T = COSName.getPDFName("T");

    private final List<COSDictionary> leaves = new ArrayList<>();

    private boolean changed;

    private StructureRepair() {}

    static List<String> run(org.apache.pdfbox.pdmodel.PDDocument doc) throws IOException {
        COSDictionary catalog = doc.getDocumentCatalog().getCOSObject();
        if (catalog == null) {
            return List.of();
        }
        StructureRepair repair = new StructureRepair();
        repair.collectLeaves(catalog);
        repair.acroForm(catalog);
        if (!repair.changed) {
            return List.of();
        }
        return List.of("Listed widget fields missing from the AcroForm field list");
    }

    private void collectLeaves(COSDictionary catalog) throws IOException {
        COSDictionary root = dict(catalog.getItem(COSName.PAGES));
        if (root == null || array(root.getDictionaryObject(COSName.KIDS)) == null) {
            return;
        }
        walk(root, 0, Collections.newSetFromMap(new IdentityHashMap<>()));
    }

    private void walk(COSDictionary dict, int depth, Set<COSDictionary> path) throws IOException {
        if ((depth & 15) == 0) {
            PdfFiles.stopIfInterrupted();
        }
        if (depth > MAX_DEPTH || !path.add(dict)) {
            return;
        }
        COSArray kids = array(dict.getDictionaryObject(COSName.KIDS));
        if (kids == null) {
            path.remove(dict);
            leaves.add(dict);
            return;
        }
        for (int i = 0; i < kids.size(); i++) {
            COSDictionary kid = dict(kids.get(i));
            if (kid != null) {
                walk(kid, depth + 1, path);
            }
        }
        path.remove(dict);
    }

    private void acroForm(COSDictionary catalog) {
        if (leaves.isEmpty()) {
            return;
        }
        // Top-level field for every widget reachable from a page, in page order.
        List<COSBase> tops = new ArrayList<>();
        List<COSDictionary> topDicts = new ArrayList<>();
        Set<COSDictionary> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        for (COSDictionary leaf : leaves) {
            COSArray annots = array(leaf.getDictionaryObject(COSName.ANNOTS));
            if (annots == null) {
                continue;
            }
            for (int i = 0; i < annots.size(); i++) {
                COSBase annotItem = annots.get(i);
                COSDictionary annot = dict(annotItem);
                if (annot == null || !WIDGET.equals(annot.getCOSName(COSName.SUBTYPE))) {
                    continue;
                }
                COSBase topItem = annotItem;
                COSDictionary top = annot;
                Set<COSDictionary> climb = Collections.newSetFromMap(new IdentityHashMap<>());
                climb.add(top);
                while (true) {
                    COSBase parentItem = top.getItem(COSName.PARENT);
                    COSDictionary parent = dict(parentItem);
                    if (parent == null || !climb.add(parent)) {
                        break;
                    }
                    top = parent;
                    topItem = parentItem;
                }
                if ((top.containsKey(COSName.FT) || top.containsKey(T)) && seen.add(top)) {
                    tops.add(topItem);
                    topDicts.add(top);
                }
            }
        }
        if (tops.isEmpty()) {
            return;
        }
        COSDictionary form = dict(catalog.getItem(COSName.ACRO_FORM));
        COSArray fields = form == null ? null : array(form.getDictionaryObject(COSName.FIELDS));
        Set<COSDictionary> listed = Collections.newSetFromMap(new IdentityHashMap<>());
        if (fields != null) {
            for (int i = 0; i < fields.size(); i++) {
                COSDictionary field = dict(fields.get(i));
                if (field != null) {
                    listed.add(field);
                }
            }
        }
        List<COSBase> missing = new ArrayList<>();
        for (int i = 0; i < tops.size(); i++) {
            if (!listed.contains(topDicts.get(i))) {
                missing.add(tops.get(i));
            }
        }
        if (missing.isEmpty()) {
            return;
        }
        if (form == null) {
            form = new COSDictionary();
            catalog.setItem(COSName.ACRO_FORM, form);
            fields = null;
        }
        if (fields == null) {
            fields = new COSArray();
            form.setItem(COSName.FIELDS, fields);
        }
        fields.addAll(missing);
        changed = true;
    }

    private static COSBase resolve(COSBase base) {
        for (int i = 0; i < 16 && base instanceof COSObject ref; i++) {
            base = ref.getObject();
        }
        return base;
    }

    private static COSDictionary dict(COSBase base) {
        COSBase resolved = resolve(base);
        return resolved instanceof COSDictionary dict ? dict : null;
    }

    private static COSArray array(COSBase base) {
        return base instanceof COSArray array ? array : null;
    }
}

package stirling.software.officeconvert.extract;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.Collections;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.Set;

import org.apache.commons.logging.Log;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSObject;
import org.apache.pdfbox.pdmodel.PDDocument;

/** Finds PDF JavaScript (document name tree, open action, triggers and link/annotation actions) without ever running
 * it: PDFBox holds a JavaScript action as inert data, and no code here evaluates it. Conversions to formats that
 * cannot keep JavaScript report it through {@link Warnings} rather than dropping it silently. */
public final class JavaScriptActions {

    private static final COSName JS = COSName.getPDFName("JS");

    private static final int MAX_VISITS = 100_000;

    private JavaScriptActions() {}

    private static final class Found {

        private boolean document;

        private boolean page;

        private boolean annotation;

        private boolean any() {
            return document || page || annotation;
        }
    }

    /** Whether the document carries any JavaScript action, in a name tree, an open action, a trigger or an annotation. */
    public static boolean hasJavaScript(PDDocument doc) throws IOException {
        return scan(doc).any();
    }

    /** Whether an action (following its {@code /Next} chain) or a trigger dictionary holds a JavaScript action. */
    public static boolean containsJavaScript(COSBase actionOrTriggers) throws IOException {
        COSDictionary d = dict(actionOrTriggers);
        if (d == null) {
            return false;
        }
        return inAction(actionOrTriggers) || inTriggers(d);
    }

    /** Reports each place the document carries JavaScript as left out of a conversion that cannot keep it. */
    public static void warnLeftOut(PDDocument doc, Log log) throws IOException {
        Found found = scan(doc);
        if (found.document) {
            Warnings.leftOut(log, "Document JavaScript was left out; it was not run");
        }
        if (found.page) {
            Warnings.leftOut(log, "Page JavaScript triggers were left out; they were not run");
        }
        if (found.annotation) {
            Warnings.leftOut(log, "JavaScript actions on links, annotations or form fields were left out; they were not run");
        }
    }

    private static Found scan(PDDocument doc) throws IOException {
        Found found = new Found();
        COSDictionary catalog = dict(doc.getDocumentCatalog().getCOSObject());
        if (catalog == null) {
            return found;
        }
        try {
            COSDictionary names = dict(catalog.getDictionaryObject(COSName.NAMES));
            found.document = names != null && hasEntries(dict(names.getDictionaryObject(COSName.JAVA_SCRIPT)), 0,
                    Collections.newSetFromMap(new IdentityHashMap<>()));
        } catch (RuntimeException ignored) {
            // a damaged name tree carries no readable JavaScript; the conversion reports the damage itself
        }
        found.document |= safe(() -> inAction(catalog.getDictionaryObject(COSName.OPEN_ACTION)));
        found.document |= safe(() -> inTriggers(dict(catalog.getDictionaryObject(COSName.AA))));
        for (org.apache.pdfbox.pdmodel.PDPage page : doc.getPages()) {
            PdfFiles.stopIfInterrupted();
            COSDictionary p = page.getCOSObject();
            found.page |= safe(() -> inTriggers(dict(p.getDictionaryObject(COSName.AA))));
            if (!found.annotation) {
                found.annotation = annotations(p);
            }
            if (found.page && found.annotation) {
                // keep scanning: the document level is already decided and pages only repeat these two answers,
                // but a later page cannot add a category, so there is nothing left to find
                break;
            }
        }
        if (!found.annotation) {
            found.annotation = outlines(catalog) || fields(catalog);
        }
        return found;
    }

    private static boolean annotations(COSDictionary page) throws IOException {
        COSArray array = array(page.getDictionaryObject(COSName.ANNOTS));
        if (array == null) {
            return false;
        }
        int n = Math.min(array.size(), MAX_VISITS);
        for (int i = 0; i < n; i++) {
            if ((i & 4095) == 4095) {
                PdfFiles.stopIfInterrupted();
            }
            COSDictionary annot = dict(array.getObject(i));
            if (annot == null) {
                continue;
            }
            if (safe(() -> inAction(annot.getDictionaryObject(COSName.A)))
                    || safe(() -> inTriggers(dict(annot.getDictionaryObject(COSName.AA))))) {
                return true;
            }
        }
        return false;
    }

    private static boolean outlines(COSDictionary catalog) throws IOException {
        COSDictionary root = dict(catalog.getDictionaryObject(COSName.OUTLINES));
        Set<COSDictionary> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        Deque<COSDictionary> stack = new ArrayDeque<>();
        if (root != null) {
            stack.add(root);
        }
        int visits = 0;
        while (!stack.isEmpty() && visits++ < MAX_VISITS) {
            if ((visits & 4095) == 4095) {
                PdfFiles.stopIfInterrupted();
            }
            COSDictionary item = stack.pop();
            if (item == null || !seen.add(item)) {
                continue;
            }
            if (safe(() -> inAction(item.getDictionaryObject(COSName.A)))) {
                return true;
            }
            for (COSName key : new COSName[] {COSName.FIRST, COSName.NEXT, COSName.getPDFName("Last")}) {
                COSDictionary kid = dict(item.getDictionaryObject(key));
                if (kid != null) {
                    stack.add(kid);
                }
            }
        }
        return false;
    }

    private static boolean fields(COSDictionary catalog) throws IOException {
        COSDictionary acro = dict(catalog.getDictionaryObject(COSName.ACRO_FORM));
        COSArray fields = acro == null ? null : array(acro.getDictionaryObject(COSName.FIELDS));
        if (fields == null) {
            return false;
        }
        Set<COSDictionary> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        Deque<COSDictionary> stack = new ArrayDeque<>();
        for (int i = 0; i < fields.size() && i < MAX_VISITS; i++) {
            COSDictionary f = dict(fields.getObject(i));
            if (f != null) {
                stack.add(f);
            }
        }
        int visits = 0;
        while (!stack.isEmpty() && visits++ < MAX_VISITS) {
            if ((visits & 4095) == 4095) {
                PdfFiles.stopIfInterrupted();
            }
            COSDictionary f = stack.pop();
            if (f == null || !seen.add(f)) {
                continue;
            }
            if (safe(() -> inAction(f.getDictionaryObject(COSName.A)))
                    || safe(() -> inTriggers(dict(f.getDictionaryObject(COSName.AA))))) {
                return true;
            }
            COSArray arr = array(f.getDictionaryObject(COSName.KIDS));
            if (arr != null) {
                for (int i = 0; i < arr.size(); i++) {
                    COSDictionary kid = dict(arr.getObject(i));
                    if (kid != null) {
                        stack.add(kid);
                    }
                }
            }
        }
        return false;
    }

    private static boolean hasEntries(COSDictionary tree, int depth, Set<COSDictionary> seen) {
        if (tree == null || depth > 16 || !seen.add(tree)) {
            return false;
        }
        COSArray entries = array(tree.getDictionaryObject(COSName.NAMES));
        if (entries != null && entries.size() > 0) {
            return true;
        }
        COSArray arr = array(tree.getDictionaryObject(COSName.KIDS));
        if (arr != null) {
            for (int i = 0; i < arr.size(); i++) {
                if (hasEntries(dict(arr.getObject(i)), depth + 1, seen)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean inTriggers(COSDictionary triggers) throws IOException {
        if (triggers == null) {
            return false;
        }
        int checked = 0;
        for (COSName key : triggers.keySet()) {
            if ((++checked & 1023) == 1023) {
                PdfFiles.stopIfInterrupted();
            }
            if (checked > MAX_VISITS) {
                return false;
            }
            if (inAction(triggers.getDictionaryObject(key))) {
                return true;
            }
        }
        return false;
    }

    private static boolean inAction(COSBase action) throws IOException {
        Set<COSDictionary> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        Deque<COSBase> stack = new ArrayDeque<>();
        if (action != null) {
            stack.add(action);
        }
        int visits = 0;
        while (!stack.isEmpty() && visits++ < MAX_VISITS) {
            if ((visits & 4095) == 4095) {
                PdfFiles.stopIfInterrupted();
            }
            COSBase current = stack.pop();
            if (current instanceof COSObject o) {
                current = o.getObject();
            }
            if (current instanceof COSArray array) {
                for (int i = 0; i < array.size(); i++) {
                    COSBase next = array.getObject(i);
                    if (next != null) {
                        stack.add(next);
                    }
                }
                continue;
            }
            COSDictionary d = dict(current);
            if (d == null || !seen.add(d)) {
                continue;
            }
            if (isJavaScript(d)) {
                return true;
            }
            COSBase next = d.getDictionaryObject(COSName.NEXT);
            if (next != null) {
                stack.add(next);
            }
        }
        return false;
    }

    private static boolean isJavaScript(COSDictionary action) {
        COSName subtype = action.getCOSName(COSName.S);
        if (subtype != null) {
            return "JavaScript".equals(subtype.getName());
        }
        return action.containsKey(JS);
    }

    private static COSDictionary dict(COSBase base) {
        COSBase deref = base instanceof COSObject o ? o.getObject() : base;
        return deref instanceof COSDictionary d ? d : null;
    }

    private static COSArray array(COSBase base) {
        COSBase deref = base instanceof COSObject o ? o.getObject() : base;
        return deref instanceof COSArray a ? a : null;
    }

    @FunctionalInterface
    private interface Check {

        boolean run() throws IOException;
    }

    private static boolean safe(Check check) throws IOException {
        try {
            return check.run();
        } catch (RuntimeException e) {
            // a malformed action fails the same way when its owner is read; the scan simply finds no JavaScript in it
            return false;
        }
    }
}

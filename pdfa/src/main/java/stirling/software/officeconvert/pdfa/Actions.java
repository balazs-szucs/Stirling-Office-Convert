package stirling.software.officeconvert.pdfa;

import java.io.InterruptedIOException;
import java.util.Map;
import java.util.Set;

import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;

import stirling.software.officeconvert.extract.PdfFiles;

final class Actions {

    private static final Set<String> ALLOWED = Set.of("GoTo", "GoToR", "GoToE", "Thread", "URI", "Named",
            "SubmitForm");

    private static final Set<String> ALLOWED_A4 = Set.of("GoTo", "GoToR", "GoToE", "Thread", "URI", "Named",
            "SubmitForm", "GoToDp", "JavaScript", "RichMediaExecute");

    private static final Set<String> ALLOWED_A1 = Set.of("GoTo", "GoToR", "Thread", "URI", "Named");

    private static final Set<String> NAMED = Set.of("NextPage", "PrevPage", "FirstPage", "LastPage");

    private Actions() {}

    private static final COSBase BUSY = new COSDictionary();

    static COSBase filter(COSBase action, PdfALevel level, Report report, Map<COSDictionary, COSBase> done,
            int depth) throws InterruptedIOException {
        COSDictionary a = ContentGraph.dict(action);
        if (a == null) {
            return action instanceof COSArray ? null : action;
        }
        if (depth > 64) {
            return null;
        }
        COSBase known = done.get(a);
        if (known != null) {
            return known == BUSY ? null : known;
        }
        if (done.containsKey(a)) {
            return null;
        }
        if ((done.size() & 255) == 255) {
            PdfFiles.stopIfInterrupted();
        }
        done.put(a, BUSY);
        COSBase result = filterOne(a, level, report, done, depth);
        done.put(a, result);
        return result;
    }

    private static COSBase filterOne(COSDictionary a, PdfALevel level, Report report, Map<COSDictionary, COSBase> done,
            int depth) throws InterruptedIOException {
        COSName s = a.getCOSName(COSName.S);
        String type = s == null ? "" : s.getName();
        boolean ok = (level.part() == 1 ? ALLOWED_A1 : level.part() == 4 ? ALLOWED_A4 : ALLOWED).contains(type);
        if (ok && "Named".equals(type)) {
            COSName n = a.getCOSName(COSName.N);
            ok = n != null && NAMED.contains(n.getName());
        }
        COSBase next = a.getDictionaryObject(COSName.NEXT);
        COSBase kept = null;
        if (next instanceof COSArray arr) {
            COSArray out = new COSArray();
            for (int i = 0; i < arr.size(); i++) {
                COSBase f = filter(arr.getObject(i), level, report, done, depth + 1);
                if (f != null) {
                    out.add(f);
                }
            }
            kept = out.size() == 0 ? null : out.size() == 1 ? out.getObject(0) : out;
        } else if (next != null) {
            kept = filter(next, level, report, done, depth + 1);
        }
        if (!ok) {
            report.warn("Removed " + (type.isEmpty() ? "an unknown" : "a %s") + " action, which PDF/A does not allow", type);
            return kept;
        }
        if (kept == null) {
            a.removeItem(COSName.NEXT);
        } else {
            a.setItem(COSName.NEXT, kept);
        }
        return a;
    }

    static void filterAdditional(COSDictionary owner, Set<String> triggers, PdfALevel level, Report report)
            throws InterruptedIOException {
        COSDictionary aa = ContentGraph.dict(owner.getDictionaryObject(COSName.AA));
        if (aa == null) {
            if (owner.containsKey(COSName.AA)) {
                owner.removeItem(COSName.AA);
                report.warn("Removed malformed additional actions (/AA), which " + level.label() + " does not allow");
            }
            return;
        }
        for (COSName key : new java.util.ArrayList<>(aa.keySet())) {
            if (triggers != null && !triggers.contains(key.getName())) {
                aa.removeItem(key);
                report.warn("Removed a %s trigger action, which " + level.label() + " does not allow", key.getName());
            } else {
                filterKey(aa, key, level, report);
            }
        }
        if (aa.size() == 0) {
            owner.removeItem(COSName.AA);
        }
    }

    static void filterKey(COSDictionary owner, COSName key, PdfALevel level, Report report)
            throws InterruptedIOException {
        COSBase a = owner.getDictionaryObject(key);
        if (a == null) {
            return;
        }
        if (a instanceof COSArray) {
            if (key.equals(COSName.OPEN_ACTION)) {
                return;
            }
            owner.removeItem(key);
            report.warn("Removed a malformed action (/%s), which " + level.label() + " does not allow", key.getName());
            return;
        }
        COSBase kept = filter(a, level, report, report.actions(), 0);
        if (kept == null) {
            owner.removeItem(key);
        } else {
            owner.setItem(key, kept);
        }
    }
}

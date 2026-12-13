package stirling.software.officeconvert.pdfa;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSNull;
import org.apache.pdfbox.cos.COSObject;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.interactive.form.PDAcroForm;
import org.apache.pdfbox.pdmodel.interactive.form.PDField;
import org.apache.pdfbox.pdmodel.interactive.form.PDSignatureField;

import stirling.software.officeconvert.extract.PdfFiles;

final class Signatures {

    private static final COSName SIG_FLAGS = COSName.getPDFName("SigFlags");

    private static final COSName DSS = COSName.getPDFName("DSS");

    private Signatures() {}

    static void run(PDDocument doc, Census census, Report report) throws IOException {
        List<COSDictionary> owners = new ArrayList<>();
        Set<COSDictionary> owned = Collections.newSetFromMap(new IdentityHashMap<>());
        for (COSDictionary d : census.valued) {
            if (signature(d.getDictionaryObject(COSName.V))) {
                owners.add(d);
                COSDictionary value = ContentGraph.dict(d.getDictionaryObject(COSName.V));
                if (value != null) {
                    owned.add(value);
                }
            }
        }
        COSDictionary cat = doc.getDocumentCatalog().getCOSObject();
        COSDictionary perms = ContentGraph.dict(cat.getDictionaryObject(COSName.PERMS));
        boolean signedPerms = false;
        if (perms != null) {
            for (COSBase v : perms.getValues()) {
                if (signature(v)) {
                    signedPerms = true;
                    COSDictionary value = ContentGraph.dict(v);
                    if (value != null) {
                        owned.add(value);
                    }
                }
            }
        }
        // Signature dictionaries no field or /Perms entry owns would otherwise be copied into
        // the rewritten file with a stale /ByteRange: silent invalidation with no warning.
        int orphans = removeOrphans(doc, owned);
        if (owners.isEmpty() && !signedPerms && orphans == 0) {
            return;
        }
        boolean drawn = flatten(doc, owners);
        for (COSDictionary d : owners) {
            d.removeItem(COSName.V);
        }
        cat.removeItem(COSName.PERMS);
        cat.removeItem(DSS);
        // Any reference left to an owned signature dictionary (an alias outside its field or
        // /Perms entry) would still copy its stale /ByteRange into the rewritten file.
        orphans += removeOrphans(doc, Set.of());
        COSDictionary acro = ContentGraph.dict(cat.getDictionaryObject(COSName.ACRO_FORM));
        if (acro != null) {
            acro.removeItem(SIG_FLAGS);
        }
        if (!owners.isEmpty() || signedPerms) {
            report.warn("Removed digital signatures, which no longer match the file once it is rewritten as PDF/A, and "
                    + (drawn ? "drew their appearances into the pages"
                            : "could not draw their appearances into the pages"));
        }
        if (orphans > 0) {
            report.warn("Removed " + orphans + " orphan digital signature "
                    + (orphans == 1 ? "dictionary" : "dictionaries")
                    + " that no form field referenced; they no longer match the file once it is rewritten as PDF/A");
        }
    }

    /** One reference to an orphan signature dictionary, to be removed. */
    private record OrphanRef(COSDictionary parent, COSName key, COSArray array, int index) {
        void remove() {
            if (parent != null) {
                parent.removeItem(key);
            } else {
                array.set(index, COSNull.NULL);
            }
        }
    }

    private record Frame(COSBase base, COSDictionary parent, COSName key, COSArray array, int index) {}

    private static int removeOrphans(PDDocument doc, Set<COSDictionary> owned) {
        List<OrphanRef> removals = new ArrayList<>();
        Set<COSBase> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        Deque<Frame> stack = new ArrayDeque<>();
        stack.push(new Frame(doc.getDocument().getTrailer(), null, null, null, -1));
        while (!stack.isEmpty()) {
            Frame frame = stack.pop();
            COSBase base = frame.base();
            if (base instanceof COSObject reference) {
                base = reference.getObject();
            }
            if (base instanceof COSDictionary dict && signature(dict) && !owned.contains(dict)
                    && (frame.parent() != null || frame.array() != null)) {
                removals.add(new OrphanRef(frame.parent(), frame.key(), frame.array(), frame.index()));
                continue;
            }
            if (base == null || !(base instanceof COSDictionary || base instanceof COSArray) || !seen.add(base)) {
                continue;
            }
            if (base instanceof COSDictionary dict) {
                for (Map.Entry<COSName, COSBase> entry : dict.entrySet()) {
                    stack.push(new Frame(entry.getValue(), dict, entry.getKey(), null, -1));
                }
            } else {
                COSArray array = (COSArray) base;
                for (int i = 0; i < array.size(); i++) {
                    stack.push(new Frame(array.get(i), null, null, array, i));
                }
            }
        }
        for (OrphanRef ref : removals) {
            ref.remove();
        }
        return removals.size();
    }

    private static boolean flatten(PDDocument doc, List<COSDictionary> owners) throws IOException {
        PDAcroForm acro = doc.getDocumentCatalog().getAcroForm(null);
        if (acro == null) {
            return true;
        }
        Set<COSDictionary> signed = Collections.newSetFromMap(new IdentityHashMap<>());
        signed.addAll(owners);
        List<PDField> fields = new ArrayList<>();
        try {
            for (PDField f : acro.getFieldTree()) {
                if (f instanceof PDSignatureField && signed.contains(f.getCOSObject())) {
                    fields.add(f);
                }
            }
            if (!fields.isEmpty()) {
                acro.flatten(fields, false);
            }
            return true;
        } catch (IOException | RuntimeException e) {
            PdfFiles.stopIfInterrupted();
            return false;
        }
    }

    private static boolean signature(COSBase v) {
        COSDictionary d = ContentGraph.dict(v);
        return d != null && (COSName.SIG.equals(d.getCOSName(COSName.TYPE))
                || COSName.DOC_TIME_STAMP.equals(d.getCOSName(COSName.TYPE)) || d.containsKey(COSName.BYTERANGE));
    }
}

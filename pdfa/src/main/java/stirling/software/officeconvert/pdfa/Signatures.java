package stirling.software.officeconvert.pdfa;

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
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.interactive.form.PDAcroForm;
import org.apache.pdfbox.pdmodel.interactive.form.PDField;
import org.apache.pdfbox.pdmodel.interactive.form.PDSignatureField;

import stirling.software.officeconvert.extract.PdfFiles;

final class Signatures {

    private static final COSName SIG_FLAGS = COSName.getPDFName("SigFlags");

    private static final COSName DOC_MDP = COSName.getPDFName("DocMDP");

    private static final COSName REFERENCE = COSName.getPDFName("Reference");

    private static final COSName TRANSFORM_METHOD = COSName.getPDFName("TransformMethod");

    private static final COSName TRANSFORM_PARAMS = COSName.getPDFName("TransformParams");

    private Signatures() {}

    /** The DocMDP permission level of the certifying signature named by the catalog's {@code /Perms}: 1-3 as
     * stated, -1 when a {@code /Perms/DocMDP} entry is present but its transform states no usable level, and 0
     * when the document has no such entry. Only an explicit P=1 refuses conversion; an unstated level is
     * stripped with a warning, as unlevelled signatures have always been. */
    static int certificationLevel(PDDocument doc) {
        COSDictionary cat = doc.getDocumentCatalog().getCOSObject();
        COSDictionary perms = ContentGraph.dict(cat.getDictionaryObject(COSName.PERMS));
        if (perms == null || !perms.containsKey(DOC_MDP)) {
            return 0;
        }
        COSDictionary sig = ContentGraph.dict(perms.getItem(DOC_MDP));
        if (sig == null) {
            return -1;
        }
        int level = docMdpLevel(sig);
        return level == 0 ? -1 : level;
    }

    static String allowed(int level) {
        return switch (level) {
            case 1 -> "no changes allowed";
            case 2 -> "only form fill-in and signing allowed";
            case 3 -> "only form fill-in, signing and annotations allowed";
            default -> "no changes allowed";
        };
    }

    static String certificationText(int level) {
        return level > 0 ? "DocMDP P=" + level + " (" + allowed(level) + ")"
                : "DocMDP without a stated permission level";
    }

    private static int docMdpLevel(COSDictionary sig) {
        COSArray refs = ContentGraph.array(sig.getItem(REFERENCE));
        if (refs == null) {
            return 0;
        }
        for (int i = 0; i < refs.size(); i++) {
            COSDictionary ref = ContentGraph.dict(refs.get(i));
            if (ref == null || !DOC_MDP.equals(ref.getCOSName(TRANSFORM_METHOD))) {
                continue;
            }
            COSDictionary params = ContentGraph.dict(ref.getItem(TRANSFORM_PARAMS));
            if (params == null) {
                return -1;
            }
            int p = params.getInt(COSName.P, -1);
            return p >= 1 && p <= 3 ? p : -1;
        }
        return 0;
    }

    static void run(PDDocument doc, Census census, Report report) throws IOException {
        List<COSDictionary> owners = new ArrayList<>();
        for (COSDictionary d : census.valued) {
            if (signature(d.getDictionaryObject(COSName.V))) {
                owners.add(d);
            }
        }
        COSDictionary cat = doc.getDocumentCatalog().getCOSObject();
        COSDictionary perms = ContentGraph.dict(cat.getDictionaryObject(COSName.PERMS));
        boolean signedPerms = false;
        if (perms != null) {
            for (COSBase v : perms.getValues()) {
                signedPerms |= signature(v);
            }
            // A Perms/DocMDP entry is a certifying signature even when its dictionary
            // carries no /Type, /ByteRange or /Contents of its own.
            signedPerms |= perms.containsKey(DOC_MDP);
        }
        if (owners.isEmpty() && !signedPerms) {
            return;
        }
        int certification = certificationLevel(doc);
        boolean drawn = flatten(doc, owners);
        for (COSDictionary d : owners) {
            d.removeItem(COSName.V);
        }
        cat.removeItem(COSName.PERMS);
        COSDictionary acro = ContentGraph.dict(cat.getDictionaryObject(COSName.ACRO_FORM));
        if (acro != null) {
            acro.removeItem(SIG_FLAGS);
        }
        String removed = certification != 0
                ? "Removed the digital signature certified with " + certificationText(certification)
                        + ", which no longer matches the file once it is rewritten as PDF/A, and "
                : "Removed digital signatures, which no longer match the file once it is rewritten as PDF/A, and ";
        report.warn(removed + (drawn ? "drew their appearances into the pages"
                : "could not draw their appearances into the pages"));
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

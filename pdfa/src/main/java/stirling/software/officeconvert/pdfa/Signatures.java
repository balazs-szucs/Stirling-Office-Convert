package stirling.software.officeconvert.pdfa;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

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

    private static final COSName DSS = COSName.getPDFName("DSS");

    private Signatures() {}

    static void run(PDDocument doc, Census census, Report report) throws IOException {
        List<COSDictionary> owners = new ArrayList<>();
        boolean corruptValue = false;
        for (COSDictionary d : census.valued) {
            if (signature(d.getDictionaryObject(COSName.V))) {
                owners.add(d);
            } else if (corruptSignatureValue(d)) {
                // SG08: /FT /Sig whose /V is not a signature dictionary at all
                // (a string, an array, null, a dangling reference). Leaving it
                // produced a PDF/A file still claiming signatures via
                // /SigFlags, with no word in the report.
                owners.add(d);
                corruptValue = true;
            }
        }
        COSDictionary cat = doc.getDocumentCatalog().getCOSObject();
        COSDictionary perms = ContentGraph.dict(cat.getDictionaryObject(COSName.PERMS));
        boolean signedPerms = false;
        if (perms != null) {
            for (COSBase v : perms.getValues()) {
                signedPerms |= signature(v);
            }
        }
        boolean hasDss = cat.containsKey(DSS);
        if (owners.isEmpty() && !signedPerms && !hasDss) {
            return;
        }
        boolean drawn = flatten(doc, owners);
        for (COSDictionary d : owners) {
            d.removeItem(COSName.V);
        }
        cat.removeItem(COSName.PERMS);
        // SG08: /DSS (LTV validation data) only ever validated the signatures
        // just removed, whatever damaged shape it arrived in; keeping it left
        // dangling cert/OCSP/VRI entries in the PDF/A output.
        cat.removeItem(DSS);
        COSDictionary acro = ContentGraph.dict(cat.getDictionaryObject(COSName.ACRO_FORM));
        if (acro != null) {
            acro.removeItem(SIG_FLAGS);
        }
        if (owners.isEmpty() && !signedPerms) {
            report.warn("Removed the document's /DSS dictionary, which has no signature left to "
                    + "validate in the PDF/A output");
        } else {
            report.warn("Removed digital signatures, which no longer match the file once it is rewritten as PDF/A, and "
                    + (drawn ? "drew their appearances into the pages" : "could not draw their appearances into the pages")
                    + (corruptValue ? ", including malformed signature values" : "")
                    + (hasDss ? ", together with the /DSS dictionary that validated them" : ""));
        }
    }

    private static boolean corruptSignatureValue(COSDictionary d) {
        // Depth-capped: a damaged /Parent chain must not loop forever.
        COSDictionary f = d;
        for (int left = 8; f != null && left-- > 0;
                f = ContentGraph.dict(f.getDictionaryObject(COSName.PARENT))) {
            if (COSName.SIG.equals(f.getCOSName(COSName.FT))) {
                return true;
            }
            if (f.containsKey(COSName.FT) || f.getDictionaryObject(COSName.PARENT) == null) {
                return false;
            }
        }
        return false;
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

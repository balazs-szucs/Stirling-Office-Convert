package stirling.software.officeconvert.cli;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.file.Path;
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

import stirling.software.officeconvert.extract.PdfFiles;

/**
 * Whether a PDF carries a digital signature. Detecting it here lets every PDF-to-office format
 * say the signature is not carried into the output instead of dropping it without a word: no
 * office format can hold a PDF signature, so converting is honest only with the warning.
 */
final class SignedDocuments {

    private static final COSName BYTE_RANGE = COSName.getPDFName("ByteRange");

    private SignedDocuments() {}

    /**
     * True when any dictionary reachable from the trailer is a signature dictionary, including
     * orphans no form field owns, {@code /Perms} signatures and document timestamps. A file that
     * cannot be opened (wrong password, damage the converter will report itself) reads as unsigned.
     */
    static boolean isSigned(Path pdf, String password) throws IOException {
        try (PDDocument doc = PdfFiles.open(pdf, password)) {
            return isSigned(doc);
        } catch (InterruptedIOException e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }

    static boolean isSigned(PDDocument document) throws IOException {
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
            PdfFiles.stopIfInterrupted();
            if (base instanceof COSDictionary dict) {
                if (COSName.SIG.equals(dict.getCOSName(COSName.TYPE))
                        || COSName.DOC_TIME_STAMP.equals(dict.getCOSName(COSName.TYPE))
                        || dict.containsKey(BYTE_RANGE)) {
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
}

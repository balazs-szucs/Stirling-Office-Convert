package stirling.software.officeconvert.optimize;

import java.io.IOException;
import java.io.InterruptedIOException;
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
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.common.function.PDFunction;

import stirling.software.officeconvert.extract.PdfFiles;

/**
 * Total-ink (key + colourants) check for spot colour spaces the optimizer
 * preserves.
 *
 * <p>A Separation or DeviceN (NChannel) space lays down ink through its tint
 * transform, which maps spot tints onto its alternate space. When that
 * alternate is CMYK the transform output is literally the press ink, and a
 * transform that reaches, say, [1 1 1 1] at full tint lays down 400% total
 * ink even though the same colour renders as plain RGB black. The optimizer
 * converts spot colours only through rendered RGB (to gray, or to an sRGB
 * image), which is bounded by construction; the spaces it leaves in place
 * were passed on silently. This scan names that case so the caller can warn.
 * It only bounds the full-tint alternate conversion: routes that render
 * first (gray scale, image downsampling) cannot exceed the RGB ceilings.
 */
final class InkLimit {

    /** Press total-ink ceiling the scan warns past, as a sum of fractions. */
    static final float MAX_TOTAL_INK = 3f;

    private InkLimit() {}

    /**
     * Counts the reachable Separation/DeviceN spaces whose CMYK tint
     * transform sums to more than {@link #MAX_TOTAL_INK} at full tint (every
     * colourant at 1). Spaces that cannot be read are skipped, never fatal:
     * an unreadable space is a reason to warn elsewhere, not to fail here.
     */
    static int overLimit(PDDocument doc) throws IOException {
        COSBase root = doc.getDocumentCatalog().getCOSObject();
        if (root == null) {
            return 0;
        }
        Set<COSBase> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        Deque<COSBase> stack = new ArrayDeque<>();
        stack.push(root);
        int over = 0;
        long steps = 0;
        while (!stack.isEmpty()) {
            if ((++steps & 0xFFF) == 0) {
                PdfFiles.stopIfInterrupted();
            }
            COSBase node = unwrap(stack.pop());
            if (node == null || !seen.add(node)) {
                continue;
            }
            if (node instanceof COSArray array) {
                if (overFullTint(array)) {
                    over++;
                }
                for (int i = 0; i < array.size(); i++) {
                    stack.push(array.get(i));
                }
            } else if (node instanceof COSDictionary dict) {
                for (java.util.Map.Entry<COSName, COSBase> entry : dict.entrySet()) {
                    stack.push(entry.getValue());
                }
            }
        }
        return over;
    }

    private static boolean overFullTint(COSArray space) throws IOException {
        try {
            if (space.size() < 4 || !(space.getObject(0) instanceof COSName family)) {
                return false;
            }
            int inputs;
            if (COSName.SEPARATION.equals(family)) {
                inputs = 1;
            } else if (COSName.DEVICEN.equals(family)
                    || COSName.getPDFName("NChannel").equals(family)) {
                if (!(unwrap(space.getObject(1)) instanceof COSArray names)
                        || names.size() < 1 || names.size() > 128) {
                    return false;
                }
                inputs = names.size();
            } else {
                return false;
            }
            if (!cmykAlternate(unwrap(space.getObject(2)))) {
                return false;
            }
            float[] ones = new float[inputs];
            java.util.Arrays.fill(ones, 1f);
            float[] alternate = PDFunction.create(unwrap(space.getObject(3))).eval(ones);
            if (alternate.length != 4) {
                return false;
            }
            float total = 0;
            for (float ink : alternate) {
                if (!Float.isFinite(ink)) {
                    return false;
                }
                total += ink;
            }
            return total > MAX_TOTAL_INK + 1e-6f;
        } catch (InterruptedIOException e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }

    private static boolean cmykAlternate(COSBase alternate) {
        if (alternate instanceof COSName name) {
            return COSName.DEVICECMYK.equals(name) || COSName.getPDFName("CMYK").equals(name);
        }
        if (alternate instanceof COSArray array && array.size() > 0
                && array.getObject(0) instanceof COSName family) {
            if (COSName.DEVICECMYK.equals(family)) {
                return true;
            }
            if (COSName.ICCBASED.equals(family) && array.size() >= 2
                    && unwrap(array.getObject(1)) instanceof COSStream profile) {
                return profile.getInt(COSName.N, 0) == 4;
            }
        }
        return false;
    }

    private static COSBase unwrap(COSBase base) {
        while (base instanceof COSObject ref) {
            base = ref.getObject();
        }
        return base;
    }
}

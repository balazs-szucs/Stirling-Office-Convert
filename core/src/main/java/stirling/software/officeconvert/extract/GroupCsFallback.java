package stirling.software.officeconvert.extract;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.ResourceCache;
import org.apache.pdfbox.pdmodel.graphics.form.PDTransparencyGroup;
import org.apache.pdfbox.pdmodel.graphics.form.PDTransparencyGroupAttributes;
import org.apache.pdfbox.pdmodel.graphics.state.PDSoftMask;

/**
 * Fallback for transparency groups whose colour space cannot be resolved.
 *
 * <p>PDFBox resolves the group {@code /CS} while creating the group surface, so
 * an unknown name or a malformed array makes the whole group fail: the stream
 * engine logs the operator and the group's content never paints. MuPDF warns
 * and ignores the blending colour space instead, painting the group in the
 * surrounding (device RGB) space. Dropping {@code /CS} from a copy of the
 * group attributes gives PDFBox the same fallback without touching the
 * document's own dictionaries.
 */
public final class GroupCsFallback {

    private GroupCsFallback() {}

    /** The group unchanged when its colour space resolves, else a copy with no {@code /CS}. */
    public static PDTransparencyGroup usable(PDTransparencyGroup form) {
        if (form == null || form.getGroup() == null) {
            return form;
        }
        PDTransparencyGroupAttributes attributes = form.getGroup();
        PDTransparencyGroupAttributes stripped = stripped(attributes, form.getResources());
        return stripped == attributes ? form : new Stripped(form, stripped);
    }

    /**
     * A copy of the soft-mask dictionary whose group carries no {@code /CS}, or
     * null when the mask's group colour space resolves (or cannot be read). The
     * copy points at a copied group stream ({@code PDSoftMask} is final, so it
     * cannot be subclassed with a wrapped group). Callers re-apply it through
     * {@code PDExtendedGraphicsState.copyIntoGraphicsState} so PDFBox stamps the
     * initial transformation matrix on the replacement mask instance.
     */
    public static COSDictionary strippedMask(PDSoftMask softMask) {
        if (softMask == null) {
            return null;
        }
        try {
            PDTransparencyGroup group = softMask.getGroup();
            if (group == null || group.getGroup() == null) {
                return null;
            }
            PDTransparencyGroupAttributes stripped = stripped(group.getGroup(), group.getResources());
            if (stripped == group.getGroup()) {
                return null;
            }
            COSDictionary mask = new COSDictionary(softMask.getCOSObject());
            mask.setItem(COSName.G, copiedGroup(group, stripped));
            return mask;
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    /** The attributes unchanged when their colour space resolves, else a copy without {@code /CS}. */
    private static PDTransparencyGroupAttributes stripped(
            PDTransparencyGroupAttributes attributes, PDResources resources) {
        try {
            attributes.getColorSpace(resources);
            return attributes;
        } catch (IOException | RuntimeException e) {
            COSDictionary copy = new COSDictionary(attributes.getCOSObject());
            copy.removeItem(COSName.CS);
            return new PDTransparencyGroupAttributes(copy);
        }
    }

    private static COSStream copiedGroup(PDTransparencyGroup form, PDTransparencyGroupAttributes attributes)
            throws IOException {
        COSStream source = form.getCOSObject();
        COSStream copy = new COSStream();
        for (COSName key : source.keySet()) {
            copy.setItem(key, source.getDictionaryObject(key));
        }
        copy.setItem(COSName.GROUP, attributes.getCOSObject());
        for (COSName encoded :
                new COSName[] {
                    COSName.FILTER,
                    COSName.DECODE_PARMS,
                    COSName.DL,
                    COSName.F,
                    COSName.getPDFName("FParams"),
                    COSName.LENGTH1
                }) {
            copy.removeItem(encoded);
        }
        try (InputStream in = source.createInputStream();
                OutputStream out = copy.createOutputStream()) {
            in.transferTo(out);
        }
        return copy;
    }

    private static final class Stripped extends PDTransparencyGroup {

        private final PDTransparencyGroupAttributes attributes;

        Stripped(PDTransparencyGroup form, PDTransparencyGroupAttributes attributes) {
            super(form.getCOSObject(), cache(form));
            this.attributes = attributes;
        }

        @Override
        public PDTransparencyGroupAttributes getGroup() {
            return attributes;
        }
    }

    private static ResourceCache cache(PDTransparencyGroup form) {
        return form.getResources() == null ? null : form.getResources().getResourceCache();
    }
}

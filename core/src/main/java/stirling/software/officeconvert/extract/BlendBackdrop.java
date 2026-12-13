package stirling.software.officeconvert.extract;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashSet;
import java.util.Set;

import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.graphics.blend.BlendMode;
import org.apache.pdfbox.pdmodel.graphics.form.PDFormXObject;
import org.apache.pdfbox.pdmodel.graphics.form.PDTransparencyGroup;
import org.apache.pdfbox.pdmodel.graphics.form.PDTransparencyGroupAttributes;
import org.apache.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState;

/**
 * Makes PDFBox seed the backdrop of a non-isolated transparency group whose blend modes are
 * set inside nested forms. PDFBox only scans the group's own resources for blend modes; a
 * nested form that sets one would otherwise blend against a transparent group image and
 * lose the backdrop. Adding a dummy non-Normal ExtGState to a copy of the group resources
 * (no content references it) makes the backdrop seeding trigger.
 */
public final class BlendBackdrop extends PDTransparencyGroup {

    private static final String DUMMY = "FD513BlendBackdrop";

    private final PDTransparencyGroup delegate;
    private PDResources resources;

    private BlendBackdrop(PDTransparencyGroup delegate) {
        super(delegate.getCOSObject(),
                delegate.getResources() == null ? null : delegate.getResources().getResourceCache());
        this.delegate = delegate;
    }

    public static PDTransparencyGroup of(PDTransparencyGroup form) {
        try {
            PDTransparencyGroupAttributes group = form.getGroup();
            if (group == null || group.isIsolated() || !nestedBlend(form)) {
                return form;
            }
            return new BlendBackdrop(form);
        } catch (IOException | RuntimeException e) {
            return form;
        }
    }

    @Override
    public PDTransparencyGroupAttributes getGroup() {
        return delegate.getGroup();
    }

    @Override
    public PDResources getResources() {
        if (resources == null) {
            resources = augmented(delegate.getResources());
        }
        return resources;
    }

    private static PDResources augmented(PDResources base) {
        COSDictionary copy = base == null ? new COSDictionary() : new COSDictionary(base.getCOSObject());
        COSDictionary ext = copy.getCOSDictionary(COSName.EXT_G_STATE);
        COSDictionary extCopy = ext == null ? new COSDictionary() : new COSDictionary(ext);
        String name = DUMMY;
        for (int suffix = 0; extCopy.containsKey(COSName.getPDFName(name)); suffix++) {
            name = DUMMY + suffix;
        }
        COSDictionary dummy = new COSDictionary();
        dummy.setItem(COSName.TYPE, COSName.EXT_G_STATE);
        dummy.setItem(COSName.BM, COSName.MULTIPLY);
        extCopy.setItem(COSName.getPDFName(name), dummy);
        copy.setItem(COSName.EXT_G_STATE, extCopy);
        return new PDResources(copy);
    }

    private static boolean nestedBlend(PDTransparencyGroup form) throws IOException {
        PDResources start = form.getResources();
        if (start == null) {
            return false;
        }
        Set<COSBase> seen = new HashSet<>();
        seen.add(form.getCOSObject());
        Deque<PDResources> queue = new ArrayDeque<>();
        queue.add(start);
        while (!queue.isEmpty()) {
            PDResources resources = queue.removeFirst();
            for (COSName name : resources.getXObjectNames()) {
                PDFormXObject nested;
                try {
                    var xobject = resources.getXObject(name);
                    nested = xobject instanceof PDFormXObject f ? f : null;
                } catch (IOException | RuntimeException e) {
                    nested = null;
                }
                if (nested == null || !seen.add(nested.getCOSObject())) {
                    continue;
                }
                PDResources own = nested.getResources();
                PDResources effective = own != null ? own : resources;
                if (hasBlend(effective)) {
                    return true;
                }
                queue.add(effective);
            }
        }
        return false;
    }

    private static boolean hasBlend(PDResources resources) {
        for (COSName name : resources.getExtGStateNames()) {
            PDExtendedGraphicsState state;
            try {
                state = resources.getExtGState(name);
            } catch (RuntimeException e) {
                state = null;
            }
            if (state != null) {
                BlendMode mode = state.getBlendMode();
                if (mode != null && mode != BlendMode.NORMAL) {
                    return true;
                }
            }
        }
        return false;
    }
}

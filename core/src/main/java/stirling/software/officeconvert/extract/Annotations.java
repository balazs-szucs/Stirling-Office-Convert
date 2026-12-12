package stirling.software.officeconvert.extract;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

import org.apache.pdfbox.contentstream.PDFStreamEngine;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.COSObjectable;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotation;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationPopup;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationWidget;

final class Annotations {

    private static final int MAX_PARENTS = 100;

    private Annotations() {}

    static void show(PDFStreamEngine engine, PDPage page, OptionalContent layers) throws IOException {
        for (PDAnnotation a : shown(page, layers)) {
            try {
                engine.showAnnotation(a);
            } catch (IOException | RuntimeException e) {
                BrokenOperators.brokenStream(e instanceof IOException io ? io : new IOException(e));
            }
        }
    }

    static boolean any(PDPage page) {
        return page.getCOSObject().getDictionaryObject(COSName.ANNOTS) instanceof COSArray annots && annots.size() > 0;
    }

    private static List<PDAnnotation> shown(PDPage page, OptionalContent layers) {
        List<PDAnnotation> out = new ArrayList<>();
        try {
            for (PDAnnotation a : page.getAnnotations()) {
                if (!(a instanceof PDAnnotationLink) && !(a instanceof PDAnnotationPopup) && !a.isHidden() && !a.isNoView()
                        && (!(a instanceof PDAnnotationWidget w) || field(w))
                        && !layers.hidden(a.getCOSObject().getDictionaryObject(COSName.OC))) {
                    out.add(a);
                }
            }
        } catch (IOException | RuntimeException e) {
            return List.of();
        }
        return out;
    }

    // A widget counts as a form field only when a field type and a field name resolve on it or an ancestor field
    private static boolean field(PDAnnotationWidget widget) {
        COSDictionary dict = widget.getCOSObject();
        boolean type = false;
        boolean name = false;
        Set<COSDictionary> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        while (dict != null && seen.size() <= MAX_PARENTS && seen.add(dict)) {
            type |= dict.getDictionaryObject(COSName.FT) != null;
            name |= dict.getDictionaryObject(COSName.T) != null;
            if (type && name) {
                return true;
            }
            dict = dictionary(dict.getDictionaryObject(COSName.PARENT));
        }
        return type && name;
    }

    private static COSDictionary dictionary(COSBase base) {
        if (base instanceof COSDictionary dictionary) {
            return dictionary;
        }
        if (base instanceof COSObjectable objectable
                && objectable.getCOSObject() instanceof COSDictionary dictionary) {
            return dictionary;
        }
        return null;
    }
}

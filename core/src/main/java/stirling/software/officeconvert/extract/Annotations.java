package stirling.software.officeconvert.extract;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.apache.pdfbox.contentstream.PDFStreamEngine;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotation;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationPopup;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationWidget;

final class Annotations {

    private static final Log LOG = LogFactory.getLog(Annotations.class);

    // Non-widget types PDFBox can construct an appearance for (its appearance
    // handlers). Stamp and Sound have no handler (Sound's is an empty TODO),
    // Watermark and Redact have no PDFBox class at all, and Link/Popup/Widget
    // appearances are other lanes' business (widgets: form-field regeneration).
    private static final Set<String> GENERATED = Set.of("Caret", "Circle", "FileAttachment", "FreeText",
            "Highlight", "Ink", "Line", "Polygon", "PolyLine", "Squiggly", "Square", "StrikeOut", "Text",
            "Underline");

    private static final int MAX_GENERATED = 10_000;

    private Annotations() {}

    /**
     * Constructs appearances, in memory only, for shown annotations that have
     * none, so extraction and graphics show what a viewer draws (FreeText
     * contents, markup quads, shape outlines) instead of nothing. Stored
     * appearances are left untouched; types with no PDFBox handler stay
     * undrawn. Best-effort: a hostile annotation must never fail a conversion.
     */
    static void generateMissingAppearances(PDDocument document) {
        int seen = 0;
        try {
            for (PDPage page : document.getPages()) {
                for (PDAnnotation a : page.getAnnotations()) {
                    if (++seen > MAX_GENERATED) {
                        return;
                    }
                    if ((seen & 255) == 0) {
                        PdfFiles.stopIfInterrupted();
                    }
                    if (!generates(a)) {
                        continue;
                    }
                    try {
                        var appearance = a.getAppearance();
                        if (appearance == null || appearance.getNormalAppearance() == null) {
                            a.constructAppearances(document);
                        }
                    } catch (RuntimeException e) {
                        LOG.debug("Missing annotation appearance left undrawn", e);
                    }
                }
            }
        } catch (IOException | RuntimeException e) {
            if (e instanceof InterruptedIOException) {
                Thread.currentThread().interrupt();
            }
            LOG.debug("Missing annotation appearances left undrawn", e);
        }
    }

    private static boolean generates(PDAnnotation a) {
        if (a instanceof PDAnnotationLink || a instanceof PDAnnotationPopup || a instanceof PDAnnotationWidget) {
            return false;
        }
        try {
            return !a.isHidden() && !a.isNoView() && !a.isInvisible()
                    && GENERATED.contains(a.getSubtype());
        } catch (RuntimeException e) {
            return false;
        }
    }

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
                        && !layers.hidden(a.getCOSObject().getDictionaryObject(COSName.OC))) {
                    out.add(a);
                }
            }
        } catch (IOException | RuntimeException e) {
            return List.of();
        }
        return out;
    }
}

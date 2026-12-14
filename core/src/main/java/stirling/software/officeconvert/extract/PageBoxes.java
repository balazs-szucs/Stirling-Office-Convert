package stirling.software.officeconvert.extract;

import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;

public final class PageBoxes {

    private static final PDRectangle LETTER = new PDRectangle(612, 792);

    // Documents whose boxes have been sanitized, held weakly so a closed conversion's document
    // (and the page tree it pins) can be collected. PdfFiles, PageReader and FixedHtml each call
    // sanitize on the same open, so the per-page walk runs once per document, not three times.
    private static final Set<PDDocument> SANITIZED = Collections.synchronizedSet(
            Collections.newSetFromMap(new WeakHashMap<>()));

    // Counts document walks actually run; tests use the delta to prove the once-per-document gate.
    static final java.util.concurrent.atomic.AtomicLong SANITIZE_RUNS =
            new java.util.concurrent.atomic.AtomicLong();

    private PageBoxes() {}

    /** The page's /UserUnit, or 1 when it is absent or not a positive finite number. */
    public static float userUnit(PDPage page) {
        try {
            float unit = page.getUserUnit();
            return Float.isFinite(unit) && unit > 0 ? unit : 1f;
        } catch (RuntimeException e) {
            return 1f;
        }
    }

    public static void sanitize(PDDocument doc) {
        if (doc == null) {
            return;
        }
        synchronized (SANITIZED) {
            if (!SANITIZED.add(doc)) {
                return;
            }
            SANITIZE_RUNS.incrementAndGet();
            for (PDPage page : doc.getPages()) {
                sanitize(page);
            }
        }
    }

    public static void sanitize(PDPage page) {
        try {
            if (!usable(page.getMediaBox())) {
                page.setMediaBox(new PDRectangle(LETTER.getCOSArray()));
            }
            if (!usable(page.getCropBox())) {
                page.setCropBox(new PDRectangle(page.getMediaBox().getCOSArray()));
            }
        } catch (RuntimeException e) {
            try {
                page.setMediaBox(new PDRectangle(LETTER.getCOSArray()));
                page.setCropBox(new PDRectangle(LETTER.getCOSArray()));
            } catch (RuntimeException ignored) {
            }
        }
    }

    private static boolean usable(PDRectangle box) {
        return box != null && box.getWidth() > 0 && box.getHeight() > 0
                && Float.isFinite(box.getLowerLeftX()) && Float.isFinite(box.getLowerLeftY())
                && Float.isFinite(box.getUpperRightX()) && Float.isFinite(box.getUpperRightY());
    }
}

package stirling.software.officeconvert.extract;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;

public final class PageBoxes {

    private static final PDRectangle LETTER = new PDRectangle(612, 792);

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
        for (PDPage page : doc.getPages()) {
            sanitize(page);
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

package stirling.software.officeconvert.pdfa;

import java.awt.geom.Rectangle2D;
import java.io.IOException;

import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.documentinterchange.markedcontent.PDPropertyList;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotation;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAppearanceStream;
import org.apache.pdfbox.util.Matrix;

final class AnnotationFlatten {

    /** Thrown before anything is written to the page. */
    static final class NoAppearance extends IOException {
        NoAppearance(String message) {
            super(message);
        }
    }

    private AnnotationFlatten() {}

    static void run(PDDocument doc, PDPage page, COSDictionary dictionary) throws IOException {
        PDAnnotation annotation = PDAnnotation.createAnnotation(dictionary);
        PDAppearanceStream appearance = annotation.getNormalAppearanceStream();
        if (appearance == null) {
            annotation.constructAppearances(doc);
            appearance = annotation.getNormalAppearanceStream();
        }
        PDRectangle rect = annotation.getRectangle();
        if (rect == null) {
            throw new NoAppearance("An annotation could not be drawn into the page for PDF/A-1");
        }
        // A rectangle may name its corners in any order; viewers draw the normalised box.
        float left = Math.min(rect.getLowerLeftX(), rect.getUpperRightX());
        float bottom = Math.min(rect.getLowerLeftY(), rect.getUpperRightY());
        float width = Math.abs(rect.getWidth());
        float height = Math.abs(rect.getHeight());
        if (width <= 0 || height <= 0) {
            throw new NoAppearance("An annotation appearance has no drawable bounds");
        }
        if (appearance == null || appearance.getBBox() == null) {
            throw new NoAppearance("An annotation could not be drawn into the page for PDF/A-1");
        }
        Rectangle2D bounds = appearance.getMatrix().createAffineTransform()
                .createTransformedShape(appearance.getBBox().toGeneralPath()).getBounds2D();
        if (bounds.getWidth() <= 0 || bounds.getHeight() <= 0) {
            throw new NoAppearance("An annotation appearance has no drawable bounds");
        }
        float sx = (float) (width / bounds.getWidth());
        float sy = (float) (height / bounds.getHeight());
        float tx = left - (float) bounds.getMinX() * sx;
        float ty = bottom - (float) bounds.getMinY() * sy;
        try (PDPageContentStream content = new PDPageContentStream(doc, page,
                PDPageContentStream.AppendMode.APPEND, true, true)) {
            COSDictionary layer = ContentGraph.dict(dictionary.getDictionaryObject(COSName.OC));
            if (layer != null) {
                content.beginMarkedContent(COSName.OC, PDPropertyList.create(layer));
            }
            content.beginMarkedContent(COSName.ARTIFACT);
            content.saveGraphicsState();
            content.addRect(left, bottom, width, height);
            content.clip();
            content.transform(new Matrix(sx, 0, 0, sy, tx, ty));
            content.drawForm(appearance);
            content.restoreGraphicsState();
            content.endMarkedContent();
            if (layer != null) {
                content.endMarkedContent();
            }
        }
    }
}

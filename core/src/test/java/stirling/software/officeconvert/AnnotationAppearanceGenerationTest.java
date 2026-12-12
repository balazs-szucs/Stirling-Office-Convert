package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.graphics.color.PDColor;
import org.apache.pdfbox.pdmodel.graphics.color.PDDeviceRGB;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotation;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationCaret;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationFileAttachment;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationFreeText;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationHighlight;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationLine;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationPolygon;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationRubberStamp;
import org.apache.pdfbox.rendering.ImageType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import stirling.software.officeconvert.extract.GuardedRenderer;

/**
 * AP-less non-widget annotations: viewers construct an appearance from the
 * annotation dictionary (FreeText contents, markup quads, shape geometry),
 * so extraction and rendering must show them too. Link, Redact and Watermark
 * draw nothing without an appearance, and markup {@code /Contents} is a
 * comment, never body text. Stamp and Sound have no PDFBox appearance
 * handler, so they stay undrawn (conversion must still not fail).
 */
class AnnotationAppearanceGenerationTest {

    private static final int NO_VIEW = 32;

    // Page rects in PDF coords (400x600 page); image y = 600 - pdfY.
    private static final PDRectangle FREETEXT_RECT = new PDRectangle(100, 480, 220, 80);

    private static final PDRectangle HIGHLIGHT_RECT = new PDRectangle(100, 380, 220, 80);

    private static final PDRectangle POLYGON_RECT = new PDRectangle(100, 280, 220, 80);

    private static final PDRectangle LINE_RECT = new PDRectangle(100, 180, 220, 80);

    private static final PDRectangle CARET_RECT = new PDRectangle(100, 80, 220, 80);

    @Test
    void freeTextWithoutAppearanceIsReadFromItsContents() throws IOException {
        try (PDDocument d = document(List.of(freeText()))) {
            String text = PdfToText.text(d, PdfToDocx.Options.defaults());
            assertTrue(text.contains("FREETEXTMARK"), text);
        }
    }

    @Test
    void markupContentsStayCommentsWhileTheirShapesDraw() throws IOException {
        try (PDDocument d = document(List.of(highlight(), polygon(), line(), caret()))) {
            String text = PdfToText.text(d, PdfToDocx.Options.defaults());
            for (String mark : List.of("HIGHLIGHTMARK", "POLYGONMARK", "LINEMARK", "CARETMARK")) {
                assertFalse(text.contains(mark), text);
            }
        }
        // Fresh annots per document: a constructed appearance stream belongs
        // to the document that created it.
        List<java.util.function.Supplier<PDAnnotation>> shapes = List.of(
                AnnotationAppearanceGenerationTest::highlight, AnnotationAppearanceGenerationTest::polygon,
                AnnotationAppearanceGenerationTest::line, AnnotationAppearanceGenerationTest::caret);
        List<PDRectangle> rects = List.of(HIGHLIGHT_RECT, POLYGON_RECT, LINE_RECT, CARET_RECT);
        for (int i = 0; i < shapes.size(); i++) {
            try (PDDocument d = document(List.of(shapes.get(i).get()))) {
                assertTrue(ink(d, rects.get(i)) > 0, "blank at " + rects.get(i));
            }
        }
    }

    @Test
    @Timeout(120)
    void svgDrawsFreeTextAndShapesWithoutAppearance() throws IOException {
        try (PDDocument d = document(List.of(freeText(), polygon()))) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            PdfToSvg.writePage(d, 0, out, PdfToSvg.Options.defaults());
            String svg = out.toString(StandardCharsets.UTF_8);
            assertTrue(svg.contains("FREETEXTMARK"), svg);
            assertTrue(svg.toLowerCase().contains("0000ff"), svg);
        }
    }

    @Test
    void noViewFreeTextWithoutAppearanceStaysOut() throws IOException {
        PDAnnotationFreeText hidden = freeText();
        hidden.setAnnotationFlags(NO_VIEW);
        try (PDDocument d = document(List.of(hidden))) {
            String text = PdfToText.text(d, PdfToDocx.Options.defaults());
            assertFalse(text.contains("FREETEXTMARK"), text);
            assertEquals0Ink(d, FREETEXT_RECT);
        }
    }

    @Test
    void stampAndFileAttachmentWithoutAppearanceDoNotFailConversion() throws IOException {
        try (PDDocument d = document(List.of(stamp(), fileAttachment()))) {
            assertDoesNotThrow(() -> PdfToText.text(d, PdfToDocx.Options.defaults()));
        }
        try (PDDocument d = document(List.of(fileAttachment()))) {
            assertTrue(ink(d, new PDRectangle(100, 280, 220, 80)) > 0, "no attachment icon");
        }
    }

    private static PDAnnotationRubberStamp stamp() {
        PDAnnotationRubberStamp stamp = new PDAnnotationRubberStamp();
        stamp.setRectangle(new PDRectangle(100, 380, 220, 80));
        stamp.setName(PDAnnotationRubberStamp.NAME_APPROVED);
        stamp.setContents("STAMPMARK");
        return stamp;
    }

    private static PDAnnotationFileAttachment fileAttachment() {
        PDAnnotationFileAttachment file = new PDAnnotationFileAttachment();
        file.setRectangle(new PDRectangle(100, 280, 220, 80));
        file.setAttachmentName("Paperclip");
        file.setContents("FILEMARK");
        return file;
    }

    @Test
    void synthFixtureReadsBack() throws IOException {
        byte[] pdf;
        try (InputStream in = AnnotationAppearanceGenerationTest.class.getResourceAsStream(
                "/synth/annot-appearance-generation/input.pdf")) {
            assertTrue(in != null, "synth fixture missing");
            pdf = in.readAllBytes();
        }
        try (PDDocument d = Loader.loadPDF(pdf)) {
            String text = PdfToText.text(d, PdfToDocx.Options.defaults());
            assertTrue(text.contains("PAGEBODY"), text);
            assertTrue(text.contains("FREETEXTFIX"), text);
            for (String mark : List.of("HIGHLIGHTFIX", "POLYGONFIX", "LINEMARKFIX", "CARETFIX")) {
                assertFalse(text.contains(mark), text);
            }
        }
    }

    private static void assertEquals0Ink(PDDocument d, PDRectangle rect) throws IOException {
        BufferedImage img = new GuardedRenderer(d, "a test").draw(0, 1.0f, ImageType.RGB);
        int ink = 0;
        for (int y = top(rect) + 5; y < bottom(rect) - 5; y++) {
            for (int x = left(rect) + 5; x < right(rect) - 5; x++) {
                if ((img.getRGB(x, y) & 0xFFFFFF) != 0xFFFFFF) {
                    ink++;
                }
            }
        }
        assertTrue(ink == 0, "ink=" + ink);
    }

    private static int ink(PDDocument d, PDRectangle rect) throws IOException {
        BufferedImage img = new GuardedRenderer(d, "a test").draw(0, 1.0f, ImageType.RGB);
        int ink = 0;
        for (int y = top(rect) + 5; y < bottom(rect) - 5; y++) {
            for (int x = left(rect) + 5; x < right(rect) - 5; x++) {
                if ((img.getRGB(x, y) & 0xFFFFFF) != 0xFFFFFF) {
                    ink++;
                }
            }
        }
        return ink;
    }

    private static int left(PDRectangle r) {
        return (int) r.getLowerLeftX();
    }

    private static int right(PDRectangle r) {
        return (int) r.getUpperRightX();
    }

    private static int top(PDRectangle r) {
        return (int) (600 - r.getUpperRightY());
    }

    private static int bottom(PDRectangle r) {
        return (int) (600 - r.getLowerLeftY());
    }

    private static PDAnnotationFreeText freeText() {
        PDAnnotationFreeText note = new PDAnnotationFreeText();
        note.setRectangle(FREETEXT_RECT);
        note.setContents("FREETEXTMARK");
        note.getCOSObject().setString(COSName.DA, "/Helv 20 Tf 1 0 0 rg");
        note.setColor(new PDColor(new float[] {1, 0, 0}, PDDeviceRGB.INSTANCE));
        return note;
    }

    private static PDAnnotationHighlight highlight() {
        PDAnnotationHighlight a = new PDAnnotationHighlight();
        a.setRectangle(HIGHLIGHT_RECT);
        a.setQuadPoints(new float[] {100, 460, 320, 460, 100, 380, 320, 380});
        a.setColor(new PDColor(new float[] {1, 1, 0}, PDDeviceRGB.INSTANCE));
        a.setConstantOpacity(0.6f);
        a.setContents("HIGHLIGHTMARK");
        return a;
    }

    private static PDAnnotationPolygon polygon() {
        PDAnnotationPolygon a = new PDAnnotationPolygon();
        a.setRectangle(POLYGON_RECT);
        a.setVertices(new float[] {110, 290, 310, 290, 310, 350, 110, 350});
        a.setColor(new PDColor(new float[] {1, 0, 0}, PDDeviceRGB.INSTANCE));
        a.setInteriorColor(new PDColor(new float[] {0, 0, 1}, PDDeviceRGB.INSTANCE));
        a.setContents("POLYGONMARK");
        return a;
    }

    private static PDAnnotationLine line() {
        PDAnnotationLine a = new PDAnnotationLine();
        a.setRectangle(LINE_RECT);
        a.setLine(new float[] {110, 200, 310, 240});
        a.setColor(new PDColor(new float[] {1, 0, 0}, PDDeviceRGB.INSTANCE));
        a.setContents("LINEMARK");
        return a;
    }

    private static PDAnnotationCaret caret() {
        PDAnnotationCaret a = new PDAnnotationCaret();
        a.setRectangle(CARET_RECT);
        COSArray quads = new COSArray();
        for (float v : new float[] {100, 160, 320, 160, 100, 80, 320, 80}) {
            quads.add(new org.apache.pdfbox.cos.COSFloat(v));
        }
        a.getCOSObject().setItem(COSName.getPDFName("QuadPoints"), quads);
        a.setColor(new PDColor(new float[] {1, 0, 0}, PDDeviceRGB.INSTANCE));
        a.setContents("CARETMARK");
        return a;
    }

    private static PDDocument document(List<? extends PDAnnotation> annots) throws IOException {
        PDDocument document = new PDDocument();
        PDPage page = new PDPage(new PDRectangle(0, 0, 400, 600));
        PDResources resources = new PDResources();
        resources.put(COSName.getPDFName("F1"), new PDType1Font(Standard14Fonts.FontName.HELVETICA));
        page.setResources(resources);
        document.addPage(page);
        COSArray array = new COSArray();
        for (PDAnnotation a : annots) {
            array.add(a);
        }
        page.getCOSObject().setItem(COSName.ANNOTS, array);
        return document;
    }
}

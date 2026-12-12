package stirling.software.officeconvert.slides;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.geom.AffineTransform;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;

import stirling.software.officeconvert.extract.HiddenContent;

class WrongClipPaintOrderTest {

    @Test
    void textOutsideTheClipIsLeftOut() throws Exception {
        List<PaintOrder.Mark> marks = marks("q 0 0 100 200 re W n "
                + text(150, 100, "OUT") + text(10, 100, "IN") + " Q");
        List<PaintOrder.Mark> text = marks.stream().filter(m -> m.kind() == PaintOrder.Kind.TEXT).toList();
        assertEquals(1, text.size(), "only the IN run is marked: " + text);
        assertTrue(text.getFirst().box().right() < 100, "mark stays inside the clip: " + text.getFirst().box());
    }

    @Test
    void textBetweenClipAndItsPaintingOperatorIsKept() throws Exception {
        List<PaintOrder.Mark> marks = marks("q 20 20 40 40 re W " + text(10, 180, "OUT")
                + "2 w 0 0 0 RG 20 20 40 40 re S Q " + text(10, 10, "AFTER"));
        List<PaintOrder.Mark> text = marks.stream().filter(m -> m.kind() == PaintOrder.Kind.TEXT).toList();
        assertEquals(2, text.size(), "OUT (old clip) and AFTER are both marked: " + text);
        assertEquals(10, text.getFirst().box().x(), 0.01);
    }

    @Test
    void strokeEndingTheClipKeepsItsOuterHalf() throws Exception {
        List<PaintOrder.Mark> marks = marks("q 0 0 1 RG 4 w 20 20 40 40 re W S 1 0 0 rg 0 0 200 200 re f Q");
        PaintOrder.Mark stroke = marks.stream()
                .filter(m -> m.kind() == PaintOrder.Kind.STROKE)
                .findFirst()
                .orElseThrow();
        assertTrue(stroke.box().x() < 20, "stroke reaches outside the clip it sets: " + stroke.box());
    }

    @Test
    void fillAfterTheClipStaysClipped() throws Exception {
        List<PaintOrder.Mark> marks = marks("q 20 20 40 40 re W n 1 0 0 rg 0 0 200 200 re f Q");
        PaintOrder.Mark fill = marks.stream()
                .filter(m -> m.kind() == PaintOrder.Kind.FILL)
                .findFirst()
                .orElseThrow();
        assertNotNull(fill.shape());
        assertEquals(20, fill.shape().getBounds2D().getX(), 0.01);
        assertEquals(40, fill.shape().getBounds2D().getWidth(), 0.01);
    }

    @Test
    void bareClipWithoutAPathKeepsMarks() throws Exception {
        List<PaintOrder.Mark> marks = marks("q W n 1 0 0 rg 0 0 200 200 re f Q");
        assertTrue(marks.stream().anyMatch(m -> m.kind() == PaintOrder.Kind.FILL), "marks: " + marks);
    }

    private static String text(int x, int y, String s) {
        return "BT /F1 12 Tf 1 0 0 1 " + x + " " + y + " Tm (" + s + ") Tj ET ";
    }

    private static List<PaintOrder.Mark> marks(String content) throws Exception {
        try (PDDocument document = new PDDocument()) {
            PDPage page = new PDPage(new PDRectangle(200, 200));
            PDResources resources = new PDResources();
            resources.put(COSName.getPDFName("F1"), new PDType1Font(Standard14Fonts.FontName.HELVETICA));
            page.setResources(resources);
            document.addPage(page);
            PDStream stream = new PDStream(document);
            try (OutputStream out = stream.createOutputStream()) {
                out.write(content.getBytes(StandardCharsets.US_ASCII));
            }
            page.setContents(stream);
            return PaintOrder.read(page, new AffineTransform(), 200, 200, HiddenContent.of(document)).marks();
        }
    }
}

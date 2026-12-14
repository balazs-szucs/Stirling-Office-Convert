package stirling.software.officeconvert.slides;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Map;

import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.junit.jupiter.api.Test;

class SlideSizeUserUnitTest {

    @Test
    void fallbackSlideSizeHonoursUserUnit() throws Exception {
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(new PDRectangle(306, 396));
            doc.addPage(page);
            page.getCOSObject().setFloat(COSName.getPDFName("UserUnit"), 2f);
            float[] size = SlideConversion.slideSize(Map.of(), doc, 0);
            assertEquals(612f, size[0], 0.01);
            assertEquals(792f, size[1], 0.01);
        }
    }

    @Test
    void fallbackSlideSizeTurnsAndScales() throws Exception {
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(new PDRectangle(306, 396));
            doc.addPage(page);
            page.setRotation(90);
            page.getCOSObject().setFloat(COSName.getPDFName("UserUnit"), 2f);
            float[] size = SlideConversion.slideSize(Map.of(), doc, 0);
            assertEquals(792f, size[0], 0.01);
            assertEquals(612f, size[1], 0.01);
        }
    }
}

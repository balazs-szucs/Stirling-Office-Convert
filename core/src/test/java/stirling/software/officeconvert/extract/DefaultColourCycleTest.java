package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import stirling.software.officeconvert.PdfToDocx;
import stirling.software.officeconvert.PdfToText;

/** A /DefaultGray colour space that is an ICCBased space whose /Alternate is itself. */
class DefaultColourCycleTest {

    private static COSArray iccAlternateSelf(PDDocument doc) throws IOException {
        COSStream icc = doc.getDocument().createCOSStream();
        icc.setInt(COSName.N, 1);
        try (OutputStream out = icc.createOutputStream()) {
            out.write(new byte[16]);
        }
        COSArray array = new COSArray();
        array.add(COSName.ICCBASED);
        array.add(icc);
        icc.setItem(COSName.ALTERNATE, array);
        return array;
    }

    private static PDResources resources(PDDocument doc, COSDictionary colourSpaces) throws IOException {
        PDResources resources = new PDResources();
        resources.put(COSName.getPDFName("F1"), new PDType1Font(Standard14Fonts.FontName.HELVETICA));
        resources.getCOSObject().setItem(COSName.COLORSPACE, colourSpaces);
        return resources;
    }

    private static PDPage page(PDDocument doc, PDResources resources, String content) throws IOException {
        PDPage page = new PDPage(PDRectangle.LETTER);
        page.setResources(resources);
        PDStream stream = new PDStream(doc);
        try (OutputStream out = stream.createOutputStream()) {
            out.write(content.getBytes(StandardCharsets.ISO_8859_1));
        }
        page.setContents(stream);
        doc.addPage(page);
        return page;
    }

    private static String toText(PDDocument doc) throws IOException {
        return PdfToText.text(doc, PdfToDocx.Options.defaults());
    }

    private static PDDocument deviceGrayThroughCyclicDefault() throws IOException {
        PDDocument doc = new PDDocument();
        COSDictionary spaces = new COSDictionary();
        spaces.setItem(COSName.DEFAULT_GRAY, iccAlternateSelf(doc));
        PDResources resources = resources(doc, spaces);
        page(doc, resources, "/DeviceGray cs 0.5 scn 0 0 50 50 re f "
                + "BT /F1 12 Tf 1 0 0 1 72 700 Tm (Hello) Tj ET");
        return doc;
    }

    @Test
    @Timeout(120)
    void paintingThroughACyclicDefaultGrayStillConverts() throws IOException {
        try (PDDocument doc = deviceGrayThroughCyclicDefault()) {
            assertTrue(toText(doc).contains("Hello"));
        }
    }

    @Test
    @Timeout(60)
    void anImageThroughACyclicDefaultGrayIsLeftOut() throws IOException {
        try (PDDocument doc = new PDDocument()) {
            COSDictionary spaces = new COSDictionary();
            spaces.setItem(COSName.DEFAULT_GRAY, iccAlternateSelf(doc));
            PDResources resources = resources(doc, spaces);
            PDImageXObject image = new PDImageXObject(doc);
            image.setWidth(100);
            image.setHeight(100);
            image.setBitsPerComponent(8);
            image.getCOSObject().setItem(COSName.COLORSPACE, COSName.DEVICEGRAY);
            image.getCOSObject().setItem(COSName.FILTER, COSName.FLATE_DECODE);
            PDImageXObject withResources = new PDImageXObject(new PDStream(image.getCOSObject()), resources);
            assertEquals(0, ImageBudget.step(withResources));
            assertEquals(null, ImageBudget.fitted(withResources));
            page(doc, resources, "q 100 0 0 100 72 600 cm /Im Do Q "
                    + "BT /F1 12 Tf 1 0 0 1 72 500 Tm (Hello) Tj ET");
            doc.getPage(0).getResources().put(COSName.getPDFName("Im"), withResources);
            assertTrue(toText(doc).contains("Hello"));
        }
    }

    @Test
    @Timeout(120)
    void aPureDefaultCycleStillConverts() throws IOException {
        try (PDDocument doc = new PDDocument()) {
            COSDictionary spaces = new COSDictionary();
            spaces.setItem(COSName.DEFAULT_GRAY, spaces);
            spaces.setItem(COSName.DEFAULT_RGB, spaces);
            spaces.setItem(COSName.DEFAULT_CMYK, spaces);
            page(doc, resources(doc, spaces), "/DeviceRGB cs 1 0 0 scn 0 0 50 50 re f "
                    + "BT /F1 12 Tf 1 0 0 1 72 700 Tm (Hello) Tj ET");
            assertTrue(toText(doc).contains("Hello"));
        }
    }
}

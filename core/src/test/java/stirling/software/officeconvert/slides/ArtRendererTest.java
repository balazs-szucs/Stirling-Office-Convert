package stirling.software.officeconvert.slides;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.OutputStream;
import java.util.List;

import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.graphics.form.PDFormXObject;
import org.apache.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState;
import org.junit.jupiter.api.Test;

import stirling.software.officeconvert.extract.GreyGroupPages;
import stirling.software.officeconvert.layout.Box;

class ArtRendererTest {

    @Test
    void aDarkGreyInAnIsolatedGreyGroupKeepsItsTone() throws Exception {
        try (PDDocument doc = GreyGroupPages.darkGreyInAnIsolatedGroup(COSName.DEVICEGRAY)) {
            AffineTransform toDisplay = new AffineTransform(1, 0, 0, -1, 0, 200);
            int rgb = new ArtRenderer(doc).render(doc.getPage(0), 0, toDisplay, new Box(0, 0, 200, 200), 1f, o -> true, List.of())
                    .getRGB(100, 100);
            assertEquals(GreyGroupPages.GREY, rgb & 0xFF, 1, Integer.toHexString(rgb));
        }
    }

    @Test
    void blackInACmykLuminosityMaskMasksFully() throws Exception {
        try (PDDocument doc = cmykLuminosityMask()) {
            BufferedImage img = render(doc);
            assertEquals(0x0000FF, img.getRGB(50, 150) & 0xFFFFFF, 0x000101,
                    Integer.toHexString(img.getRGB(50, 150)));
        }
    }

    @Test
    void halfBlackInACmykLuminosityMaskMasksHalf() throws Exception {
        try (PDDocument doc = cmykLuminosityMask()) {
            BufferedImage img = render(doc);
            int rgb = img.getRGB(150, 150) & 0xFFFFFF;
            assertEquals(128, (rgb >> 16) & 0xFF, 2, Integer.toHexString(rgb));
            assertEquals(127, rgb & 0xFF, 2, Integer.toHexString(rgb));
        }
    }

    private BufferedImage render(PDDocument doc) throws Exception {
        AffineTransform toDisplay = new AffineTransform(1, 0, 0, -1, 0, 300);
        return new ArtRenderer(doc).render(doc.getPage(0), 0, toDisplay, new Box(0, 0, 300, 300), 1f,
                o -> true, List.of());
    }

    private static PDDocument cmykLuminosityMask() throws IOException {
        PDDocument doc = new PDDocument();
        PDPage page = new PDPage(new PDRectangle(300, 300));
        doc.addPage(page);
        PDFormXObject maskShape = new PDFormXObject(doc);
        maskShape.setBBox(new PDRectangle(300, 300));
        maskShape.setResources(new PDResources());
        COSDictionary group = new COSDictionary();
        group.setItem(COSName.S, COSName.TRANSPARENCY);
        group.setItem(COSName.CS, COSName.DEVICECMYK);
        maskShape.getCOSObject().setItem(COSName.GROUP, group);
        try (OutputStream out = maskShape.getContentStream().createOutputStream()) {
            out.write("0 0 0 1 k 0 0 100 300 re f 0 0 0 0.5 k 100 0 100 300 re f 0 0 0 0 k 200 0 100 300 re f"
                    .getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        }
        COSDictionary mask = new COSDictionary();
        mask.setItem(COSName.TYPE, COSName.MASK);
        mask.setItem(COSName.S, COSName.LUMINOSITY);
        mask.setItem(COSName.G, maskShape.getCOSObject());
        PDExtendedGraphicsState state = new PDExtendedGraphicsState();
        state.getCOSObject().setItem(COSName.SMASK, mask);
        PDResources resources = new PDResources();
        resources.put(COSName.getPDFName("GS"), state);
        page.setResources(resources);
        PDStream stream = new PDStream(doc);
        try (OutputStream out = stream.createOutputStream()) {
            out.write("0 0 1 rg 0 0 300 300 re f /GS gs 1 0 0 rg 0 0 300 300 re f"
                    .getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        }
        page.setContents(stream);
        return doc;
    }
}

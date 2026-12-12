package stirling.software.officeconvert.extract;

import java.awt.geom.AffineTransform;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState;
import org.apache.pdfbox.pdmodel.graphics.form.PDFormXObject;

public final class CmykGroupPages {

    private CmykGroupPages() {}

    /**
     * Blue fills on white under DeviceCMYK luminosity soft masks: the left mask
     * paints 50% K (device grey 0.5), the right mask paints 100% K (device grey 0).
     */
    public static PDDocument blueUnderCmykLuminosityMasks() throws IOException {
        PDDocument doc = new PDDocument();
        PDPage page = new PDPage(new PDRectangle(400, 200));
        doc.addPage(page);
        PDResources resources = new PDResources();
        resources.put(COSName.getPDFName("GS1"), maskedState(doc, 0f, "0 0 0 0.5 k 0 0 200 200 re f"));
        resources.put(COSName.getPDFName("GS2"), maskedState(doc, 200f, "0 0 0 1 k 0 0 200 200 re f"));
        page.setResources(resources);
        PDStream s = new PDStream(doc);
        try (OutputStream o = s.createOutputStream()) {
            o.write("1 1 1 rg 0 0 400 200 re f /GS1 gs 0 0 1 rg 0 0 200 200 re f /GS2 gs 0 0 1 rg 200 0 200 200 re f"
                    .getBytes(StandardCharsets.US_ASCII));
        }
        page.setContents(s);
        return doc;
    }

    private static PDExtendedGraphicsState maskedState(PDDocument doc, float x, String maskContent)
            throws IOException {
        PDFormXObject maskShape = new PDFormXObject(doc);
        maskShape.setBBox(new PDRectangle(200, 200));
        maskShape.setMatrix(new AffineTransform(1, 0, 0, 1, x, 0));
        maskShape.setResources(new PDResources());
        COSDictionary group = new COSDictionary();
        group.setItem(COSName.S, COSName.TRANSPARENCY);
        group.setItem(COSName.CS, COSName.DEVICECMYK);
        group.setBoolean(COSName.I, true);
        maskShape.getCOSObject().setItem(COSName.GROUP, group);
        try (OutputStream out = maskShape.getContentStream().createOutputStream()) {
            out.write(maskContent.getBytes(StandardCharsets.US_ASCII));
        }
        COSDictionary mask = new COSDictionary();
        mask.setItem(COSName.TYPE, COSName.MASK);
        mask.setItem(COSName.S, COSName.LUMINOSITY);
        mask.setItem(COSName.G, maskShape.getCOSObject());
        PDExtendedGraphicsState state = new PDExtendedGraphicsState();
        state.getCOSObject().setItem(COSName.SMASK, mask);
        return state;
    }
}

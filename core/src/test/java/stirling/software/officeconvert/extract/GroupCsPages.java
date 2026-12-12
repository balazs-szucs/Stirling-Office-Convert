package stirling.software.officeconvert.extract;

import java.awt.geom.AffineTransform;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.graphics.form.PDFormXObject;
import org.apache.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState;

/**
 * Pages with transparency-group colour spaces that cannot be resolved: an
 * unknown name, a malformed array, and (control) no {@code /CS} at all. All
 * pages are 400x200 with a white background; samples are taken at the cell
 * centres (100,100) and (300,100).
 */
public final class GroupCsPages {

    private GroupCsPages() {}

    /** Red, then blue at constant alpha 0.5 over the right half, inside an isolated group. */
    public static PDDocument badGroup(COSName colourSpace) throws IOException {
        return grouped(new COSDictionary() {
            {
                setItem(COSName.S, COSName.TRANSPARENCY);
                setItem(COSName.CS, colourSpace);
                setBoolean(COSName.I, true);
            }
        }, "1 0 0 rg 0 0 400 200 re f q /GSCA gs 0 0 1 rg 200 0 200 200 re f Q");
    }

    /** Red, then green Difference over the right half, inside an isolated group. */
    public static PDDocument badArrayGroup() throws IOException {
        COSArray colourSpace = new COSArray();
        colourSpace.add(COSName.getPDFName("Bogus"));
        colourSpace.add(COSName.DEVICERGB);
        COSDictionary group = new COSDictionary();
        group.setItem(COSName.S, COSName.TRANSPARENCY);
        group.setItem(COSName.CS, colourSpace);
        group.setBoolean(COSName.I, true);
        return grouped(group, "1 0 0 rg 0 0 400 200 re f");
    }

    /** Control: no {@code /CS}; red, then green Difference over the right half. */
    public static PDDocument noColourSpaceGroup() throws IOException {
        COSDictionary group = new COSDictionary();
        group.setItem(COSName.S, COSName.TRANSPARENCY);
        group.setBoolean(COSName.I, true);
        return grouped(group, "1 0 0 rg 0 0 400 200 re f q /GSDIFF gs 0 1 0 rg 200 0 200 200 re f Q");
    }

    /** Blue fill under a luminosity soft mask (white left half) with an unknown group {@code /CS}. */
    public static PDDocument blueUnderBadColourSpaceMask() throws IOException {
        PDDocument doc = new PDDocument();
        PDPage page = new PDPage(new PDRectangle(400, 200));
        doc.addPage(page);
        PDFormXObject maskShape = new PDFormXObject(doc);
        maskShape.setBBox(new PDRectangle(400, 200));
        maskShape.setMatrix(new AffineTransform(1, 0, 0, 1, 0, 0));
        maskShape.setResources(new PDResources());
        COSDictionary group = new COSDictionary();
        group.setItem(COSName.S, COSName.TRANSPARENCY);
        group.setItem(COSName.CS, COSName.getPDFName("NoSuchCS"));
        group.setBoolean(COSName.I, true);
        maskShape.getCOSObject().setItem(COSName.GROUP, group);
        try (OutputStream out = maskShape.getContentStream().createOutputStream()) {
            out.write("1 g 0 0 200 200 re f".getBytes(StandardCharsets.US_ASCII));
        }
        COSDictionary mask = new COSDictionary();
        mask.setItem(COSName.TYPE, COSName.MASK);
        mask.setItem(COSName.S, COSName.LUMINOSITY);
        mask.setItem(COSName.G, maskShape.getCOSObject());
        PDExtendedGraphicsState state = new PDExtendedGraphicsState();
        state.getCOSObject().setItem(COSName.SMASK, mask);
        PDResources resources = new PDResources();
        resources.put(COSName.getPDFName("GS1"), state);
        page.setResources(resources);
        PDStream s = new PDStream(doc);
        try (OutputStream o = s.createOutputStream()) {
            o.write("1 1 1 rg 0 0 400 200 re f /GS1 gs 0 0 1 rg 0 0 400 200 re f"
                    .getBytes(StandardCharsets.US_ASCII));
        }
        page.setContents(s);
        return doc;
    }

    private static PDDocument grouped(COSDictionary group, String content) throws IOException {
        PDDocument doc = new PDDocument();
        PDPage page = new PDPage(new PDRectangle(400, 200));
        doc.addPage(page);
        PDFormXObject form = new PDFormXObject(doc);
        form.setBBox(new PDRectangle(400, 200));
        form.getCOSObject().setItem(COSName.GROUP, group);
        PDResources formResources = new PDResources();
        PDExtendedGraphicsState ca = new PDExtendedGraphicsState();
        ca.setNonStrokingAlphaConstant(0.5f);
        ca.setStrokingAlphaConstant(0.5f);
        formResources.put(COSName.getPDFName("GSCA"), ca);
        PDExtendedGraphicsState diff = new PDExtendedGraphicsState();
        diff.setBlendMode(org.apache.pdfbox.pdmodel.graphics.blend.BlendMode.DIFFERENCE);
        formResources.put(COSName.getPDFName("GSDIFF"), diff);
        form.setResources(formResources);
        try (OutputStream o = form.getContentStream().createOutputStream()) {
            o.write(content.getBytes(StandardCharsets.US_ASCII));
        }
        PDResources resources = new PDResources();
        resources.put(COSName.getPDFName("F0"), form);
        page.setResources(resources);
        PDStream s = new PDStream(doc);
        try (OutputStream o = s.createOutputStream()) {
            o.write("1 1 1 rg 0 0 400 200 re f /F0 Do".getBytes(StandardCharsets.US_ASCII));
        }
        page.setContents(s);
        return doc;
    }
}

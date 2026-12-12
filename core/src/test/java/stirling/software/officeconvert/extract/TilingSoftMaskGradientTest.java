package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBoolean;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSFloat;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.graphics.form.PDTransparencyGroup;
import org.apache.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState;
import org.apache.pdfbox.rendering.ImageType;
import org.junit.jupiter.api.Test;

/**
 * A luminosity soft mask driven by a shading gradient, applied to a shading-pattern
 * fill inside a tiling pattern (the PDFBOX-6232 trio, with an isolated group around
 * it), must sample the gradient in tile space: the mask value at a point is the
 * gradient value at the same point of its tile cell, repeated per tile. PDFBox
 * samples the flipped mask row, inverting the gradient (backdrop bleeding through
 * where the mask should be strong); GuardedRenderer re-wraps the paint flipped.
 */
public class TilingSoftMaskGradientTest {

    private static final int SIZE = 200;
    private static final int TILE_Y = 100;
    private static final int TOLERANCE = 12;

    @Test
    void gradientMaskInsideIsolatedGroupMatchesOracle() throws IOException {
        try (PDDocument doc = offsetTrio(true, true)) {
            assertGradientAgainstOracle(doc, 1f);
        }
    }

    @Test
    void gradientMaskWithoutGroupMatchesOracle() throws IOException {
        try (PDDocument doc = offsetTrio(false, true)) {
            assertGradientAgainstOracle(doc, 1f);
        }
    }

    @Test
    void gradientMaskAtDoubleScaleMatchesOracle() throws IOException {
        try (PDDocument doc = offsetTrio(true, true)) {
            assertGradientAgainstOracle(doc, 2f);
        }
    }

    @Test
    void solidMaskControlStaysHalfThrough() throws IOException {
        try (PDDocument doc = offsetTrio(true, false)) {
            BufferedImage image = new GuardedRenderer(doc, "test").draw(0, 1f, ImageType.RGB);
            for (int pdfY : new int[] {12, 37, 62, 87, 112, 137, 162, 187}) {
                double t = (pdfY % 50) / 50.0;
                // visible gradient blue->green at t, solid mask alpha 0.5, over 0.5-red backdrop
                int[] expected = {(int) (128 * 0.5), (int) (255 * t * 0.5), (int) (255 * (1 - t) * 0.5)};
                assertPixel(image, 100, pdfY, expected);
            }
        }
    }

    private static void assertGradientAgainstOracle(PDDocument doc, float scale) throws IOException {
        BufferedImage image = new GuardedRenderer(doc, "test").draw(0, scale, ImageType.RGB);
        int scaleInt = Math.round(scale);
        for (int pdfY : new int[] {12, 37, 62, 87, 112, 137, 162, 187}) {
            double t = (pdfY % 50) / 50.0;
            // mask luminosity = t (black->white over the cell); visible blue->green at t;
            // composited over the (0.5, 0, 0) backdrop inside the group
            int[] expected = {
                (int) Math.round(128 * (1 - t)),
                (int) Math.round(255 * t * t),
                (int) Math.round(255 * (1 - t) * t)
            };
            int rgb = image.getRGB(100 * scaleInt, (SIZE - pdfY) * scaleInt);
            for (int c = 0; c < 3; c++) {
                int actual = (rgb >> (16 - 8 * c)) & 0xFF;
                assertEquals(expected[c], actual, TOLERANCE,
                        "pdfY=" + pdfY + " scale=" + scale + " channel=" + c);
            }
        }
    }

    private static void assertPixel(BufferedImage image, int pdfX, int pdfY, int[] expected) {
        int rgb = image.getRGB(pdfX, SIZE - pdfY);
        for (int c = 0; c < 3; c++) {
            int actual = (rgb >> (16 - 8 * c)) & 0xFF;
            assertEquals(expected[c], actual, TOLERANCE, "pdfY=" + pdfY + " channel=" + c);
        }
    }

    // ---- synthetic documents ----

    // Tiling pattern whose cell is y in [100, 150] (step 50), filling the page.
    // Cell content: ExtGState with a luminosity soft mask (group = shading-pattern
    // gradient black->white over the cell, or a solid 0.5 fill when gradientMask is
    // false), then a fill with a shading pattern blue->green over the cell.
    // Page: (optionally inside an isolated group) a 0.5-red backdrop, then the tiling fill.
    private static PDDocument offsetTrio(boolean outerGroup, boolean gradientMask) throws IOException {
        PDDocument doc = new PDDocument();
        float y0 = TILE_Y;
        float y1 = TILE_Y + 50;
        PDResources maskRes = new PDResources();
        String maskContent;
        if (gradientMask) {
            maskRes.getCOSObject().setItem(COSName.PATTERN,
                    dict1("MP", shadingPattern(doc, new float[] {0, 0, 0}, new float[] {1, 1, 1}, y0, y1)));
            maskContent = "/Pattern cs /MP scn 0 " + y0 + " 200 50 re f";
        } else {
            maskContent = "0.5 g 0 " + y0 + " 200 50 re f";
        }
        PDTransparencyGroup maskGroup = groupForm(doc, maskContent, maskRes);
        maskGroup.setBBox(new PDRectangle(0, y0, SIZE, 50));

        COSStream tile = doc.getDocument().createCOSStream();
        tile.setInt(COSName.getPDFName("PatternType"), 1);
        tile.setInt(COSName.getPDFName("PaintType"), 1);
        tile.setInt(COSName.getPDFName("TilingType"), 1);
        tile.setItem(COSName.BBOX, numbers(0, y0, SIZE, y1));
        tile.setFloat(COSName.getPDFName("XStep"), SIZE);
        tile.setFloat(COSName.getPDFName("YStep"), 50f);
        tile.setItem(COSName.MATRIX, numbers(1, 0, 0, 1, 0, 0));
        PDResources tileRes = new PDResources();
        tileRes.put(COSName.getPDFName("GS1"), new PDExtendedGraphicsState(softMaskGs(maskGroup)));
        tileRes.getCOSObject().setItem(COSName.PATTERN,
                dict1("SP", shadingPattern(doc, new float[] {0, 0, 1}, new float[] {0, 1, 0}, y0, y1)));
        tile.setItem(COSName.RESOURCES, tileRes.getCOSObject());
        write(tile, "/GS1 gs /Pattern cs /SP scn 0 " + y0 + " 200 50 re f");

        String backdropAndFill = "0.5 0 0 rg 0 0 200 200 re f /Pattern cs /P scn 0 0 200 200 re f";
        if (outerGroup) {
            PDResources groupRes = new PDResources();
            groupRes.getCOSObject().setItem(COSName.PATTERN, dict1("P", tile));
            PDTransparencyGroup group = groupForm(doc, backdropAndFill, groupRes);
            COSDictionary groupAttrs = (COSDictionary) group.getCOSObject().getDictionaryObject(COSName.GROUP);
            groupAttrs.setItem(COSName.getPDFName("I"), COSBoolean.TRUE);
            PDPage page = page(doc, "/OG Do");
            page.getResources().put(COSName.getPDFName("OG"), group);
        } else {
            PDPage page = page(doc, backdropAndFill);
            page.getResources().getCOSObject().setItem(COSName.PATTERN, dict1("P", tile));
        }
        return doc;
    }

    private static PDPage page(PDDocument doc, String content) throws IOException {
        PDPage page = new PDPage(new PDRectangle(0, 0, SIZE, SIZE));
        page.setResources(new PDResources());
        PDStream stream = new PDStream(doc);
        write(stream.getCOSObject(), content);
        page.setContents(stream);
        doc.addPage(page);
        return page;
    }

    private static PDTransparencyGroup groupForm(PDDocument doc, String content, PDResources res)
            throws IOException {
        PDTransparencyGroup form = new PDTransparencyGroup(doc);
        form.setBBox(new PDRectangle(0, 0, SIZE, SIZE));
        COSDictionary group = new COSDictionary();
        group.setItem(COSName.S, COSName.TRANSPARENCY);
        group.setItem(COSName.CS, COSName.DEVICERGB);
        form.getCOSObject().setItem(COSName.GROUP, group);
        if (res != null) {
            form.setResources(res);
        }
        write(form.getContentStream().getCOSObject(), content);
        return form;
    }

    private static COSDictionary softMaskGs(PDTransparencyGroup form) {
        COSDictionary gs = new COSDictionary();
        COSDictionary smask = new COSDictionary();
        smask.setItem(COSName.S, COSName.LUMINOSITY);
        smask.setItem(COSName.G, form.getCOSObject());
        smask.setItem(COSName.BC, numbers(0, 0, 0));
        gs.setItem(COSName.SMASK, smask);
        return gs;
    }

    private static COSDictionary shadingPattern(PDDocument doc, float[] c0, float[] c1, float y0, float y1) {
        COSDictionary pattern = new COSDictionary();
        pattern.setInt(COSName.getPDFName("PatternType"), 2);
        pattern.setItem(COSName.SHADING, axialShading(doc, c0, c1, y0, y1));
        pattern.setItem(COSName.MATRIX, numbers(1, 0, 0, 1, 0, 0));
        return pattern;
    }

    private static COSDictionary axialShading(PDDocument doc, float[] c0, float[] c1, float y0, float y1) {
        COSDictionary shading = new COSDictionary();
        shading.setInt(COSName.SHADING_TYPE, 2);
        shading.setItem(COSName.COLORSPACE, COSName.DEVICERGB);
        shading.setItem(COSName.COORDS, numbers(0, y0, 0, y1));
        shading.setItem(COSName.DOMAIN, numbers(0, 1));
        COSArray extend = new COSArray();
        extend.add(COSBoolean.TRUE);
        extend.add(COSBoolean.TRUE);
        shading.setItem(COSName.EXTEND, extend);
        COSDictionary function = new COSDictionary();
        function.setInt(COSName.FUNCTION_TYPE, 2);
        function.setItem(COSName.DOMAIN, numbers(0, 1));
        function.setItem(COSName.C0, numbers(c0));
        function.setItem(COSName.C1, numbers(c1));
        function.setInt(COSName.N, 1);
        shading.setItem(COSName.FUNCTION, function);
        return shading;
    }

    private static COSDictionary dict1(String name, COSDictionary value) {
        COSDictionary dict = new COSDictionary();
        dict.setItem(COSName.getPDFName(name), value);
        return dict;
    }

    private static COSArray numbers(float... values) {
        COSArray array = new COSArray();
        for (float value : values) {
            array.add(new COSFloat(value));
        }
        return array;
    }

    private static void write(COSStream stream, String text) throws IOException {
        try (OutputStream out = stream.createOutputStream()) {
            out.write(text.getBytes(StandardCharsets.ISO_8859_1));
        }
    }
}

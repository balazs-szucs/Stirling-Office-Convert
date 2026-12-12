package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.awt.image.BufferedImage;

import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.graphics.form.PDTransparencyGroup;
import org.apache.pdfbox.rendering.ImageType;
import org.junit.jupiter.api.Test;

/**
 * Transparency groups whose {@code /CS} cannot be resolved must still paint.
 * MuPDF warns "Ignoring XObject blending colorspace" and renders the group in
 * the surrounding space; the expected pixels below are MuPDF's (72 dpi).
 */
public class GroupColourSpaceTest {

    private static BufferedImage draw(PDDocument doc) throws Exception {
        return new GuardedRenderer(doc, "a test").draw(0, 1f, ImageType.RGB);
    }

    private static int channel(BufferedImage image, int x, int y, int shift) {
        int ix = Math.min(image.getWidth() - 1, x * image.getWidth() / 400);
        int iy = Math.min(image.getHeight() - 1, Math.max(0, image.getHeight() - y * image.getHeight() / 200));
        return (image.getRGB(ix, iy) >> shift) & 0xFF;
    }

    private static void assertPixel(BufferedImage image, int x, int y, int r, int g, int b) {
        assertEquals(r, channel(image, x, y, 16), 4, "red at " + x + "," + y);
        assertEquals(g, channel(image, x, y, 8), 4, "green at " + x + "," + y);
        assertEquals(b, channel(image, x, y, 0), 4, "blue at " + x + "," + y);
    }

    @Test
    void aGroupWithAnUnknownColourSpaceNameStillPaints() throws Exception {
        try (PDDocument doc = GroupCsPages.badGroup(COSName.getPDFName("NoSuchCS"))) {
            BufferedImage image = draw(doc);
            assertPixel(image, 100, 100, 255, 0, 0);
            assertPixel(image, 300, 100, 128, 0, 126);
        }
    }

    @Test
    void aGroupWithAMalformedColourSpaceArrayStillPaints() throws Exception {
        try (PDDocument doc = GroupCsPages.badArrayGroup()) {
            BufferedImage image = draw(doc);
            assertPixel(image, 100, 100, 255, 0, 0);
            assertPixel(image, 300, 100, 255, 0, 0);
        }
    }

    @Test
    void aGroupWithoutAColourSpaceStillPaints() throws Exception {
        try (PDDocument doc = GroupCsPages.noColourSpaceGroup()) {
            BufferedImage image = draw(doc);
            assertPixel(image, 100, 100, 255, 0, 0);
            assertPixel(image, 300, 100, 255, 255, 0);
        }
    }

    @Test
    void aSoftMaskWithAnUnknownGroupColourSpaceStillMasks() throws Exception {
        try (PDDocument doc = GroupCsPages.blueUnderBadColourSpaceMask()) {
            BufferedImage image = draw(doc);
            assertPixel(image, 100, 100, 0, 0, 255);
            assertPixel(image, 300, 100, 255, 255, 255);
        }
    }

    @Test
    void aResolvableColourSpaceLeavesTheGroupUnchanged() throws Exception {
        try (PDDocument doc = GroupCsPages.badGroup(COSName.DEVICERGB)) {
            PDTransparencyGroup group =
                    (PDTransparencyGroup) doc.getPage(0).getResources().getXObject(COSName.getPDFName("F0"));
            assertSame(group, GroupCsFallback.usable(group));
        }
    }

    @Test
    void strippingTheColourSpaceLeavesTheDocumentsGroupAlone() throws Exception {
        try (PDDocument doc = GroupCsPages.badGroup(COSName.getPDFName("NoSuchCS"))) {
            PDTransparencyGroup group =
                    (PDTransparencyGroup) doc.getPage(0).getResources().getXObject(COSName.getPDFName("F0"));
            PDTransparencyGroup usable = GroupCsFallback.usable(group);
            assertFalse(usable.getGroup().getCOSObject().containsKey(COSName.CS));
            assertEquals(
                    COSName.getPDFName("NoSuchCS"),
                    group.getGroup().getCOSObject().getDictionaryObject(COSName.CS));
        }
    }
}

package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.graphics.form.PDTransparencyGroup;
import org.apache.pdfbox.pdmodel.graphics.form.PDTransparencyGroupAttributes;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.rendering.ImageType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * Knockout transparency groups ({@code /K true}): each element composites against the group's
 * initial backdrop instead of accumulating onto earlier elements. Oracle pixels measured with
 * MuPDF 1.28 on the identical synth content (subagents/pd06-knockout/probe): knockout overlap =
 * blue at ca 0.5 over the yellow page background (129,129,126); the non-knockout control
 * accumulates blue over red (128,0,126).
 */
public class KnockoutGroupTest {

    // Image coords at 72 dpi on a 612x792 page: x = pdf x, y = 792 - pdf y.
    private static final int OVERLAP_X = 175;
    private static final int OVERLAP_Y = 792 - 175;
    private static final int RED_ONLY_X = 125;
    private static final int RED_ONLY_Y = 792 - 125;
    private static final int BLUE_ONLY_X = 225;
    private static final int BLUE_ONLY_Y = 792 - 225;
    private static final int GREEN_X = 125;
    private static final int GREEN_Y = 792 - 275;

    private static final String FILLS =
            "1 0 0 rg 0 0 100 100 re f "
                    + "q /GS2 gs 0 0 1 rg 50 50 100 100 re f Q "
                    + "0 1 0 rg 0 150 50 50 re f";

    @Test
    @Timeout(value = 60, unit = TimeUnit.SECONDS)
    void isolatedKnockoutOverwritesEarlierElement() throws IOException {
        try (PDDocument doc = knockoutDoc(true, true, FILLS)) {
            BufferedImage image = render(doc);
            assertPixel(image, OVERLAP_X, OVERLAP_Y, 129, 129, 126);
            assertPixel(image, BLUE_ONLY_X, BLUE_ONLY_Y, 129, 129, 126);
            assertPixel(image, RED_ONLY_X, RED_ONLY_Y, 255, 0, 0);
            // Disjoint later element must not erase earlier content outside its shape.
            assertPixel(image, GREEN_X, GREEN_Y, 0, 255, 0);
        }
    }

    @Test
    @Timeout(value = 60, unit = TimeUnit.SECONDS)
    void nonIsolatedKnockoutOverwritesEarlierElement() throws IOException {
        try (PDDocument doc = knockoutDoc(false, true, FILLS)) {
            BufferedImage image = render(doc);
            assertPixel(image, OVERLAP_X, OVERLAP_Y, 129, 129, 126);
            assertPixel(image, RED_ONLY_X, RED_ONLY_Y, 255, 0, 0);
            assertPixel(image, GREEN_X, GREEN_Y, 0, 255, 0);
        }
    }

    @Test
    @Timeout(value = 60, unit = TimeUnit.SECONDS)
    void nonKnockoutControlAccumulates() throws IOException {
        try (PDDocument doc = knockoutDoc(true, false, FILLS)) {
            BufferedImage image = render(doc);
            assertPixel(image, OVERLAP_X, OVERLAP_Y, 128, 0, 126);
            assertPixel(image, GREEN_X, GREEN_Y, 0, 255, 0);
        }
    }

    @Test
    @Timeout(value = 60, unit = TimeUnit.SECONDS)
    void knockoutStrokeOverwritesEarlierFill() throws IOException {
        String strokes =
                "1 0 0 rg 0 0 100 100 re f "
                        + "q /GS2 gs 0 0 1 RG 20 w 50 50 100 100 re S Q";
        try (PDDocument doc = knockoutDoc(true, true, strokes)) {
            BufferedImage image = render(doc);
            // pdf (150,175) -> form (50,75): inside the red fill, on the left
            // stroke band (rect x=50, width 20 -> band 40..60).
            assertPixel(image, 150, 792 - 175, 129, 129, 126);
            // Fill-only point away from the stroke stays red.
            assertPixel(image, RED_ONLY_X, RED_ONLY_Y, 255, 0, 0);
        }
    }

    @Test
    @Timeout(value = 60, unit = TimeUnit.SECONDS)
    void knockoutImageWithConstantAlphaOverwritesEarlierFill() throws IOException {
        try (PDDocument doc = knockoutDoc(
                true,
                true,
                "1 0 0 rg 0 0 100 100 re f q /GS2 gs 100 0 0 100 50 50 cm /Im Do Q")) {
            BufferedImage blue = new BufferedImage(2, 2, BufferedImage.TYPE_INT_RGB);
            for (int y = 0; y < 2; y++) {
                for (int x = 0; x < 2; x++) {
                    blue.setRGB(x, y, 0x0000FF);
                }
            }
            PDImageXObject image = LosslessFactory.createFromImage(doc, blue);
            PDPage page = doc.getPage(0);
            page.getResources().put(COSName.getPDFName("Im"), image);
            PDTransparencyGroup group =
                    (PDTransparencyGroup) page.getResources().getXObject(COSName.getPDFName("G1"));
            group.getResources().put(COSName.getPDFName("Im"), image);
            BufferedImage rendered = render(doc);
            // MuPDF oracle on identical content: (128,128,127).
            assertPixel(rendered, OVERLAP_X, OVERLAP_Y, 129, 129, 126);
            assertPixel(rendered, RED_ONLY_X, RED_ONLY_Y, 255, 0, 0);
        }
    }

    @Test
    @Timeout(value = 60, unit = TimeUnit.SECONDS)
    void knockoutTextOverwritesEarlierFill() throws IOException {
        try (PDDocument doc = textDoc()) {
            BufferedImage image = render(doc);
            int gray = 0;
            int purple = 0;
            for (int y = 587; y <= 687; y++) {
                for (int x = 105; x <= 330; x++) {
                    int rgb = image.getRGB(x, y);
                    int r = (rgb >> 16) & 0xFF;
                    int g = (rgb >> 8) & 0xFF;
                    int b = rgb & 0xFF;
                    if (r >= 100 && r <= 160 && g >= 100 && g <= 160 && Math.abs(r - g) <= 8) {
                        gray++;
                    } else if (g < 60 && r > 80 && b > 80) {
                        purple++;
                    }
                }
            }
            // MuPDF oracle on identical content: gray 3241, purple 0.
            assertTrue(gray > 500, "knocked-out text pixels: " + gray);
            assertTrue(purple < gray / 10, "accumulated text pixels: " + purple + " vs " + gray);
        }
    }

    private static PDDocument textDoc() throws IOException {
        PDDocument doc = knockoutDoc(
                true,
                true,
                "1 0 0 rg 0 0 200 100 re f "
                        + "q /GS2 gs 0 0 1 rg BT /F1 72 Tf 10 10 Td (MMMM) Tj ET Q");
        PDTransparencyGroup group = (PDTransparencyGroup) doc.getPage(0)
                .getResources()
                .getXObject(COSName.getPDFName("G1"));
        group.getResources().put(
                COSName.getPDFName("F1"), new PDType1Font(Standard14Fonts.FontName.HELVETICA));
        return doc;
    }

    private static void assertPixel(BufferedImage image, int x, int y, int r, int g, int b) {
        int rgb = image.getRGB(x, y);
        int ar = (rgb >> 16) & 0xFF;
        int ag = (rgb >> 8) & 0xFF;
        int ab = rgb & 0xFF;
        assertTrue(
                Math.abs(ar - r) <= 4 && Math.abs(ag - g) <= 4 && Math.abs(ab - b) <= 4,
                "pixel (" + x + "," + y + ") expected (" + r + "," + g + "," + b + ") got ("
                        + ar + "," + ag + "," + ab + ")");
    }

    private static BufferedImage render(PDDocument doc) throws IOException {
        return new GuardedRenderer(doc, "a test").draw(0, 1f, ImageType.RGB);
    }

    private static PDDocument knockoutDoc(boolean isolated, boolean knockout, String groupBody)
            throws IOException {
        PDDocument doc = new PDDocument();
        PDTransparencyGroup group = new PDTransparencyGroup(doc);
        group.setBBox(new PDRectangle(0, 0, 200, 200));
        COSDictionary attrs = new COSDictionary();
        attrs.setItem(COSName.S, COSName.TRANSPARENCY);
        attrs.setBoolean(COSName.I, isolated);
        attrs.setBoolean(COSName.K, knockout);
        attrs.setItem(COSName.CS, COSName.DEVICERGB);
        group.setGroup(new PDTransparencyGroupAttributes(attrs));
        PDResources groupResources = new PDResources();
        PDExtendedGraphicsState gs = new PDExtendedGraphicsState();
        gs.setNonStrokingAlphaConstant(0.5f);
        gs.setStrokingAlphaConstant(0.5f);
        groupResources.put(COSName.getPDFName("GS2"), gs);
        group.setResources(groupResources);
        write(group.getContentStream().getCOSObject(), groupBody);

        PDPage page = new PDPage(PDRectangle.LETTER);
        PDResources resources = new PDResources();
        resources.put(COSName.getPDFName("G1"), group);
        page.setResources(resources);
        PDStream stream = new PDStream(doc);
        write(stream.getCOSObject(),
                "1 1 0 rg 0 0 612 792 re f q 1 0 0 1 100 100 cm /G1 Do Q");
        page.setContents(stream);
        doc.addPage(page);
        return doc;
    }

    private static void write(COSStream stream, String text) throws IOException {
        try (OutputStream out = stream.createOutputStream()) {
            out.write(text.getBytes(StandardCharsets.ISO_8859_1));
        }
    }
}

package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

import javax.imageio.ImageIO;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.graphics.form.PDFormXObject;
import org.apache.pdfbox.pdmodel.graphics.pattern.PDTilingPattern;
import org.apache.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PageDrawer;
import org.apache.pdfbox.rendering.PageDrawerParameters;
import org.junit.jupiter.api.Test;

public class StateCopyRenderTest {

    private static final int RED = 0xFF0000;
    private static final int GREEN = 0x00FF00;
    private static final int BLUE = 0x0000FF;
    private static final int WHITE = 0xFFFFFF;

    private static final class CountingDrawer extends GuardedRenderer.Drawer {

        private int transfers;

        CountingDrawer(PageDrawerParameters parameters) throws IOException {
            super(parameters, "a test");
        }

        @Override
        protected void transferClip(Graphics2D graphics) {
            transfers++;
            super.transferClip(graphics);
        }
    }

    private static final class Counting extends GuardedRenderer {

        private CountingDrawer drawer;

        Counting(PDDocument doc) throws IOException {
            super(doc, "a test");
        }

        @Override
        protected PageDrawer createPageDrawer(PageDrawerParameters parameters) throws IOException {
            drawer = new CountingDrawer(parameters);
            return drawer;
        }
    }

    @Test
    void savedTextRunsDrawOnlyInsideTheClipSetBeforeThem() throws IOException {
        StringBuilder content = new StringBuilder("0 600 612 192 re W n ");
        for (int i = 0; i < 10; i++) {
            content.append("q 1 0 0 rg BT /F1 36 Tf 1 0 0 1 36 700 Tm (StateState) Tj ET Q ");
            content.append("q 1 0 0 rg BT /F1 36 Tf 1 0 0 1 36 500 Tm (StateState) Tj ET Q ");
        }
        try (PDDocument doc = doc(content.toString())) {
            BufferedImage image = render(doc);
            assertTrue(count(image, 30, 690, 300, 745, RED) > 100, "text inside the clip is drawn");
            assertEquals(0, count(image, 30, 490, 300, 545, RED), "text below the clip is left out");
        }
    }

    @Test
    void deviceClipTransfersDoNotRepeatPerSavedTextRun() throws IOException {
        StringBuilder content = new StringBuilder("0 600 612 192 re W n ");
        for (int i = 0; i < 200; i++) {
            content.append("q 1 0 0 rg BT /F1 12 Tf 1 0 0 1 36 700 Tm (State) Tj ET Q ");
        }
        try (PDDocument doc = doc(content.toString())) {
            Counting renderer = new Counting(doc);
            renderer.draw(0, 1f, ImageType.RGB);
            assertTrue(renderer.drawer.transfers <= 2,
                    "expected the device clip to be set once, was " + renderer.drawer.transfers);
        }
    }

    @Test
    void nestedSavedClipsIntersectThenRestore() throws IOException {
        String content = "0 0 1 rg 0 0 612 792 re f "
                + "q 100 100 200 200 re W n 1 0 0 rg 0 0 612 792 re f "
                + "q 200 200 200 200 re W n 0 1 0 rg 0 0 612 792 re f Q "
                + "1 1 0 rg 120 120 40 40 re f Q "
                + "1 0 1 rg 500 500 40 40 re f";
        try (PDDocument doc = doc(content)) {
            BufferedImage image = render(doc);
            assertEquals(0xFFFF00, rgb(image, 140, 140));
            assertEquals(GREEN, rgb(image, 250, 250));
            assertEquals(RED, rgb(image, 120, 280));
            assertEquals(BLUE, rgb(image, 350, 350));
            assertEquals(0xFF00FF, rgb(image, 520, 520));
            assertEquals(BLUE, rgb(image, 50, 50));
        }
    }

    @Test
    void curvedClipInsideASavedStateBoundsTheFill() throws IOException {
        String content = "q 400 400 m 400 455 355 500 300 500 c 245 500 200 455 200 400 c "
                + "200 345 245 300 300 300 c 355 300 400 345 400 400 c h W n "
                + "1 0 0 rg 0 0 612 792 re f Q 0 0 1 rg 500 700 50 50 re f";
        try (PDDocument doc = doc(content)) {
            BufferedImage image = render(doc);
            assertEquals(RED, rgb(image, 300, 400));
            assertEquals(WHITE, rgb(image, 220, 320));
            assertEquals(BLUE, rgb(image, 525, 725));
        }
    }

    @Test
    void emptyAndDegenerateClipsKeepTheStockPixels() throws IOException {
        try (PDDocument doc = doc("q W n 1 0 0 rg 100 100 50 50 re f Q")) {
            assertEquals(RED, rgb(render(doc), 125, 125));
        }
        try (PDDocument doc = doc("q 100 200 50 0 re W n 1 0 0 rg 0 0 612 792 re f Q")) {
            BufferedImage image = render(doc);
            assertEquals(WHITE, rgb(image, 300, 400));
        }
    }

    @Test
    void patternFillAndAlphaStateRestoreAfterSave() throws IOException {
        String content = "q /Pattern cs /P1 scn 100 100 200 200 re f Q "
                + "q /GS0 gs 0 0 1 rg 400 100 100 100 re f Q "
                + "0 1 0 rg 400 300 100 100 re f";
        try (PDDocument doc = doc(content)) {
            pattern(doc);
            gs(doc);
            BufferedImage image = render(doc);
            assertTrue(count(image, 100, 100, 300, 300, RED) > 100, "pattern tiles are drawn");
            assertTrue(count(image, 100, 100, 300, 300, WHITE) > 100, "gaps between tiles stay blank");
            int alpha = rgb(image, 450, 150);
            assertTrue((alpha >> 16 & 0xFF) > 110 && (alpha >> 16 & 0xFF) < 145, "half alpha red channel");
            assertEquals(0xFF, alpha & 0xFF);
            assertEquals(GREEN, rgb(image, 450, 350));
        }
    }

    @Test
    void formInsideASavedTransformIsClippedToItsBox() throws IOException {
        try (PDDocument doc = doc("q 1 0 0 1 100 100 cm /Fm1 Do Q")) {
            PDFormXObject form = new PDFormXObject(doc);
            form.setBBox(new PDRectangle(80, 40));
            form.setResources(new PDResources());
            write(form.getContentStream(), "q 1 0 0 rg 0 0 200 100 re f Q q 0 0 1 rg 10 10 20 20 re f Q");
            doc.getPage(0).getResources().put(COSName.getPDFName("Fm1"), form);
            BufferedImage image = render(doc);
            assertEquals(RED, rgb(image, 140, 135));
            assertEquals(BLUE, rgb(image, 120, 120));
            assertEquals(WHITE, rgb(image, 250, 120));
            assertEquals(WHITE, rgb(image, 140, 180));
        }
    }

    @Test
    void textStateInsideASavedStateDoesNotLeak() throws IOException {
        String content = "q 1 0 0 rg 1 0 0 RG BT /F1 36 Tf 1 Tr 1 0 0 1 36 700 Tm (Stroke) Tj ET Q "
                + "BT /F1 36 Tf 0 Tr 0 0 1 rg 1 0 0 1 36 620 Tm (Fill) Tj ET "
                + "q 0 1 0 rg BT /F1 36 Tf 3 Tr 1 0 0 1 36 500 Tm (Ghost) Tj ET Q";
        try (PDDocument doc = doc(content)) {
            BufferedImage image = render(doc);
            assertTrue(count(image, 30, 690, 320, 745, RED) > 20, "stroked text is drawn");
            assertTrue(count(image, 30, 610, 300, 665, BLUE) > 100, "fill text after restore is drawn filled");
            assertEquals(0, count(image, 30, 490, 320, 545, GREEN), "invisible text is not drawn");
        }
    }

    @Test
    void unbalancedAndNestedSavesStillDraw() throws IOException {
        String content = "Q Q q q 1 0 0 rg 100 100 50 50 re f Q 0 0 1 rg 200 100 50 50 re f";
        try (PDDocument doc = doc(content)) {
            BufferedImage image = render(doc);
            assertEquals(RED, rgb(image, 125, 125));
            assertEquals(BLUE, rgb(image, 225, 125));
        }
    }

    @Test
    void fixtureMatchesItsStoredRender() throws IOException {
        byte[] pdf;
        BufferedImage expected;
        try (InputStream in = StateCopyRenderTest.class.getResourceAsStream("/synth/state-copy/input.pdf")) {
            pdf = in.readAllBytes();
        }
        try (InputStream in = StateCopyRenderTest.class.getResourceAsStream("/synth/state-copy/output.png")) {
            expected = ImageIO.read(in);
        }
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            BufferedImage image = render(doc);
            assertEquals(expected.getWidth(), image.getWidth());
            assertEquals(expected.getHeight(), image.getHeight());
            assertArrayEquals(pixels(expected), pixels(image));
        }
    }

    private static PDDocument doc(String content) throws IOException {
        PDDocument doc = new PDDocument();
        PDPage page = new PDPage(PDRectangle.LETTER);
        page.setResources(new PDResources());
        PDStream stream = new PDStream(doc);
        write(stream, content);
        page.setContents(stream);
        doc.addPage(page);
        page.getResources().put(COSName.getPDFName("F1"), new PDType1Font(Standard14Fonts.FontName.HELVETICA));
        return doc;
    }

    private static void pattern(PDDocument doc) throws IOException {
        PDTilingPattern tiles = new PDTilingPattern();
        tiles.setBBox(new PDRectangle(10, 10));
        tiles.setXStep(10);
        tiles.setYStep(10);
        tiles.setPaintType(PDTilingPattern.PAINT_COLORED);
        tiles.setTilingType(PDTilingPattern.TILING_CONSTANT_SPACING);
        tiles.setResources(new PDResources());
        write(tiles.getContentStream(), "1 0 0 rg 0 0 5 5 re f");
        doc.getPage(0).getResources().put(COSName.getPDFName("P1"), tiles);
    }

    private static void gs(PDDocument doc) {
        PDExtendedGraphicsState state = new PDExtendedGraphicsState();
        state.setStrokingAlphaConstant(0.5f);
        state.setNonStrokingAlphaConstant(0.5f);
        doc.getPage(0).getResources().put(COSName.getPDFName("GS0"), state);
    }

    private static BufferedImage render(PDDocument doc) throws IOException {
        return new GuardedRenderer(doc, "a test").draw(0, 1f, ImageType.RGB);
    }

    private static int rgb(BufferedImage image, int pdfX, int pdfY) {
        return image.getRGB(pdfX, image.getHeight() - pdfY) & 0xFFFFFF;
    }

    private static int count(BufferedImage image, int pdfX0, int pdfY0, int pdfX1, int pdfY1, int colour) {
        int found = 0;
        for (int y = pdfY0; y < pdfY1; y++) {
            for (int x = pdfX0; x < pdfX1; x++) {
                if (rgb(image, x, y) == colour) {
                    found++;
                }
            }
        }
        return found;
    }

    private static int[] pixels(BufferedImage image) {
        return image.getRGB(0, 0, image.getWidth(), image.getHeight(), null, 0, image.getWidth());
    }

    private static void write(PDStream stream, String text) throws IOException {
        try (OutputStream out = stream.getCOSObject().createOutputStream()) {
            out.write(text.getBytes(StandardCharsets.ISO_8859_1));
        }
    }
}

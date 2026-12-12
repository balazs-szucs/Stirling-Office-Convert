package stirling.software.officeconvert.topdf.html;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

import javax.imageio.ImageIO;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.topdf.OfficeToPdf;

/** {@code image-rendering: pixelated/crisp-edges}: an upscaled picture keeps hard squares, not a smooth blend. */
class HtmlImageRenderingTest {

    @TempDir
    Path dir;

    // 4x2, every pixel a different colour, so an embedded upscale can be checked block by block
    private static final int[][] SOURCE = {
        {0xFF0000, 0x00FF00, 0x0000FF, 0xFFFFFF},
        {0x000000, 0xFFFF00, 0x00FFFF, 0xFF00FF},
    };

    private static String sourcePng() throws IOException {
        BufferedImage img = new BufferedImage(4, 2, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < 2; y++) {
            for (int x = 0; x < 4; x++) {
                img.setRGB(x, y, SOURCE[y][x]);
            }
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, "png", out);
        return "data:image/png;base64," + Base64.getEncoder().encodeToString(out.toByteArray());
    }

    private record Converted(List<BufferedImage> images, BufferedImage rendered) {}

    private Converted convert(String name, String html) throws IOException {
        Path in = Files.writeString(dir.resolve(name), html, StandardCharsets.UTF_8);
        Path out = dir.resolve(name + ".pdf");
        OfficeToPdf.convert(in, out, OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            List<BufferedImage> pixels = new ArrayList<>();
            for (PDPage page : doc.getPages()) {
                for (var xname : page.getResources().getXObjectNames()) {
                    if (page.getResources().getXObject(xname) instanceof PDImageXObject image) {
                        pixels.add(image.getImage());
                    }
                }
            }
            return new Converted(pixels, new PDFRenderer(doc).renderImageWithDPI(0, 96));
        }
    }

    private static int rgb(BufferedImage img, int x, int y) {
        return img.getRGB(x, y) & 0xFFFFFF;
    }

    /** The embedded picture is the source scaled by nearest neighbour to the 400x200 CSS pixels it is shown at. */
    private static void assertNearestBlocks(BufferedImage pixels) {
        assertEquals(400, pixels.getWidth(), "embedded width");
        assertEquals(200, pixels.getHeight(), "embedded height");
        for (int sy = 0; sy < 2; sy++) {
            for (int sx = 0; sx < 4; sx++) {
                int colour = SOURCE[sy][sx];
                // block centres and the pixels either side of the block edge are the source colour, with no blend
                assertEquals(colour, rgb(pixels, sx * 100 + 50, sy * 100 + 50), "centre " + sx + "," + sy);
                assertEquals(colour, rgb(pixels, sx * 100 + 99, sy * 100 + 50), "right edge " + sx + "," + sy);
                assertEquals(colour, rgb(pixels, sx * 100, sy * 100 + 50), "left edge " + sx + "," + sy);
            }
        }
    }

    @Test
    void pixelatedUpscalingEmbedsNearestNeighbourBlocks() throws IOException {
        Converted c = convert("pixelated.html", "<html><body>"
                + "<img src=\"" + sourcePng() + "\" style=\"width:400px;height:200px;image-rendering:pixelated\">"
                + "</body></html>");
        assertEquals(1, c.images().size());
        assertNearestBlocks(c.images().get(0));
        assertRenderedCentres(c.rendered());
    }

    @Test
    void crispEdgesInheritedFromAnAncestorEmbedNearestNeighbourBlocks() throws IOException {
        Converted c = convert("crisp.html", "<html><body><div style=\"image-rendering:crisp-edges\">"
                + "<img src=\"" + sourcePng() + "\" style=\"width:400px;height:200px\"></div></body></html>");
        assertEquals(1, c.images().size());
        assertNearestBlocks(c.images().get(0));
        assertRenderedCentres(c.rendered());
    }

    @Test
    void autoKeepsTheOriginalPixels() throws IOException {
        Converted c = convert("auto.html", "<html><body>"
                + "<img src=\"" + sourcePng() + "\" style=\"width:400px;height:200px;image-rendering:auto\">"
                + "</body></html>");
        assertEquals(1, c.images().size());
        BufferedImage pixels = c.images().get(0);
        assertEquals(4, pixels.getWidth(), "embedded width");
        assertEquals(2, pixels.getHeight(), "embedded height");
        for (int y = 0; y < 2; y++) {
            for (int x = 0; x < 4; x++) {
                assertEquals(SOURCE[y][x], rgb(pixels, x, y), "pixel " + x + "," + y);
            }
        }
        assertRenderedCentres(c.rendered());
    }

    /** Block centres of the rendered page are the source colours (the bounding box is found from the red corner). */
    private static void assertRenderedCentres(BufferedImage page) {
        int minX = Integer.MAX_VALUE;
        int minY = Integer.MAX_VALUE;
        int maxX = -1;
        int maxY = -1;
        for (int y = 0; y < page.getHeight(); y++) {
            for (int x = 0; x < page.getWidth(); x++) {
                int p = rgb(page, x, y);
                if (p != 0xFFFFFF) {
                    minX = Math.min(minX, x);
                    maxX = Math.max(maxX, x);
                    minY = Math.min(minY, y);
                    maxY = Math.max(maxY, y);
                }
            }
        }
        assertTrue(maxX > minX && maxY > minY, "a picture was rendered");
        int blockW = (maxX - minX + 1) / 4;
        int blockH = (maxY - minY + 1) / 2;
        for (int sy = 0; sy < 2; sy++) {
            for (int sx = 0; sx < 4; sx++) {
                int x = minX + sx * blockW + blockW / 2;
                int y = minY + sy * blockH + blockH / 2;
                assertEquals(SOURCE[sy][sx], rgb(page, x, y), "rendered centre " + sx + "," + sy);
            }
        }
    }
}

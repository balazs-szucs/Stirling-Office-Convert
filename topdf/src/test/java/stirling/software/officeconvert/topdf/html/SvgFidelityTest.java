package stirling.software.officeconvert.topdf.html;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.topdf.OfficeToPdf;

/** SVG-to-PDF fidelity cases checked against Chromium's rendering of the same drawing. */
class SvgFidelityTest {

    @TempDir
    Path dir;

    private BufferedImage draw(String svg) throws IOException {
        Path in = dir.resolve("in.svg");
        Path out = dir.resolve("in.svg.pdf");
        Files.write(in, svg.getBytes(StandardCharsets.UTF_8));
        OfficeToPdf.convert(in, out, OfficeToPdf.Options.defaults());
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            return new PDFRenderer(doc).renderImage(0, 4f / 3f);
        }
    }

    private static boolean near(int rgb, int want) {
        for (int shift = 0; shift <= 16; shift += 8) {
            if (Math.abs(((rgb >> shift) & 0xFF) - ((want >> shift) & 0xFF)) > 24) {
                return false;
            }
        }
        return true;
    }

    private static int rgb(BufferedImage img, int x, int y) {
        return img.getRGB(x, y) & 0xFFFFFF;
    }

    @Test
    void transformAttributeRejectsCssOnlyFunctionsButStyleAllowsThem() throws IOException {
        BufferedImage img = draw("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"200\" height=\"140\">"
                + "<rect width=\"200\" height=\"140\" fill=\"#ffffff\"/>"
                + "<g transform=\"translateX(100)\"><rect width=\"40\" height=\"40\" fill=\"#ff0000\"/></g>"
                + "<g style=\"transform: translateX(100px)\"><rect y=\"70\" width=\"40\" height=\"40\" fill=\"#00aa00\"/></g>"
                + "</svg>");
        assertTrue(near(rgb(img, 20, 20), 0xFF0000),
                "translateX in the transform attribute is invalid SVG, so nothing moves: "
                        + Integer.toHexString(rgb(img, 20, 20)));
        assertTrue(near(rgb(img, 120, 20), 0xFFFFFF), "the attribute rect stays at the origin");
        assertTrue(near(rgb(img, 120, 90), 0x00AA00),
                "translateX in the CSS transform property moves: " + Integer.toHexString(rgb(img, 120, 90)));
        assertTrue(near(rgb(img, 20, 90), 0xFFFFFF));
    }

    @Test
    void clipAndMaskOnUseApplyInShadowSpace() throws IOException {
        BufferedImage img = draw("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"240\" height=\"160\">"
                + "<rect width=\"240\" height=\"160\" fill=\"#ffffff\"/><defs>"
                + "<g id=\"s\"><rect width=\"60\" height=\"40\" fill=\"#ff0000\"/></g>"
                + "<clipPath id=\"c\"><rect width=\"25\" height=\"40\"/></clipPath>"
                + "<g id=\"m\"><rect width=\"60\" height=\"50\" fill=\"#ff8800\"/></g>"
                + "<mask id=\"mk\"><rect width=\"30\" height=\"50\" fill=\"#ffffff\"/></mask></defs>"
                + "<use href=\"#s\" transform=\"translate(100,10)\" x=\"10\" y=\"5\" clip-path=\"url(#c)\"/>"
                + "<use href=\"#m\" x=\"10\" y=\"70\" mask=\"url(#mk)\"/></svg>");
        assertTrue(near(rgb(img, 130, 30), 0xFF0000),
                "clip is in shadow space (past x=125): " + Integer.toHexString(rgb(img, 130, 30)));
        assertTrue(near(rgb(img, 145, 30), 0xFFFFFF), "past the 25-wide clip");
        assertTrue(near(rgb(img, 25, 95), 0xFF8800),
                "mask content is in shadow space: " + Integer.toHexString(rgb(img, 25, 95)));
        assertTrue(near(rgb(img, 55, 95), 0xFFFFFF), "past the 30-wide mask window");
        assertEquals(240, img.getWidth());
    }

    @Test
    void gaussianBlurHasGaussianProfile() throws IOException {
        BufferedImage img = draw("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"200\" height=\"140\">"
                + "<rect width=\"200\" height=\"140\" fill=\"#ffffff\"/>"
                + "<filter id=\"b\"><feGaussianBlur stdDeviation=\"4\"/></filter>"
                + "<rect x=\"50\" y=\"30\" width=\"80\" height=\"80\" fill=\"#000000\" filter=\"url(#b)\"/></svg>");
        int edge = rgb(img, 50, 70) & 0xFF;
        assertTrue(edge > 100 && edge < 160, "blur edge at the rect boundary is mid-grey, got " + edge);
        assertTrue((rgb(img, 38, 70) & 0xFF) > 210, "well outside the blur the page is white");
        assertTrue((rgb(img, 62, 70) & 0xFF) < 50, "well inside the blur the rect is black");
    }
}

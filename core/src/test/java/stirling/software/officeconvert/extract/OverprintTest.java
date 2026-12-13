package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.util.Base64;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.imageio.ImageIO;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.graphics.color.PDDeviceCMYK;
import org.apache.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState;
import org.apache.pdfbox.rendering.ImageType;
import org.junit.jupiter.api.Test;

import stirling.software.officeconvert.PdfToSvg;

class OverprintTest {

    // DeviceCMYK cyan (1,0,0,0) and magenta (0,1,0,0) through PDFBox's CGATS profile.
    private static final int CYAN = 0x00AEEF;
    private static final int MAGENTA = 0xEC008C;
    // Protected overlaps merge to CMYK (1,1,0,0); the alpha row merges to (1,0.5,0,0).
    // MuPDF -M 1 gives 2e3092 / 0072bc for the same rows; SOC's ICC inverse of the
    // destination shifts them slightly (see synth/overprint/README.txt).
    private static final int BLUE = 0x2B2C8A;
    private static final int BLUE_ALPHA = 0x005CA6;

    private static final int[] ROW_Y = {50, 98, 146, 194, 242, 290, 338, 386, 434, 482};

    private static PDDocument trio() throws IOException {
        File tmp = Files.createTempFile("overprint", ".pdf").toFile();
        try (InputStream in = OverprintTest.class.getResourceAsStream("/synth/overprint/input.pdf")) {
            Files.copy(in, tmp.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        }
        return Loader.loadPDF(tmp);
    }

    private static int rgb(BufferedImage image, int x, int y) {
        return image.getRGB(x, y) & 0xFFFFFF;
    }

    @Test
    void cmykOverprintProtectsZeroComponentsInTheRaster() throws IOException {
        try (PDDocument doc = trio()) {
            BufferedImage image = new GuardedRenderer(doc, "a test").draw(0, 1f, ImageType.RGB);
            assertEquals(BLUE, rgb(image, 110, ROW_Y[0]), "OPM 1 fill");
            assertEquals(MAGENTA, rgb(image, 110, ROW_Y[1]), "OPM 0 fill paints every component");
            assertEquals(BLUE, rgb(image, 110, ROW_Y[2]), "OPM 3 behaves like OPM 1");
            assertEquals(MAGENTA, rgb(image, 110, ROW_Y[3]), "no ExtGState");
            assertEquals(BLUE, rgb(image, 110, ROW_Y[4]), "OP alone sets non-stroking overprint");
            assertEquals(MAGENTA, rgb(image, 110, ROW_Y[5]), "op=false wins for fill");
            assertEquals(BLUE, rgb(image, 110, ROW_Y[6]), "OPM 1 stroke");
            assertEquals(MAGENTA, rgb(image, 110, ROW_Y[7]), "stroke without ExtGState");
            assertEquals(BLUE_ALPHA, rgb(image, 110, ROW_Y[8]), "OPM 1 with ca=0.5");
            assertEquals(0x00FF00, rgb(image, 110, ROW_Y[9]), "DeviceRGB never protects");
            assertEquals(CYAN, rgb(image, 50, ROW_Y[0]), "base cyan untouched");
            assertEquals(MAGENTA, rgb(image, 170, ROW_Y[0]), "overpaint alone on white");
        }
    }

    @Test
    void cmykOverprintGlyphsBlendAgainstTheBackdrop() throws IOException {
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.LETTER);
            doc.addPage(page);
            PDExtendedGraphicsState over = new PDExtendedGraphicsState();
            over.setStrokingOverprintControl(true);
            over.setNonStrokingOverprintControl(true);
            over.setOverprintMode(1);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.setNonStrokingColor(new org.apache.pdfbox.pdmodel.graphics.color.PDColor(
                        new float[] {1, 0, 0, 0}, PDDeviceCMYK.INSTANCE));
                cs.addRect(50, 400, 400, 300);
                cs.fill();
                cs.setGraphicsStateParameters(over);
                cs.setNonStrokingColor(new org.apache.pdfbox.pdmodel.graphics.color.PDColor(
                        new float[] {0, 1, 0, 0}, PDDeviceCMYK.INSTANCE));
                cs.beginText();
                cs.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD), 200);
                cs.newLineAtOffset(150, 500);
                cs.showText("H");
                cs.endText();
            }
            BufferedImage image = new GuardedRenderer(doc, "a test").draw(0, 1f, ImageType.RGB);
            int blue = 0;
            for (int y = 0; y < image.getHeight(); y++) {
                for (int x = 0; x < image.getWidth(); x++) {
                    if (rgb(image, x, y) == BLUE) {
                        blue++;
                    }
                }
            }
            assertTrue(blue > 100, "glyph interiors carry the protected cyan, saw " + blue);
        }
    }

    @Test
    void cmykOverprintBecomesRasterInSvg() throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (PDDocument doc = trio()) {
            PdfToSvg.writePage(doc, 0, out, PdfToSvg.Options.defaults());
        }
        String svg = out.toString(java.nio.charset.StandardCharsets.UTF_8);
        Matcher images = Pattern.compile("data:image/png;base64,([A-Za-z0-9+/=]+)").matcher(svg);
        int rasterised = 0;
        boolean sawBlue = false;
        boolean sawAlphaBlue = false;
        while (images.find()) {
            BufferedImage img = ImageIO.read(new java.io.ByteArrayInputStream(
                    Base64.getDecoder().decode(images.group(1))));
            rasterised++;
            for (int y = 0; y < img.getHeight(); y++) {
                for (int x = 0; x < img.getWidth(); x++) {
                    int pixel = img.getRGB(x, y) & 0xFFFFFF;
                    if (pixel == BLUE) {
                        sawBlue = true;
                    }
                    if (pixel == BLUE_ALPHA) {
                        sawAlphaBlue = true;
                    }
                }
            }
        }
        assertEquals(5, rasterised, "rows 0, 2, 4, 6 and 8 rasterise; the rest stay paths");
        assertTrue(sawBlue, "protected blue in a rasterised shape");
        assertTrue(sawAlphaBlue, "alpha-blended protected blue");
        assertTrue(svg.contains("#ec008c"), "unprotected rows stay vector magenta paths");
    }
}

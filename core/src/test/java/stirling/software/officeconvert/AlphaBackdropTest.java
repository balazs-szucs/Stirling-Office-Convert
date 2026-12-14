package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.imageio.ImageIO;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * A translucent picture carries no backdrop of its own: in the PDF it was composed over whatever
 * was painted under it, but the HTML page under it is white. Extraction must bake the transparency
 * over that PDF backdrop, or a navy image at half opacity over a red panel reaches the browser as
 * half-opacity navy over white.
 */
class AlphaBackdropTest {

    private static final Pattern IMAGE = Pattern.compile("data:image/png;base64,([A-Za-z0-9+/=\\s]+)");

    @TempDir Path dir;

    @Test
    void extGStateAlphaOverRedBackdropIsBakedOverRed() throws IOException {
        Path pdf = dir.resolve("extg-red.pdf");
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.LETTER);
            doc.addPage(page);
            PDExtendedGraphicsState gs = new PDExtendedGraphicsState();
            gs.setNonStrokingAlphaConstant(0.5f);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.setNonStrokingColor(1f, 0f, 0f);
                cs.addRect(100, 400, 200, 200);
                cs.fill();
                PDImageXObject img = LosslessFactory.createFromImage(doc, solid(0xFF000080, 200, 200));
                cs.setGraphicsStateParameters(gs);
                cs.drawImage(img, 100, 400, 200, 200);
            }
            doc.save(pdf.toFile());
        }
        // Half-opacity navy over red: (127, 0, 64). Over white it would be (127, 127, 191).
        assertCentre(pdf, 255, 127, 0, 64);
    }

    @Test
    void softMaskAlphaOverNavyBackdropIsBakedOverNavy() throws IOException {
        Path pdf = dir.resolve("smask-navy.pdf");
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.LETTER);
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.setNonStrokingColor(0f, 0f, 128 / 255f);
                cs.addRect(100, 400, 200, 200);
                cs.fill();
                PDImageXObject img = LosslessFactory.createFromImage(doc, solid(128 << 24 | 0xFFFFFF, 200, 200));
                cs.drawImage(img, 100, 400, 200, 200);
            }
            doc.save(pdf.toFile());
        }
        // Half-opacity white over navy: (127, 127, 191).
        assertCentre(pdf, 255, 127, 127, 191);
    }

    @Test
    void alphaOnWhiteCompositesAsItDidOnThePage() throws IOException {
        Path pdf = dir.resolve("extg-white.pdf");
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.LETTER);
            doc.addPage(page);
            PDExtendedGraphicsState gs = new PDExtendedGraphicsState();
            gs.setNonStrokingAlphaConstant(0.5f);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                PDImageXObject img = LosslessFactory.createFromImage(doc, solid(0xFF000080, 200, 200));
                cs.setGraphicsStateParameters(gs);
                cs.drawImage(img, 100, 400, 200, 200);
            }
            doc.save(pdf.toFile());
        }
        // Whatever the PNG carries, over the white HTML page it must read as half navy on white.
        BufferedImage img = picture(pdf);
        int p = img.getRGB(img.getWidth() / 2, img.getHeight() / 2);
        int alpha = p >>> 24;
        assertEquals(127, overWhite((p >> 16) & 0xFF, alpha), 2, "red");
        assertEquals(127, overWhite((p >> 8) & 0xFF, alpha), 2, "green");
        assertEquals(191, overWhite(p & 0xFF, alpha), 2, "blue");
    }

    @Test
    void interveningImageSkipsBackdropBaking() throws IOException {
        Path pdf = dir.resolve("intervening.pdf");
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.LETTER);
            doc.addPage(page);
            PDExtendedGraphicsState gs = new PDExtendedGraphicsState();
            gs.setNonStrokingAlphaConstant(0.5f);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.setNonStrokingColor(1f, 0f, 0f);
                cs.addRect(100, 400, 200, 200);
                cs.fill();
                // An opaque green picture painted over the red panel, under the translucent one.
                cs.drawImage(LosslessFactory.createFromImage(doc, solid(0xFF00FF00, 200, 200)), 100, 400, 200, 200);
                cs.setGraphicsStateParameters(gs);
                cs.drawImage(LosslessFactory.createFromImage(doc, solid(0xFF000080, 200, 200)), 100, 400, 200, 200);
            }
            doc.save(pdf.toFile());
        }
        // The red panel is not what lies under the translucent picture (the green one does), so
        // baking over red would be wrong: the navy picture must keep its own alpha and colour.
        java.util.List<BufferedImage> pictures = pictures(pdf);
        boolean unbakedNavy = false;
        for (BufferedImage img : pictures) {
            int p = img.getRGB(img.getWidth() / 2, img.getHeight() / 2);
            int alpha = p >>> 24;
            int red = (p >> 16) & 0xFF;
            int green = (p >> 8) & 0xFF;
            int blue = p & 0xFF;
            assertTrue(!(alpha == 255 && Math.abs(red - 127) <= 2 && green <= 2 && Math.abs(blue - 64) <= 2),
                    "navy must not be baked over the red panel when a picture intervenes");
            if (Math.abs(alpha - 127) <= 2 && red <= 2 && green <= 2 && Math.abs(blue - 128) <= 2) {
                unbakedNavy = true;
            }
        }
        assertTrue(unbakedNavy, "the translucent navy picture keeps its alpha and colour");
    }

    private java.util.List<BufferedImage> pictures(Path pdf) throws IOException {
        Path html = pdf.resolveSibling(pdf.getFileName().toString().replace(".pdf", ".html"));
        OfficeConvert.convert(pdf, html);
        String text = Files.readString(html, StandardCharsets.UTF_8);
        Matcher m = IMAGE.matcher(text);
        java.util.List<BufferedImage> out = new java.util.ArrayList<>();
        while (m.find()) {
            BufferedImage img = ImageIO.read(new ByteArrayInputStream(Base64.getDecoder().decode(m.group(1))));
            assertTrue(img != null, "embedded PNG does not decode");
            out.add(img);
        }
        assertTrue(!out.isEmpty(), "no PNG picture in the HTML");
        return out;
    }

    private static int overWhite(int channel, int alpha) {
        return (channel * alpha + 255 * (255 - alpha) + 127) / 255;
    }

    private void assertCentre(Path pdf, int alpha, int red, int green, int blue) throws IOException {
        BufferedImage img = picture(pdf);
        int p = img.getRGB(img.getWidth() / 2, img.getHeight() / 2);
        assertEquals(alpha, p >>> 24, "alpha");
        assertEquals(red, (p >> 16) & 0xFF, 2, "red");
        assertEquals(green, (p >> 8) & 0xFF, 2, "green");
        assertEquals(blue, p & 0xFF, 2, "blue");
    }

    private BufferedImage picture(Path pdf) throws IOException {
        Path html = pdf.resolveSibling(pdf.getFileName().toString().replace(".pdf", ".html"));
        OfficeConvert.convert(pdf, html);
        String text = Files.readString(html, StandardCharsets.UTF_8);
        Matcher m = IMAGE.matcher(text);
        assertTrue(m.find(), "no PNG picture in the HTML:\n" + text.substring(0, Math.min(2000, text.length())));
        BufferedImage img = ImageIO.read(new ByteArrayInputStream(Base64.getDecoder().decode(m.group(1))));
        assertTrue(img != null, "embedded PNG does not decode");
        return img;
    }

    private static BufferedImage solid(int argb, int w, int h) {
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                img.setRGB(x, y, argb);
            }
        }
        return img;
    }
}

package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.imageio.ImageIO;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.html.FixedHtml;

/**
 * Clipped and masked images in fixed-layout HTML. The synth PDF in
 * {@code synth/fixedhtml-clips/input.pdf} paints each case through the page picture; sample
 * points are expected colours matched against a MuPDF render of the same file.
 */
class PdfToFixedHtmlClipsTest {

    private static final int BG = rgb(255, 242, 191);
    private static final int BLUE = rgb(0, 0, 255);
    private static final int MAGENTA = rgb(255, 0, 255);
    private static final int ORANGE = rgb(255, 140, 0);
    private static final int DARK = rgb(40, 40, 40);
    private static final int TEAL = rgb(0, 180, 180);
    private static final int RUST = rgb(180, 80, 30);
    private static final int HALF_PURPLE = rgb(192, 121, 223);
    private static final int BC_ORANGE = rgb(255, 200, 114);

    // {page, x, y-from-bottom, expected RGB}; page is 480x360 pt.
    private static final int[][] SAMPLES = {
        // Page 1: circle clip, image SMask, colour-key Mask, gs SMask, ca, clip restore,
        // form clip, even-odd hole, inverted SMask decode.
        {0, 80, 300, BLUE}, {0, 30, 250, BG},
        {0, 200, 300, MAGENTA}, {0, 270, 300, BG},
        {0, 370, 300, BG}, {0, 430, 300, BLUE},
        {0, 50, 180, ORANGE}, {0, 110, 180, BG},
        {0, 240, 180, HALF_PURPLE},
        {0, 370, 180, BLUE}, {0, 430, 180, BLUE},
        {0, 80, 60, DARK}, {0, 30, 10, BG},
        {0, 190, 10, TEAL}, {0, 240, 60, BG},
        {0, 370, 60, RUST}, {0, 430, 60, BG},
        // Page 2: soft-mask forms without /Group and with /Group but no /S (both must mask),
        // a fill under the same mask, a proper-group control, flipped SMask image,
        // masked form used twice, luminosity mask with backdrop, half-size SMask.
        {1, 50, 300, ORANGE}, {1, 110, 300, BG},
        {1, 210, 300, ORANGE}, {1, 270, 300, BG},
        {1, 370, 300, BLUE}, {1, 430, 300, BG},
        {1, 50, 180, ORANGE}, {1, 110, 180, BG},
        {1, 210, 180, BG}, {1, 270, 180, MAGENTA},
        {1, 370, 180, ORANGE}, {1, 430, 180, BG},
        {1, 50, 60, ORANGE}, {1, 110, 60, BG},
        {1, 240, 60, BC_ORANGE},
        {1, 370, 60, MAGENTA}, {1, 430, 60, BG},
    };

    @TempDir static Path dir;
    static String pictureHtml;
    static String liveHtml;
    static String storedHtml;

    private static byte[] resource(String name) throws IOException {
        try (var in = PdfToFixedHtmlClipsTest.class.getResourceAsStream("/synth/fixedhtml-clips/" + name)) {
            assertTrue(in != null, name);
            return in.readAllBytes();
        }
    }

    @BeforeAll
    static void convert() throws IOException {
        Path pdf = dir.resolve("input.pdf");
        Files.write(pdf, resource("input.pdf"));
        Path out = dir.resolve("picture.html");
        PdfToHtml.convertFixed(pdf, out, FixedHtml.Options.defaults().text(FixedHtml.Text.PICTURE));
        pictureHtml = Files.readString(out, StandardCharsets.UTF_8);
        Path live = dir.resolve("live.html");
        PdfToHtml.convertFixed(pdf, live, FixedHtml.Options.defaults());
        liveHtml = Files.readString(live, StandardCharsets.UTF_8);
        storedHtml = new String(resource("output.html"), StandardCharsets.UTF_8);
    }

    @Test
    void clippedAndMaskedImagesKeepTheirShape() throws IOException {
        assertSamples(pictures(pictureHtml));
        assertSamples(pictures(liveHtml));
    }

    @Test
    void storedOutputShowsTheSamePictures() throws IOException {
        assertSamples(pictures(storedHtml));
    }

    private static int rgb(int r, int g, int b) {
        return (r << 16) | (g << 8) | b;
    }

    private static List<BufferedImage> pictures(String html) throws IOException {
        List<BufferedImage> out = new ArrayList<>();
        Matcher m = Pattern.compile("base64,([^\"]+)\"").matcher(html);
        while (m.find()) {
            out.add(ImageIO.read(new ByteArrayInputStream(Base64.getDecoder().decode(m.group(1)))));
        }
        assertEquals(2, out.size(), html.substring(0, Math.min(500, html.length())));
        return out;
    }

    private static void assertSamples(List<BufferedImage> pages) {
        for (int[] s : SAMPLES) {
            BufferedImage image = pages.get(s[0]);
            double scale = image.getWidth() / 480.0;
            int px = (int) (scale * s[1]);
            int py = (int) (scale * (360 - s[2]));
            int actual = image.getRGB(px, py) & 0xFFFFFF;
            int expected = s[3];
            String where = "page " + (s[0] + 1) + " at " + s[1] + "," + s[2];
            assertTrue(Math.abs(((actual >> 16) & 255) - ((expected >> 16) & 255)) <= 6, where + " red");
            assertTrue(Math.abs(((actual >> 8) & 255) - ((expected >> 8) & 255)) <= 6, where + " green");
            assertTrue(Math.abs((actual & 255) - (expected & 255)) <= 6, where + " blue: "
                    + Integer.toHexString(actual) + " vs " + Integer.toHexString(expected));
        }
    }
}

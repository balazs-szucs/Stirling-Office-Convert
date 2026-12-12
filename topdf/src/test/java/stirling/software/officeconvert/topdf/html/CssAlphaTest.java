package stirling.software.officeconvert.topdf.html;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.topdf.OfficeToPdf;

/** Translucent CSS colours must blend over whatever is beneath them, never over white paper by default. */
class CssAlphaTest {

    @TempDir
    Path dir;

    private BufferedImage render(String name, String html) throws IOException {
        Path in = Files.writeString(dir.resolve(name), html, StandardCharsets.UTF_8);
        Path out = dir.resolve(name + ".pdf");
        OfficeToPdf.convert(in, out, OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            return new PDFRenderer(doc).renderImage(0, 1f);
        }
    }

    private static int countNear(BufferedImage page, int r, int g, int b, int tolerance) {
        int count = 0;
        for (int y = 0; y < page.getHeight(); y++) {
            for (int x = 0; x < page.getWidth(); x++) {
                int rgb = page.getRGB(x, y);
                if (Math.abs((rgb >> 16 & 0xFF) - r) <= tolerance && Math.abs((rgb >> 8 & 0xFF) - g) <= tolerance
                        && Math.abs((rgb & 0xFF) - b) <= tolerance) {
                    count++;
                }
            }
        }
        return count;
    }

    private static int countNear(BufferedImage page, int rgb, int tolerance) {
        return countNear(page, rgb >> 16 & 0xFF, rgb >> 8 & 0xFF, rgb & 0xFF, tolerance);
    }

    @Test
    void coloursKeepTheirAlphaInsteadOfFlatteningOverWhite() {
        assertEquals(0xFF0000, Css.color("rgba(255, 0, 0, 0.5)"));
        assertEquals(0.5f, Css.alpha("rgba(255, 0, 0, 0.5)"), 0.001);
        assertEquals(0x0000FF, Css.color("rgba(0, 0, 255, 0.05)"));
        assertEquals(0.05f, Css.alpha("rgba(0, 0, 255, 0.05)"), 0.001);
        assertEquals(0x336699, Css.color("#33669980"));
        assertEquals(-1, Css.color("rgba(0, 0, 0, 0)"));
        assertEquals(-1, Css.color("#0000"));
    }

    @Test
    void nestedTranslucentLayersBlendOverEachOther() throws IOException {
        BufferedImage page = render("nested.html", "<style>@page{size:400pt 300pt;margin:0}body{margin:0}"
                + ".outer{position:relative;width:300px;height:120px;background:rgba(255,0,0,0.5)}"
                + ".inner{position:absolute;left:50px;top:20px;width:200px;height:80px;background:rgba(0,0,255,0.5)}"
                + "</style><div class=outer>Layer one<div class=inner>Layer two</div></div>");
        // blue at half over pink at half over white paper
        int overlap = countNear(page, 0x8040BF, 30);
        int overWhite = countNear(page, 0x8080FF, 30);
        assertTrue(overlap > 500, "overlap pixels: " + overlap);
        assertTrue(overWhite < 50, "flattened-over-white pixels: " + overWhite);
    }

    @Test
    void faintAlphaFillsStillPaint() throws IOException {
        BufferedImage page = render("faint.html", "<style>@page{size:400pt 400pt;margin:0}body{margin:0}</style>"
                + "<div style='position:relative;width:240px;height:120px;background:rgba(0,0,255,0.05)'></div>"
                + "<div style='background:rgba(255,0,0,0.05);font-size:48px'>Faint block text here</div>");
        int blue = countNear(page, 0xF2F2FF, 10);
        int red = countNear(page, 0xFFF2F2, 10);
        assertTrue(blue > 500, "faint positioned fill pixels: " + blue);
        assertTrue(red > 200, "faint block fill pixels: " + red);
    }

    @Test
    void translucentTextBlendsOverTheColouredBackgroundBeneathIt() throws IOException {
        BufferedImage page = render("text.html", "<style>@page{size:500pt 300pt;margin:0}body{margin:0}</style>"
                + "<div style='background:#0000ff;font-size:64px;font-weight:bold;color:rgba(255,0,0,0.5)'>MMMMMM</div>");
        int purple = countNear(page, 0x800080, 35);
        int pink = countNear(page, 0xFF8080, 35);
        assertTrue(purple > 30, "text blended over blue pixels: " + purple);
        assertTrue(pink < 10, "text flattened over white pixels: " + pink);
    }

    @Test
    void translucentBordersBlendOverTheColouredBackgroundBeneathThem() throws IOException {
        BufferedImage page = render("border.html", "<style>@page{size:500pt 400pt;margin:0}body{margin:0;background:#0000ff}</style>"
                + "<div style='position:relative;width:220px;height:120px;background:#0000ff'>Outer"
                + "<div style='position:absolute;left:20px;top:20px;width:120px;height:70px;"
                + "border:10px solid rgba(255,0,0,0.5)'>Inner</div></div>"
                + "<hr style='border:0;border-top:10px solid rgba(255,0,0,0.5);margin:20px 0'>");
        int purple = countNear(page, 0x800080, 35);
        int pink = countNear(page, 0xFF8080, 35);
        assertTrue(purple > 200, "border blended over blue pixels: " + purple);
        assertTrue(pink < 20, "border flattened over white pixels: " + pink);
    }

    @Test
    void gradientStopsKeepTheirAlpha() throws IOException {
        BufferedImage page = render("gradient.html", "<style>@page{size:500pt 300pt;margin:0}body{margin:0}</style>"
                + "<div style='position:relative;width:300px;height:120px;"
                + "background:linear-gradient(to right, rgba(255,0,0,0.5), rgba(0,0,255,0.5))'></div>");
        int left = 0;
        int right = 0;
        for (int y = 0; y < page.getHeight(); y++) {
            for (int x = 0; x < page.getWidth(); x++) {
                int rgb = page.getRGB(x, y);
                if (x < 60 && Math.abs((rgb >> 16 & 0xFF) - 255) <= 35 && Math.abs((rgb >> 8 & 0xFF) - 128) <= 35
                        && Math.abs((rgb & 0xFF) - 128) <= 35) {
                    left++;
                }
                if (x > 150 && x < 230 && Math.abs((rgb >> 16 & 0xFF) - 128) <= 35
                        && Math.abs((rgb >> 8 & 0xFF) - 128) <= 35 && Math.abs((rgb & 0xFF) - 255) <= 35) {
                    right++;
                }
            }
        }
        assertTrue(left > 300, "translucent red gradient pixels: " + left);
        assertTrue(right > 300, "translucent blue gradient pixels: " + right);
    }
}

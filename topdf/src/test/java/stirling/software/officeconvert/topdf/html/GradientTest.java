package stirling.software.officeconvert.topdf.html;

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

class GradientTest {

    @TempDir
    Path dir;

    @Test
    void conicSectorsAndFromAtCentreArePainted() throws IOException {
        BufferedImage sectors = render("conic-sectors.html",
                "conic-gradient(#ff0000 0deg 90deg,#0000ff 90deg 180deg,#00ff00 180deg 270deg,"
                        + "#ffff00 270deg 360deg)");
        // Centre (54, 54).
        near(sectors, 84, 24, 0xFF0000);
        near(sectors, 84, 84, 0x0000FF);
        near(sectors, 24, 84, 0x00FF00);
        near(sectors, 24, 24, 0xFFFF00);

        BufferedImage fromAt = render("conic-from-at.html",
                "conic-gradient(from 90deg at 25% 75%,#ff0000 0deg 90deg,#0000ff 90deg 360deg)");
        // Red sector south-east of (27, 81).
        near(fromAt, 57, 99, 0xFF0000);
        near(fromAt, 57, 51, 0x0000FF);
    }

    @Test
    void conicPlainBlendTurnsClockwiseFromTheTop() throws IOException {
        BufferedImage img = render("conic-plain.html", "conic-gradient(#ff0000,#0000ff)");
        near(img, 90, 54, 0xBF0040);
        near(img, 54, 90, 0x800080);
        near(img, 18, 54, 0x4000BF);
    }

    private BufferedImage render(String name, String gradient) throws IOException {
        String html = "<!doctype html><html><head><style>@page{size:400pt 300pt;margin:0pt}"
                + "html,body{margin:0;padding:0}"
                + "#a{width:144px;height:144px;background-image:" + gradient + "}</style></head>"
                + "<body><div id=\"a\"></div></body></html>";
        Path in = Files.writeString(dir.resolve(name), html, StandardCharsets.UTF_8);
        Path out = dir.resolve(name + ".pdf");
        OfficeToPdf.convert(in, out, OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            return new PDFRenderer(doc).renderImage(0, 1f);
        }
    }

    private static void near(BufferedImage img, int x, int y, int rgb) {
        int got = img.getRGB(x, y) & 0xFFFFFF;
        int dr = Math.abs((got >> 16 & 0xFF) - (rgb >> 16 & 0xFF));
        int dg = Math.abs((got >> 8 & 0xFF) - (rgb >> 8 & 0xFF));
        int db = Math.abs((got & 0xFF) - (rgb & 0xFF));
        assertTrue(dr <= 8 && dg <= 8 && db <= 8,
                "at (" + x + "," + y + ") expected #" + Integer.toHexString(rgb) + " got #"
                        + Integer.toHexString(got));
    }
}

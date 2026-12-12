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

class CellEmptyBoxTest {

    @TempDir
    Path dir;

    private BufferedImage convert(String html) throws IOException {
        Path in = Files.write(dir.resolve("c.html"), html.getBytes(StandardCharsets.UTF_8));
        Path out = dir.resolve("c.pdf");
        OfficeToPdf.convert(in, out, OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            return new PDFRenderer(doc).renderImage(0, 1f);
        }
    }

    private static int[] greenBox(BufferedImage image) {
        int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, maxX = -1, maxY = -1, count = 0;
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                int rgb = image.getRGB(x, y);
                int r = rgb >> 16 & 0xFF, g = rgb >> 8 & 0xFF, b = rgb & 0xFF;
                if (g > 90 && g > r + 40 && g > b + 40) {
                    count++;
                    minX = Math.min(minX, x);
                    maxX = Math.max(maxX, x);
                    minY = Math.min(minY, y);
                    maxY = Math.max(maxY, y);
                }
            }
        }
        return new int[] {minX, minY, maxX, maxY, count};
    }

    @Test
    void emptyColouredBoxInsideABorderedCardIsPaintedAtItsHeight() throws IOException {
        BufferedImage image = convert("<style>.card{border:1px solid #999;padding:10px;width:300px}</style>"
                + "<div class=card><div style='height:40px;background:#008000'></div>label</div>");
        int[] box = greenBox(image);
        assertTrue(box[4] > 200, "green swatch missing, count=" + box[4]);
        assertTrue(box[3] - box[1] >= 20, "swatch band too thin: " + (box[3] - box[1]));
    }

    @Test
    void emptyArtBlockInsideAGridCardIsPainted() throws IOException {
        BufferedImage image = convert("<style>.grid{display:grid;grid-template-columns:1fr 1fr;gap:20px}"
                + ".card{border:1px solid #999;padding:10px}"
                + ".art{height:40px;background:#008000}</style>"
                + "<div class=grid><div class=card><div class=art></div><p>One</p></div>"
                + "<div class=card><div class=art></div><p>Two</p></div></div>");
        int[] box = greenBox(image);
        assertTrue(box[4] > 200, "grid art missing, count=" + box[4]);
        assertTrue(box[3] - box[1] >= 20, "art band too thin: " + (box[3] - box[1]));
    }
}

package stirling.software.officeconvert.topdf.html;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.topdf.OfficeToPdf;

/** Synthesised from a real-world poster page: a gradient clipped to the glyphs of a headline on a dark ground must not */
class BackgroundClipTextTest {

    @TempDir
    Path dir;

    private record Page(String text, BufferedImage image, float height, float[] word) {}

    private Page convert(String css, String heading) throws IOException {
        Path in = Files.writeString(dir.resolve("clip.html"),
                "<html><head><style>body{margin:0}"
                        + "div{background:#102040;padding:60px}"
                        + "h1{font-size:64px;line-height:1.1;margin:0;" + css + "}</style></head>"
                        + "<body><div><h1>" + heading + "</h1></div></body></html>");
        Path out = dir.resolve("clip.pdf");
        OfficeToPdf.convert(in, out, OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            List<TextPosition> found = new ArrayList<>();
            PDFTextStripper stripper = new PDFTextStripper() {
                @Override
                protected void writeString(String text, List<TextPosition> positions) throws IOException {
                    if (text.contains("Gradient")) {
                        found.addAll(positions);
                    }
                    super.writeString(text, positions);
                }
            };
            String text = stripper.getText(doc);
            float[] box = null;
            if (!found.isEmpty()) {
                float x0 = Float.POSITIVE_INFINITY, y0 = Float.POSITIVE_INFINITY;
                float x1 = Float.NEGATIVE_INFINITY, y1 = Float.NEGATIVE_INFINITY;
                for (TextPosition p : found) {
                    // getYDirAdj is the baseline; glyphs rise a font height above it.
                    x0 = Math.min(x0, p.getXDirAdj());
                    y0 = Math.min(y0, p.getYDirAdj() - Math.abs(p.getHeightDir()));
                    x1 = Math.max(x1, p.getXDirAdj() + p.getWidthDirAdj());
                    y1 = Math.max(y1, p.getYDirAdj() + Math.abs(p.getHeightDir()) * 0.3f);
                }
                box = new float[] {x0, y0, x1, y1};
            }
            return new Page(text, new PDFRenderer(doc).renderImage(0, 1f),
                    doc.getPage(0).getMediaBox().getHeight(), box);
        }
    }

    // White share inside the word's own box (glyph strokes) and in a padded ring around it (the ground the glyphs sit on).
    private static double[] shares(Page page) {
        assertTrue(page.word() != null, "word not found: " + page.text());
        BufferedImage image = page.image();
        float pad = 14;
        int x0 = Math.max(0, (int) (page.word()[0] - pad));
        int x1 = Math.min(image.getWidth(), (int) (page.word()[2] + pad));
        // TextPosition coordinates are already top-origin, like the rendered image.
        int yTop = Math.max(0, (int) (page.word()[1] - pad));
        int yBot = (int) (page.word()[3] + pad);
        long inner = 0, innerWhite = 0, ring = 0, ringWhite = 0;
        int ix0 = (int) page.word()[0], ix1 = (int) page.word()[2];
        int iy0 = (int) page.word()[1], iy1 = (int) page.word()[3];
        for (int y = Math.max(0, yTop); y < Math.min(image.getHeight(), yBot); y++) {
            for (int x = x0; x < x1; x++) {
                int rgb = image.getRGB(x, y);
                boolean white = (rgb >> 16 & 0xFF) > 200 && (rgb >> 8 & 0xFF) > 200 && (rgb & 0xFF) > 200;
                if (x >= ix0 && x < ix1 && y >= iy0 && y < iy1) {
                    inner++;
                    if (white) {
                        innerWhite++;
                    }
                } else {
                    ring++;
                    if (white) {
                        ringWhite++;
                    }
                }
            }
        }
        return new double[] {(double) innerWhite / inner, (double) ringWhite / ring};
    }

    @Test
    void gradientClippedToTextDoesNotPaintTheHeadingBand() throws IOException {
        Page page = convert("background:linear-gradient(90deg,#ffffff,#9fc0ff);"
                + "-webkit-background-clip:text;background-clip:text;color:#ffffff", "Gradient words");
        assertTrue(page.text().contains("Gradient"), page.text());
        double[] share = shares(page);
        // The ground around the glyphs stays dark; the glyph strokes themselves are light.
        assertTrue(share[1] < 0.35, "ground around glyphs is " + share[1] + " white");
        assertTrue(share[0] > 0.04, "no light glyph strokes: " + share[0] + " box="
                + java.util.Arrays.toString(page.word()) + " img=" + page.image().getWidth() + "x" + page.image().getHeight());
    }

    @Test
    void transparentTextFillFallsBackToTheGradientFirstStop() throws IOException {
        Page page = convert("background:linear-gradient(90deg,#ffffff,#9fc0ff);"
                + "-webkit-background-clip:text;background-clip:text;color:transparent;"
                + "-webkit-text-fill-color:transparent", "Gradient words");
        assertTrue(page.text().contains("Gradient"), page.text());
        double[] share = shares(page);
        assertTrue(share[1] < 0.35, "ground around glyphs is " + share[1] + " white");
        assertTrue(share[0] > 0.04, "glyphs vanished with the transparent fill: " + share[0]);
    }
}

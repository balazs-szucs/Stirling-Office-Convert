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
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.topdf.OfficeToPdf;

/**
 * box-decoration-break: clone wraps each fragment of a bordered box in its own border (and the
 * background repeats per fragment in both modes), where the slice default paints a border only at
 * the box's true open and close edges.
 */
class BoxDecorationTest {

    @TempDir
    Path dir;

    private record Page(List<Integer> magentaRows, int greenMid) {}

    private List<Page> lay(String style, String body) throws IOException {
        String html = """
                <!doctype html><html><head><style>
                @page { size: 200mm 120mm; margin: 10mm; }
                body { margin:0; font-size:12pt; line-height:16pt; }
                .box { STYLE }
                </style></head><body><div class="box">BODY</div></body></html>"""
                .replace("STYLE", style).replace("BODY", body);
        Path in = Files.writeString(dir.resolve("page.html"), html);
        Path out = dir.resolve("page.pdf");
        OfficeToPdf.convert(in, out, OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        List<Page> pages = new ArrayList<>();
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            PDFRenderer renderer = new PDFRenderer(doc);
            for (int p = 0; p < doc.getNumberOfPages(); p++) {
                BufferedImage im = renderer.renderImage(p, 50f / 72f);
                List<Integer> magenta = new ArrayList<>();
                int green = 0;
                for (int y = 0; y < im.getHeight(); y++) {
                    int count = 0;
                    for (int x = 0; x < im.getWidth(); x++) {
                        int rgb = im.getRGB(x, y);
                        int r = rgb >> 16 & 0xFF, g = rgb >> 8 & 0xFF, b = rgb & 0xFF;
                        if (r > 200 && g < 80 && b > 200) {
                            count++;
                        }
                        if (y == im.getHeight() / 2 && g > 200 && r < 80 && b < 80) {
                            green++;
                        }
                    }
                    if (count > 20) {
                        magenta.add(y);
                    }
                }
                pages.add(new Page(magenta, green));
            }
        }
        return pages;
    }

    private static String lines(int n) {
        StringBuilder sb = new StringBuilder();
        for (int i = 1; i <= n; i++) {
            sb.append("Box line ").append(i).append("<br>");
        }
        return sb.toString();
    }

    @Test
    void cloneClosesAndReopensBordersOnContinuationPages() throws IOException {
        String edges = "border-top:3pt solid #ff00ff;border-bottom:3pt solid #ff00ff;padding:6pt;";
        List<Page> cloned = lay(edges + "box-decoration-break:clone;-webkit-box-decoration-break:clone;", lines(70));
        assertTrue(cloned.size() >= 2, cloned.toString());
        assertTrue(cloned.get(0).magentaRows().stream().anyMatch(y -> y < 40), cloned.toString());
        assertTrue(cloned.get(0).magentaRows().stream().anyMatch(y -> y > 150), cloned.toString());
        assertTrue(cloned.get(1).magentaRows().stream().anyMatch(y -> y < 40), cloned.toString());
    }

    @Test
    void slicePaintsNoBorderAtBreakEdges() throws IOException {
        String edges = "border-top:3pt solid #ff00ff;border-bottom:3pt solid #ff00ff;padding:6pt;";
        List<Page> sliced = lay(edges + "box-decoration-break:slice;", lines(70));
        assertTrue(sliced.size() >= 2, sliced.toString());
        assertTrue(sliced.get(0).magentaRows().isEmpty(), sliced.toString());
        assertTrue(sliced.get(1).magentaRows().isEmpty(), sliced.toString());
    }

    @Test
    void backgroundRepeatsOnEveryFragment() throws IOException {
        List<Page> pages = lay("background:#00ff00;padding:6pt;", "word ".repeat(1400));
        assertTrue(pages.size() >= 2, pages.toString());
        assertTrue(pages.get(1).greenMid() > 100, pages.toString());
        assertTrue(pages.getLast().greenMid() > 100, pages.toString());
    }
}

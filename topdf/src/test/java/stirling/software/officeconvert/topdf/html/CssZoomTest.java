package stirling.software.officeconvert.topdf.html;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.topdf.OfficeToPdf;

/** The CSS {@code zoom} property (deep36 #11): Blink multiplies every non-percentage length and every font
 * size in the subtree by the effective zoom; nested zooms multiply, percentages do not scale. */
class CssZoomTest {

    @TempDir
    Path dir;

    // 40x16 red PNG
    private static final String RED_PNG = "data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAACgAAAAQCAIAAADrtar6AAAAIUlEQVR4nGP4z8Aw"
            + "IGhgbB21eNTiUYtHLR61eNTiQWkxAJ5zfZ+3Y5QvAAAAAElFTkSuQmCC";

    record Laid(BufferedImage first, float glyphSize) {}

    Laid lay(String html) throws IOException {
        Path in = Files.writeString(dir.resolve("page.html"), html);
        Path out = dir.resolve("page.pdf");
        OfficeToPdf.convert(in, out, OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            float[] size = {0};
            PDFTextStripper stripper = new PDFTextStripper() {
                @Override
                protected void writeString(String text, List<TextPosition> positions) throws IOException {
                    for (TextPosition p : positions) {
                        if (!p.getUnicode().isBlank() && size[0] == 0) {
                            size[0] = p.getFontSizeInPt();
                        }
                    }
                    super.writeString(text, positions);
                }
            };
            stripper.setEndPage(1);
            stripper.getText(doc);
            return new Laid(new PDFRenderer(doc).renderImage(0, 1f), size[0]);
        }
    }

    /** Width and height, in points (72 dpi: one pixel per point), of the red pixels on the first page. */
    private static float[] redBox(BufferedImage img) {
        int minX = Integer.MAX_VALUE, maxX = -1, minY = Integer.MAX_VALUE, maxY = -1;
        for (int y = 0; y < img.getHeight(); y++) {
            for (int x = 0; x < img.getWidth(); x++) {
                int rgb = img.getRGB(x, y);
                int r = rgb >> 16 & 0xFF, g = rgb >> 8 & 0xFF, b = rgb & 0xFF;
                if (r > 150 && g < 110 && b < 110) {
                    minX = Math.min(minX, x);
                    maxX = Math.max(maxX, x);
                    minY = Math.min(minY, y);
                    maxY = Math.max(maxY, y);
                }
            }
        }
        assertTrue(maxX >= 0, "no red pixels rendered");
        return new float[] {maxX - minX + 1, maxY - minY + 1};
    }

    @Test
    void zoomDoublesAReplacedElementsCssSize() throws IOException {
        Laid plain = lay("<style>body{margin:0}</style><img src='" + RED_PNG
                + "' style='width:50pt;height:20pt'>");
        float[] box = redBox(plain.first());
        assertEquals(50, box[0], 2);
        assertEquals(20, box[1], 2);

        Laid zoomed = lay("<style>body{margin:0}</style><img src='" + RED_PNG
                + "' style='zoom:2;width:50pt;height:20pt'>");
        box = redBox(zoomed.first());
        assertEquals(100, box[0], 2);
        assertEquals(40, box[1], 2);
    }

    @Test
    void zoomDoublesABlocksSizeAndItsText() throws IOException {
        String block = "<div style='background:#f00;width:50pt;height:20pt%s'></div>";
        float[] box = redBox(lay("<style>body{margin:0}</style>" + block.formatted("")).first());
        assertEquals(50, box[0], 2);
        assertEquals(20, box[1], 2);

        box = redBox(lay("<style>body{margin:0}</style>" + block.formatted(";zoom:2")).first());
        assertEquals(100, box[0], 2);
        assertEquals(40, box[1], 2);

        // a descendant's specified font size scales by the ancestor's zoom too
        Laid plain = lay("<style>body{margin:0}</style><div><span style='font-size:10pt'>Zoom</span></div>");
        Laid zoomed = lay("<style>body{margin:0}</style><div style='zoom:2'><span style='font-size:10pt'>Zoom</span></div>");
        assertTrue(plain.glyphSize() > 0, "no glyphs measured");
        assertEquals(plain.glyphSize() * 2, zoomed.glyphSize(), plain.glyphSize() * 0.05f);
    }

    @Test
    void nestedZoomMultipliesButPercentagesDoNotScale() throws IOException {
        Laid nested = lay("<style>body{margin:0}</style><div style='zoom:2'><div style='zoom:2;"
                + "background:#f00;width:25pt;height:10pt'></div></div>");
        float[] box = redBox(nested.first());
        assertEquals(100, box[0], 2);
        assertEquals(40, box[1], 2);

        // A percentage is of the containing block as laid out: under a zoom:2 parent the 200pt box is
        // 400pt wide there, so 50% of it is 200pt; its own 10pt height still doubles under the zoom
        Laid percent = lay("<style>body{margin:0}</style><div style='zoom:2;width:200pt'>"
                + "<div style='background:#f00;width:50%;height:10pt'></div></div>");
        box = redBox(percent.first());
        assertEquals(200, box[0], 2);
        assertEquals(20, box[1], 2);

        // But zoom on the percentage element itself does not scale the percentage: 50% of 200pt stays
        // 100pt (Chrome probe3), while its absolute height doubles
        Laid selfZoom = lay("<style>body{margin:0}</style><div style='width:200pt'>"
                + "<div style='zoom:2;background:#f00;width:50%;height:10pt'></div></div>");
        box = redBox(selfZoom.first());
        assertEquals(100, box[0], 2);
        assertEquals(20, box[1], 2);
    }

    @Test
    void zoomParsesNumbersPercentsAndRejectsTheRest() {
        assertEquals(1f, Css.zoom(null), 0f);
        assertEquals(1f, Css.zoom("normal"), 0f);
        assertEquals(2f, Css.zoom("2"), 0f);
        assertEquals(1.5f, Css.zoom("150%"), 0f);
        assertEquals(0.5f, Css.zoom("0.5"), 0f);
        assertEquals(1f, Css.zoom("-2"), 0f);
        assertEquals(1f, Css.zoom("banana"), 0f);
        assertEquals(1f, Css.zoom(""), 0f);
        assertEquals(1f, Css.zoom("0"), 0f);
        assertEquals(1f, Css.zoom("0%"), 0f);
    }

    @Test
    void zoomScalesInheritedTextAndZoomZeroDoesNotCollapseIt() throws IOException {
        Laid plain = lay("<style>body{margin:0}</style><div><span>Zoom</span></div>");
        Laid inherited = lay("<style>body{margin:0}</style><div style='zoom:2'><span>Zoom</span></div>");
        assertTrue(plain.glyphSize() > 0, "no glyphs measured");
        assertEquals(plain.glyphSize() * 2, inherited.glyphSize(), plain.glyphSize() * 0.05f);

        Laid zero = lay("<style>body{margin:0}</style><div style='zoom:0'><span>Zoom</span></div>");
        assertEquals(plain.glyphSize(), zero.glyphSize(), plain.glyphSize() * 0.05f);
    }

    @Test
    void scalingLengthsLeavesPercentEmAndNumberTokensAlone() {
        java.util.Map<String, String> d = new java.util.HashMap<>();
        d.put("width", "50pt");
        d.put("margin-left", "-10px");
        d.put("height", "50%");
        d.put("padding-left", "2em");
        d.put("font-size", "10pt");
        d.put("border-left", "2pt solid #f00");
        d.put("top", "calc(10pt + 5%)");
        d.put("left", "1rem");
        Css.scaleLengths(d, 2f, 3f);
        assertEquals("100pt", d.get("width"));
        assertEquals("-20px", d.get("margin-left"));
        assertEquals("50%", d.get("height"));
        assertEquals("2em", d.get("padding-left"));
        // font-size is scaled in Look, where the em base is still known
        assertEquals("10pt", d.get("font-size"));
        assertEquals("4pt solid #f00", d.get("border-left"));
        assertEquals("calc(20pt + 5%)", d.get("top"));
        // rem counts in the root's size, so it scales by this zoom over the root's
        assertEquals("3rem", d.get("left"));
    }
}

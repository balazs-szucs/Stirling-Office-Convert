package stirling.software.officeconvert.topdf.html;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import javax.imageio.ImageIO;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.topdf.OfficeToPdf;

class CssGradientCacheTest {

    @TempDir
    Path dir;

    private static final String LINEAR =
            "linear-gradient(135deg, #ff0000, #ff8000 20%, rgb(200,180,0), #00c000 55%, rgba(0,128,255,0.9),"
                    + " #3050e0 85%, #8000ff)";
    private static final String RADIAL =
            "radial-gradient(circle, #201030, #ffb090 30%, #e04080, #402060 90%)";
    private static final String CONIC =
            "conic-gradient(from 45deg, #ff0000, #ffff00, #00ff00, #0000ff)";

    private static HtmlImages images() {
        return new HtmlImages(null, new ArrayList<>(), new Linked(null));
    }

    @Test
    void aSharedGradientDefinitionIsNormalisedOnceForManyBoxes() {
        HtmlImages images = images();
        Gradient first = images.gradientDefinition(LINEAR);
        assertNotNull(first);
        for (int i = 0; i < 1_000; i++) {
            assertSame(first, images.gradientDefinition(LINEAR));
        }
        assertEquals(1, images.gradientParses());
        Gradient radial = images.gradientDefinition(RADIAL);
        assertNotNull(radial);
        for (int i = 0; i < 1_000; i++) {
            assertSame(radial, images.gradientDefinition(RADIAL));
        }
        assertEquals(2, images.gradientParses());
    }

    @Test
    void distinctGradientDefinitionsAreEachNormalisedOnce() {
        HtmlImages images = images();
        List<Gradient> seen = new ArrayList<>();
        for (int i = 0; i < 50; i++) {
            String def = "linear-gradient(" + (i * 7 % 360) + "deg,#"
                    + String.format("%06x", (i * 7919 + 0x102030) & 0xffffff) + ",#"
                    + String.format("%06x", (i * 104729 + 0x405060) & 0xffffff) + ")";
            Gradient g = images.gradientDefinition(def);
            assertNotNull(g, def);
            assertTrue(seen.stream().noneMatch(other -> other == g));
            seen.add(g);
            assertSame(g, images.gradientDefinition(def));
        }
        assertEquals(50, images.gradientParses());
    }

    @Test
    void unsupportedAndInvalidDefinitionsAreNormalisedOnce() {
        HtmlImages images = images();
        for (int i = 0; i < 100; i++) {
            assertNull(images.gradientDefinition(CONIC));
            assertNull(images.gradientDefinition("linear-gradient(#ff0000)"));
            assertNull(images.gradientDefinition("none"));
        }
        assertNull(images.gradientDefinition(null));
        assertEquals(3, images.gradientParses());
    }

    @Test
    void oneDefinitionPaintsCorrectlyAtEveryBoxSize() throws IOException {
        HtmlImages images = images();
        // a corner direction makes the painted geometry depend on the box aspect ratio
        String def = "linear-gradient(to top right, #ff0000, #ff8000 30%, #0000ff)";
        Gradient shared = images.gradientDefinition(def);
        assertNotNull(shared);
        int[][] sizes = {{400, 50}, {50, 400}, {200, 200}};
        for (int[] size : sizes) {
            BufferedImage fromShared = decode(shared.paint(size[0], size[1], 0));
            BufferedImage fromFresh = decode(Gradient.parse(def).paint(size[0], size[1], 0));
            assertPixelsEqual(fromFresh, fromShared, size[0] + "x" + size[1]);
        }
        // and the wide and tall paintings really do differ (geometry is not frozen into the cached stops)
        BufferedImage wide = decode(shared.paint(400, 50, 0));
        BufferedImage tall = decode(shared.paint(50, 400, 0));
        assertTrue(Math.abs(red(wide, 5, 5) - red(tall, 5, 5)) > 20
                        || Math.abs(blue(wide, 5, 5) - blue(tall, 5, 5)) > 20,
                "corner gradient should lean with the box shape");
    }

    @Test
    void manyBoxesSharingOneGradientAllPaintIt() throws IOException {
        StringBuilder html = new StringBuilder(
                "<html><head><style>body{margin:0}.g{height:40px;padding:6px;"
                        + "background:linear-gradient(to right,#ff0000,#0000ff)}</style></head><body>");
        for (int i = 0; i < 15; i++) {
            html.append("<div class=g>Card").append(i).append("</div>");
        }
        Laid l = lay(html.append("</body></html>").toString());
        assertTrue(l.text().contains("Card0") && l.text().contains("Card14"), l.text());
        int y = Math.round(l.word("Card14").top()) + 10;
        int[] span = paintedRowSpan(l.first(), y);
        int left = l.first().getRGB(span[0] + 3, y);
        int right = l.first().getRGB(span[1] - 3, y);
        assertTrue((left >> 16 & 0xFF) > 200 && (left & 0xFF) < 60, Integer.toHexString(left));
        assertTrue((right & 0xFF) > 200 && (right >> 16 & 0xFF) < 60, Integer.toHexString(right));
    }

    @Test
    void distinctGradientsEachPaintTheirOwnStops() throws IOException {
        StringBuilder html = new StringBuilder("<html><body style=\"margin:0\">");
        for (int i = 0; i < 12; i++) {
            html.append("<div style=\"height:40px;padding:6px;background:linear-gradient(90deg,#")
                    .append(String.format("%06x", (i * 7919 + 0x200000) & 0xffffff)).append(",#0000ff)\">Card")
                    .append(i).append("</div>");
        }
        Laid l = lay(html.append("</body></html>").toString());
        assertTrue(l.text().contains("Card0") && l.text().contains("Card11"), l.text());
        int y0 = Math.round(l.word("Card0").top()) + 8;
        int y11 = Math.round(l.word("Card11").top()) + 8;
        int firstLeft = l.first().getRGB(paintedRowSpan(l.first(), y0)[0] + 3, y0);
        int lastLeft = l.first().getRGB(paintedRowSpan(l.first(), y11)[0] + 3, y11);
        // first stops are #200000 (box 0) and #21543d (box 11); the left edge sits at fraction ~0 of each
        assertTrue(Math.abs((firstLeft >> 16 & 0xFF) - 0x20) < 12 && Math.abs(firstLeft >> 8 & 0xFF) < 12
                        && Math.abs(firstLeft & 0xFF) < 12,
                "first box starts at its own first stop: " + Integer.toHexString(firstLeft));
        assertTrue(Math.abs((lastLeft >> 16 & 0xFF) - 0x21) < 12 && Math.abs((lastLeft >> 8 & 0xFF) - 0x54) < 16
                        && Math.abs((lastLeft & 0xFF) - 0x3d) < 16,
                "last box starts at its own first stop: " + Integer.toHexString(lastLeft));
        assertTrue(firstLeft != lastLeft, "distinct boxes should not share paint: "
                + Integer.toHexString(firstLeft) + " vs " + Integer.toHexString(lastLeft));
    }

    @Test
    void theSameGradientStretchesOverBoxesOfDifferentHeights() throws IOException {
        StringBuilder html = new StringBuilder("<html><body style=\"margin:0\">");
        int[] heights = {40, 90, 160};
        for (int i = 0; i < heights.length; i++) {
            html.append("<div style=\"height:").append(heights[i])
                    .append("px;padding:6px;background:linear-gradient(to bottom,#ff0000,#0000ff)\">Box")
                    .append(i).append("</div>");
        }
        Laid l = lay(html.append("</body></html>").toString());
        int x = Math.round(l.word("Box0").left()) + 2;
        // the boxes touch, so a new segment starts where the column jumps back from blue to red
        List<int[]> segments = new ArrayList<>();
        int start = -1;
        int prevBlue = 0;
        for (int y = 0; y < l.first().getHeight(); y++) {
            int rgb = l.first().getRGB(x, y);
            int red = rgb >> 16 & 0xFF;
            int blue = rgb & 0xFF;
            boolean restart = start >= 0 && red > 180 && blue < 80 && prevBlue > 150;
            if (restart) {
                segments.add(new int[] {start, y - 1});
                start = y;
            } else if (start < 0 && (rgb & 0xFFFFFF) != 0xFFFFFF) {
                start = y;
            }
            prevBlue = blue;
        }
        if (start >= 0) {
            int end = l.first().getHeight() - 1;
            while (end > start && (l.first().getRGB(x, end) & 0xFFFFFF) == 0xFFFFFF) {
                end--;
            }
            segments.add(new int[] {start, end});
        }
        assertEquals(3, segments.size(), segments.stream().map(java.util.Arrays::toString).toList().toString());
        for (int[] seg : segments) {
            int mid = l.first().getRGB(x, (seg[0] + seg[1]) / 2);
            int red = mid >> 16 & 0xFF;
            int blue = mid & 0xFF;
            assertTrue(Math.abs(red - blue) < 70 && red > 50 && red < 210,
                    "midpoint should be the red/blue blend: " + Integer.toHexString(mid));
            int top = l.first().getRGB(x, seg[0] + 2);
            int bottom = l.first().getRGB(x, seg[1] - 2);
            assertTrue((top >> 16 & 0xFF) > (top & 0xFF) + 80, "top is red: " + Integer.toHexString(top));
            assertTrue((bottom & 0xFF) > (bottom >> 16 & 0xFF) + 80, "bottom is blue: " + Integer.toHexString(bottom));
        }
    }

    @Test
    void theRecordedSynthFixtureRendersPixelForPixel() throws IOException {
        Path input = resource("synth/css-gradients/input.html");
        assertNotNull(input, "synth/css-gradients/input.html missing");
        Path generated = dir.resolve("generated.pdf");
        OfficeToPdf.convert(input, generated, OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        Path expected = resource("synth/css-gradients/output.pdf");
        assertNotNull(expected, "synth/css-gradients/output.pdf missing");
        BufferedImage actual = render(generated);
        BufferedImage want = render(expected);
        assertEquals(want.getWidth(), actual.getWidth());
        assertEquals(want.getHeight(), actual.getHeight());
        assertPixelsEqual(want, actual, "synth/css-gradients");
    }

    private static Path resource(String name) throws IOException {
        try (InputStream in = CssGradientCacheTest.class.getResourceAsStream("/" + name)) {
            if (in == null) {
                return null;
            }
            Path tmp = Files.createTempDirectory("fd166-synth");
            Path out = tmp.resolve(Path.of(name).getFileName().toString());
            Files.copy(in, out);
            return out;
        }
    }

    private static BufferedImage render(Path pdf) throws IOException {
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            assertEquals(1, doc.getNumberOfPages(), "synth fixture should stay on one page");
            return new PDFRenderer(doc).renderImage(0, 1f);
        }
    }

    private static BufferedImage decode(Gradient.Painted painted) throws IOException {
        assertNotNull(painted);
        try (ByteArrayInputStream in = new ByteArrayInputStream(painted.bytes())) {
            BufferedImage img = ImageIO.read(in);
            assertNotNull(img);
            return img;
        }
    }

    private static void assertPixelsEqual(BufferedImage want, BufferedImage got, String label) {
        assertEquals(want.getWidth(), got.getWidth(), label);
        assertEquals(want.getHeight(), got.getHeight(), label);
        int worst = 0;
        for (int y = 0; y < want.getHeight(); y++) {
            for (int x = 0; x < want.getWidth(); x++) {
                int a = want.getRGB(x, y);
                int b = got.getRGB(x, y);
                worst = Math.max(worst, Math.abs((a >> 16 & 0xFF) - (b >> 16 & 0xFF)));
                worst = Math.max(worst, Math.abs((a >> 8 & 0xFF) - (b >> 8 & 0xFF)));
                worst = Math.max(worst, Math.abs((a & 0xFF) - (b & 0xFF)));
            }
        }
        assertTrue(worst <= 2, label + " worst channel difference " + worst);
    }

    private static int red(BufferedImage img, int x, int y) {
        return img.getRGB(x, y) >> 16 & 0xFF;
    }

    private static int blue(BufferedImage img, int x, int y) {
        return img.getRGB(x, y) & 0xFF;
    }

    private static int[] paintedRowSpan(BufferedImage img, int y) {
        int start = -1;
        int end = -1;
        for (int x = 0; x < img.getWidth(); x++) {
            if ((img.getRGB(x, y) & 0xFFFFFF) != 0xFFFFFF) {
                if (start < 0) {
                    start = x;
                }
                end = x;
            }
        }
        assertTrue(start >= 0, "no painted box in row " + y);
        return new int[] {start, end};
    }

    record Word(String text, float left, float top) {}

    record Laid(String text, List<Word> words, float pageWidth, BufferedImage first) {
        Word word(String text) {
            return words.stream().filter(w -> w.text().equals(text)).findFirst()
                    .orElseThrow(() -> new AssertionError(text + " not found in " + words));
        }
    }

    Laid lay(String html) throws IOException {
        Path in = Files.writeString(dir.resolve("page.html"), html);
        Path out = dir.resolve("page.pdf");
        OfficeToPdf.convert(in, out, OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            List<Word> words = new ArrayList<>();
            PDFTextStripper stripper = new PDFTextStripper() {
                @Override
                protected void writeString(String text, List<TextPosition> positions) throws IOException {
                    for (TextPosition p : positions) {
                        if (!p.getUnicode().isBlank()) {
                            words.add(new Word(p.getUnicode(), p.getXDirAdj(), p.getYDirAdj()));
                        }
                    }
                    super.writeString(text, positions);
                }
            };
            String text = stripper.getText(doc);
            List<Word> joined = new ArrayList<>();
            for (Word w : words) {
                if (!joined.isEmpty() && Math.abs(joined.getLast().top() - w.top()) < 1) {
                    Word prev = joined.removeLast();
                    joined.add(new Word(prev.text() + w.text(), prev.left(), prev.top()));
                } else {
                    joined.add(w);
                }
            }
            return new Laid(text, joined, doc.getPage(0).getMediaBox().getWidth(),
                    new PDFRenderer(doc).renderImage(0, 1f));
        }
    }
}

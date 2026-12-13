package stirling.software.officeconvert.topdf.html;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

import javax.imageio.ImageIO;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.junit.jupiter.api.Test;

class SvgTest {

    private static Svg.Painted paint(String html, float w, float h) {
        Document doc = Jsoup.parse(html);
        Map<String, Element> ids = new HashMap<>();
        doc.select("[id]").forEach(e -> ids.putIfAbsent(e.id(), e));
        return Svg.paint(doc.selectFirst("svg"), ids, w, h, 0x000000);
    }

    private static Svg.Painted paintLabelled(String html, float w, float h) {
        Document doc = Jsoup.parse(html);
        Map<String, Element> ids = new HashMap<>();
        doc.select("[id]").forEach(e -> ids.putIfAbsent(e.id(), e));
        return Svg.paint(doc.selectFirst("svg"), ids, w, h, 0x000000, new long[] {Svg.MAX_WORK}, true);
    }

    private static int[] inkBounds(Svg.Painted p) throws IOException {
        assertNotNull(p);
        BufferedImage img = ImageIO.read(new ByteArrayInputStream(p.png()));
        int minX = Integer.MAX_VALUE;
        int maxX = -1;
        int minY = Integer.MAX_VALUE;
        int maxY = -1;
        for (int y = 0; y < img.getHeight(); y++) {
            for (int x = 0; x < img.getWidth(); x++) {
                if (img.getRGB(x, y) >>> 24 != 0) {
                    minX = Math.min(minX, x);
                    maxX = Math.max(maxX, x);
                    minY = Math.min(minY, y);
                    maxY = Math.max(maxY, y);
                }
            }
        }
        assertTrue(maxX >= minX, "some ink");
        return new int[] {minX, maxX, minY, maxY};
    }

    private static int pixel(Svg.Painted p, float fx, float fy) throws IOException {
        BufferedImage img = ImageIO.read(new ByteArrayInputStream(p.png()));
        return img.getRGB(Math.round(fx * (img.getWidth() - 1)), Math.round(fy * (img.getHeight() - 1))) & 0xFFFFFF;
    }

    @Test
    void shapesAreDrawnInTheirViewBox() throws IOException {
        Svg.Painted p = paint("<svg viewBox=\"0 0 100 100\"><rect width=\"50\" height=\"100\" fill=\"#ff0000\"/>"
                + "<circle cx=\"75\" cy=\"50\" r=\"20\" style=\"fill:blue\"/></svg>", 30, 30);
        assertNotNull(p);
        assertEquals(0xFF0000, pixel(p, 0.25f, 0.5f));
        assertEquals(0x0000FF, pixel(p, 0.75f, 0.5f));
        assertEquals(0, pixel(p, 0.75f, 0.05f), "transparent where nothing is drawn");
    }

    @Test
    void pathsWithEveryCommandParse() {
        Rectangle2D b = SvgPath.parse("M10 10 h20 v20 H10 Z m40 0 l10 10 c5 5 10 5 15 0 s10-5 15 0 q5 5 10 0 t10 0"
                + " a10 10 0 0 1 20 0 A5 5 0 1 0 100 40 z").getBounds2D();
        assertEquals(10, b.getMinX(), 0.5);
        assertTrue(b.getMaxX() >= 100);
        assertTrue(SvgPath.parse("M0,0L1e2,1e-1 1.5.5").getBounds2D().getMaxX() >= 100, "packed numbers");
        assertEquals(0, SvgPath.parse("garbage").getBounds2D().getWidth(), 0.0);
    }

    @Test
    void spritesAreDrawnThroughUse() throws IOException {
        String html = "<svg style=\"display:none\"><symbol id=\"i\" viewBox=\"0 0 10 10\"><rect width=\"10\""
                + " height=\"10\" fill=\"currentColor\"/></symbol></svg>"
                + "<svg width=\"20\" height=\"20\" style=\"color:#00ff00\"><use href=\"#i\"/></svg>";
        Document doc = Jsoup.parse(html);
        Map<String, Element> ids = new HashMap<>();
        doc.select("[id]").forEach(e -> ids.putIfAbsent(e.id(), e));
        Svg.Painted p = Svg.paint(doc.select("svg").get(1), ids, 15, 15, 0x00FF00);
        assertNotNull(p);
        assertEquals(0x00FF00, pixel(p, 0.5f, 0.5f));
    }

    @Test
    void reusedPointsAndTextCostTheirLength() {
        String points = "0,0 1,1 0,1 ".repeat(4_000);
        String text = "W".repeat(48_000);
        for (String shape : new String[] {"<polygon id=\"s\" points=\"" + points + "\"/>",
                "<polyline id=\"s\" points=\"" + points + "\" stroke=\"black\"/>",
                "<text id=\"s\" y=\"5\">" + text + "</text>"}) {
            Document doc = Jsoup.parse("<svg viewBox=\"0 0 10 10\"><defs>" + shape + "</defs>"
                    + "<use href=\"#s\"/>".repeat(10) + "</svg>");
            Map<String, Element> ids = new HashMap<>();
            doc.select("[id]").forEach(e -> ids.putIfAbsent(e.id(), e));
            long[] budget = {Long.MAX_VALUE};
            Svg.paint(doc.selectFirst("svg"), ids, 20, 20, 0, budget);
            assertTrue(Long.MAX_VALUE - budget[0] >= 10L * 48_000, shape.substring(0, 12));
        }
    }

    @Test
    void nothingDrawnIsNoPicture() {
        assertNull(paint("<svg width=\"10\" height=\"10\"><defs><rect width=\"5\" height=\"5\"/></defs></svg>", 10, 10));
        assertNull(paint("<svg><image href=\"https://example.invalid/x.png\" width=\"10\" height=\"10\"/>"
                + "<use href=\"https://example.invalid/s.svg#a\"/><foreignObject><p>x</p></foreignObject></svg>", 10, 10));
    }

    @Test
    void dxAndDyMoveLabelledText() {
        Svg.Painted p = paintLabelled("<svg viewBox=\"0 0 200 100\">"
                + "<text x=\"10\" y=\"20\" dx=\"5\" dy=\"3\" font-size=\"10\">AB</text></svg>", 200, 100);
        assertNotNull(p);
        assertEquals(1, p.labels().size());
        assertEquals("AB", p.labels().get(0).text());
        assertEquals(15, p.labels().get(0).x(), 0.6, "dx shifts the anchor point");
        assertEquals(23, p.labels().get(0).baseline(), 0.6, "dy shifts the baseline");
    }

    @Test
    void absoluteXListSplitsChunksIntoLabels() {
        Svg.Painted p = paintLabelled("<svg viewBox=\"0 0 200 100\">"
                + "<text x=\"10 60\" y=\"20\" font-size=\"10\">AB</text></svg>", 200, 100);
        assertNotNull(p);
        assertEquals(2, p.labels().size(), "each absolute x starts a new chunk");
        assertEquals("A", p.labels().get(0).text());
        assertEquals(10, p.labels().get(0).x(), 0.6);
        assertEquals("B", p.labels().get(1).text());
        assertEquals(60, p.labels().get(1).x(), 0.6);
    }

    @Test
    void tspanDxAndDyMoveLaterGlyphsInRaster() throws IOException {
        String head = "<svg viewBox=\"0 0 200 100\"><text x=\"10\" y=\"50\" font-size=\"20\">A<tspan";
        int[] plain = inkBounds(paint(head + ">B</tspan></text></svg>", 200, 100));
        int[] shifted = inkBounds(paint(head + " dx=\"40\">B</tspan></text></svg>", 200, 100));
        assertTrue(shifted[1] - plain[1] > 80, "tspan dx=40 (about 106px at this size) moves B right");
        int[] dropped = inkBounds(paint(head + " dy=\"20\">B</tspan></text></svg>", 200, 100));
        assertTrue(dropped[3] - plain[3] > 40, "tspan dy=20 (about 53px) moves B down");
        Svg.Painted labelled = paintLabelled(head + " dx=\"40\">B</tspan></text></svg>", 200, 100);
        assertNotNull(labelled);
        assertTrue(labelled.labels().isEmpty(), "a chunk with a dx gap stays in the raster");
    }

    @Test
    void textLengthSpacingWidensRaster() throws IOException {
        String svg = "<svg viewBox=\"0 0 200 100\">"
                + "<text x=\"10\" y=\"20\" font-size=\"10\" textLength=\"100\" lengthAdjust=\"spacing\">AB</text>"
                + "</svg>";
        Svg.Painted labelled = paintLabelled(svg, 200, 100);
        assertNotNull(labelled);
        assertTrue(labelled.labels().isEmpty(), "spaced glyphs stay in the raster, not a plain label");
        int[] ink = inkBounds(paint(svg, 200, 100));
        int[] natural = inkBounds(paint("<svg viewBox=\"0 0 200 100\">"
                + "<text x=\"10\" y=\"20\" font-size=\"10\">AB</text></svg>", 200, 100));
        assertTrue(ink[1] - ink[0] > (natural[1] - natural[0]) * 3,
                "spacing stretches AB towards textLength=100 (natural width is about 13 units)");
    }

    @Test
    void textLengthSpacingAndGlyphsScalesRasterGlyphs() throws IOException {
        String head = "<svg viewBox=\"0 0 200 100\"><text x=\"10\" y=\"50\" font-size=\"20\" textLength=\"40\" ";
        Svg.Painted labelled = paintLabelled(head + "lengthAdjust=\"spacingAndGlyphs\">W</text></svg>", 200, 100);
        assertNotNull(labelled);
        assertTrue(labelled.labels().isEmpty(), "scaled glyphs stay in the raster, not a plain label");
        int[] spaced = inkBounds(paint(head + "lengthAdjust=\"spacing\">W</text></svg>", 200, 100));
        int[] glyphs = inkBounds(paint(head + "lengthAdjust=\"spacingAndGlyphs\">W</text></svg>", 200, 100));
        assertTrue(glyphs[1] - glyphs[0] > (spaced[1] - spaced[0]) * 1.8,
                "spacingAndGlyphs widens the W itself, spacing cannot move a single glyph");
    }

    @Test
    void tspanFillAppliesWhenTextFillIsNone() throws IOException {
        Svg.Painted p = paint("<svg viewBox=\"0 0 200 100\">"
                + "<text x=\"10\" y=\"50\" font-size=\"20\" fill=\"none\">"
                + "<tspan fill=\"#ff0000\">B</tspan></text></svg>", 200, 100);
        assertNotNull(p, "a tspan fill draws even when the text fill is none");
        assertTrue(inkBounds(p)[1] > inkBounds(p)[0]);
    }

    @Test
    void rotateTurnsRasterGlyphs() throws IOException {
        String svg = "<svg viewBox=\"0 0 200 100\">"
                + "<text x=\"20\" y=\"60\" font-size=\"20\" rotate=\"90\">WW</text></svg>";
        Svg.Painted labelled = paintLabelled(svg, 200, 100);
        assertNotNull(labelled);
        assertTrue(labelled.labels().isEmpty(), "rotated glyphs stay in the raster");
        int[] ink = inkBounds(paint(svg, 200, 100));
        // the baseline sits at about 160px; upright ink would be above it, rotate=90 puts it below
        assertTrue(ink[2] > 150, "no upright ink above the baseline");
        assertTrue(ink[3] > ink[2] + 30, "the glyphs run downwards from the baseline");
    }

    @Test
    void hostileDrawingsStayBounded() {
        assertNotNull(paint("<svg viewBox=\"0 0 10 10\"><g id=\"a\"><use href=\"#a\"/><rect width=\"1\" height=\"1\"/>"
                + "</g></svg>", 10, 10), "a use that points at itself stops");
        StringBuilder deep = new StringBuilder("<svg viewBox=\"0 0 10 10\">");
        deep.append("<g>".repeat(5_000)).append("<rect width=\"5\" height=\"5\"/>").append("</g>".repeat(5_000));
        assertNull(paint(deep.append("</svg>").toString(), 10, 10), "nesting past the limit draws nothing");
        StringBuilder big = new StringBuilder("<svg viewBox=\"0 0 10 10\"><path d=\"M0 0");
        big.append(" L1 1".repeat(200_000));
        assertNull(paint(big.append("\"/></svg>").toString(), 10, 10), "an oversized path is left out");
        Svg.Painted huge = paint("<svg viewBox=\"0 0 10 10\"><rect width=\"10\" height=\"10\"/></svg>", 14_000, 14_000);
        assertNotNull(huge);
        assertTrue((long) huge.pixelWidth() * huge.pixelHeight() <= Svg.MAX_PIXELS + 2 * 14_000);
    }
}

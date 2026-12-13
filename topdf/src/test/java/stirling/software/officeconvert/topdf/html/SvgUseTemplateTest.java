package stirling.software.officeconvert.topdf.html;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;

import javax.imageio.ImageIO;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.graphics.PDXObject;
import org.apache.pdfbox.pdmodel.graphics.form.PDFormXObject;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.topdf.OfficeToPdf;

/** A repeated {@code <use>} is drawn once into a form in the target's coordinates and replayed under each
 * showing's transform; showings that override the inherited fill (or colour, for currentColor) key their own
 * copy, and targets painted through a server stay expanded. The raster painter likewise parses a reused
 * element once while charging and filling it per showing. */
class SvgUseTemplateTest {

    @TempDir
    Path dir;

    private record Drawn(BufferedImage image, String text, int forms) {}

    private Drawn draw(String svg) throws IOException {
        Path in = dir.resolve("in.svg");
        Path out = dir.resolve("in.svg.pdf");
        Files.writeString(in, svg);
        OfficeToPdf.convert(in, out, OfficeToPdf.Options.defaults());
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            return new Drawn(new PDFRenderer(doc).renderImage(0, 4f / 3f),
                    new PDFTextStripper().getText(doc), forms(doc));
        }
    }

    private static int forms(PDDocument doc) throws IOException {
        Set<Object> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        Deque<PDResources> stack = new ArrayDeque<>();
        if (doc.getPage(0).getResources() != null) {
            stack.push(doc.getPage(0).getResources());
        }
        int n = 0;
        while (!stack.isEmpty()) {
            PDResources res = stack.pop();
            for (COSName name : res.getXObjectNames()) {
                PDXObject x = res.getXObject(name);
                if (x instanceof PDFormXObject f && seen.add(f.getCOSObject())) {
                    n++;
                    if (f.getResources() != null) {
                        stack.push(f.getResources());
                    }
                }
            }
        }
        return n;
    }

    private static int rgb(Drawn d, int x, int y) {
        return d.image().getRGB(x, y) & 0xFFFFFF;
    }

    private static boolean near(int rgb, int want) {
        for (int shift = 0; shift <= 16; shift += 8) {
            if (Math.abs(((rgb >> shift) & 0xFF) - ((want >> shift) & 0xFF)) > 24) {
                return false;
            }
        }
        return true;
    }

    @Test
    void aHundredUsesAreDrawnFromTemplates() throws IOException {
        StringBuilder svg = new StringBuilder("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"600\" height=\"800\">"
                + "<defs><path id=\"t\" d=\"M20 0L24 14L38 14L27 22L31 36L20 28L9 36L13 22L2 14L16 14Z\"/>"
                + "<g id=\"g\"><use href=\"#t\"/><rect x=\"30\" y=\"28\" width=\"8\" height=\"8\" fill=\"#ff00ff\"/>"
                + "<text x=\"2\" y=\"10\" font-size=\"8\">HI</text></g></defs>");
        int[] fills = {0xFF0000, 0x00FF00, 0x0000FF};
        String[] names = {"#ff0000", "#00ff00", "#0000ff"};
        for (int i = 0; i < 100; i++) {
            int cx = 10 + (i % 10) * 58;
            int cy = 10 + (i / 10) * 78;
            svg.append("<use href=\"#t\" transform=\"translate(").append(cx).append(' ').append(cy)
                    .append(")\" fill=\"").append(names[i % 3]).append("\"/>");
            svg.append("<use href=\"#g\" transform=\"translate(").append(cx + 2).append(' ').append(cy + 42)
                    .append(") scale(0.8)\"/>");
        }
        svg.append("<use href=\"#missing\" transform=\"translate(590 790)\"/></svg>");
        Drawn d = draw(svg.toString());
        for (int i = 0; i < 100; i++) {
            int cx = 10 + (i % 10) * 58;
            int cy = 10 + (i / 10) * 78;
            assertTrue(near(rgb(d, cx + 20, cy + 10), fills[i % 3]),
                    "star " + i + " at " + cx + "," + cy + " was " + Integer.toHexString(rgb(d, cx + 20, cy + 10)));
            assertTrue(near(rgb(d, cx + 29, cy + 68), 0xFF00FF),
                    "group rect " + i + " was " + Integer.toHexString(rgb(d, cx + 29, cy + 68)));
        }
        assertTrue(near(rgb(d, 596, 796), 0xFFFFFF), "the missing reference draws nothing");
        assertTrue(d.text().contains("HI"), "group text is drawn");
        assertEquals(5, d.forms(),
                "three fill variants of the star, the group, and the star the group shows (black, its own key)");
    }

    @Test
    void fillAndColourOnTheUseKeyTheTemplate() throws IOException {
        Drawn d = draw("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"400\" height=\"200\"><defs>"
                + "<path id=\"r\" d=\"M0 0H40V30H0Z\"/>"
                + "<g id=\"wrap\"><use href=\"#r\" fill=\"#ff00ff\"/></g>"
                + "<g id=\"plain\"><use href=\"#r\"/></g></defs>"
                + "<use href=\"#r\" fill=\"#ff0000\"/>"
                + "<use href=\"#r\" fill=\"#0000ff\" transform=\"translate(100 0)\"/>"
                + "<use href=\"#r\" fill=\"currentColor\" color=\"#00ff00\" transform=\"translate(200 0)\"/>"
                + "<use href=\"#r\" transform=\"translate(300 0)\"/>"
                + "<use href=\"#wrap\" transform=\"translate(0 100)\"/>"
                + "<use href=\"#wrap\" fill=\"#0000ff\" transform=\"translate(100 100)\"/>"
                + "<use href=\"#plain\" fill=\"#0000ff\" transform=\"translate(200 100)\"/></svg>");
        assertTrue(near(rgb(d, 20, 15), 0xFF0000), "fill on the use");
        assertTrue(near(rgb(d, 120, 15), 0x0000FF), "a second fill on the use");
        assertTrue(near(rgb(d, 220, 15), 0x00FF00), "currentColor takes the use colour");
        assertTrue(near(rgb(d, 320, 15), 0x000000), "no fill override is the inherited black");
        assertTrue(near(rgb(d, 20, 115), 0xFF00FF), "the inner use fill");
        assertTrue(near(rgb(d, 120, 115), 0xFF00FF),
                "an inner explicit fill beats the outer use fill");
        assertTrue(near(rgb(d, 220, 115), 0x0000FF), "the outer use fill reaches a target with none of its own");
        assertTrue(d.forms() >= 6, "each override built its own form, was " + d.forms());
    }

    @Test
    void aGradientFilledTargetStaysExpanded() throws IOException {
        StringBuilder svg = new StringBuilder("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"300\" height=\"100\">"
                + "<defs><linearGradient id=\"grad\" x1=\"0\" x2=\"1\">"
                + "<stop offset=\"0\" stop-color=\"#ff0000\"/><stop offset=\"1\" stop-color=\"#0000ff\"/>"
                + "</linearGradient><path id=\"r\" d=\"M0 0H40V30H0Z\" fill=\"url(#grad)\"/></defs>");
        for (int i = 0; i < 6; i++) {
            svg.append("<use href=\"#r\" transform=\"translate(").append(i * 50).append(" 35)\"/>");
        }
        Drawn d = draw(svg.append("</svg>").toString());
        int left = rgb(d, 10, 50);
        int right = rgb(d, 30, 50);
        assertTrue(((left >> 16) & 0xFF) > 150 && (left & 0xFF) < 110,
                "left of the gradient is red, was " + Integer.toHexString(left));
        assertTrue((right & 0xFF) > 150 && ((right >> 16) & 0xFF) < 110,
                "right of the gradient is blue, was " + Integer.toHexString(right));
        assertEquals(0, d.forms(), "a paint server is baked per showing, so the target is drawn expanded");
    }

    @Test
    void rotatedTextUsesShareOneTemplate() throws IOException {
        Drawn d = draw("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"300\" height=\"200\"><defs>"
                + "<text id=\"t\" x=\"0\" y=\"0\" font-size=\"24\" fill=\"#000000\">HI</text></defs>"
                + "<use href=\"#t\" transform=\"translate(50 50) rotate(30)\"/>"
                + "<use href=\"#t\" transform=\"translate(150 50) rotate(-20)\"/>"
                + "<use href=\"#t\" transform=\"translate(50 120) scale(1.5)\"/>"
                + "<use href=\"#t\" transform=\"translate(150 140) rotate(70)\"/></svg>");
        assertEquals(1, d.forms(), "one built text, replayed rotated and scaled");
        int dark = 0;
        for (int y = 40; y < 100; y++) {
            for (int x = 40; x < 110; x++) {
                if (!near(rgb(d, x, y), 0xFFFFFF)) {
                    dark++;
                }
            }
        }
        assertTrue(dark > 20, "the rotated text is drawn, dark pixels=" + dark);
        assertTrue(d.text().contains("HI"), "the text is searchable");
    }

    private static Svg.Painted paint(String html, float w, float h) {
        Document doc = Jsoup.parse(html);
        Map<String, Element> ids = new HashMap<>();
        doc.select("[id]").forEach(e -> ids.putIfAbsent(e.id(), e));
        return Svg.paint(doc.selectFirst("svg"), ids, w, h, 0);
    }

    private static int pixel(Svg.Painted p, int x, int y) throws IOException {
        BufferedImage img = ImageIO.read(new ByteArrayInputStream(p.png()));
        return img.getRGB(x, y) & 0xFFFFFF;
    }

    @Test
    void theRasterPainterParsesOnceAndFillsPerShowing() throws IOException {
        Svg.Painted p = paint("<svg viewBox=\"0 0 100 100\"><defs>"
                + "<path id=\"h\" d=\"M10 10H90V90H10Z M30 30H70V70H30Z\"/></defs>"
                + "<use href=\"#h\" fill=\"#00ff00\"/>"
                + "<use href=\"#h\" fill=\"#ff0000\" fill-rule=\"evenodd\"/></svg>", 75, 75);
        // 75pt at 2/0.75 px per pt is 200px, so svg units double. The first showing fills nonzero, so the
        // centre is green; the second showing's even-odd rule must leave the hole alone (a stale nonzero
        // rule on the shared shape would paint it red) while repainting the ring.
        assertEquals(0xFF0000, pixel(p, 40, 40), "the ring is repainted even-odd red");
        assertEquals(0x00FF00, pixel(p, 100, 100), "the hole keeps the first showing's green");
    }

    @Test
    void theRasterPainterResolvesCurrentColorPerUse() throws IOException {
        Document doc = Jsoup.parse("<svg style=\"display:none\"><symbol id=\"i\" viewBox=\"0 0 10 10\">"
                + "<rect width=\"10\" height=\"10\" fill=\"currentColor\"/></symbol></svg>"
                + "<svg width=\"20\" height=\"10\" viewBox=\"0 0 20 10\">"
                + "<use href=\"#i\" width=\"10\" height=\"10\" style=\"color:#ff0000\"/>"
                + "<use href=\"#i\" x=\"10\" width=\"10\" height=\"10\" style=\"color:#00ff00\"/></svg>");
        Map<String, Element> ids = new HashMap<>();
        doc.select("[id]").forEach(e -> ids.putIfAbsent(e.id(), e));
        Svg.Painted p = Svg.paint(doc.select("svg").get(1), ids, 15, 7.5f, 0);
        assertEquals(0xFF0000, pixel(p, 10, 10), "left sprite is red");
        assertEquals(0x00FF00, pixel(p, 30, 10), "right sprite is green");
    }

    @Test
    void theRasterPainterStillChargesPerShowing() {
        String d = "M0 0 " + "L10 10 ".repeat(50);
        String html = "<svg viewBox=\"0 0 20 20\"><defs><path id=\"t\" d=\"" + d + "\"/></defs>"
                + "<use href=\"#t\"/>".repeat(10) + "</svg>";
        Document doc = Jsoup.parse(html);
        Map<String, Element> ids = new HashMap<>();
        doc.select("[id]").forEach(e -> ids.putIfAbsent(e.id(), e));
        long[] budget = {Long.MAX_VALUE};
        Svg.paint(doc.selectFirst("svg"), ids, 20, 20, 0, budget);
        assertTrue(Long.MAX_VALUE - budget[0] >= 10L * d.length(),
                "reused path data is charged per showing, spent " + (Long.MAX_VALUE - budget[0]));
    }
}

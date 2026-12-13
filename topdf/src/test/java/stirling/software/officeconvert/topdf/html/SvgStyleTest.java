package stirling.software.officeconvert.topdf.html;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;

import javax.imageio.ImageIO;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.parser.Parser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.topdf.OfficeToPdf;

/** In-SVG {@code <style>} rules: class and element selectors, and their precedence over presentation
 * attributes, in standalone drawings, in SVG pictures nested in them, and in the raster painter used for
 * inline SVG and SVG images in HTML. The same drawing is kept as a synth trio under
 * {@code synth/svg-style/} (input.svg, the output.pdf the converter makes of it, and a README). */
class SvgStyleTest {

    @TempDir
    Path dir;

    private static final String STYLE = "<style>"
            + ".big{fill:#ff0000;font-size:24pt}"
            + "text.elem{fill:#0000ff;font-size:12pt}"
            + "rect{fill:#00ff00}"
            + ".prec{fill:#ff00ff}"
            + "#special{stroke:#000000;stroke-width:4}"
            + "</style>";

    private static final String BODY = "<rect x=\"200\" y=\"0\" width=\"50\" height=\"50\" fill=\"#000000\"/>"
            + "<rect class=\"prec\" x=\"260\" y=\"0\" width=\"50\" height=\"50\" fill=\"#000000\"/>"
            + "<rect id=\"special\" class=\"prec\" style=\"fill:#00ffff\" x=\"320\" y=\"0\" width=\"50\" height=\"50\"/>"
            + "<text class=\"big\" x=\"10\" y=\"110\">BIG</text>"
            + "<text class=\"elem\" x=\"10\" y=\"160\">ELEM</text>"
            + "<text x=\"10\" y=\"200\" fill=\"#000000\" font-size=\"12\">plain</text>";

    private static final String SVG = "<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"400\" height=\"220\" "
            + "viewBox=\"0 0 400 220\">" + STYLE + BODY + "</svg>";

    private record Drawn(BufferedImage image, String text, float width, float height) {}

    private Drawn draw(String svg, String name) throws IOException {
        Path in = dir.resolve(name);
        Path out = dir.resolve(name + ".pdf");
        Files.writeString(in, svg, StandardCharsets.UTF_8);
        OfficeToPdf.convert(in, out, OfficeToPdf.Options.defaults());
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            PDPage page = doc.getPage(0);
            BufferedImage img = new PDFRenderer(doc).renderImage(0, 4f / 3f);
            return new Drawn(img, new PDFTextStripper().getText(doc), page.getMediaBox().getWidth(),
                    page.getMediaBox().getHeight());
        }
    }

    private static boolean near(int rgb, int want) {
        for (int shift = 0; shift <= 16; shift += 8) {
            if (Math.abs(((rgb >> shift) & 0xFF) - ((want >> shift) & 0xFF)) > 24) {
                return false;
            }
        }
        return true;
    }

    private static int rgb(Drawn d, int x, int y) {
        return d.image().getRGB(x, y) & 0xFFFFFF;
    }

    /** Exact-colour pixel count and the height of its bounding box. */
    private static int[] colour(BufferedImage img, int want) {
        int count = 0;
        int minY = Integer.MAX_VALUE;
        int maxY = -1;
        for (int y = 0; y < img.getHeight(); y++) {
            for (int x = 0; x < img.getWidth(); x++) {
                if ((img.getRGB(x, y) & 0xFFFFFF) == want) {
                    count++;
                    minY = Math.min(minY, y);
                    maxY = Math.max(maxY, y);
                }
            }
        }
        return new int[] {count, maxY < 0 ? 0 : maxY - minY + 1};
    }

    private static int nearCount(BufferedImage img, int want) {
        int count = 0;
        for (int y = 0; y < img.getHeight(); y++) {
            for (int x = 0; x < img.getWidth(); x++) {
                if (near(img.getRGB(x, y) & 0xFFFFFF, want)) {
                    count++;
                }
            }
        }
        return count;
    }

    @Test
    void aStandaloneDrawingHonoursItsStyleRules() throws IOException {
        Drawn d = draw(SVG, "in.svg");
        assertEquals(300, d.width(), 0.01, "400 units at 0.75pt per unit");
        assertEquals(165, d.height(), 0.01);
        assertTrue(near(rgb(d, 225, 25), 0x00FF00), "element rule beats the fill presentation attribute");
        assertTrue(near(rgb(d, 285, 25), 0xFF00FF), "class rule beats element rule and presentation attribute");
        assertTrue(near(rgb(d, 345, 25), 0x00FFFF), "inline style beats the class rule");
        assertTrue(near(rgb(d, 320, 25), 0x000000), "id rule strokes the third rect");
        int[] red = colour(d.image(), 0xFF0000);
        int[] blue = colour(d.image(), 0x0000FF);
        assertTrue(red[0] > 50, "the .big rule paints the text red");
        assertTrue(blue[0] > 10, "the text.elem rule paints the text blue");
        assertTrue(red[1] > blue[1] * 1.5, "24pt text is taller than 12pt text: " + red[1] + " vs " + blue[1]);
        assertTrue(d.text().contains("BIG") && d.text().contains("ELEM") && d.text().contains("plain"));
    }

    @Test
    void rulesNamingTheRootApplyToTheWholeDrawing() throws IOException {
        Drawn byClass = draw("<svg xmlns=\"http://www.w3.org/2000/svg\" class=\"root\" width=\"100\" height=\"100\">"
                + "<style>.root{fill:#ff0000} text{font-size:40pt}</style><text x=\"10\" y=\"60\">R</text></svg>",
                "root-class.svg");
        assertTrue(colour(byClass.image(), 0xFF0000)[0] > 20, "a class on the svg root styles its text");
        Drawn byElement = draw("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"100\" height=\"100\">"
                + "<style>svg{fill:#ff0000} text{font-size:40pt}</style><text x=\"10\" y=\"60\">R</text></svg>",
                "root-elem.svg");
        assertTrue(colour(byElement.image(), 0xFF0000)[0] > 20, "an svg element rule styles its text");
    }

    @Test
    void aNestedSvgPictureHonoursItsOwnStyleRules() throws IOException {
        String inner = Base64.getEncoder().encodeToString(SVG.getBytes(StandardCharsets.UTF_8));
        Drawn d = draw("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"400\" height=\"220\">"
                + "<image href=\"data:image/svg+xml;base64," + inner + "\" width=\"400\" height=\"220\"/></svg>",
                "outer.svg");
        assertTrue(near(rgb(d, 225, 25), 0x00FF00), "element rule inside the nested drawing");
        assertTrue(near(rgb(d, 285, 25), 0xFF00FF), "class rule inside the nested drawing");
        assertTrue(near(rgb(d, 345, 25), 0x00FFFF), "inline style inside the nested drawing");
        assertTrue(colour(d.image(), 0xFF0000)[0] > 20, "the nested drawing's text rules apply");
    }

    @Test
    void theRasterPainterHonoursStyleRules() throws IOException {
        Document doc = Jsoup.parse(SVG, "", Parser.xmlParser());
        Element svg = doc.selectFirst("svg");
        Map<String, Element> ids = new HashMap<>();
        svg.select("[id]").forEach(e -> ids.putIfAbsent(e.id(), e));
        Svg.Painted p = Svg.paint(svg, ids, 400, 220, 0x000000, new long[] {Svg.MAX_WORK});
        assertNotNull(p);
        // a labelled paint lifts the text out of the raster instead of drawing it, so it comes separately
        Svg.Painted labelled = Svg.paint(svg, ids, 400, 220, 0x000000, new long[] {Svg.MAX_WORK}, true);
        assertNotNull(labelled);
        java.util.List<Svg.Label> labels = labelled.labels();
        BufferedImage img = ImageIO.read(new ByteArrayInputStream(p.png()));
        int x1 = (int) (225 / 400f * img.getWidth());
        int x2 = (int) (285 / 400f * img.getWidth());
        int x3 = (int) (345 / 400f * img.getWidth());
        int y = (int) (25 / 220f * img.getHeight());
        assertEquals(0x00FF00, img.getRGB(x1, y) & 0xFFFFFF, "element rule beats presentation attribute");
        assertEquals(0xFF00FF, img.getRGB(x2, y) & 0xFFFFFF, "class rule beats element rule");
        assertEquals(0x00FFFF, img.getRGB(x3, y) & 0xFFFFFF, "inline style beats class rule");
        int[] red = colour(img, 0xFF0000);
        int[] blue = colour(img, 0x0000FF);
        assertTrue(red[0] > 100 && blue[0] > 50, "styled text is painted");
        assertTrue(red[1] > blue[1] * 1.5, "24pt text is taller than 12pt text: " + red[1] + " vs " + blue[1]);
        Svg.Label big = labels.stream().filter(l -> l.text().equals("BIG")).findFirst().orElse(null);
        Svg.Label elem = labels.stream().filter(l -> l.text().equals("ELEM")).findFirst().orElse(null);
        assertNotNull(big, "BIG is a labelled text run: " + labels);
        assertNotNull(elem, "ELEM is a labelled text run: " + labels);
        assertEquals(0xFF0000, big.rgb());
        assertEquals(0x0000FF, elem.rgb());
        assertTrue(big.size() > elem.size() * 1.5, "labelled sizes follow the rules: " + big.size() + " vs "
                + elem.size());
    }

    @Test
    void inlineAndImageSvgInHtmlHonourTheirStyleRules() throws IOException {
        String inline = "<html><head><style>@page{size:400pt 400pt;margin:0}body{margin:0}</style></head><body>"
                + "<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"400\" height=\"220\" viewBox=\"0 0 400 220\">"
                + STYLE + BODY + "</svg></body></html>";
        Path in = dir.resolve("inline.html");
        Path out = dir.resolve("inline.pdf");
        Files.writeString(in, inline, StandardCharsets.UTF_8);
        OfficeToPdf.convert(in, out, OfficeToPdf.Options.defaults());
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            BufferedImage img = new PDFRenderer(doc).renderImage(0, 4f / 3f);
            assertTrue(nearCount(img, 0x00FF00) > 500, "inline svg element rule");
            assertTrue(nearCount(img, 0xFF00FF) > 500, "inline svg class rule");
            assertTrue(nearCount(img, 0x00FFFF) > 500, "inline svg inline style");
            assertTrue(nearCount(img, 0xFF0000) > 50, "inline svg styled text");
        }

        String data = Base64.getEncoder().encodeToString(SVG.getBytes(StandardCharsets.UTF_8));
        String image = "<html><head><style>@page{size:400pt 400pt;margin:0}body{margin:0}</style></head><body>"
                + "<img src=\"data:image/svg+xml;base64," + data + "\"></body></html>";
        Path in2 = dir.resolve("image.html");
        Path out2 = dir.resolve("image.pdf");
        Files.writeString(in2, image, StandardCharsets.UTF_8);
        OfficeToPdf.convert(in2, out2, OfficeToPdf.Options.defaults());
        try (PDDocument doc = Loader.loadPDF(out2.toFile())) {
            BufferedImage img = new PDFRenderer(doc).renderImage(0, 4f / 3f);
            assertTrue(nearCount(img, 0x00FF00) > 500, "svg image element rule");
            assertTrue(nearCount(img, 0xFF00FF) > 500, "svg image class rule");
            assertTrue(nearCount(img, 0x00FFFF) > 500, "svg image inline style");
            assertTrue(nearCount(img, 0xFF0000) > 50, "svg image styled text");
        }
    }

    @Test
    void theSynthTrioMatchesTheConverter() throws IOException {
        byte[] input;
        byte[] output;
        try (InputStream in = getClass().getResourceAsStream("/synth/svg-style/input.svg")) {
            assertNotNull(in, "synth input.svg on the test classpath");
            input = in.readAllBytes();
        }
        try (InputStream in = getClass().getResourceAsStream("/synth/svg-style/output.pdf")) {
            assertNotNull(in, "synth output.pdf on the test classpath");
            output = in.readAllBytes();
        }
        assertTrue(new String(input, StandardCharsets.UTF_8).contains(".big"), "input carries the style rules");
        try (PDDocument doc = Loader.loadPDF(output)) {
            assertEquals(1, doc.getNumberOfPages());
            assertEquals(300, doc.getPage(0).getMediaBox().getWidth(), 0.01);
            assertEquals(165, doc.getPage(0).getMediaBox().getHeight(), 0.01);
            assertTrue(new PDFTextStripper().getText(doc).contains("BIG"));
            BufferedImage img = new PDFRenderer(doc).renderImage(0, 4f / 3f);
            assertTrue(near(img.getRGB(225, 25) & 0xFFFFFF, 0x00FF00), "trio output element rule");
            assertTrue(near(img.getRGB(285, 25) & 0xFFFFFF, 0xFF00FF), "trio output class rule");
            assertTrue(near(img.getRGB(345, 25) & 0xFFFFFF, 0x00FFFF), "trio output inline style");
            assertTrue(colour(img, 0xFF0000)[0] > 50, "trio output styled text");
        }
        // converting the input again gives the same drawing
        Drawn d = draw(new String(input, StandardCharsets.UTF_8), "trio.svg");
        assertTrue(near(rgb(d, 225, 25), 0x00FF00) && near(rgb(d, 285, 25), 0xFF00FF));
    }
}

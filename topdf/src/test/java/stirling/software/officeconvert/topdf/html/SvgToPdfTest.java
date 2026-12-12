package stirling.software.officeconvert.topdf.html;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.concurrent.TimeUnit;
import java.util.zip.GZIPOutputStream;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.pdmodel.graphics.PDXObject;
import org.apache.pdfbox.pdmodel.graphics.form.PDFormXObject;
import org.apache.pdfbox.pdmodel.graphics.pattern.PDShadingPattern;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.topdf.OfficeToPdf;

class SvgToPdfTest {

    @TempDir
    Path dir;

    private record Drawn(BufferedImage image, String text, OfficeToPdf.Result result, float width, float height,
            int pictures) {}

    private Drawn draw(String svg) throws IOException {
        return draw(svg.getBytes(StandardCharsets.UTF_8), "in.svg");
    }

    private Drawn draw(byte[] svg, String name) throws IOException {
        Path in = dir.resolve(name);
        Path out = dir.resolve(name + ".pdf");
        Files.write(in, svg);
        OfficeToPdf.Result r = OfficeToPdf.convert(in, out, OfficeToPdf.Options.defaults());
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            PDPage page = doc.getPage(0);
            BufferedImage img = new PDFRenderer(doc).renderImage(0, 4f / 3f);
            return new Drawn(img, new PDFTextStripper().getText(doc), r, page.getMediaBox().getWidth(),
                    page.getMediaBox().getHeight(), pictures(page.getResources(), 0));
        }
    }

    private static int pictures(PDResources res, int depth) throws IOException {
        if (res == null || depth > 8) {
            return 0;
        }
        int n = 0;
        for (COSName name : res.getXObjectNames()) {
            PDXObject x = res.getXObject(name);
            if (x instanceof PDImageXObject) {
                n++;
            } else if (x instanceof PDFormXObject f) {
                n += pictures(f.getResources(), depth + 1);
            }
        }
        return n;
    }

    private static int rgb(Drawn d, int x, int y) {
        return d.image().getRGB(x, y) & 0xFFFFFF;
    }

    @Test
    void aPatternDrawnInsideAnotherIsDrawnWholeWhereItIsUsedAlone() throws IOException {
        Drawn d = draw("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"200\" height=\"100\"><defs>"
                + "<pattern id=\"p\" width=\"20\" height=\"20\" patternUnits=\"userSpaceOnUse\">"
                + "<rect width=\"20\" height=\"20\" fill=\"#00ff00\"/><rect width=\"5\" height=\"5\" fill=\"url(#q)\"/>"
                + "</pattern><pattern id=\"q\" width=\"20\" height=\"20\" patternUnits=\"userSpaceOnUse\">"
                + "<rect width=\"10\" height=\"20\" fill=\"#0000ff\"/>"
                + "<rect x=\"10\" width=\"10\" height=\"20\" fill=\"url(#p)\"/></pattern></defs>"
                + "<rect width=\"100\" height=\"100\" fill=\"url(#p)\"/>"
                + "<rect x=\"100\" width=\"100\" height=\"100\" fill=\"url(#q)\"/></svg>");
        assertEquals(0x0000FF, rgb(d, 140, 40));
        assertEquals(0x00FF00, rgb(d, 153, 40));
    }

    @Test
    void aPatternCellDrawnInsideAFilterImageIsNotReusedOutsideIt() throws IOException {
        Drawn d = draw("<svg xmlns=\"http://www.w3.org/2000/svg\" xmlns:xlink=\"http://www.w3.org/1999/xlink\""
                + " width=\"200\" height=\"100\"><defs>"
                + "<pattern id=\"p\" width=\"20\" height=\"20\" patternUnits=\"userSpaceOnUse\">"
                + "<rect width=\"20\" height=\"20\" fill=\"#ff0000\" filter=\"url(#f)\"/></pattern>"
                + "<filter id=\"f\" filterUnits=\"userSpaceOnUse\" x=\"0\" y=\"0\" width=\"200\" height=\"100\">"
                + "<feImage xlink:href=\"#tile\"/></filter>"
                + "<rect id=\"tile\" width=\"200\" height=\"100\" fill=\"url(#p)\"/></defs>"
                + "<g opacity=\"0.99\"><g opacity=\"0.99\">"
                + "<rect width=\"100\" height=\"100\" fill=\"url(#p)\"/></g></g>"
                + "<rect x=\"100\" width=\"100\" height=\"100\" fill=\"#00ff00\" filter=\"url(#f)\"/></svg>");
        assertEquals(0xFF0000, rgb(d, 50, 50));
        assertEquals(0xFF0000, rgb(d, 150, 50));
    }

    @Test
    @Timeout(value = 60, unit = TimeUnit.SECONDS)
    void aNestedPatternIsDrawnFromOneCellPerLevel() throws IOException {
        StringBuilder svg = new StringBuilder("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"100\" height=\"100\">"
                + "<defs><pattern id=\"p0\" width=\"1\" height=\"1\" patternUnits=\"userSpaceOnUse\">"
                + "<rect width=\"1\" height=\"1\" fill=\"#ff0000\"/></pattern>");
        for (int i = 1; i <= 10; i++) {
            svg.append("<pattern id=\"p").append(i)
                    .append("\" width=\"2\" height=\"2\" patternUnits=\"userSpaceOnUse\">");
            for (int c = 0; c < 4; c++) {
                svg.append("<rect x=\"").append(c % 2).append("\" y=\"").append(c / 2)
                        .append("\" width=\"1\" height=\"1\" fill=\"url(#p").append(i - 1).append(")\"/>");
            }
            svg.append("</pattern>");
        }
        svg.append("</defs><rect width=\"100\" height=\"100\" fill=\"url(#p10)\"/></svg>");
        Drawn d = draw(svg.toString());
        assertEquals(0xFF0000, rgb(d, 66, 66));
        assertTrue(Files.size(dir.resolve("in.svg.pdf")) < 200_000);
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
    void foreignNamespacesAreSkippedAndAMissingFilterInAListIsDropped() throws IOException {
        Drawn d = draw("<svg xmlns=\"http://www.w3.org/2000/svg\" xmlns:s=\"http://www.w3.org/2000/svg\""
                + " width=\"200\" height=\"100\"><s:g xmlns=\"http://example.org/other\">"
                + "<text x=\"10\" y=\"40\">Foreign</text><s:rect width=\"50\" height=\"50\" fill=\"#008000\"/></s:g>"
                + "<text x=\"10\" y=\"90\">Native</text>"
                + "<rect x=\"100\" width=\"50\" height=\"50\" fill=\"#0000ff\" filter=\"url(#missing) opacity(1)\"/></svg>");
        assertFalse(d.text().contains("Foreign"), d.text());
        assertTrue(d.text().contains("Native"));
        assertTrue(near(rgb(d, 25, 25), 0x008000), "a prefixed SVG element inside foreign content still draws");
        assertTrue(near(rgb(d, 125, 25), 0x0000FF), Integer.toHexString(rgb(d, 125, 25)));
    }

    @Test
    void anUnresolvedFilterReferenceDisablesTheWholeList() throws IOException {
        Drawn d = draw("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"200\" height=\"100\">"
                + "<rect width=\"50\" height=\"50\" fill=\"#0000ff\" filter=\"url(#missing)\"/>"
                + "<rect x=\"100\" width=\"50\" height=\"50\" fill=\"#ff0000\" filter=\"url(#missing) grayscale(1)\"/>"
                + "</svg>");
        assertTrue(near(rgb(d, 25, 25), 0x0000FF), Integer.toHexString(rgb(d, 25, 25)));
        assertTrue(near(rgb(d, 125, 25), 0xFF0000), Integer.toHexString(rgb(d, 125, 25)));
    }

    @Test
    void spanOpacityHidesItsGlyphs() throws IOException {
        Drawn d = draw("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"300\" height=\"120\">"
                + "<text x=\"10\" y=\"90\" font-size=\"80\" fill=\"#ff0000\"><tspan opacity=\"0\">MM</tspan></text>"
                + "</svg>");
        for (int y = 0; y < 120; y += 2) {
            for (int x = 0; x < 300; x += 2) {
                assertTrue(near(rgb(d, x, y), 0xFFFFFF), x + "," + y + " " + Integer.toHexString(rgb(d, x, y)));
            }
        }
    }

    @Test
    void nestedSvgViewportCountsTowardsMaskBounds() throws IOException {
        Drawn d = draw("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"300\" height=\"200\">"
                + "<mask id=\"m\"><rect width=\"300\" height=\"200\" fill=\"#fff\"/></mask>"
                + "<g mask=\"url(#m)\"><svg x=\"100\" y=\"50\" width=\"100\" height=\"100\" viewBox=\"0 0 10 10\">"
                + "<rect width=\"10\" height=\"10\" fill=\"#008000\"/></svg></g></svg>");
        assertTrue(near(rgb(d, 150, 100), 0x008000), Integer.toHexString(rgb(d, 150, 100)));
    }

    @Test
    void shapesGradientsAndTextAreVectorsAndText() throws IOException {
        Drawn d = draw("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"300\" height=\"150\">"
                + "<linearGradient id=\"g\"><stop offset=\"0\" stop-color=\"#f00\"/><stop offset=\"1\" stop-color=\"#00f\"/>"
                + "</linearGradient><rect x=\"0\" y=\"0\" width=\"100\" height=\"50\" fill=\"#008000\"/>"
                + "<rect x=\"100\" y=\"0\" width=\"200\" height=\"50\" fill=\"url(#g)\"/>"
                + "<text x=\"10\" y=\"120\" font-size=\"30\" fill=\"#000\">Searchable</text></svg>");
        assertEquals(225, d.width(), 0.01, "300 px is 225 pt");
        assertEquals(112.5, d.height(), 0.01);
        assertTrue(near(rgb(d, 50, 25), 0x008000));
        assertTrue(near(rgb(d, 103, 25), 0xFF0000), Integer.toHexString(rgb(d, 103, 25)));
        assertTrue(near(rgb(d, 297, 25), 0x0000FF), Integer.toHexString(rgb(d, 297, 25)));
        assertTrue(d.text().contains("Searchable"));
        assertEquals(0, d.pictures(), "nothing is drawn as a picture");
    }

    @Test
    void clipsMasksPatternsAndGroupOpacity() throws IOException {
        Drawn d = draw("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"400\" height=\"100\">"
                + "<clipPath id=\"c\"><circle cx=\"50\" cy=\"50\" r=\"40\"/></clipPath>"
                + "<rect width=\"100\" height=\"100\" fill=\"#008000\" clip-path=\"url(#c)\"/>"
                + "<mask id=\"m\"><rect x=\"100\" width=\"50\" height=\"100\" fill=\"#fff\"/></mask>"
                + "<rect x=\"100\" width=\"100\" height=\"100\" fill=\"#0000ff\" mask=\"url(#m)\"/>"
                + "<pattern id=\"p\" width=\"20\" height=\"20\" patternUnits=\"userSpaceOnUse\">"
                + "<rect width=\"10\" height=\"20\" fill=\"#ff0000\"/></pattern>"
                + "<rect x=\"200\" width=\"100\" height=\"100\" fill=\"url(#p)\"/>"
                + "<g opacity=\"0.5\"><rect x=\"300\" width=\"60\" height=\"100\" fill=\"#000\"/>"
                + "<rect x=\"330\" width=\"60\" height=\"100\" fill=\"#000\"/></g></svg>");
        assertTrue(near(rgb(d, 50, 50), 0x008000), "inside the clip");
        assertTrue(near(rgb(d, 5, 5), 0xFFFFFF), "outside the clip");
        assertTrue(near(rgb(d, 125, 50), 0x0000FF), "white mask shows");
        assertTrue(near(rgb(d, 175, 50), 0xFFFFFF), "no mask hides");
        assertTrue(near(rgb(d, 205, 50), 0xFF0000), "pattern stripe");
        assertTrue(near(rgb(d, 215, 50), 0xFFFFFF), "pattern gap");
        assertTrue(near(rgb(d, 345, 50), rgb(d, 310, 50)), "group opacity applies to the group, not each shape");
        assertTrue(near(rgb(d, 345, 50), 0x808080), Integer.toHexString(rgb(d, 345, 50)));
    }

    @Test
    void markersUseAndSymbolsAreDrawn() throws IOException {
        Drawn d = draw("<svg xmlns=\"http://www.w3.org/2000/svg\" xmlns:xlink=\"http://www.w3.org/1999/xlink\""
                + " viewBox=\"0 0 200 100\" width=\"200\" height=\"100\">"
                + "<marker id=\"a\" viewBox=\"0 0 10 10\" refX=\"5\" refY=\"5\" markerWidth=\"10\" markerHeight=\"10\">"
                + "<rect width=\"10\" height=\"10\" fill=\"#ff0000\"/></marker>"
                + "<symbol id=\"s\" viewBox=\"0 0 10 10\"><rect width=\"10\" height=\"10\" fill=\"#0000ff\"/></symbol>"
                + "<line x1=\"10\" y1=\"50\" x2=\"90\" y2=\"50\" stroke=\"#000\" marker-end=\"url(#a)\"/>"
                + "<use xlink:href=\"#s\" x=\"120\" y=\"20\" width=\"60\" height=\"60\"/></svg>");
        assertTrue(near(rgb(d, 91, 53), 0xFF0000), "the marker sits on the end of the line");
        assertTrue(near(rgb(d, 150, 50), 0x0000FF), "the symbol is drawn through use");
    }

    @Test
    void colourOnlyFilterFunctionsRecolourVectorsWithoutPictures() throws IOException {
        Drawn d = draw("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"200\" height=\"100\">"
                + "<rect x=\"10\" y=\"10\" width=\"60\" height=\"60\" fill=\"#ff0000\" filter=\"invert(100%)\"/>"
                + "<rect x=\"110\" y=\"10\" width=\"60\" height=\"60\" fill=\"#0000ff\" filter=\"blur()\"/></svg>");
        assertEquals(0, d.pictures());
        assertTrue(near(rgb(d, 50, 50), 0x00FFFF), Integer.toHexString(rgb(d, 50, 50)));
        assertTrue(near(rgb(d, 140, 40), 0x0000FF), Integer.toHexString(rgb(d, 140, 40)));
    }

    @Test
    void onlyFilteredElementsBecomePictures() throws IOException {
        Drawn d = draw("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"200\" height=\"100\">"
                + "<filter id=\"f\"><feGaussianBlur stdDeviation=\"4\"/><feOffset dx=\"5\" dy=\"5\"/></filter>"
                + "<rect x=\"10\" y=\"10\" width=\"60\" height=\"60\" fill=\"#000\" filter=\"url(#f)\"/>"
                + "<rect x=\"120\" y=\"10\" width=\"60\" height=\"60\" fill=\"#000\"/></svg>");
        assertEquals(1, d.pictures());
        int edge = rgb(d, 73, 45);
        assertTrue((edge & 0xFF) > 20 && (edge & 0xFF) < 235, "the blur softens the edge: " + Integer.toHexString(edge));
        assertTrue(near(rgb(d, 150, 40), 0x000000));
    }

    @Test
    void anSvgPictureInADataUriIsDrawnAsVectors() throws IOException {
        String inner = "%3Csvg xmlns='http://www.w3.org/2000/svg' width='10' height='10'%3E%3Crect width='10'"
                + " height='10' fill='%23ff0000'/%3E%3C/svg%3E";
        Drawn d = draw("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"100\" height=\"100\">"
                + "<image href=\"data:image/svg+xml," + inner + "\" width=\"100\" height=\"100\"/></svg>");
        assertTrue(near(rgb(d, 50, 50), 0xFF0000));
        assertEquals(0, d.pictures());
    }

    @Test
    void svgzIsUnpacked() throws IOException {
        ByteArrayOutputStream gz = new ByteArrayOutputStream();
        try (GZIPOutputStream z = new GZIPOutputStream(gz)) {
            z.write("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"40\" height=\"40\"><rect width=\"40\" height=\"40\" fill=\"#ff0000\"/></svg>"
                    .getBytes(StandardCharsets.UTF_8));
        }
        Drawn d = draw(gz.toByteArray(), "in.svgz");
        assertTrue(near(rgb(d, 20, 20), 0xFF0000));
    }

    @Test
    void aSmallSvgzPictureInADataUriIsDrawn() throws IOException {
        byte[] inner = gzip("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"10\" height=\"10\"><rect width=\"10\""
                + " height=\"10\" fill=\"#ff0000\"/></svg>");
        Drawn d = draw(withPicture(inner));
        assertTrue(near(rgb(d, 50, 50), 0xFF0000));
        assertFalse(d.result().truncated(), d.result().warnings().toString());
    }

    @Test
    void svgzPicturesThatUnpackPastTheirAllowanceAreLeftOutAndReported() throws IOException {
        int count = (int) (SvgDraw.MAX_NESTED_UNPACKED / 2);
        byte[] inner = gzip("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"10\" height=\"10\"><rect width=\"10\""
                + " height=\"10\" fill=\"#ff0000\"/>" + "<g/>".repeat(count) + "</svg>");
        Drawn d = draw(withPicture(inner));
        assertTrue(near(rgb(d, 50, 50), 0xFFFFFF));
        assertTrue(d.result().truncated());
        assertTrue(d.result().warnings().stream().anyMatch(w -> w.contains("unpack to more than")),
                d.result().warnings().toString());
    }

    @Test
    @Timeout(value = 60, unit = TimeUnit.SECONDS)
    void aDrawingCutShortByItsLimitsIsReported() throws IOException {
        Drawn d = draw("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"10\" height=\"10\">"
                + "<rect width=\"1\" height=\"1\"/>".repeat(SvgDraw.MAX_ELEMENTS + 1) + "</svg>");
        assertTrue(d.result().truncated());
        assertTrue(d.result().warnings().stream().anyMatch(w -> w.contains("Only part of the SVG drawing")),
                d.result().warnings().toString());
    }

    @Test
    void shapesNestedPastTheDepthLimitAreReported() throws IOException {
        int depth = SvgDraw.MAX_DEPTH + 1;
        Drawn d = draw("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"10\" height=\"10\">" + "<g>".repeat(depth)
                + "<rect width=\"10\" height=\"10\"/>" + "</g>".repeat(depth) + "</svg>");
        assertTrue(d.result().truncated());
        assertTrue(d.result().warnings().stream().anyMatch(w -> w.contains("Only part of the SVG drawing")),
                d.result().warnings().toString());
    }

    @Test
    void aDrawingThatLinksOutsideItselfIsStillWhole() throws IOException {
        Drawn d = draw("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"10\" height=\"10\">"
                + "<image href=\"http://127.0.0.1:9/x.png\" width=\"10\" height=\"10\"/></svg>");
        assertFalse(d.result().truncated());
    }

    private static String withPicture(byte[] svgz) {
        return "<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"100\" height=\"100\"><image href=\"data:image/svg+xml;base64,"
                + Base64.getEncoder().encodeToString(svgz) + "\" width=\"100\" height=\"100\"/></svg>";
    }

    private static byte[] gzip(String text) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (GZIPOutputStream z = new GZIPOutputStream(out)) {
            z.write(text.getBytes(StandardCharsets.UTF_8));
        }
        return out.toByteArray();
    }

    @Test
    void nothingOutsideTheFileIsRead() throws IOException {
        Files.writeString(dir.resolve("secret.svg"),
                "<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"10\" height=\"10\"><rect width=\"10\" height=\"10\"/></svg>");
        Drawn d = draw("<svg xmlns=\"http://www.w3.org/2000/svg\" xmlns:xlink=\"http://www.w3.org/1999/xlink\""
                + " width=\"100\" height=\"100\"><image xlink:href=\"secret.svg\" width=\"100\" height=\"100\"/>"
                + "<image href=\"http://127.0.0.1:9/x.png\" width=\"100\" height=\"100\"/>"
                + "<use xlink:href=\"secret.svg#x\"/></svg>");
        assertTrue(near(rgb(d, 50, 50), 0xFFFFFF));
        assertTrue(d.result().warnings().stream().anyMatch(w -> w.contains("only data: URIs")), d.result().warnings()
                .toString());
    }

    @Test
    @Timeout(value = 60, unit = TimeUnit.SECONDS)
    void hostileDrawingsStayBounded() throws IOException {
        StringBuilder lol = new StringBuilder("<?xml version=\"1.0\"?><!DOCTYPE svg [<!ENTITY a \"");
        lol.append("x".repeat(60_000)).append("\">]><svg xmlns=\"http://www.w3.org/2000/svg\" width=\"10\" height=\"10\"><text>");
        lol.append("&a;".repeat(2_000)).append("</text></svg>");
        Drawn entities = draw(lol.toString());
        assertFalse(entities.text().contains("x"));
        draw("<svg xmlns=\"http://www.w3.org/2000/svg\" xmlns:xlink=\"http://www.w3.org/1999/xlink\" width=\"10\" height=\"10\">"
                + "<g id=\"a\"><use xlink:href=\"#b\"/><use xlink:href=\"#b\"/></g>"
                + "<g id=\"b\"><use xlink:href=\"#a\"/><use xlink:href=\"#a\"/></g></svg>");
        Drawn d = draw("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"400\" height=\"400\">"
                + "<filter id=\"f\"><feMorphology operator=\"dilate\" radius=\"100000\"/></filter>"
                + "<rect width=\"10\" height=\"10\" filter=\"url(#f)\"/></svg>");
        assertFalse(d.text().contains("x"));
    }

    @Test
    @Timeout(value = 60, unit = TimeUnit.SECONDS)
    void reviewedAttacksStayBounded() throws IOException {
        StringBuilder text = new StringBuilder("a".repeat(30_000));
        draw("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"10\" height=\"10\"><style>*:matches((a+)+$) {fill:red}"
                + " text:has(tspan) {fill:red}</style><text>" + text + "b</text></svg>");
        draw("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"10\" height=\"10\"><rect width=\"10\" height=\"10\""
                + " fill=\"" + "url(#x) ".repeat(100_000) + "\"/></svg>");
        StringBuilder chain = new StringBuilder("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"10\" height=\"10\">");
        for (int i = 0; i < 3_000; i++) {
            chain.append("<pattern id=\"p").append(i).append("\" width=\"5\" height=\"5\" patternUnits=\"userSpaceOnUse\">")
                    .append("<rect width=\"5\" height=\"5\" fill=\"url(#p").append(i + 1).append(")\"/></pattern>");
            chain.append("<marker id=\"m").append(i).append("\"><path d=\"M0 0L1 1\" stroke=\"#000\" marker-end=\"url(#m")
                    .append(i + 1).append(")\"/></marker>");
        }
        chain.append("<rect width=\"10\" height=\"10\" fill=\"url(#p0)\"/><path d=\"M0 0L5 5\" marker-end=\"url(#m0)\"/>");
        draw(chain.append("</svg>").toString());
        String inner = "%3Csvg xmlns='http://www.w3.org/2000/svg' width='4' height='4'%3E"
                + "%3Crect width='4' height='4'/%3E%3C/svg%3E";
        StringBuilder uses = new StringBuilder("<svg xmlns=\"http://www.w3.org/2000/svg\" xmlns:xlink=\"http://www.w3.org/1999/xlink\""
                + " width=\"10\" height=\"10\"><defs><image id=\"i\" width=\"4\" height=\"4\" href=\"data:image/svg+xml," + inner
                + "\"/></defs>");
        uses.append("<use xlink:href=\"#i\"/>".repeat(50_000));
        draw(uses.append("</svg>").toString());
    }

    private float[] shadingCoords(String svg) throws IOException {
        Path in = dir.resolve("coords.svg");
        Path out = dir.resolve("coords.pdf");
        Files.write(in, svg.getBytes(StandardCharsets.UTF_8));
        OfficeToPdf.convert(in, out, OfficeToPdf.Options.defaults());
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            PDResources res = doc.getPage(0).getResources();
            for (COSName name : res.getPatternNames()) {
                if (res.getPattern(name) instanceof PDShadingPattern sp) {
                    COSArray coords = (COSArray) sp.getShading().getCOSObject().getItem(COSName.COORDS);
                    float[] values = new float[coords.size()];
                    for (int i = 0; i < coords.size(); i++) {
                        values[i] = coords.getObject(i) instanceof org.apache.pdfbox.cos.COSNumber n
                                ? n.floatValue() : Float.NaN;
                    }
                    return values;
                }
            }
        }
        return new float[0];
    }

    @Test
    void aRadialGradientWithFocalRadiusEqualToItsEndingRadiusFillsTheInsideWithTheFirstStop()
            throws IOException {
        // Concentric fr == r is degenerate in PDF shading (every interpolated circle
        // coincides and renderers take the last stop); references fill the ending
        // circle with the first stop and pad the last stop outside it.
        Drawn d = draw("<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 200 200\">"
                + "<radialGradient id=\"g\" fr=\"0.5\"><stop offset=\"0\" stop-color=\"#000000\"/>"
                + "<stop offset=\"1\" stop-color=\"#ffffff\"/></radialGradient>"
                + "<rect x=\"20\" y=\"20\" width=\"160\" height=\"160\" fill=\"url(#g)\"/></svg>");
        assertEquals(0x000000, rgb(d, 100, 100));
        assertEquals(0x000000, rgb(d, 50, 100));
        assertEquals(0xFFFFFF, rgb(d, 30, 30));
    }

    @Test
    void aRadialGradientWithFocalRadiusBeyondItsEndingRadiusIsNotClamped() throws IOException {
        // fr > r inverts the cone: t falls from above 1 at the centre to 0 beyond the
        // focal circle, so the centre takes the last stop and the corners blend back.
        Drawn d = draw("<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 200 200\">"
                + "<radialGradient id=\"g\" fr=\"0.7\"><stop offset=\"0\" stop-color=\"#000000\"/>"
                + "<stop offset=\"1\" stop-color=\"#ffffff\"/></radialGradient>"
                + "<rect x=\"20\" y=\"20\" width=\"160\" height=\"160\" fill=\"url(#g)\"/></svg>");
        assertEquals(0xFFFFFF, rgb(d, 100, 100));
        int corner = (rgb(d, 30, 30) >> 16) & 0xFF;
        assertTrue(corner > 90 && corner < 120, "corner channel was " + corner);
    }

    @Test
    void aRadialGradientFocalPointOutsideTheEndingCircleKeepsItsCoordinates() throws IOException {
        // PDF shading solves the same cone equation with the focal point as given, and
        // picking the root for a focal point clamped onto the ending circle inverts
        // the gradient, so the shading must carry fx/fy unchanged.
        float[] c = shadingCoords("<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 200 200\">"
                + "<radialGradient id=\"g\" gradientUnits=\"userSpaceOnUse\" cx=\"20\" cy=\"20\" r=\"60\""
                + " fx=\"95\" fy=\"70\"><stop offset=\"0\" stop-color=\"#ffffff\"/>"
                + "<stop offset=\"1\" stop-color=\"#000000\"/></radialGradient>"
                + "<rect width=\"200\" height=\"200\" fill=\"url(#g)\"/></svg>");
        assertEquals(6, c.length);
        assertEquals(95f, c[0], 0.01f);
        assertEquals(70f, c[1], 0.01f);
        assertEquals(0f, c[2], 0.01f);
        assertEquals(20f, c[3], 0.01f);
        assertEquals(20f, c[4], 0.01f);
        assertEquals(60f, c[5], 0.01f);
    }
}

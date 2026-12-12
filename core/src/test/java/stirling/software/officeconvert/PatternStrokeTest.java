package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

import javax.imageio.ImageIO;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;

import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBoolean;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSFloat;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.common.function.PDFunctionType2;
import org.apache.pdfbox.pdmodel.graphics.color.PDDeviceRGB;
import org.apache.pdfbox.pdmodel.graphics.pattern.PDShadingPattern;
import org.apache.pdfbox.pdmodel.graphics.pattern.PDTilingPattern;
import org.apache.pdfbox.pdmodel.graphics.shading.PDShading;
import org.apache.pdfbox.pdmodel.graphics.shading.PDShadingType2;
import org.apache.pdfbox.pdmodel.graphics.shading.PDShadingType4;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

class PatternStrokeTest {

    private static final double PAGE = 200;

    @Test
    void patternsAsStrokeColoursResolveWithoutTheGreyFallback() throws Exception {
        Document d;
        String svg;
        try (PDDocument doc = trio()) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            PdfToSvg.writePage(doc, 0, out, PdfToSvg.Options.defaults());
            svg = out.toString(StandardCharsets.UTF_8);
            d = xml(out.toByteArray());
        }
        assertFalse(svg.contains("#808080"), "a pattern stroke fell back to grey:\n" + svg);

        // Axial shading pattern as stroke colour: a native gradient stroke.
        assertTrue(all(d, "linearGradient").size() >= 1, "axial gradient defined");
        assertTrue(strokes(d).stream().anyMatch(s -> s.startsWith("url(#") && gradientId(d, s)),
                "axial pattern stroke is a gradient: " + strokes(d));

        // Tiling pattern as stroke colour: a native pattern stroke.
        assertTrue(all(d, "pattern").size() >= 1, "tile defined");
        assertTrue(strokes(d).stream().anyMatch(s -> s.startsWith("url(#") && patternId(d, s)),
                "tiling pattern stroke is a pattern: " + strokes(d));

        // Mesh shading pattern as stroke colour: no vector paint can carry a
        // mesh, so the stroke outline is rasterised and clipped. The pixel
        // under pattern point (90,90) is mostly the blue corner vertex
        // (about RGB 51,0,204), never the grey fallback 128,128,128.
        List<Element> images = all(d, "image");
        assertEquals(1, images.size(), "one rasterised mesh stroke");
        Element image = images.get(0);
        Element group = (Element) image.getParentNode();
        assertTrue(group.getAttribute("clip-path").startsWith("url(#"), "mesh stroke clipped to the stroke outline");
        assertFalse(all(d, "clipPath").isEmpty(), "stroke outline clip defined");
        int rgb = pixel(image, 90, PAGE - 90);
        int r = (rgb >> 16) & 0xFF;
        int g = (rgb >> 8) & 0xFF;
        int b = rgb & 0xFF;
        assertTrue(b > 150 && r < 110 && g < 70,
                "mesh stroke pixel is blue-dominant, not grey: " + Integer.toHexString(rgb));
        assertTrue(Math.abs(r - 128) + Math.abs(g - 128) + Math.abs(b - 128) > 80,
                "mesh stroke pixel differs from #808080: " + Integer.toHexString(rgb));
    }

    @Test
    void aMeshPatternStrokeOverAFilledPathStaysOnTopOfTheFill() throws Exception {
        Document d;
        String svg;
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(new PDRectangle((float) PAGE, (float) PAGE));
            doc.addPage(page);
            PDResources resources = new PDResources();
            resources.put(COSName.getPDFName("PMesh"), meshPattern(doc));
            page.setResources(resources);
            PDStream content = new PDStream(doc);
            try (OutputStream out = content.createOutputStream()) {
                out.write(("/Pattern CS /PMesh SCN 0 1 0 rg 10 w 20 20 80 80 re B\n")
                        .getBytes(StandardCharsets.US_ASCII));
            }
            page.setContents(content);
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            PdfToSvg.writePage(doc, 0, buf, PdfToSvg.Options.defaults());
            svg = buf.toString(StandardCharsets.UTF_8);
            d = xml(buf.toByteArray());
        }
        assertFalse(svg.contains("#808080"), "a pattern stroke fell back to grey:\n" + svg);
        assertTrue(all(d, "path").stream().anyMatch(p -> "#00ff00".equals(p.getAttribute("fill"))),
                "the solid fill is still a vector path");
        List<Element> images = all(d, "image");
        assertEquals(1, images.size(), "one rasterised mesh stroke");
        // Top edge of the rectangle in pattern space is (60,100): the
        // interpolation between the red (0,100) and blue (100,100) corners.
        int rgb = pixel(images.get(0), 60, PAGE - 100);
        int r = (rgb >> 16) & 0xFF;
        int g = (rgb >> 8) & 0xFF;
        int b = rgb & 0xFF;
        assertTrue(r > 100 && b > 50 && g < 70,
                "mesh stroke pixel on the top edge is red/blue, not grey or the green fill: "
                        + Integer.toHexString(rgb));
        assertTrue(svg.indexOf("#00ff00") < svg.indexOf("<image"), "fill painted before the stroke");
    }

    private static PDDocument trio() throws Exception {
        PDDocument doc = new PDDocument();
        PDPage page = new PDPage(new PDRectangle((float) PAGE, (float) PAGE));
        doc.addPage(page);
        PDResources resources = new PDResources();
        resources.put(COSName.getPDFName("PAx"), axialPattern());
        resources.put(COSName.getPDFName("PTile"), tilePattern());
        resources.put(COSName.getPDFName("PMesh"), meshPattern(doc));
        page.setResources(resources);
        PDStream content = new PDStream(doc);
        try (OutputStream out = content.createOutputStream()) {
            out.write(("/Pattern CS /PAx SCN 20 w 10 170 m 190 170 l S\n"
                    + "/Pattern CS /PTile SCN 20 w 10 130 m 190 130 l S\n"
                    + "/Pattern CS /PMesh SCN 20 w 10 90 m 100 90 l S\n").getBytes(StandardCharsets.US_ASCII));
        }
        page.setContents(content);
        return doc;
    }

    private static PDShadingPattern axialPattern() {
        COSDictionary fn = new COSDictionary();
        fn.setInt(COSName.FUNCTION_TYPE, 2);
        fn.setItem(COSName.DOMAIN, array(0, 1));
        fn.setItem(COSName.C0, array(1, 0, 0));
        fn.setItem(COSName.C1, array(0, 0, 1));
        fn.setInt(COSName.N, 1);
        PDShadingType2 shading = new PDShadingType2(new COSDictionary());
        shading.setShadingType(PDShading.SHADING_TYPE2);
        shading.setColorSpace(PDDeviceRGB.INSTANCE);
        shading.setCoords(array(0, 0, 100, 0));
        shading.setFunction(new PDFunctionType2(fn));
        COSArray extend = new COSArray();
        extend.add(COSBoolean.TRUE);
        extend.add(COSBoolean.TRUE);
        shading.setExtend(extend);
        PDShadingPattern pattern = new PDShadingPattern();
        pattern.setShading(shading);
        return pattern;
    }

    private static PDTilingPattern tilePattern() throws Exception {
        PDTilingPattern pattern = new PDTilingPattern();
        pattern.setBBox(new PDRectangle(0, 0, 20, 20));
        pattern.setXStep(20);
        pattern.setYStep(20);
        pattern.setPaintType(PDTilingPattern.PAINT_COLORED);
        pattern.setTilingType(PDTilingPattern.TILING_CONSTANT_SPACING);
        pattern.setResources(new PDResources());
        try (OutputStream out = pattern.getContentStream().createOutputStream()) {
            out.write("1 0 0 rg 0 0 10 20 re f".getBytes(StandardCharsets.US_ASCII));
        }
        return pattern;
    }

    /**
     * Mesh over pattern square (0,0)-(100,100): one red triangle and one
     * triangle between red, red and the blue (100,100) corner. Bytes are
     * flag, x, y, r, g, b per vertex with 8 bits each; {@code /Decode} maps
     * coordinate bytes 0..255 onto 0..100.
     */
    private static PDShadingPattern meshPattern(PDDocument doc) throws Exception {
        int[][] verts = {
            {0, 0, 0, 255, 0, 0},
            {0, 255, 0, 255, 0, 0},
            {0, 0, 255, 255, 0, 0},
            {0, 255, 0, 255, 0, 0},
            {0, 255, 255, 0, 0, 255},
            {0, 0, 255, 255, 0, 0},
        };
        byte[] data = new byte[verts.length * verts[0].length];
        for (int i = 0; i < verts.length; i++) {
            for (int j = 0; j < verts[i].length; j++) {
                data[i * verts[i].length + j] = (byte) verts[i][j];
            }
        }
        COSStream stream = doc.getDocument().createCOSStream();
        PDShadingType4 shading = new PDShadingType4(stream);
        shading.setShadingType(PDShading.SHADING_TYPE4);
        shading.setColorSpace(PDDeviceRGB.INSTANCE);
        shading.setBitsPerCoordinate(8);
        shading.setBitsPerComponent(8);
        shading.setBitsPerFlag(8);
        shading.setDecodeValues(array(0, 100, 0, 100, 0, 1, 0, 1, 0, 1));
        try (OutputStream out = stream.createOutputStream()) {
            out.write(data);
        }
        PDShadingPattern pattern = new PDShadingPattern();
        pattern.setShading(shading);
        return pattern;
    }

    private static COSArray array(float... values) {
        COSArray a = new COSArray();
        for (float v : values) {
            a.add(new COSFloat(v));
        }
        return a;
    }

    private static int pixel(Element image, double svgX, double svgY) throws Exception {
        String href = image.getAttributeNS("http://www.w3.org/1999/xlink", "href");
        if (href.isEmpty()) {
            href = image.getAttribute("href");
        }
        assertTrue(href.startsWith("data:image/"), "raster image is inline: " + href.substring(0, Math.min(40, href.length())));
        BufferedImage img = ImageIO.read(new ByteArrayInputStream(
                Base64.getDecoder().decode(href.substring(href.indexOf(",") + 1))));
        assertNotNull(img, "embedded raster decodes");
        double x = Double.parseDouble(image.getAttribute("x"));
        double y = Double.parseDouble(image.getAttribute("y"));
        double w = Double.parseDouble(image.getAttribute("width"));
        double h = Double.parseDouble(image.getAttribute("height"));
        int px = Math.round((float) ((svgX - x) / w * img.getWidth()));
        int py = Math.round((float) ((svgY - y) / h * img.getHeight()));
        px = Math.max(0, Math.min(img.getWidth() - 1, px));
        py = Math.max(0, Math.min(img.getHeight() - 1, py));
        return img.getRGB(px, py) & 0xFFFFFF;
    }

    private static List<String> strokes(Document d) {
        List<String> out = new ArrayList<>();
        for (Element p : all(d, "path")) {
            String s = p.getAttribute("stroke");
            if (!s.isEmpty()) {
                out.add(s);
            }
        }
        return out;
    }

    private static boolean gradientId(Document d, String stroke) {
        String id = stroke.substring(4, stroke.length() - 1).substring(1);
        return all(d, "linearGradient").stream().anyMatch(e -> id.equals(e.getAttribute("id")));
    }

    private static boolean patternId(Document d, String stroke) {
        String id = stroke.substring(4, stroke.length() - 1).substring(1);
        return all(d, "pattern").stream().anyMatch(e -> id.equals(e.getAttribute("id")));
    }

    private static Document xml(byte[] svg) throws Exception {
        DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
        f.setNamespaceAware(true);
        f.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        return f.newDocumentBuilder().parse(new ByteArrayInputStream(svg));
    }

    private static List<Element> all(Document d, String tag) {
        NodeList list = d.getElementsByTagNameNS("http://www.w3.org/2000/svg", tag);
        List<Element> out = new ArrayList<>();
        for (int i = 0; i < list.getLength(); i++) {
            out.add((Element) list.item(i));
        }
        return out;
    }
}

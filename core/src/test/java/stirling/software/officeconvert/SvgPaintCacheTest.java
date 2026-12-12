package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.geom.AffineTransform;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBoolean;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSFloat;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.common.function.PDFunctionType2;
import org.apache.pdfbox.pdmodel.graphics.color.PDDeviceRGB;
import org.apache.pdfbox.pdmodel.graphics.color.PDPattern;
import org.apache.pdfbox.pdmodel.graphics.pattern.PDShadingPattern;
import org.apache.pdfbox.pdmodel.graphics.pattern.PDTilingPattern;
import org.apache.pdfbox.pdmodel.graphics.shading.PDShading;
import org.apache.pdfbox.pdmodel.graphics.shading.PDShadingType2;
import org.apache.pdfbox.pdmodel.graphics.shading.PDShadingType3;
import org.apache.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState;
import org.junit.jupiter.api.Test;

/**
 * Shared pattern and shading fills must reuse one constructed paint, and paints
 * whose construction reads graphics state (pattern matrix, alpha, uncoloured
 * tile colour) must never reuse a paint built under different state.
 */
class SvgPaintCacheTest {

    private static COSArray floats(float... values) {
        COSArray a = new COSArray();
        for (float v : values) {
            a.add(new COSFloat(v));
        }
        return a;
    }

    private static PDFunctionType2 function(float[] c0, float[] c1) {
        COSDictionary f = new COSDictionary();
        f.setInt(COSName.FUNCTION_TYPE, 2);
        f.setItem(COSName.DOMAIN, floats(0, 1));
        COSArray a0 = new COSArray();
        COSArray a1 = new COSArray();
        for (int i = 0; i < c0.length; i++) {
            a0.add(new COSFloat(c0[i]));
            a1.add(new COSFloat(c1[i]));
        }
        f.setItem(COSName.C0, a0);
        f.setItem(COSName.C1, a1);
        f.setInt(COSName.N, 1);
        return new PDFunctionType2(f);
    }

    private static COSArray extend() {
        COSArray e = new COSArray();
        e.add(COSBoolean.TRUE);
        e.add(COSBoolean.TRUE);
        return e;
    }

    private static PDShading axial(float... coords) {
        PDShadingType2 s = new PDShadingType2(new COSDictionary());
        s.setShadingType(PDShading.SHADING_TYPE2);
        s.setColorSpace(PDDeviceRGB.INSTANCE);
        s.setCoords(floats(coords));
        s.setFunction(function(new float[] {1, 0, 0}, new float[] {0, 0, 1}));
        s.setExtend(extend());
        return s;
    }

    private static PDShading radial() {
        PDShadingType3 s = new PDShadingType3(new COSDictionary());
        s.setShadingType(PDShading.SHADING_TYPE3);
        s.setColorSpace(PDDeviceRGB.INSTANCE);
        s.setCoords(floats(150, 150, 10, 150, 150, 120));
        s.setFunction(function(new float[] {1, 0, 0}, new float[] {0, 1, 0}));
        s.setExtend(extend());
        return s;
    }

    private static PDTilingPattern tile(String content, int paintType) throws IOException {
        PDTilingPattern t = new PDTilingPattern();
        t.setBBox(new PDRectangle(10, 10));
        t.setXStep(10);
        t.setYStep(10);
        t.setPaintType(paintType);
        t.setTilingType(PDTilingPattern.TILING_CONSTANT_SPACING);
        t.setResources(new PDResources());
        try (OutputStream o = t.getContentStream().createOutputStream()) {
            o.write(content.getBytes(StandardCharsets.US_ASCII));
        }
        return t;
    }

    private static PDShadingPattern shadingPattern(PDShading shading) {
        PDShadingPattern p = new PDShadingPattern();
        p.setShading(shading);
        return p;
    }

    private static PDDocument doc(String content, PDResources resources) throws IOException {
        PDDocument doc = new PDDocument();
        PDPage page = new PDPage(new PDRectangle(300, 300));
        page.setResources(resources);
        PDStream stream = new PDStream(doc);
        try (OutputStream o = stream.createOutputStream()) {
            o.write(content.getBytes(StandardCharsets.US_ASCII));
        }
        page.setContents(stream);
        doc.addPage(page);
        return doc;
    }

    private static String svg(PDDocument doc) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        PdfToSvg.writePage(doc, 0, out, PdfToSvg.Options.defaults());
        return out.toString(StandardCharsets.UTF_8);
    }

    private static int count(String text, String what) {
        int n = 0;
        int i = 0;
        while ((i = text.indexOf(what, i)) >= 0) {
            n++;
            i += what.length();
        }
        return n;
    }

    private static List<String> groups(String text, String regex) {
        List<String> out = new ArrayList<>();
        Matcher m = Pattern.compile(regex).matcher(text);
        while (m.find()) {
            out.add(m.group(1));
        }
        return out;
    }

    @Test
    void manyFillsShareOneTilingPatternDefinition() throws IOException {
        PDResources resources = new PDResources();
        resources.put(COSName.getPDFName("Pt"),
                tile("1 0 0 rg 0 0 5 5 re f 0 0 1 rg 5 5 5 5 re f", PDTilingPattern.PAINT_COLORED));
        StringBuilder content = new StringBuilder("/Pattern cs /Pt scn ");
        for (int i = 0; i < 60; i++) {
            content.append(i % 10 * 28 + 5).append(' ').append(i / 10 * 40 + 5).append(" 20 20 re f ");
        }
        String svg;
        try (PDDocument doc = doc(content.toString(), resources)) {
            svg = svg(doc);
        }
        assertEquals(1, count(svg, "<pattern"), svg);
        List<String> fills = groups(svg, "fill=\"url\\(#(p\\d+)\\)\"");
        assertEquals(60, fills.size(), svg);
        assertEquals(Set.of(fills.get(0)), new HashSet<>(fills), "every fill reuses the one tile");
        assertTrue(svg.contains("#ff0000"), svg);
    }

    @Test
    void stackedFillsShareOneAxialGradient() throws IOException {
        PDResources resources = new PDResources();
        resources.put(COSName.getPDFName("Pa"), shadingPattern(axial(0, 0, 300, 0)));
        StringBuilder content = new StringBuilder("/Pattern cs /Pa scn ");
        for (int i = 0; i < 10; i++) {
            content.append("10 ").append(10 + i * 28).append(" 180 20 re f ");
        }
        String svg;
        try (PDDocument doc = doc(content.toString(), resources)) {
            svg = svg(doc);
        }
        assertEquals(1, count(svg, "<linearGradient"), svg);
        List<String> fills = groups(svg, "fill=\"url\\(#(g\\d+)\\)\"");
        assertEquals(10, fills.size(), svg);
        assertEquals(Set.of(fills.get(0)), new HashSet<>(fills), "every fill reuses the one gradient");
    }

    @Test
    void repeatedShadingFillSharesOneGradient() throws IOException {
        PDResources resources = new PDResources();
        resources.put(COSName.getPDFName("Sh1"), axial(0, 0, 300, 0));
        String svg;
        try (PDDocument doc = doc("/Sh1 sh ".repeat(20), resources)) {
            svg = svg(doc);
        }
        assertEquals(1, count(svg, "<linearGradient"), svg);
        List<String> fills = groups(svg, "fill=\"url\\(#(g\\d+)\\)\"");
        assertEquals(20, fills.size(), svg);
        assertEquals(Set.of(fills.get(0)), new HashSet<>(fills), "every shading fill reuses the one gradient");
    }

    @Test
    void theSameShadingUnderADifferentPatternMatrixGetsItsOwnGradient() throws IOException {
        PDShading shading = axial(0, 0, 300, 0);
        PDShadingPattern translated = shadingPattern(shading);
        translated.setMatrix(new AffineTransform(1, 0, 0, 1, 80, 0));
        PDResources resources = new PDResources();
        resources.put(COSName.getPDFName("Pa"), shadingPattern(shading));
        resources.put(COSName.getPDFName("Pb"), translated);
        String content = "/Pattern cs /Pa scn 10 10 100 40 re f /Pattern cs /Pb scn 10 10 100 40 re f";
        String svg;
        try (PDDocument doc = doc(content, resources)) {
            svg = svg(doc);
        }
        assertEquals(2, count(svg, "<linearGradient"), svg);
        List<String> fills = groups(svg, "fill=\"url\\(#(g\\d+)\\)\"");
        assertEquals(2, fills.size(), svg);
        assertEquals(2, new HashSet<>(fills).size(),
                "the translated pattern must not reuse the first gradient: " + svg);
        Set<String> transforms = new HashSet<>(groups(svg, "gradientTransform=\"([^\"]+)\""));
        assertEquals(2, transforms.size(), svg);
        assertTrue(transforms.contains("matrix(1 0 0 -1 0 300)"), svg);
        assertTrue(transforms.contains("matrix(1 0 0 -1 80 300)"), svg);
    }

    @Test
    void aPatternFillUsesTheAlphaInEffectForThatFill() throws IOException {
        PDExtendedGraphicsState half = new PDExtendedGraphicsState();
        half.setNonStrokingAlphaConstant(0.5f);
        PDResources resources = new PDResources();
        resources.put(COSName.getPDFName("Pa"), shadingPattern(axial(0, 0, 300, 0)));
        resources.put(COSName.getPDFName("GS1"), half);
        String content = "/Pattern cs /Pa scn 10 10 50 50 re f q /GS1 gs 10 10 50 50 re f Q";
        String svg;
        try (PDDocument doc = doc(content, resources)) {
            svg = svg(doc);
        }
        List<String> paths = groups(svg, "(<path [^>]*>)");
        assertEquals(2, paths.size(), svg);
        assertEquals(groups(paths.get(0), "fill=\"url\\(#(g\\d+)\\)\""),
                groups(paths.get(1), "fill=\"url\\(#(g\\d+)\\)\""), "same shape, same reused gradient: " + svg);
        assertFalse(paths.get(0).contains("fill-opacity"), paths.get(0));
        assertTrue(paths.get(1).contains("fill-opacity=\"0.5\""), paths.get(1));
    }

    @Test
    void anUncolouredTileIsRenderedWithEachFillsColour() throws IOException {
        PDResources resources = new PDResources();
        resources.put(COSName.getPDFName("Pt"), tile("0 0 10 10 re f", PDTilingPattern.PAINT_UNCOLORED));
        resources.put(COSName.getPDFName("CS1"), new PDPattern(null, PDDeviceRGB.INSTANCE));
        String content = "/CS1 cs 1 0 0 /Pt scn 10 10 60 40 re f 0 0 1 /Pt scn 100 10 60 40 re f";
        String svg;
        try (PDDocument doc = doc(content, resources)) {
            svg = svg(doc);
        }
        assertEquals(2, count(svg, "<pattern"), svg);
        assertTrue(svg.contains("#ff0000"), svg);
        assertTrue(svg.contains("#0000ff"), svg);
        List<String> fills = groups(svg, "fill=\"url\\(#(p\\d+)\\)\"");
        assertEquals(2, fills.size(), svg);
        assertEquals(2, new HashSet<>(fills).size(), "red and blue fills must not share a tile: " + svg);
    }

    @Test
    void aMissingOrShadinglessPatternPaintsGreyAndValidPatternsStillPaint() throws IOException {
        PDResources resources = new PDResources();
        resources.put(COSName.getPDFName("Pa"), shadingPattern(axial(0, 0, 300, 0)));
        resources.put(COSName.getPDFName("Pb"), new PDShadingPattern());
        String content = "/Pattern cs /Missing scn 10 10 40 20 re f 10 40 40 20 re f 10 70 40 20 re f"
                + " /Pattern cs /Pb scn 100 10 40 20 re f /Pattern cs /Pa scn 100 60 40 20 re f";
        String svg;
        try (PDDocument doc = doc(content, resources)) {
            svg = svg(doc);
        }
        assertEquals(4, count(svg, "fill=\"#808080\""), svg);
        assertEquals(1, count(svg, "<linearGradient"), svg);
        assertFalse(groups(svg, "fill=\"url\\(#(g\\d+)\\)\"").isEmpty(), svg);
    }

    @Test
    void repeatedRasterShadingFillsCarryTheSameImage() throws IOException {
        PDResources resources = new PDResources();
        resources.put(COSName.getPDFName("Pd"), shadingPattern(axial(0, 0, 0, 0)));
        String content = "/Pattern cs /Pd scn " + "10 10 50 50 re f ".repeat(12);
        String svg;
        try (PDDocument doc = doc(content, resources)) {
            svg = svg(doc);
        }
        assertEquals(0, count(svg, "Gradient"), svg);
        assertEquals(12, count(svg, "<image"), svg);
        List<String> hrefs = groups(svg, "xlink:href=\"(data:[^\"]+)\"");
        assertEquals(12, hrefs.size(), svg);
        assertEquals(Set.of(hrefs.get(0)), new HashSet<>(hrefs), "the same shape rasterises to the same image");
        assertEquals(1, count(svg, "<clipPath"), svg);
    }

    @Test
    void theRecordedSynthFixtureConvertsByteForByte() throws IOException {
        byte[] pdf;
        byte[] expected;
        try (InputStream in = getClass().getResourceAsStream("/synth/svg-paint-cache/input.pdf")) {
            pdf = Objects.requireNonNull(in, "synth/svg-paint-cache/input.pdf").readAllBytes();
        }
        try (InputStream in = getClass().getResourceAsStream("/synth/svg-paint-cache/output.svg")) {
            expected = Objects.requireNonNull(in, "synth/svg-paint-cache/output.svg").readAllBytes();
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (PDDocument doc = org.apache.pdfbox.Loader.loadPDF(pdf)) {
            PdfToSvg.writePage(doc, 0, out, PdfToSvg.Options.defaults());
        }
        assertArrayEquals(expected, out.toByteArray());
    }

    @Test
    void aRadialShadingPatternReusesItsGradientAcrossFills() throws IOException {
        PDResources resources = new PDResources();
        resources.put(COSName.getPDFName("Pr"), shadingPattern(radial()));
        String content = "/Pattern cs /Pr scn 10 10 80 80 re f 120 10 80 80 re f 10 120 80 80 re f";
        String svg;
        try (PDDocument doc = doc(content, resources)) {
            svg = svg(doc);
        }
        assertEquals(1, count(svg, "<radialGradient"), svg);
        assertEquals(3, groups(svg, "fill=\"url\\(#(g\\d+)\\)\"").size(), svg);
    }
}

package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBoolean;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSFloat;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.common.function.PDFunctionType2;
import org.apache.pdfbox.pdmodel.graphics.color.PDColor;
import org.apache.pdfbox.pdmodel.graphics.color.PDDeviceRGB;
import org.apache.pdfbox.pdmodel.graphics.color.PDPattern;
import org.apache.pdfbox.pdmodel.graphics.pattern.PDShadingPattern;
import org.apache.pdfbox.pdmodel.graphics.pattern.PDTilingPattern;
import org.apache.pdfbox.pdmodel.graphics.shading.PDShading;
import org.apache.pdfbox.pdmodel.graphics.shading.PDShadingType2;
import org.apache.pdfbox.pdmodel.graphics.shading.PDShadingType3;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PageDrawer;
import org.apache.pdfbox.rendering.PageDrawerParameters;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import stirling.software.officeconvert.extract.GuardedRenderer;

/**
 * Malformed pattern/shading resources paint nothing and never fail the page:
 * MuPDF leaves the fill unpainted for a missing /BBox, an unknown /PatternType
 * or /ShadingType, and defaults a zero tiling step to the /BBox size.
 */
class PatternResourceRepairTest {

    private static final class Watched extends GuardedRenderer {

        private Drawer drawer;

        Watched(PDDocument doc) throws IOException {
            super(doc, "fd64");
        }

        @Override
        protected PageDrawer createPageDrawer(PageDrawerParameters parameters) throws IOException {
            drawer = new Drawer(parameters, "fd64");
            return drawer;
        }
    }

    @Test
    @Timeout(value = 60, unit = TimeUnit.SECONDS)
    void aZeroStepTileDefaultsToTheBBoxSize() throws IOException {
        String svg = svg(() -> tilingPage(true, true, 0));
        assertTrue(svg.contains("<pattern"), svg);
        assertTrue(svg.contains("width=\"20\""), svg);
        assertFalse(svg.contains("#808080"), svg);
        try (PDDocument doc = tilingPage(true, true, 0)) {
            BufferedImage image = new GuardedRenderer(doc, "fd64").draw(0, 1f, ImageType.RGB);
            assertTrue((image.getRGB(100, 99) & 0xFFFFFF) == 0xFF0000);
        }
    }

    @Test
    @Timeout(value = 60, unit = TimeUnit.SECONDS)
    void aTilingPatternWithoutABBoxLeavesTheFillUnpainted() throws IOException {
        String svg = svg(() -> tilingPage(false, true, 20));
        assertFalse(svg.contains("#808080"), svg);
        assertFalse(svg.contains("<pattern"), svg);
        try (PDDocument doc = tilingPage(false, true, 20)) {
            Watched renderer = new Watched(doc);
            BufferedImage image = assertDoesNotThrow(() -> renderer.draw(0, 1f, ImageType.RGB));
            assertTrue((image.getRGB(100, 99) & 0xFFFFFF) == 0xFFFFFF);
            assertTrue(renderer.drawer.leftOut());
        }
    }

    @Test
    @Timeout(value = 60, unit = TimeUnit.SECONDS)
    void anUnknownPatternTypeLeavesTheFillUnpainted() throws IOException {
        String svg = svg(() -> tilingPage(true, false, 20));
        assertFalse(svg.contains("#808080"), svg);
        try (PDDocument doc = tilingPage(true, false, 20)) {
            Watched renderer = new Watched(doc);
            BufferedImage image = assertDoesNotThrow(() -> renderer.draw(0, 1f, ImageType.RGB));
            assertTrue((image.getRGB(100, 99) & 0xFFFFFF) == 0xFFFFFF);
            assertTrue(renderer.drawer.leftOut());
        }
    }

    @Test
    void aShadingPatternWithoutAShadingLeavesTheFillUnpainted() throws IOException {
        String svg = svg(PatternResourceRepairTest::shadingPatternPage);
        assertFalse(svg.contains("#808080"), svg);
    }

    @Test
    @Timeout(value = 60, unit = TimeUnit.SECONDS)
    void aShadingOfUnknownTypeDoesNotFailThePage() throws IOException {
        assertDoesNotThrow(() -> svg(PatternResourceRepairTest::unknownShadingPage));
        try (PDDocument doc = unknownShadingPage()) {
            assertDoesNotThrow(() -> new GuardedRenderer(doc, "fd64").draw(0, 1f, ImageType.RGB));
        }
    }

    @Test
    void aOneElementShadingDomainPadsToTheFirstColour() throws IOException {
        String svg = svg(() -> shadingFillPage(axial(new float[] {0}, new float[] {0, 0, 200, 0})));
        assertTrue(svg.contains("#ff0000"), svg);
        assertFalse(svg.contains("#0000ff"), svg);
    }

    @Test
    void aRadialWithEqualRadiiIsNotDrawnAsAGradient() throws IOException {
        String svg = svg(() -> shadingFillPage(radialEqual()));
        assertFalse(svg.contains("<radialGradient"), svg);
    }

    @Test
    @Timeout(value = 60, unit = TimeUnit.SECONDS)
    void theSynthesisedStepZeroTileSvgUsesTheBBoxStep() throws IOException {
        try (InputStream in = getClass().getResourceAsStream("/synth/tiling-step0/input.pdf");
                PDDocument doc = Loader.loadPDF(in.readAllBytes())) {
            String svg = writeSvg(doc);
            assertTrue(svg.contains("<pattern"), svg);
            assertTrue(svg.contains("width=\"20\""), svg);
            assertFalse(svg.contains("#808080"), svg);
        }
    }

    @Test
    @Timeout(value = 60, unit = TimeUnit.SECONDS)
    void theSynthesisedMissingBBoxPageDrawsBlank() throws IOException {
        try (InputStream in = getClass().getResourceAsStream("/synth/pattern-missing-bbox/input.pdf");
                PDDocument doc = Loader.loadPDF(in.readAllBytes())) {
            Watched renderer = new Watched(doc);
            BufferedImage image = assertDoesNotThrow(() -> renderer.draw(0, 1f, ImageType.RGB));
            assertTrue((image.getRGB(100, 99) & 0xFFFFFF) == 0xFFFFFF);
            assertTrue(renderer.drawer.leftOut());
        }
    }

    private interface DocSupplier {
        PDDocument get() throws IOException;
    }

    private static String svg(DocSupplier supplier) throws IOException {
        try (PDDocument doc = supplier.get()) {
            return writeSvg(doc);
        }
    }

    private static String writeSvg(PDDocument doc) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        PdfToSvg.writePage(doc, 0, out, PdfToSvg.Options.defaults());
        return out.toString(StandardCharsets.UTF_8);
    }

    /** Red 20x20 cell; bbox/step/pattern-type entries omitted per the flags. */
    private static PDDocument tilingPage(boolean bbox, boolean knownType, float step) throws IOException {
        PDDocument doc = new PDDocument();
        PDPage page = new PDPage(new PDRectangle(0, 0, 200, 200));
        page.setResources(new PDResources());
        doc.addPage(page);
        PDTilingPattern tile = new PDTilingPattern();
        tile.setPaintType(PDTilingPattern.PAINT_COLORED);
        tile.setTilingType(PDTilingPattern.TILING_CONSTANT_SPACING);
        if (bbox) {
            tile.setBBox(new PDRectangle(0, 0, 20, 20));
        }
        tile.setXStep(step);
        tile.setYStep(step);
        if (!knownType) {
            tile.getCOSObject().removeItem(COSName.PATTERN_TYPE);
        }
        try (var out = tile.getContentStream().createOutputStream()) {
            out.write("1 0 0 rg 0 0 20 20 re f".getBytes(StandardCharsets.US_ASCII));
        }
        COSName name = page.getResources().add(tile);
        try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
            cs.setNonStrokingColor(new PDColor(name, new PDPattern(page.getResources(), PDDeviceRGB.INSTANCE)));
            cs.addRect(0, 0, 200, 200);
            cs.fill();
        }
        return doc;
    }

    private static PDDocument shadingPatternPage() throws IOException {
        PDDocument doc = new PDDocument();
        PDPage page = new PDPage(new PDRectangle(0, 0, 200, 200));
        page.setResources(new PDResources());
        doc.addPage(page);
        PDShadingPattern pattern = new PDShadingPattern();
        COSName name = page.getResources().add(pattern);
        try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
            cs.setNonStrokingColor(new PDColor(name, new PDPattern(page.getResources(), PDDeviceRGB.INSTANCE)));
            cs.addRect(0, 0, 200, 200);
            cs.fill();
        }
        return doc;
    }

    private static PDDocument unknownShadingPage() throws IOException {
        PDDocument doc = new PDDocument();
        PDPage page = new PDPage(new PDRectangle(0, 0, 200, 200));
        page.setResources(new PDResources());
        doc.addPage(page);
        PDShadingType2 shading = new PDShadingType2(new COSDictionary());
        shading.setColorSpace(PDDeviceRGB.INSTANCE);
        try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
            cs.shadingFill(shading);
        }
        return doc;
    }

    private static PDDocument shadingFillPage(PDShading shading) throws IOException {
        PDDocument doc = new PDDocument();
        PDPage page = new PDPage(new PDRectangle(0, 0, 200, 200));
        page.setResources(new PDResources());
        doc.addPage(page);
        PDShadingPattern pattern = new PDShadingPattern();
        pattern.setShading(shading);
        COSName name = page.getResources().add(pattern);
        try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
            cs.setNonStrokingColor(new PDColor(name, new PDPattern(page.getResources(), PDDeviceRGB.INSTANCE)));
            cs.addRect(0, 0, 200, 200);
            cs.fill();
        }
        return doc;
    }

    private static PDShadingType2 axial(float[] domain, float[] coords) {
        PDShadingType2 shading = new PDShadingType2(new COSDictionary());
        shading.setShadingType(PDShading.SHADING_TYPE2);
        shading.setColorSpace(PDDeviceRGB.INSTANCE);
        shading.setCoords(array(coords));
        shading.setDomain(array(domain));
        shading.setFunction(function());
        COSArray extend = new COSArray();
        extend.add(COSBoolean.TRUE);
        extend.add(COSBoolean.TRUE);
        shading.getCOSObject().setItem(COSName.EXTEND, extend);
        return shading;
    }

    private static PDShadingType3 radialEqual() {
        PDShadingType3 shading = new PDShadingType3(new COSDictionary());
        shading.setShadingType(PDShading.SHADING_TYPE3);
        shading.setColorSpace(PDDeviceRGB.INSTANCE);
        shading.setCoords(array(100, 100, 50, 100, 100, 50));
        shading.setDomain(array(0, 1));
        shading.setFunction(function());
        COSArray extend = new COSArray();
        extend.add(COSBoolean.TRUE);
        extend.add(COSBoolean.TRUE);
        shading.getCOSObject().setItem(COSName.EXTEND, extend);
        return shading;
    }

    private static PDFunctionType2 function() {
        COSDictionary fn = new COSDictionary();
        fn.setInt(COSName.FUNCTION_TYPE, 2);
        fn.setItem(COSName.DOMAIN, array(0, 1));
        fn.setItem(COSName.C0, array(1, 0, 0));
        fn.setItem(COSName.C1, array(0, 0, 1));
        fn.setInt(COSName.N, 1);
        return new PDFunctionType2(fn);
    }

    private static COSArray array(float... values) {
        COSArray a = new COSArray();
        for (float v : values) {
            a.add(new COSFloat(v));
        }
        return a;
    }
}

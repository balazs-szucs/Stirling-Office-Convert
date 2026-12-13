package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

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
import org.apache.pdfbox.pdmodel.graphics.form.PDFormXObject;
import org.apache.pdfbox.pdmodel.graphics.form.PDTransparencyGroup;
import org.apache.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PageDrawer;
import org.apache.pdfbox.rendering.PageDrawerParameters;
import org.junit.jupiter.api.Test;

class SmaskCacheTest {

    private static final class Counting extends GuardedRenderer {

        private int renders;

        Counting(PDDocument doc) throws IOException {
            super(doc, "a test");
        }

        @Override
        protected PageDrawer createPageDrawer(PageDrawerParameters parameters) throws IOException {
            return new Drawer(parameters, "a test") {
                @Override
                protected void processSoftMask(PDTransparencyGroup group) throws IOException {
                    renders++;
                    super.processSoftMask(group);
                }
            };
        }
    }

    private static final class Watched extends GuardedRenderer {

        private Drawer drawer;

        Watched(PDDocument doc) throws IOException {
            super(doc, "a test");
        }

        @Override
        protected PageDrawer createPageDrawer(PageDrawerParameters parameters) throws IOException {
            drawer = new Drawer(parameters, "a test");
            return drawer;
        }
    }

    private static final class Uncached extends GuardedRenderer {

        private Drawer drawer;

        Uncached(PDDocument doc) throws IOException {
            super(doc, "a test");
        }

        @Override
        protected PageDrawer createPageDrawer(PageDrawerParameters parameters) throws IOException {
            drawer = new Drawer(parameters, "a test") {
                @Override
                protected boolean softMaskCacheEnabled() {
                    return false;
                }
            };
            return drawer;
        }
    }

    @Test
    void oneMaskSharedByManyFillsIsRenderedOnce() throws IOException {
        try (PDDocument doc = sharedMask(8)) {
            Counting counting = new Counting(doc);
            BufferedImage baseline = counting.draw(0, 1f, ImageType.RGB);
            assertEquals(8, counting.renders, "PDFBox asks for a masked paint per fill");
            assertBlue(baseline.getRGB(75, 70), "left opaque half");
            assertRed(baseline.getRGB(225, 70), "right transparent half");
        }
        try (PDDocument doc = sharedMask(8)) {
            Watched watched = new Watched(doc);
            BufferedImage image = watched.draw(0, 1f, ImageType.RGB);
            assertEquals(1, watched.drawer.softMaskRenders, "shared mask raster is rendered once");
            assertEquals(7, watched.drawer.softMaskCacheHits, "later fills reuse the raster");
            assertBlue(image.getRGB(75, 70), "left opaque half");
            assertRed(image.getRGB(225, 70), "right transparent half");
        }
    }

    @Test
    void twoMasksAlternatingStayDistinct() throws IOException {
        try (PDDocument doc = twoMasks()) {
            Watched watched = new Watched(doc);
            BufferedImage image = watched.draw(0, 1f, ImageType.RGB);
            assertEquals(2, watched.drawer.softMaskRenders, "each distinct mask renders once");
            assertEquals(2, watched.drawer.softMaskCacheHits, "alternating repeats hit the cache");
            assertBlue(image.getRGB(75, 60), "top left");
            assertRed(image.getRGB(225, 60), "top right");
            assertRed(image.getRGB(75, 160), "middle left");
            assertBlue(image.getRGB(225, 160), "middle right");
        }
    }

    @Test
    void aMaskWithANonIsolatedBlendingGroupIsNotReused() throws IOException {
        try (PDDocument doc = nonIsolatedMask()) {
            Watched watched = new Watched(doc);
            BufferedImage image = watched.draw(0, 1f, ImageType.RGB);
            assertEquals(2, watched.drawer.softMaskRenders, "backdrop-dependent mask renders per fill");
            assertEquals(0, watched.drawer.softMaskCacheHits, "backdrop-dependent mask is not cached");
            int rgb = image.getRGB(75, 150);
            int g = (rgb >> 8) & 0xFF;
            int b = rgb & 0xFF;
            assertTrue(g > 80 && b < 120,
                    "second fill reflects new backdrop, rgb=" + hex(rgb) + " g=" + g + " b=" + b);
        }
    }

    @Test
    void cachedRendersMatchUncachedPixelForPixel() throws IOException {
        assertSameDrawing(sharedMask(8));
        assertSameDrawing(twoMasks());
        assertSameDrawing(nonIsolatedMask());
        assertSameDrawing(backdroppedMasks());
        assertSameDrawing(clippedMask());
    }

    private static void assertSameDrawing(PDDocument doc) throws IOException {
        try (doc) {
            Uncached uncachedRenderer = new Uncached(doc);
            BufferedImage uncached = uncachedRenderer.draw(0, 1f, ImageType.RGB);
            int uncachedRenders = uncachedRenderer.drawer.softMaskRenders;
            Watched watched = new Watched(doc);
            BufferedImage cached = watched.draw(0, 1f, ImageType.RGB);
            assertTrue(watched.drawer.softMaskRenders < uncachedRenders
                    || watched.drawer.softMaskCacheHits == 0,
                    "cached renders=" + watched.drawer.softMaskRenders + " uncached=" + uncachedRenders);
            assertArrayEquals(uncached.getRGB(0, 0, uncached.getWidth(), uncached.getHeight(), null, 0,
                    uncached.getWidth()), cached.getRGB(0, 0, cached.getWidth(), cached.getHeight(), null, 0,
                            cached.getWidth()));
        }
    }

    @Test
    void masksDifferingOnlyInBackdropColourStayDistinct() throws IOException {
        try (PDDocument doc = backdroppedMasks()) {
            Watched watched = new Watched(doc);
            BufferedImage image = watched.draw(0, 1f, ImageType.RGB);
            assertEquals(2, watched.drawer.softMaskRenders, "one render per backdrop variant");
            assertEquals(1, watched.drawer.softMaskCacheHits, "the repeated white-backdrop mask hits");
            assertRed(image.getRGB(225, 60), "no-backdrop right");
            assertBlue(image.getRGB(225, 150), "white-backdrop right");
            assertBlue(image.getRGB(75, 60), "painted left, no backdrop");
            assertBlue(image.getRGB(75, 260), "painted left, white backdrop");
        }
    }

    @Test
    void aChangedClipDoesNotReuseTheClippedRaster() throws IOException {
        try (PDDocument doc = clippedMask()) {
            Watched watched = new Watched(doc);
            BufferedImage image = watched.draw(0, 1f, ImageType.RGB);
            assertEquals(2, watched.drawer.softMaskRenders, "clipped and unclipped masks render separately");
            assertEquals(0, watched.drawer.softMaskCacheHits, "no reuse across clips");
            assertBlue(image.getRGB(225, 150), "unclipped right half");
            assertRed(image.getRGB(75, 150), "left half stays transparent");
        }
    }

    private static String hex(int rgb) {
        return String.format("#%06X", rgb & 0xFFFFFF);
    }

    private static void assertBlue(int rgb, String where) {
        int r = (rgb >> 16) & 0xFF;
        int g = (rgb >> 8) & 0xFF;
        int b = rgb & 0xFF;
        assertTrue(b > 150 && r < 90 && g < 90, where + " expected blue but was " + hex(rgb));
    }

    private static void assertRed(int rgb, String where) {
        int r = (rgb >> 16) & 0xFF;
        int g = (rgb >> 8) & 0xFF;
        int b = rgb & 0xFF;
        assertTrue(r > 150 && g < 90 && b < 90, where + " expected red but was " + hex(rgb));
    }

    static PDDocument sharedMask(int fills) throws IOException {
        PDDocument doc = new PDDocument();
        PDPage page = new PDPage(new PDRectangle(300, 300));
        doc.addPage(page);
        PDResources resources = new PDResources();
        page.setResources(resources);
        PDFormXObject mask = form(doc, "1 g 0 0 150 300 re f 0 g 150 0 150 300 re f",
                COSName.DEVICEGRAY);
        resources.put(COSName.getPDFName("GS"), softMaskState(doc, mask, null));
        StringBuilder content = new StringBuilder("1 0 0 rg 0 0 300 300 re f /GS gs ");
        for (int i = 0; i < fills; i++) {
            content.append("0 0 1 rg 10 ").append(10 + i * 30).append(" 280 20 re f ");
        }
        write(page, doc, content.toString());
        return doc;
    }

    static PDDocument twoMasks() throws IOException {
        PDDocument doc = new PDDocument();
        PDPage page = new PDPage(new PDRectangle(300, 300));
        doc.addPage(page);
        PDResources resources = new PDResources();
        page.setResources(resources);
        PDFormXObject left = form(doc, "1 g 0 0 150 300 re f 0 g 150 0 150 300 re f",
                COSName.DEVICEGRAY);
        PDFormXObject right = form(doc, "0 g 0 0 150 300 re f 1 g 150 0 150 300 re f",
                COSName.DEVICEGRAY);
        resources.put(COSName.getPDFName("GA"), softMaskState(doc, left, null));
        resources.put(COSName.getPDFName("GB"), softMaskState(doc, right, null));
        String content = "1 0 0 rg 0 0 300 300 re f "
                + "/GA gs 0 0 1 rg 0 200 300 80 re f "
                + "/GB gs 0 0 1 rg 0 110 300 80 re f "
                + "/GA gs 0 0 1 rg 0 20 300 80 re f "
                + "/GB gs 0 0 1 rg 0 20 300 5 re f";
        write(page, doc, content);
        return doc;
    }

    static PDDocument nonIsolatedMask() throws IOException {
        PDDocument doc = new PDDocument();
        PDPage page = new PDPage(new PDRectangle(300, 300));
        doc.addPage(page);
        PDResources resources = new PDResources();
        page.setResources(resources);
        PDFormXObject nested = new PDFormXObject(doc);
        nested.setBBox(new PDRectangle(300, 300));
        PDResources nestedRes = new PDResources();
        nested.setResources(nestedRes);
        COSDictionary nestedGroup = new COSDictionary();
        nestedGroup.setItem(COSName.S, COSName.TRANSPARENCY);
        nestedGroup.setItem(COSName.I, COSBoolean.FALSE);
        nestedGroup.setItem(COSName.CS, COSName.DEVICERGB);
        nested.getCOSObject().setItem(COSName.GROUP, nestedGroup);
        PDExtendedGraphicsState blend = new PDExtendedGraphicsState();
        blend.getCOSObject().setItem(COSName.BM, COSName.getPDFName("Difference"));
        nestedRes.put(COSName.getPDFName("GSB"), blend);
        write(nested.getContentStream(), "/GSB gs 0 1 0 rg 0 0 150 300 re f");
        PDFormXObject mask = form(doc, "0.5 g 0 0 300 300 re f /GN Do", COSName.DEVICERGB);
        mask.getResources().put(COSName.getPDFName("GN"), nested);
        resources.put(COSName.getPDFName("GS"), softMaskState(doc, mask, null));
        String content = "1 0 0 rg 0 0 300 300 re f "
                + "q /GS gs 0 0 1 rg 0 0 300 300 re f Q "
                + "0 1 0 rg 0 0 300 300 re f "
                + "q /GS gs 0 0 1 rg 0 0 300 300 re f Q";
        write(page, doc, content);
        return doc;
    }

    static PDDocument backdroppedMasks() throws IOException {
        PDDocument doc = new PDDocument();
        PDPage page = new PDPage(new PDRectangle(300, 300));
        doc.addPage(page);
        PDResources resources = new PDResources();
        page.setResources(resources);
        PDFormXObject mask = form(doc, "1 g 0 0 150 300 re f", COSName.DEVICEGRAY);
        COSArray backdrop = new COSArray();
        backdrop.add(new COSFloat(1f));
        COSDictionary extra = new COSDictionary();
        extra.setItem(COSName.BC, backdrop);
        resources.put(COSName.getPDFName("GN"), softMaskState(doc, mask, null));
        resources.put(COSName.getPDFName("GW"), softMaskState(doc, mask, extra));
        String content = "1 0 0 rg 0 0 300 300 re f "
                + "/GN gs 0 0 1 rg 0 200 300 80 re f "
                + "/GW gs 0 0 1 rg 0 110 300 80 re f "
                + "/GW gs 0 0 1 rg 0 20 300 80 re f";
        write(page, doc, content);
        return doc;
    }

    static PDDocument clippedMask() throws IOException {
        PDDocument doc = new PDDocument();
        PDPage page = new PDPage(new PDRectangle(300, 300));
        doc.addPage(page);
        PDResources resources = new PDResources();
        page.setResources(resources);
        PDFormXObject mask = form(doc, "0 g 0 0 150 300 re f 1 g 150 0 150 300 re f",
                COSName.DEVICEGRAY);
        resources.put(COSName.getPDFName("GS"), softMaskState(doc, mask, null));
        String content = "1 0 0 rg 0 0 300 300 re f "
                + "q 0 0 150 300 re W n /GS gs 0 0 1 rg 0 0 300 300 re f Q "
                + "/GS gs 0 0 1 rg 0 0 300 300 re f";
        write(page, doc, content);
        return doc;
    }

    private static PDExtendedGraphicsState softMaskState(PDDocument doc, PDFormXObject groupForm,
            COSDictionary extra) {
        COSDictionary mask = new COSDictionary();
        mask.setItem(COSName.TYPE, COSName.MASK);
        mask.setItem(COSName.S, COSName.LUMINOSITY);
        mask.setItem(COSName.G, groupForm.getCOSObject());
        if (extra != null) {
            for (COSName key : extra.keySet()) {
                mask.setItem(key, extra.getItem(key));
            }
        }
        PDExtendedGraphicsState state = new PDExtendedGraphicsState();
        state.getCOSObject().setItem(COSName.SMASK, mask);
        return state;
    }

    private static PDFormXObject form(PDDocument doc, String content, COSName colourSpace)
            throws IOException {
        PDFormXObject form = new PDFormXObject(doc);
        form.setBBox(new PDRectangle(300, 300));
        form.setResources(new PDResources());
        COSDictionary group = new COSDictionary();
        group.setItem(COSName.S, COSName.TRANSPARENCY);
        group.setItem(COSName.I, COSBoolean.TRUE);
        group.setItem(COSName.CS, colourSpace);
        form.getCOSObject().setItem(COSName.GROUP, group);
        write(form.getContentStream(), content);
        return form;
    }

    private static void write(PDPage page, PDDocument doc, String content) throws IOException {
        PDStream stream = new PDStream(doc);
        write(stream.getCOSObject(), content);
        page.setContents(stream);
    }

    private static void write(PDStream stream, String text) throws IOException {
        write(stream.getCOSObject(), text);
    }

    private static void write(COSStream stream, String text) throws IOException {
        try (OutputStream out = stream.createOutputStream()) {
            out.write(text.getBytes(StandardCharsets.ISO_8859_1));
        }
    }
}

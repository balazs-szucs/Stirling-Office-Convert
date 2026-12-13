package stirling.software.officeconvert.svg;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.graphics.form.PDFormXObject;
import org.apache.pdfbox.pdmodel.graphics.form.PDTransparencyGroup;
import org.apache.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import stirling.software.officeconvert.PdfToSvg;
import stirling.software.officeconvert.extract.HiddenContent;

// A form placed many times on a page is parsed once for the SVG render and
// replayed with the placement's own transform, clip and resources; the
// replayed SVG must be byte-identical to the stock per-placement parse.
class SvgFormCacheTest {

    private record Render(String svg, PageSvg engine) {}

    @Test
    void aFormPlaced100TimesMatchesStockAndIsParsedOnce() throws IOException {
        try (PDDocument doc = new PDDocument()) {
            PDFormXObject leaf = form(doc, "1 0 0 rg " + pad(300)
                    + "0 0 30 20 re f BT /F1 12 Tf 2 24 Td (FLAT) Tj ET", new PDRectangle(60, 60));
            leaf.getResources().put(COSName.getPDFName("F1"),
                    new PDType1Font(Standard14Fonts.FontName.HELVETICA));
            PDPage page = page(doc, placements(100, "Fm1", 10, 56, 72, 20, 20));
            page.getResources().put(COSName.getPDFName("Fm1"), leaf);

            Render replay = render(doc, true);
            assertEquals(render(doc, false).svg(), replay.svg(), "replayed SVG equals stock SVG");
            assertEquals(100, count(replay.svg(), "FLAT"), "the text is placed 100 times");
            assertEquals(1, replay.engine().formCache().parses(), "the leaf is parsed once");
            assertSame(replay.engine().formCache().recorded(leaf),
                    replay.engine().formCache().recorded(leaf), "one recording serves every placement");
            assertEquals(1, replay.engine().formCache().parses());
        }
    }

    @Test
    void nestedFormsMatchStockAndEachDistinctFormIsParsedOnce() throws IOException {
        try (PDDocument doc = new PDDocument()) {
            PDFormXObject leaf = form(doc, "0 0 1 rg " + pad(300) + "5 5 20 20 re f", new PDRectangle(30, 30));
            PDFormXObject mid = form(doc, pad(200)
                    + "q 1 0 0 1 0 0 cm /Leaf Do Q q 1 0 0 1 35 0 cm /Leaf Do Q "
                    + "q 1 0 0 1 0 35 cm /Leaf Do Q q 1 0 0 1 35 35 cm /Leaf Do Q", new PDRectangle(70, 70));
            mid.getResources().put(COSName.getPDFName("Leaf"), leaf);
            PDPage page = page(doc, placements(25, "Mid", 5, 110, 110, 20, 120));
            page.getResources().put(COSName.getPDFName("Mid"), mid);

            Render replay = render(doc, true);
            assertEquals(render(doc, false).svg(), replay.svg(), "replayed SVG equals stock SVG");
            assertEquals(100, count(replay.svg(), "#0000ff"), "the leaf rect is placed 25 x 4 times");
            assertEquals(2, replay.engine().formCache().parses(), "leaf and mid are each parsed once");
        }
    }

    @Test
    void aFormWithItsOwnResourcesMatchesStockAtEveryPlacement() throws IOException {
        try (PDDocument doc = new PDDocument()) {
            PDFormXObject inner = form(doc, "0 0 1 rg " + pad(200) + "2 2 6 6 re f", new PDRectangle(20, 20));
            PDFormXObject leaf = form(doc, "0 0.6 0 rg " + pad(300)
                    + "0 24 100 14 re f BT /F1 12 Tf 4 28 Td (OWNRES) Tj ET /Inner Do",
                    new PDRectangle(120, 60));
            leaf.getResources().put(COSName.getPDFName("F1"),
                    new PDType1Font(Standard14Fonts.FontName.HELVETICA));
            leaf.getResources().put(COSName.getPDFName("Inner"), inner);
            // The page binds /F1 to a different font: glyph positions prove the
            // leaf's own resources, not the page's, resolve each replay.
            PDPage page = page(doc, placements(20, "Leaf", 5, 110, 72, 20, 560)
                    + "q 10 460 80 40 re W n 0.5 0 0 2 20 470 cm /Leaf Do Q");
            page.getResources().put(COSName.getPDFName("Leaf"), leaf);
            page.getResources().put(COSName.getPDFName("F1"),
                    new PDType1Font(Standard14Fonts.FontName.TIMES_ROMAN));

            Render replay = render(doc, true);
            assertEquals(render(doc, false).svg(), replay.svg(), "replayed SVG equals stock SVG");
            assertEquals(21, count(replay.svg(), "OWNRES"), "the leaf text is placed 21 times");
            assertEquals(21, count(replay.svg(), "#0000ff"), "the inner rect is placed 21 times");
            assertEquals(2, replay.engine().formCache().parses(), "leaf and inner are each parsed once");
        }
    }

    @Test
    @Timeout(value = 60, unit = TimeUnit.SECONDS)
    void cyclicFormsStillStopAtTheDepthLimitWithReplayOn() throws IOException {
        try (PDDocument doc = new PDDocument()) {
            PDFormXObject self = form(doc, "0 0.6 0 rg " + pad(150)
                    + "0 0 20 20 re f q 0.9 0 0 0.9 1 1 cm /Self Do Q", new PDRectangle(30, 30));
            self.getResources().put(COSName.getPDFName("Self"), self);
            PDPage page = page(doc, "/Fm Do");
            page.getResources().put(COSName.getPDFName("Fm"), self);

            Render replay = render(doc, true);
            assertEquals(render(doc, false).svg(), replay.svg(), "replayed SVG equals stock SVG");
            int rects = count(replay.svg(), "#009900");
            assertTrue(rects > 10 && rects < 100, "nesting stopped at the depth limit, rects=" + rects);
            assertEquals(1, replay.engine().formCache().parses(), "the cyclic form is parsed once");
        }
    }

    @Test
    void aReusedSoftMaskGroupMatchesStockAndIsParsedOnce() throws IOException {
        try (PDDocument doc = new PDDocument()) {
            PDTransparencyGroup group = new PDTransparencyGroup(doc);
            group.setBBox(new PDRectangle(300, 300));
            group.setResources(new PDResources());
            COSDictionary attributes = new COSDictionary();
            attributes.setItem(COSName.S, COSName.TRANSPARENCY);
            attributes.setItem(COSName.CS, COSName.DEVICEGRAY);
            group.setGroup(new org.apache.pdfbox.pdmodel.graphics.form.PDTransparencyGroupAttributes(attributes));
            write(group.getContentStream(), "0.5 g " + pad(300) + "0 0 300 300 re f");
            COSDictionary mask = new COSDictionary();
            mask.setItem(COSName.TYPE, COSName.MASK);
            mask.setItem(COSName.S, COSName.ALPHA);
            mask.setItem(COSName.G, group.getCOSObject());
            PDExtendedGraphicsState state = new PDExtendedGraphicsState();
            state.getCOSObject().setItem(COSName.SMASK, mask);
            PDPage page = page(doc, "q /GS gs 1 0 0 rg 20 20 100 100 re f Q "
                    + "q 1 0 0 1 150 120 cm /GS gs 0 0 1 rg 20 20 100 100 re f Q");
            page.getResources().put(COSName.getPDFName("GS"), state);

            Render replay = render(doc, true);
            assertEquals(render(doc, false).svg(), replay.svg(), "replayed SVG equals stock SVG");
            assertTrue(replay.svg().contains("<mask"), "the soft mask is emitted");
            assertEquals(1, replay.engine().formCache().parses(), "the mask group is parsed once");
        }
    }

    @Test
    void theSynthFixtureMatchesTheStockSvg() throws IOException {
        byte[] pdf;
        byte[] expected;
        try (InputStream in = SvgFormCacheTest.class.getResourceAsStream("/synth/svg-form-cache/input.pdf")) {
            assertNotNull(in, "synth/svg-form-cache/input.pdf on the test classpath");
            pdf = in.readAllBytes();
        }
        try (InputStream in = SvgFormCacheTest.class.getResourceAsStream("/synth/svg-form-cache/output.svg")) {
            assertNotNull(in, "synth/svg-form-cache/output.svg on the test classpath");
            expected = in.readAllBytes();
        }
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            PdfToSvg.writePage(doc, 0, out, PdfToSvg.Options.defaults());
            assertArrayEquals(expected, out.toByteArray(), "fixture SVG is byte-identical to the stock output");
            assertEquals(19, count(out.toString(StandardCharsets.UTF_8), "FORMTEXT"),
                    "12 flat + 2x3 nested + 1 clipped placements");
        }
    }

    private static Render render(PDDocument doc, boolean cacheForms) throws IOException {
        PDPage page = doc.getPage(0);
        var box = page.getCropBox();
        int rotation = ((page.getRotation() % 360) + 360) % 360;
        boolean turned = rotation == 90 || rotation == 270;
        float w = turned ? box.getHeight() : box.getWidth();
        float h = turned ? box.getWidth() : box.getHeight();
        SvgFonts fonts = new SvgFonts(null);
        HiddenContent hidden = HiddenContent.of(doc);
        hidden.reset();
        fonts.clearUsed();
        PageSvg svg = new PageSvg(doc, page, fonts, hidden, w, h, PageSvg.toSvg(box, rotation), cacheForms);
        StringWriter writer = new StringWriter();
        try {
            svg.write(page, writer);
            return new Render(writer.toString(), svg);
        } finally {
            fonts.close();
        }
    }

    private static int count(String text, String needle) {
        int found = 0;
        for (int at = 0; (at = text.indexOf(needle, at)) >= 0; at += needle.length()) {
            found++;
        }
        return found;
    }

    private static String pad(int reps) {
        StringBuilder content = new StringBuilder(reps * 16);
        for (int i = 0; i < reps; i++) {
            int v = i % 89;
            content.append(v).append(' ').append(v).append(" m ").append(v + 1).append(' ')
                    .append(v + 1).append(" l n ");
        }
        return content.toString();
    }

    private static String placements(int count, String name, int perRow, int dx, int dy, int ox, int oy) {
        StringBuilder content = new StringBuilder();
        for (int i = 0; i < count; i++) {
            content.append("q 1 0 0 1 ").append(ox + (i % perRow) * dx).append(' ')
                    .append(oy + (i / perRow) * dy).append(" cm /").append(name).append(" Do Q ");
        }
        return content.toString();
    }

    private static PDPage page(PDDocument doc, String content) throws IOException {
        PDPage page = new PDPage(new PDRectangle(612, 792));
        page.setResources(new PDResources());
        PDStream stream = new PDStream(doc);
        write(stream, content);
        page.setContents(stream);
        doc.addPage(page);
        return page;
    }

    private static PDFormXObject form(PDDocument doc, String content, PDRectangle box) throws IOException {
        PDFormXObject form = new PDFormXObject(doc);
        form.setBBox(box);
        form.setResources(new PDResources());
        write(form.getContentStream(), content);
        return form;
    }

    private static void write(PDStream stream, String content) throws IOException {
        try (OutputStream out = stream.createOutputStream()) {
            out.write(content.getBytes(StandardCharsets.ISO_8859_1));
        }
    }
}

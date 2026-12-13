package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.imageio.ImageIO;

import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSFloat;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.graphics.color.PDColorSpace;
import org.apache.pdfbox.pdmodel.graphics.form.PDFormXObject;
import org.apache.pdfbox.pdmodel.graphics.pattern.PDTilingPattern;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PageDrawer;
import org.apache.pdfbox.rendering.PageDrawerParameters;
import org.junit.jupiter.api.Test;

import stirling.software.officeconvert.PdfToSvg;

class TileCacheTest {

    private static final class Watched extends GuardedRenderer {

        private Drawer drawer;

        Watched(PDDocument doc) throws Exception {
            super(doc, "a test");
        }

        @Override
        protected PageDrawer createPageDrawer(PageDrawerParameters parameters) throws java.io.IOException {
            drawer = new Drawer(parameters, "a test");
            return drawer;
        }
    }

    private static PDTilingPattern colouredCell() throws Exception {
        PDTilingPattern p = new PDTilingPattern();
        p.setBBox(new PDRectangle(0, 0, 24, 24));
        p.setXStep(24);
        p.setYStep(24);
        p.setPaintType(PDTilingPattern.PAINT_COLORED);
        p.setTilingType(PDTilingPattern.TILING_CONSTANT_SPACING);
        p.setResources(new PDResources());
        StringBuilder sb = new StringBuilder("0.9 0.9 0.9 rg 0 0 24 24 re f\n");
        for (int i = 0; i < 120; i++) {
            sb.append((i % 10) / 10f).append(' ').append(((i * 3) % 10) / 10f).append(' ')
                    .append(((i * 7) % 10) / 10f).append(" rg ");
            sb.append(i * 7 % 22).append(' ').append(i * 11 % 22).append(" 2 2 re f\n");
        }
        write(p, sb.toString());
        return p;
    }

    private static PDTilingPattern uncolouredCell() throws Exception {
        PDTilingPattern p = new PDTilingPattern();
        p.setBBox(new PDRectangle(0, 0, 16, 16));
        p.setXStep(16);
        p.setYStep(16);
        p.setPaintType(PDTilingPattern.PAINT_UNCOLORED);
        p.setTilingType(PDTilingPattern.TILING_CONSTANT_SPACING);
        p.setResources(new PDResources());
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 80; i++) {
            sb.append(i * 5 % 14).append(' ').append(i * 9 % 14).append(" 2 2 re f\n");
        }
        write(p, sb.toString());
        return p;
    }

    private static PDTilingPattern stepZeroCell() throws Exception {
        PDTilingPattern p = new PDTilingPattern();
        p.setBBox(new PDRectangle(0, 0, 20, 20));
        p.setXStep(0);
        p.setYStep(0);
        p.setPaintType(PDTilingPattern.PAINT_COLORED);
        p.setTilingType(PDTilingPattern.TILING_CONSTANT_SPACING);
        p.setResources(new PDResources());
        write(p, "0 0.6 0 rg 0 0 20 20 re f 1 1 0 rg 5 5 10 10 re f\n");
        return p;
    }

    private static void write(PDTilingPattern p, String content) throws Exception {
        try (OutputStream o = p.getContentStream().createOutputStream()) {
            o.write(content.getBytes(StandardCharsets.US_ASCII));
        }
    }

    private static PDResources patternResources(PDDocument doc) throws Exception {
        PDResources res = new PDResources();
        res.put(COSName.getPDFName("P1"), colouredCell());
        res.put(COSName.getPDFName("P2"), uncolouredCell());
        res.put(COSName.getPDFName("P0"), stepZeroCell());
        COSArray cs = new COSArray();
        cs.add(COSName.PATTERN);
        cs.add(COSName.getPDFName("DeviceRGB"));
        res.put(COSName.getPDFName("CSRGB"), PDColorSpace.create(cs));
        return res;
    }

    private static PDDocument doc(String content) throws Exception {
        PDDocument doc = new PDDocument();
        PDPage page = new PDPage(new PDRectangle(612, 792));
        page.setResources(patternResources(doc));
        PDStream stream = new PDStream(doc);
        try (OutputStream o = stream.createOutputStream()) {
            o.write(content.getBytes(StandardCharsets.US_ASCII));
        }
        page.setContents(stream);
        doc.addPage(page);
        return doc;
    }

    private static String rects(int n, String colourOp) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < n; i++) {
            sb.append(colourOp);
            sb.append(20 + (i % 10) * 56).append(' ').append(40 + (i / 10) * 36).append(" 48 28 re f\n");
        }
        return sb.toString();
    }

    private static int seen(BufferedImage image, int rgb, int x0, int x1) {
        int found = 0;
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = x0; x < x1; x++) {
                if (image.getRGB(x, y) == rgb) {
                    found++;
                }
            }
        }
        return found;
    }

    @Test
    void repeatedUncolouredFillsRasteriseOnce() throws Exception {
        String content = rects(50, "/CSRGB cs 1 0 0 /P2 scn ");
        try (PDDocument doc = doc(content)) {
            Watched r = new Watched(doc);
            BufferedImage image = r.draw(0, 1f, ImageType.RGB);
            assertEquals(1, r.drawer.tileMisses);
            assertEquals(49, r.drawer.tileHits);
            assertTrue(seen(image, 0xFFFF0000, 0, image.getWidth()) > 0);
            assertEquals(0, seen(image, 0xFF0000FF, 0, image.getWidth()));
        }
    }

    @Test
    void alternatingUncolouredColoursRasteriseOnceEach() throws Exception {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 40; i++) {
            sb.append(i % 2 == 0 ? "/CSRGB cs 1 0 0 /P2 scn " : "/CSRGB cs 0 0 1 /P2 scn ");
            sb.append(20 + (i % 10) * 56).append(' ').append(40 + (i / 10) * 36).append(" 48 28 re f\n");
        }
        try (PDDocument doc = doc(sb.toString())) {
            Watched r = new Watched(doc);
            BufferedImage image = r.draw(0, 1f, ImageType.RGB);
            assertEquals(2, r.drawer.tileMisses);
            assertEquals(38, r.drawer.tileHits);
            assertTrue(seen(image, 0xFFFF0000, 0, image.getWidth()) > 0);
            assertTrue(seen(image, 0xFF0000FF, 0, image.getWidth()) > 0);
        }
    }

    @Test
    void transformedFormPatternRasterisesPerLinearPart() throws Exception {
        try (PDDocument doc = doc("")) {
            PDPage page = doc.getPage(0);
            PDStream form = new PDStream(doc);
            COSArray bbox = new COSArray();
            bbox.add(new COSFloat(0));
            bbox.add(new COSFloat(0));
            bbox.add(new COSFloat(100));
            bbox.add(new COSFloat(100));
            form.getCOSObject().setItem(COSName.BBOX, bbox);
            PDResources fres = new PDResources();
            fres.put(COSName.getPDFName("P1"), colouredCell());
            try (OutputStream o = form.createOutputStream()) {
                o.write("/Pattern cs /P1 scn 0 0 100 100 re f".getBytes(StandardCharsets.US_ASCII));
            }
            PDFormXObject fx = new PDFormXObject(form);
            fx.setResources(fres);
            page.getResources().put(COSName.getPDFName("Fm1"), fx);
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 10; i++) {
                sb.append("q 1 0 0 1 ").append(10 + i * 37).append(' ').append(20 + i * 53)
                        .append(" cm /Fm1 Do Q\n");
            }
            sb.append("q 1 0 0 1 10.37 500.61 cm /Fm1 Do Q\n");
            sb.append("q 0.866 0.5 -0.5 0.866 300 300 cm /Fm1 Do Q\n");
            sb.append("q 0.866 0.5 -0.5 0.866 310.5 290.25 cm /Fm1 Do Q\n");
            PDStream stream = new PDStream(doc);
            try (OutputStream o = stream.createOutputStream()) {
                o.write(sb.toString().getBytes(StandardCharsets.US_ASCII));
            }
            page.setContents(stream);
            Watched r = new Watched(doc);
            r.draw(0, 1f, ImageType.RGB);
            // Translations (including fractional) share one raster; rotation is a second.
            assertEquals(2, r.drawer.tileMisses);
            assertEquals(11, r.drawer.tileHits);
        }
    }

    @Test
    void stepZeroPatternStillFillsAndCaches() throws Exception {
        String content = rects(20, "/Pattern cs /P0 scn ");
        try (PDDocument doc = doc(content)) {
            Watched r = new Watched(doc);
            BufferedImage image = r.draw(0, 1f, ImageType.RGB);
            assertEquals(1, r.drawer.tileMisses);
            assertEquals(19, r.drawer.tileHits);
            assertTrue(seen(image, 0xFF009900, 0, image.getWidth()) > 0);
        }
    }

    @Test
    void svgTileBodyIsReusedAcrossTransforms() throws Exception {
        try (PDDocument doc = doc("")) {
            PDPage page = doc.getPage(0);
            PDStream form = new PDStream(doc);
            COSArray bbox = new COSArray();
            bbox.add(new COSFloat(0));
            bbox.add(new COSFloat(0));
            bbox.add(new COSFloat(100));
            bbox.add(new COSFloat(100));
            form.getCOSObject().setItem(COSName.BBOX, bbox);
            PDResources fres = new PDResources();
            fres.put(COSName.getPDFName("P1"), colouredCell());
            try (OutputStream o = form.createOutputStream()) {
                o.write("/Pattern cs /P1 scn 0 0 100 100 re f".getBytes(StandardCharsets.US_ASCII));
            }
            PDFormXObject fx = new PDFormXObject(form);
            fx.setResources(fres);
            page.getResources().put(COSName.getPDFName("Fm1"), fx);
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 10; i++) {
                sb.append("q 1 0 0 1 ").append(10 + i * 37).append(' ').append(20 + i * 53)
                        .append(" cm /Fm1 Do Q\n");
            }
            PDStream stream = new PDStream(doc);
            try (OutputStream o = stream.createOutputStream()) {
                o.write(sb.toString().getBytes(StandardCharsets.US_ASCII));
            }
            page.setContents(stream);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            PdfToSvg.writePage(doc, 0, out, PdfToSvg.Options.defaults());
            String svg = out.toString(StandardCharsets.UTF_8);
            Set<String> bodies = new HashSet<>();
            Matcher m = Pattern.compile("(?s)<pattern .*?</pattern>").matcher(svg);
            int defs = 0;
            while (m.find()) {
                defs++;
                String body = m.group();
                body = body.substring(body.indexOf('>'));
                body = body.replaceAll("patternTransform=\"[^\"]*\"", "patternTransform=X");
                body = body.replaceAll("id=\"[^\"]*\"", "id=X");
                bodies.add(body);
            }
            assertEquals(10, defs);
            assertEquals(1, bodies.size());
        }
    }

    @Test
    void synthFixtureRendersToGoldenPixels() throws Exception {
        PDDocument doc;
        try (InputStream in = getClass().getResourceAsStream("/synth/tile-cache/input.pdf")) {
            doc = org.apache.pdfbox.Loader.loadPDF(in.readAllBytes());
        }
        try (doc) {
            BufferedImage rendered = new GuardedRenderer(doc, "a test").draw(0, 1f, ImageType.RGB);
            BufferedImage golden;
            try (InputStream png = getClass().getResourceAsStream("/synth/tile-cache/output.png")) {
                golden = ImageIO.read(png);
            }
            assertEquals(golden.getWidth(), rendered.getWidth());
            assertEquals(golden.getHeight(), rendered.getHeight());
            for (int y = 0; y < golden.getHeight(); y++) {
                for (int x = 0; x < golden.getWidth(); x++) {
                    assertEquals(golden.getRGB(x, y), rendered.getRGB(x, y),
                            "pixel at " + x + "," + y);
                }
            }
        }
    }
}

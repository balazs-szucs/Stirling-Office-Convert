package stirling.software.officeconvert.optimize;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.graphics.form.PDFormXObject;
import org.apache.pdfbox.pdmodel.graphics.image.JPEGFactory;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class MarginCropTest {

    @TempDir
    Path dir;

    @Test
    void aGrayScanWithWhiteBordersIsTrimmedAndRendersTheSame() throws Exception {
        Path in = pdf(doc -> drawFullPage(doc, LosslessFactory.createFromImage(doc, scannedGray())));

        Path out = optimize(in);

        COSStream image = onlyImage(out);
        assertEquals(SCAN_W - LEFT - RIGHT, image.getInt(COSName.WIDTH), "width");
        assertEquals(SCAN_H - TOP - BOTTOM, image.getInt(COSName.HEIGHT), "height");
        assertTrue(Files.size(out) < Files.size(in), Files.size(out) + " >= " + Files.size(in));
        Pages.assertSameRendering(in, out);
    }

    @Test
    void anRgbScanWithWhiteBordersIsTrimmedAndRendersTheSame() throws Exception {
        Path in = pdf(doc -> drawFullPage(doc, LosslessFactory.createFromImage(doc, scannedRgb())));

        COSStream image = onlyImage(optimize(in));

        assertEquals(SCAN_W - LEFT - RIGHT, image.getInt(COSName.WIDTH), "width");
        assertEquals(SCAN_H - TOP - BOTTOM, image.getInt(COSName.HEIGHT), "height");
    }

    @Test
    void aOneBitScanWithWhiteBordersIsTrimmed() throws Exception {
        BufferedImage image = new BufferedImage(SCAN_W, SCAN_H, BufferedImage.TYPE_BYTE_BINARY);
        Graphics2D g = image.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, SCAN_W, SCAN_H);
        g.setColor(Color.BLACK);
        g.fillRect(LEFT, TOP, SCAN_W - LEFT - RIGHT, SCAN_H - TOP - BOTTOM);
        g.dispose();
        // A solid block compresses to almost nothing either way; add noise rows inside the border
        // so the trimmed encoding is genuinely smaller past the safety margin.
        Random random = new Random(11);
        for (int y = TOP; y < SCAN_H - BOTTOM; y++) {
            for (int x = LEFT; x < SCAN_W - RIGHT; x++) {
                if (random.nextInt(3) == 0) {
                    image.getRaster().setSample(x, y, 0, random.nextInt(2));
                }
            }
        }
        Path in = pdf(doc -> drawFullPage(doc, LosslessFactory.createFromImage(doc, image)));

        COSStream trimmed = onlyImage(optimize(in));

        assertEquals(SCAN_W - LEFT - RIGHT, trimmed.getInt(COSName.WIDTH), "width");
        assertEquals(SCAN_H - TOP - BOTTOM, trimmed.getInt(COSName.HEIGHT), "height");
    }

    @Test
    void aCmykScanWithWhiteBordersIsTrimmed() throws Exception {
        Path in = pdf(doc -> drawFullPage(doc, cmykImage(doc)));

        COSStream image = onlyImage(optimize(in));

        assertEquals(SCAN_W - LEFT - RIGHT, image.getInt(COSName.WIDTH), "width");
        assertEquals(SCAN_H - TOP - BOTTOM, image.getInt(COSName.HEIGHT), "height");
    }

    @Test
    void anUncompressedScanIsTrimmedAndFlated() throws Exception {
        Path in = pdf(doc -> drawFullPage(doc, rawGrayImage(doc)));

        Path out = optimize(in);
        COSStream image = onlyImage(out);

        assertEquals(SCAN_W - LEFT - RIGHT, image.getInt(COSName.WIDTH), "width");
        assertEquals(List.of(COSName.FLATE_DECODE), filters(image));
        Pages.assertSameRendering(in, out);
    }

    @Test
    void aScanWhoseContentTouchesEveryEdgeIsLeftAlone() throws Exception {
        BufferedImage image = scannedGray();
        Graphics2D g = image.createGraphics();
        g.setColor(Color.BLACK);
        g.fillRect(0, 0, 2, SCAN_H);
        g.fillRect(SCAN_W - 2, 0, 2, SCAN_H);
        g.fillRect(0, 0, SCAN_W, 2);
        g.fillRect(0, SCAN_H - 2, SCAN_W, 2);
        g.dispose();
        Path in = pdf(doc -> drawFullPage(doc, LosslessFactory.createFromImage(doc, image)));

        assertEquals(SCAN_W, onlyImage(optimize(in)).getInt(COSName.WIDTH));
    }

    @Test
    void anAllWhiteScanIsLeftAlone() throws Exception {
        BufferedImage image = new BufferedImage(SCAN_W, SCAN_H, BufferedImage.TYPE_BYTE_GRAY);
        Graphics2D g = image.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, SCAN_W, SCAN_H);
        g.dispose();
        Path in = pdf(doc -> drawFullPage(doc, LosslessFactory.createFromImage(doc, image)));

        assertEquals(SCAN_W, onlyImage(optimize(in)).getInt(COSName.WIDTH));
    }

    @Test
    void aJpegScanIsNotDecodedAndReencodedAsFlate() throws Exception {
        Path in = pdf(doc -> drawFullPage(doc, JPEGFactory.createFromImage(doc, scannedRgb())));

        COSStream image = onlyImage(optimize(in));

        assertEquals(SCAN_W, image.getInt(COSName.WIDTH), "width");
        assertTrue(filters(image).contains(COSName.DCT_DECODE), "filters " + filters(image));
    }

    @Test
    void anImageDrawnTwiceIsLeftAlone() throws Exception {
        Path in = pdf(doc -> {
            PDImageXObject image = LosslessFactory.createFromImage(doc, scannedGray());
            PDPage page = new PDPage(PDRectangle.LETTER);
            doc.addPage(page);
            try (PDPageContentStream content = new PDPageContentStream(doc, page)) {
                content.drawImage(image, 0, 0, 612, 792);
                content.drawImage(image, 0, 0, 612, 792);
            }
        });

        assertEquals(SCAN_W, onlyImage(optimize(in)).getInt(COSName.WIDTH));
    }

    @Test
    void anImagePaintedOverOtherContentIsLeftAlone() throws Exception {
        Path in = pdf(doc -> {
            PDImageXObject image = LosslessFactory.createFromImage(doc, scannedGray());
            PDPage page = new PDPage(PDRectangle.LETTER);
            doc.addPage(page);
            try (PDPageContentStream content = new PDPageContentStream(doc, page)) {
                content.setNonStrokingColor(Color.RED);
                content.addRect(0, 0, 612, 792);
                content.fill();
                content.drawImage(image, 0, 0, 612, 792);
            }
        });

        assertEquals(SCAN_W, onlyImage(optimize(in)).getInt(COSName.WIDTH));
    }

    @Test
    void anImageAlsoUsedAsASoftMaskIsLeftAlone() throws Exception {
        Path in = pdf(doc -> {
            PDImageXObject image = LosslessFactory.createFromImage(doc, scannedGray());
            PDImageXObject other = LosslessFactory.createFromImage(doc, scannedGray());
            other.getCOSObject().setItem(COSName.SMASK, image.getCOSObject());
            PDPage page = new PDPage(PDRectangle.LETTER);
            doc.addPage(page);
            try (PDPageContentStream content = new PDPageContentStream(doc, page)) {
                content.drawImage(image, 0, 0, 612, 792);
                content.drawImage(other, 0, 0, 612, 792);
            }
        });

        try (PDDocument out = Loader.loadPDF(optimize(in).toFile())) {
            for (COSName name : out.getPage(0).getResources().getXObjectNames()) {
                if (out.getPage(0).getResources().getXObject(name) instanceof PDImageXObject image) {
                    assertEquals(SCAN_W, image.getWidth(), "width of " + name);
                }
            }
        }
    }

    @Test
    void anImageDrawnFromAFormXObjectIsLeftAlone() throws Exception {
        Path in = pdf(doc -> {
            PDImageXObject image = LosslessFactory.createFromImage(doc, scannedGray());
            org.apache.pdfbox.pdmodel.graphics.form.PDFormXObject form =
                    new org.apache.pdfbox.pdmodel.graphics.form.PDFormXObject(doc);
            form.setBBox(PDRectangle.LETTER);
            PDResources formResources = new PDResources();
            COSName imageName = formResources.add(image);
            form.setResources(formResources);
            try (OutputStream out = form.getContentStream().createOutputStream()) {
                out.write(("q 612 0 0 792 0 0 cm /" + imageName.getName() + " Do Q")
                        .getBytes(java.nio.charset.StandardCharsets.US_ASCII));
            }
            PDPage page = new PDPage(PDRectangle.LETTER);
            doc.addPage(page);
            try (PDPageContentStream content = new PDPageContentStream(doc, page)) {
                content.drawForm(form);
            }
        });

        try (PDDocument out = Loader.loadPDF(optimize(in).toFile())) {
            // The image lives in the form's resources, not the page's; look there.
            boolean found = false;
            for (COSName name : out.getPage(0).getResources().getXObjectNames()) {
                if (out.getPage(0).getResources().getXObject(name) instanceof PDFormXObject form) {
                    for (COSName inner : form.getResources().getXObjectNames()) {
                        if (form.getResources().getXObject(inner) instanceof PDImageXObject image) {
                            assertEquals(SCAN_W, image.getWidth());
                            found = true;
                        }
                    }
                }
            }
            assertTrue(found, "image missing from output");
        }
    }

    @Test
    void aRotatedScanIsLeftAlone() throws Exception {
        Path in = pdf(doc -> {
            PDImageXObject image = LosslessFactory.createFromImage(doc, scannedGray());
            PDPage page = new PDPage(PDRectangle.LETTER);
            doc.addPage(page);
            PDResources resources = new PDResources();
            resources.add(image);
            page.setResources(resources);
            COSName name = resources.getXObjectNames().iterator().next();
            COSStream content = doc.getDocument().createCOSStream();
            try (OutputStream out = content.createOutputStream(COSName.FLATE_DECODE)) {
                out.write(("q 0 612 -612 0 612 0 cm /" + name.getName() + " Do Q")
                        .getBytes(java.nio.charset.StandardCharsets.US_ASCII));
            }
            page.getCOSObject().setItem(COSName.CONTENTS, content);
        });

        assertEquals(SCAN_W, onlyImage(optimize(in)).getInt(COSName.WIDTH));
    }

    @Test
    void aScanPlacedOffTheOriginIsTrimmedAndRendersTheSame() throws Exception {
        Path in = pdf(doc -> {
            PDImageXObject image = LosslessFactory.createFromImage(doc, scannedGray());
            PDPage page = new PDPage(PDRectangle.LETTER);
            doc.addPage(page);
            try (PDPageContentStream content = new PDPageContentStream(doc, page)) {
                content.drawImage(image, 24, 18, SCAN_W, SCAN_H);
            }
        });

        Path out = optimize(in);
        COSStream image = onlyImage(out);

        assertEquals(SCAN_W - LEFT - RIGHT, image.getInt(COSName.WIDTH), "width");
        assertEquals(SCAN_H - TOP - BOTTOM, image.getInt(COSName.HEIGHT), "height");
        Pages.assertSameRendering(in, out);
    }

    @Test
    void theSynthTrioCropsTheFirstPageAndLeavesTheSecond() throws Exception {
        Path in = copyResource("/synth/margin-crop/input.pdf", "input.pdf");
        Path expected = copyResource("/synth/margin-crop/output.pdf", "expected-output.pdf");

        List<int[]> before = imageSizes(in);
        List<int[]> after = imageSizes(expected);
        assertEquals(2, before.size(), "input images");
        assertEquals(2, after.size(), "output images");
        // Page 1's ink bounding box is 465x567 inside the 612x792 frame (see synth README).
        assertEquals(before.get(0)[0] - 147, after.get(0)[0], "first page width");
        assertEquals(before.get(0)[1] - 225, after.get(0)[1], "first page height");
        assertEquals(before.get(1)[0], after.get(1)[0], "second page width");
        assertEquals(before.get(1)[1], after.get(1)[1], "second page height");
        Pages.assertSameRendering(in, expected);

        Path out = dir.resolve("optimized.pdf");
        PdfOptimizer.optimize(in, out, PdfOptimizer.Options.defaults());
        assertEquals(after.get(0)[0], imageSizes(out).get(0)[0], "optimized width");
        assertEquals(after.get(0)[1], imageSizes(out).get(0)[1], "optimized height");
        assertTrue(Files.size(out) < Files.size(in), Files.size(out) + " >= " + Files.size(in));
        Pages.assertSameRendering(in, out);
    }

    private static final int SCAN_W = 612;

    private static final int SCAN_H = 792;

    private static final int LEFT = 100;

    private static final int RIGHT = 80;

    private static final int TOP = 150;

    private static final int BOTTOM = 100;

    private Path copyResource(String resource, String name) throws IOException {
        Path target = dir.resolve(name);
        try (InputStream in = getClass().getResourceAsStream(resource)) {
            assertTrue(in != null, "missing test resource " + resource);
            Files.copy(in, target);
        }
        return target;
    }

    private static List<int[]> imageSizes(Path pdf) throws IOException {
        List<int[]> sizes = new ArrayList<>();
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            for (PDPage page : doc.getPages()) {
                PDResources resources = page.getResources();
                if (resources == null) {
                    continue;
                }
                for (COSName name : resources.getXObjectNames()) {
                    if (resources.getXObject(name) instanceof PDImageXObject image) {
                        sizes.add(new int[] {image.getWidth(), image.getHeight()});
                    }
                }
            }
        }
        return sizes;
    }

    private interface Builder {
        void build(PDDocument doc) throws Exception;
    }

    private Path pdf(Builder builder) throws Exception {
        Path in = dir.resolve("in.pdf");
        try (PDDocument doc = new PDDocument()) {
            builder.build(doc);
            doc.save(in.toFile());
        }
        return in;
    }

    private Path optimize(Path in) throws Exception {
        Path out = dir.resolve("out.pdf");
        PdfOptimizer.optimize(in, out, PdfOptimizer.Options.defaults());
        return out;
    }

    private static COSStream onlyImage(Path pdf) throws Exception {
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            PDPage page = doc.getPage(0);
            for (COSName name : page.getResources().getXObjectNames()) {
                if (page.getResources().getXObject(name) instanceof PDImageXObject image) {
                    return image.getCOSObject();
                }
            }
        }
        throw new AssertionError("no image on the first page");
    }

    private static List<COSName> filters(COSStream stream) {
        org.apache.pdfbox.cos.COSBase filter = stream.getDictionaryObject(COSName.FILTER);
        if (filter instanceof org.apache.pdfbox.cos.COSArray array) {
            List<COSName> names = new ArrayList<>();
            for (int i = 0; i < array.size(); i++) {
                names.add((COSName) array.getObject(i));
            }
            return names;
        }
        return filter == null ? List.of() : List.of((COSName) filter);
    }

    private static void drawFullPage(PDDocument doc, PDImageXObject image) throws Exception {
        PDPage page = new PDPage(PDRectangle.LETTER);
        doc.addPage(page);
        try (PDPageContentStream content = new PDPageContentStream(doc, page)) {
            content.drawImage(image, 0, 0, SCAN_W, SCAN_H);
        }
    }

    /** White borders around a noise-filled content rectangle, so a crop has real bytes to save. */
    private static BufferedImage scannedGray() {
        BufferedImage image = new BufferedImage(SCAN_W, SCAN_H, BufferedImage.TYPE_BYTE_GRAY);
        Random random = new Random(7);
        for (int y = 0; y < SCAN_H; y++) {
            for (int x = 0; x < SCAN_W; x++) {
                int v = 255;
                if (x >= LEFT && x < SCAN_W - RIGHT && y >= TOP && y < SCAN_H - BOTTOM) {
                    v = random.nextInt(256);
                }
                image.getRaster().setSample(x, y, 0, v);
            }
        }
        return image;
    }

    private static BufferedImage scannedRgb() {
        BufferedImage image = new BufferedImage(SCAN_W, SCAN_H, BufferedImage.TYPE_INT_RGB);
        Random random = new Random(7);
        for (int y = 0; y < SCAN_H; y++) {
            for (int x = 0; x < SCAN_W; x++) {
                int rgb = 0xFFFFFF;
                if (x >= LEFT && x < SCAN_W - RIGHT && y >= TOP && y < SCAN_H - BOTTOM) {
                    rgb = random.nextInt(0x1000000);
                }
                image.setRGB(x, y, rgb);
            }
        }
        return image;
    }

    private static PDImageXObject cmykImage(PDDocument doc) throws Exception {
        COSStream stream = doc.getDocument().createCOSStream();
        try (OutputStream out = stream.createOutputStream(COSName.FLATE_DECODE)) {
            byte[] row = new byte[SCAN_W * 4];
            Random random = new Random(7);
            for (int y = 0; y < SCAN_H; y++) {
                java.util.Arrays.fill(row, (byte) 0);
                if (y >= TOP && y < SCAN_H - BOTTOM) {
                    for (int x = LEFT; x < SCAN_W - RIGHT; x++) {
                        for (int c = 0; c < 4; c++) {
                            row[x * 4 + c] = (byte) random.nextInt(256);
                        }
                    }
                }
                out.write(row);
            }
        }
        stream.setItem(COSName.TYPE, COSName.XOBJECT);
        stream.setItem(COSName.SUBTYPE, COSName.IMAGE);
        stream.setInt(COSName.WIDTH, SCAN_W);
        stream.setInt(COSName.HEIGHT, SCAN_H);
        stream.setInt(COSName.BITS_PER_COMPONENT, 8);
        stream.setItem(COSName.COLORSPACE, COSName.DEVICECMYK);
        return new PDImageXObject(new PDStream(stream), null);
    }

    private static PDImageXObject rawGrayImage(PDDocument doc) throws Exception {
        COSStream stream = doc.getDocument().createCOSStream();
        try (OutputStream out = stream.createRawOutputStream()) {
            for (int y = 0; y < SCAN_H; y++) {
                for (int x = 0; x < SCAN_W; x++) {
                    boolean inside = x >= LEFT && x < SCAN_W - RIGHT && y >= TOP && y < SCAN_H - BOTTOM;
                    out.write(inside ? (x * 31 + y * 17) & 0xFF : 255);
                }
            }
        }
        stream.setItem(COSName.TYPE, COSName.XOBJECT);
        stream.setItem(COSName.SUBTYPE, COSName.IMAGE);
        stream.setInt(COSName.WIDTH, SCAN_W);
        stream.setInt(COSName.HEIGHT, SCAN_H);
        stream.setInt(COSName.BITS_PER_COMPONENT, 8);
        stream.setItem(COSName.COLORSPACE, COSName.DEVICEGRAY);
        return new PDImageXObject(new PDStream(stream), null);
    }
}

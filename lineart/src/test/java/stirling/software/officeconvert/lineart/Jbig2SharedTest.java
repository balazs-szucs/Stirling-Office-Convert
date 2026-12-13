package stirling.software.officeconvert.lineart;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.junit.jupiter.api.Test;

class Jbig2SharedTest {

    static final int PAGES = 4;

    static int[][] shapeSet(long seed, int n) {
        Random random = new Random(seed);
        int[][] shapes = new int[n][];
        for (int i = 0; i < n; i++) {
            shapes[i] = new int[] {3 + random.nextInt(14), 4 + random.nextInt(18), random.nextInt()};
        }
        return shapes;
    }

    static BufferedImage glyphPage(int w, int h, long seed, int[][] shapes) {
        BufferedImage image = solidWhite(w, h);
        Random random = new Random(seed);
        for (int y = 2; y + 24 < h; y += 26) {
            for (int x = 1; x + 20 < w; ) {
                int[] s = shapes[random.nextInt(shapes.length)];
                for (int dy = 0; dy < s[1]; dy++) {
                    for (int dx = 0; dx < s[0]; dx++) {
                        boolean edge = dx == 0 || dy == 0 || dx == s[0] - 1 || dy == s[1] - 1;
                        if (edge || ((s[2] >>> ((dx * 7 + dy * 3) & 31)) & 1) == 1) {
                            image.setRGB(x + dx, y + 20 - s[1] + dy, 0);
                        }
                    }
                }
                x += s[0] + 1 + random.nextInt(4);
            }
        }
        return image;
    }

    static BufferedImage[] trioPages() {
        int[][] shapes = shapeSet(11, 12);
        BufferedImage[] pages = new BufferedImage[PAGES];
        for (int p = 0; p < PAGES; p++) {
            pages[p] = glyphPage(900, 700, 1000 + p * 37L, shapes);
        }
        return pages;
    }

    static BufferedImage solidWhite(int w, int h) {
        BufferedImage image = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        java.awt.Graphics2D g = image.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, w, h);
        g.dispose();
        return image;
    }

    static Bitmap bitmapOf(BufferedImage page) {
        return LineArt.binarize(page, LineArt.Options.defaults().method(LineArt.Method.FIXED));
    }

    static List<Bitmap> expectedBitmaps(BufferedImage[] pages) {
        List<Bitmap> out = new ArrayList<>();
        for (BufferedImage p : pages) {
            out.add(bitmapOf(p));
        }
        return out;
    }

    static PDDocument multiPage(BufferedImage[] pictures) throws IOException {
        PDDocument doc = new PDDocument();
        for (BufferedImage picture : pictures) {
            PDPage page = new PDPage(new PDRectangle(picture.getWidth() + 100, picture.getHeight() + 100));
            doc.addPage(page);
            PDImageXObject image = LosslessFactory.createFromImage(doc, picture);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.drawImage(image, 50, 50, picture.getWidth(), picture.getHeight());
            }
        }
        return doc;
    }

    static List<PDImageXObject> pageImages(PDDocument doc) throws IOException {
        List<PDImageXObject> out = new ArrayList<>();
        for (PDPage page : doc.getPages()) {
            PDImageXObject found = null;
            for (COSName name : page.getResources().getXObjectNames()) {
                if (page.getResources().getXObject(name) instanceof PDImageXObject image) {
                    found = image;
                }
            }
            assertNotNull(found, "no image on a page");
            out.add(found);
        }
        return out;
    }

    static void assertDecodesTo(PDImageXObject image, Bitmap expected) throws IOException {
        BufferedImage decoded = image.getImage();
        assertEquals(expected.width(), decoded.getWidth());
        assertEquals(expected.height(), decoded.getHeight());
        for (int y = 0; y < expected.height(); y++) {
            for (int x = 0; x < expected.width(); x++) {
                assertEquals(expected.ink(x, y), Pictures.dark(decoded.getRGB(x, y)), "at " + x + "," + y);
            }
        }
    }

    static byte[] globalsBytes(PDImageXObject image) throws IOException {
        COSDictionary parms = image.getCOSObject().getDictionaryObject(COSName.DECODE_PARMS, COSName.DP)
                instanceof COSDictionary d ? d : null;
        if (parms == null || !(parms.getDictionaryObject(COSName.JBIG2_GLOBALS) instanceof COSStream g)) {
            return null;
        }
        try (InputStream in = g.createInputStream()) {
            return in.readAllBytes();
        }
    }

    static long standaloneTotal(List<Bitmap> bitmaps) {
        long total = 0;
        for (Bitmap b : bitmaps) {
            total += Codecs.jbig2(b).data().length;
        }
        return total;
    }

    /** Segments as {number, type, page, dataLength} for streams this encoder writes. */
    static List<int[]> segments(byte[] data) {
        List<int[]> out = new ArrayList<>();
        int at = 0;
        while (at + 11 <= data.length) {
            int number = (int) (((data[at] & 0xFFL) << 24) | ((data[at + 1] & 0xFFL) << 16)
                    | ((data[at + 2] & 0xFFL) << 8) | (data[at + 3] & 0xFFL));
            int type = data[at + 4] & 0x3F;
            int count = (data[at + 5] & 0xFF) >>> 5;
            at += 5;
            at += 1;
            if (count == 7) {
                throw new AssertionError("extended referred count in test stream");
            }
            int refSize = number <= 256 ? 1 : number <= 65536 ? 2 : 4;
            at += count * refSize;
            int page = data[at] & 0xFF;
            at += 1;
            long length = ((data[at] & 0xFFL) << 24) | ((data[at + 1] & 0xFFL) << 16)
                    | ((data[at + 2] & 0xFFL) << 8) | (data[at + 3] & 0xFFL);
            at += 4;
            out.add(new int[] {number, type, page, (int) length});
            at += (int) length;
        }
        return out;
    }

    @Test
    void sharedCensusEncodesSmallerAndDecodesExactly() throws IOException {
        List<Bitmap> bitmaps = expectedBitmaps(trioPages());
        Jbig2Symbols.Census census = new Jbig2Symbols.Census();
        for (Bitmap b : bitmaps) {
            census.add(b);
        }
        Jbig2Symbols.Shared shared = census.finish();
        assertNotNull(shared, "repeated glyphs across pages should yield a shared dictionary");
        assertTrue(shared.symbols() >= 2);
        List<int[]> globals = segments(shared.globals());
        assertEquals(1, globals.size(), globals.toString());
        assertArrayEquals(new int[] {1, 0, 0, shared.globals().length - 11}, globals.get(0));
        long sharedTotal = shared.globals().length;
        for (Bitmap bitmap : bitmaps) {
            byte[] encoded = shared.encode(bitmap);
            assertNotNull(encoded);
            for (int[] seg : segments(encoded)) {
                assertTrue(seg[1] != 0, "per-image stream must not carry its own dictionary segment");
            }
            assertTrue(segments(encoded).stream().anyMatch(s -> s[1] == 48));
            assertTrue(segments(encoded).stream().anyMatch(s -> s[1] == 6));
            sharedTotal += encoded.length;
            assertDecodesTo(sharedImage(bitmap, encoded, shared.globals()), bitmap);
        }
        long standalone = standaloneTotal(bitmaps);
        assertTrue(sharedTotal < standalone, sharedTotal + " >= " + standalone);
    }

    static PDImageXObject sharedImage(Bitmap bitmap, byte[] data, byte[] globals) throws IOException {
        PDDocument doc = new PDDocument();
        PDPage page = new PDPage(new PDRectangle(bitmap.width() + 100, bitmap.height() + 100));
        doc.addPage(page);
        COSStream stream = doc.getDocument().createCOSStream();
        stream.setItem(COSName.TYPE, COSName.XOBJECT);
        stream.setItem(COSName.SUBTYPE, COSName.IMAGE);
        stream.setInt(COSName.WIDTH, bitmap.width());
        stream.setInt(COSName.HEIGHT, bitmap.height());
        stream.setInt(COSName.BITS_PER_COMPONENT, 1);
        stream.setItem(COSName.COLORSPACE, COSName.DEVICEGRAY);
        stream.setItem(COSName.FILTER, COSName.JBIG2_DECODE);
        if (globals != null) {
            COSStream g = doc.getDocument().createCOSStream();
            try (OutputStream os = g.createRawOutputStream()) {
                os.write(globals);
            }
            COSDictionary parms = new COSDictionary();
            parms.setItem(COSName.JBIG2_GLOBALS, g);
            stream.setItem(COSName.DECODE_PARMS, parms);
        }
        try (OutputStream os = stream.createRawOutputStream()) {
            os.write(data);
        }
        PDImageXObject image = new PDImageXObject(new PDStream(stream), null);
        try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
            cs.drawImage(image, 50, 50, bitmap.width(), bitmap.height());
        }
        PDDocument reloaded = Pictures.reload(doc);
        return pageImages(reloaded).get(0);
    }

    @Test
    void lineArtConversionSharesOneGlobalsStreamAcrossPages() throws IOException {
        BufferedImage[] pages = trioPages();
        List<Bitmap> expected = expectedBitmaps(pages);
        LineArt.Options options = LineArt.Options.defaults().method(LineArt.Method.FIXED)
                .codec(LineArt.Codec.JBIG2);
        PDDocument doc = multiPage(pages);
        LineArt.Result result = LineArt.convert(doc, options);
        assertEquals(PAGES, result.converted(), result.toString());
        long standalone = standaloneTotal(expected);
        assertTrue(result.bytesAfter() < standalone, result.bytesAfter() + " against " + standalone);
        try (PDDocument reloaded = Pictures.reload(doc)) {
            List<PDImageXObject> images = pageImages(reloaded);
            assertEquals(PAGES, images.size());
            byte[] firstGlobals = null;
            for (int i = 0; i < images.size(); i++) {
                PDImageXObject image = images.get(i);
                assertEquals(COSName.JBIG2_DECODE, image.getCOSObject().getCOSName(COSName.FILTER));
                byte[] globals = globalsBytes(image);
                assertNotNull(globals, "page " + i + " has no JBIG2Globals");
                if (firstGlobals == null) {
                    firstGlobals = globals;
                } else {
                    assertArrayEquals(firstGlobals, globals, "page " + i + " globals differ");
                }
                assertDecodesTo(image, expected.get(i));
            }
            List<int[]> globalsSegments = segments(firstGlobals);
            assertEquals(1, globalsSegments.size());
            assertEquals(0, globalsSegments.get(0)[1], "globals segment is not a symbol dictionary");
            assertEquals(0, globalsSegments.get(0)[2], "globals segment is not page 0");
        }
    }

    @Test
    void singlePageStaysStandalone() throws IOException {
        BufferedImage[] pages = {trioPages()[0]};
        LineArt.Options options = LineArt.Options.defaults().method(LineArt.Method.FIXED)
                .codec(LineArt.Codec.JBIG2);
        PDDocument doc = multiPage(pages);
        LineArt.Result result = LineArt.convert(doc, options);
        assertEquals(1, result.converted(), result.toString());
        try (PDDocument reloaded = Pictures.reload(doc)) {
            PDImageXObject image = pageImages(reloaded).get(0);
            assertEquals(COSName.JBIG2_DECODE, image.getCOSObject().getCOSName(COSName.FILTER));
            assertNull(globalsBytes(image));
            assertDecodesTo(image, expectedBitmaps(pages).get(0));
        }
    }

    @Test
    void disjointGlyphSetsNeverGrowTheDocument() throws IOException {
        BufferedImage[] pages = new BufferedImage[3];
        for (int i = 0; i < pages.length; i++) {
            pages[i] = glyphPage(900, 700, 2000 + i * 53L, shapeSet(100 + i, 12));
        }
        List<Bitmap> expected = expectedBitmaps(pages);
        LineArt.Options options = LineArt.Options.defaults().method(LineArt.Method.FIXED)
                .codec(LineArt.Codec.JBIG2);
        PDDocument doc = multiPage(pages);
        LineArt.Result result = LineArt.convert(doc, options);
        assertEquals(3, result.converted(), result.toString());
        long standalone = standaloneTotal(expected);
        assertTrue(result.bytesAfter() <= standalone, result.bytesAfter() + " > " + standalone);
        try (PDDocument reloaded = Pictures.reload(doc)) {
            List<PDImageXObject> images = pageImages(reloaded);
            for (int i = 0; i < images.size(); i++) {
                assertDecodesTo(images.get(i), expected.get(i));
            }
        }
    }

    static Bitmap singletonBitmap(int offset) {
        BufferedImage image = solidWhite(560, 300);
        for (int i = 0; i < 12; i++) {
            int w = 3 + offset + i * 2;
            int h = 5 + i * 3;
            int x = 10 + (i % 4) * 90;
            int y = 10 + (i / 4) * 80;
            for (int dy = 0; dy < h; dy++) {
                for (int dx = 0; dx < w; dx++) {
                    image.setRGB(x + dx, y + dy, 0);
                }
            }
        }
        return bitmapOf(image);
    }

    @Test
    void censusWithoutRepeatsYieldsNoSharedDictionary() {
        Jbig2Symbols.Census census = new Jbig2Symbols.Census();
        census.add(singletonBitmap(0));
        census.add(singletonBitmap(100));
        assertNull(census.finish());
    }

    private static COSStream greyJbig2Image(PDDocument doc, byte[] data, byte[] globals) throws IOException {
        COSStream stream = doc.getDocument().createCOSStream();
        stream.setItem(COSName.TYPE, COSName.XOBJECT);
        stream.setItem(COSName.SUBTYPE, COSName.IMAGE);
        stream.setInt(COSName.WIDTH, 64);
        stream.setInt(COSName.HEIGHT, 64);
        stream.setInt(COSName.BITS_PER_COMPONENT, 1);
        stream.setItem(COSName.COLORSPACE, COSName.DEVICEGRAY);
        try (OutputStream os = stream.createRawOutputStream()) {
            os.write(data);
        }
        stream.setItem(COSName.FILTER, COSName.JBIG2_DECODE);
        if (globals != null) {
            COSStream g = doc.getDocument().createCOSStream();
            try (OutputStream os = g.createRawOutputStream()) {
                os.write(globals);
            }
            COSDictionary parms = new COSDictionary();
            parms.setItem(COSName.JBIG2_GLOBALS, g);
            stream.setItem(COSName.DECODE_PARMS, parms);
        }
        PDPage page = new PDPage(new PDRectangle(200, 200));
        doc.addPage(page);
        PDResources resources = new PDResources();
        COSDictionary xobjects = new COSDictionary();
        xobjects.setItem(COSName.getPDFName("Im0"), stream);
        resources.getCOSObject().setItem(COSName.XOBJECT, xobjects);
        page.setResources(resources);
        COSStream content = doc.getDocument().createCOSStream();
        try (OutputStream os = content.createOutputStream()) {
            os.write("q 200 0 0 200 0 0 cm /Im0 Do Q".getBytes(StandardCharsets.ISO_8859_1));
        }
        page.getCOSObject().setItem(COSName.CONTENTS, content);
        return stream;
    }

    private static byte[] rawBytes(COSStream stream) throws IOException {
        try (InputStream in = stream.createRawInputStream()) {
            return in.readAllBytes();
        }
    }

    @Test
    void hugeGlobalsPageLeavesTheImageAlone() throws IOException {
        Bitmap small = bitmapOf(solidWhite(64, 64));
        byte[] valid = Jbig2Generic.encode(small);
        ByteArrayOutputStream globals = new ByteArrayOutputStream();
        globals.writeBytes(new byte[] {0, 0, 0, 0, 0x30, 0, 1, 0, 0, 0, 19});
        globals.writeBytes(new byte[] {0, 0, (byte) 0xEA, 0x60, 0, 0, (byte) 0xEA, 0x60});
        globals.writeBytes(new byte[11]);
        try (PDDocument doc = new PDDocument()) {
            COSStream stream = greyJbig2Image(doc, valid, globals.toByteArray());
            LineArt.Result result = LineArt.convert(doc,
                    LineArt.Options.defaults().method(LineArt.Method.FIXED).codec(LineArt.Codec.JBIG2));
            assertEquals(0, result.converted(), result.toString());
            assertEquals(1, result.warnings().size(), result.toString());
            assertTrue(result.warnings().get(0).contains("decodes to far more data"), result.toString());
            assertArrayEquals(valid, rawBytes(stream));
        }
    }

    @Test
    void truncatedGlobalsLeaveTheImageAlone() throws IOException {
        Bitmap small = bitmapOf(solidWhite(64, 64));
        byte[] valid = Jbig2Generic.encode(small);
        byte[] globals = new byte[] {0, 0, 0, 1, 0, 0, 1, 0, 0x7F, (byte) 0xFF, (byte) 0xFF};
        try (PDDocument doc = new PDDocument()) {
            COSStream stream = greyJbig2Image(doc, valid, globals);
            LineArt.Result result = LineArt.convert(doc,
                    LineArt.Options.defaults().method(LineArt.Method.FIXED).codec(LineArt.Codec.JBIG2));
            assertEquals(0, result.converted(), result.toString());
            assertArrayEquals(valid, rawBytes(stream));
        }
    }

    @Test
    void pathConversionSharesGlobalsThroughSave() throws IOException {
        List<Bitmap> expected = expectedBitmaps(trioPages());
        Path dir = Files.createTempDirectory("jbig2shared");
        Path in = dir.resolve("in.pdf");
        Path out = dir.resolve("out.pdf");
        try (PDDocument doc = multiPage(trioPages()); OutputStream os = Files.newOutputStream(in)) {
            doc.save(os);
        }
        LineArt.Options options = LineArt.Options.defaults().method(LineArt.Method.FIXED)
                .codec(LineArt.Codec.JBIG2);
        LineArt.Result result = LineArt.convert(in, out, options);
        assertEquals(PAGES, result.converted(), result.toString());
        assertTrue(result.bytesAfter() < standaloneTotal(expected),
                result.bytesAfter() + " against " + standaloneTotal(expected));
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            List<PDImageXObject> images = pageImages(doc);
            assertEquals(PAGES, images.size());
            byte[] first = null;
            for (int i = 0; i < images.size(); i++) {
                byte[] globals = globalsBytes(images.get(i));
                assertNotNull(globals, "page " + i);
                if (first == null) {
                    first = globals;
                } else {
                    assertArrayEquals(first, globals, "page " + i);
                }
                assertDecodesTo(images.get(i), expected.get(i));
            }
        }
    }

    @Test
    void synthTrioRoundTrips() throws IOException {
        List<Bitmap> expected = expectedBitmaps(trioPages());
        byte[] inputBytes;
        try (InputStream in = getClass().getResourceAsStream("/synth/jbig2-symbols/input.pdf")) {
            assertNotNull(in, "synth input.pdf missing");
            inputBytes = in.readAllBytes();
        }
        byte[] outputBytes;
        try (InputStream in = getClass().getResourceAsStream("/synth/jbig2-symbols/output.pdf")) {
            assertNotNull(in, "synth output.pdf missing");
            outputBytes = in.readAllBytes();
        }
        try (PDDocument doc = Loader.loadPDF(inputBytes)) {
            List<PDImageXObject> images = pageImages(doc);
            assertEquals(PAGES, images.size());
            for (int i = 0; i < images.size(); i++) {
                assertNull(globalsBytes(images.get(i)));
                Bitmap got = LineArt.binarize(images.get(i).getImage(),
                        LineArt.Options.defaults().method(LineArt.Method.FIXED));
                assertEquals(expected.get(i), got, "input page " + i);
            }
        }
        try (PDDocument doc = Loader.loadPDF(outputBytes)) {
            List<PDImageXObject> images = pageImages(doc);
            assertEquals(PAGES, images.size());
            byte[] first = null;
            for (int i = 0; i < images.size(); i++) {
                assertEquals(COSName.JBIG2_DECODE, images.get(i).getCOSObject().getCOSName(COSName.FILTER));
                byte[] globals = globalsBytes(images.get(i));
                assertNotNull(globals, "output page " + i);
                if (first == null) {
                    first = globals;
                } else {
                    assertArrayEquals(first, globals);
                }
                assertDecodesTo(images.get(i), expected.get(i));
            }
        }
        try (PDDocument doc = Loader.loadPDF(inputBytes)) {
            LineArt.Result result = LineArt.convert(doc, LineArt.Options.defaults()
                    .method(LineArt.Method.FIXED).codec(LineArt.Codec.JBIG2));
            assertEquals(PAGES, result.converted(), result.toString());
            try (PDDocument reloaded = Pictures.reload(doc)) {
                List<PDImageXObject> images = pageImages(reloaded);
                for (int i = 0; i < images.size(); i++) {
                    assertNotNull(globalsBytes(images.get(i)), "page " + i);
                    assertDecodesTo(images.get(i), expected.get(i));
                }
            }
        }
    }
}

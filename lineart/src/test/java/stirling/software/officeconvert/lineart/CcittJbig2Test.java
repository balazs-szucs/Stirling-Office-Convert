package stirling.software.officeconvert.lineart;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSInteger;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.graphics.image.CCITTFactory;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.junit.jupiter.api.Test;

class CcittJbig2Test {

    @Test
    void faithfulGroup4ScanBecomesSmallerJbig2WithIdenticalPixels() throws IOException {
        Bitmap bitmap = glyphsBitmap(1200, 900, 11);
        int g4Length = Codecs.g4(bitmap).data().length;
        int jbig2Length = Codecs.jbig2(bitmap).data().length;
        assertTrue(jbig2Length < g4Length, "probe premise: JBIG2 " + jbig2Length + " !< G4 " + g4Length);
        try (PDDocument doc = ccittDocument(bitmap)) {
            assertEquals(g4Length, Pictures.firstImage(doc).getCOSObject().getLength());
            LineArt.Result result = LineArt.convert(doc, LineArt.Options.defaults());
            assertEquals(1, result.converted(), result.toString());
            assertEquals(Integer.valueOf(1), result.codecs().get(LineArt.Codec.JBIG2), result.toString());
            assertTrue(result.bytesAfter() < result.bytesBefore(), result.toString());
            COSStream stream = Pictures.firstImage(doc).getCOSObject();
            assertEquals(COSName.JBIG2_DECODE, stream.getCOSName(COSName.FILTER));
            assertEquals(jbig2Length, stream.getLength());
            assertTrue(doc.getVersion() >= 1.4f);
            assertPixels(bitmap, Pictures.firstImage(doc).getOpaqueImage(null, 1));
        }
    }

    @Test
    void synthTrioInputConvertsToSmallerJbig2Output() throws IOException {
        byte[] input = resource("/synth/ccitt-jbig2/input.pdf");
        byte[] output = resource("/synth/ccitt-jbig2/output.pdf");
        assertNotNull(resource("/synth/ccitt-jbig2/README.txt"));
        boolean[][] expected;
        long inputStreamLength;
        try (PDDocument doc = Loader.loadPDF(input)) {
            PDImageXObject image = Pictures.firstImage(doc);
            assertEquals(COSName.CCITTFAX_DECODE, image.getCOSObject().getCOSName(COSName.FILTER));
            inputStreamLength = image.getCOSObject().getLength();
            expected = darkPixels(image.getOpaqueImage(null, 1));
        }
        try (PDDocument doc = Loader.loadPDF(input)) {
            LineArt.Result result = LineArt.convert(doc, LineArt.Options.defaults());
            assertEquals(1, result.converted(), result.toString());
            PDImageXObject image = Pictures.firstImage(doc);
            assertEquals(COSName.JBIG2_DECODE, image.getCOSObject().getCOSName(COSName.FILTER));
            assertTrue(image.getCOSObject().getLength() < inputStreamLength,
                    image.getCOSObject().getLength() + " !< " + inputStreamLength);
            assertPixels(expected, image.getOpaqueImage(null, 1));
        }
        try (PDDocument doc = Loader.loadPDF(output)) {
            PDImageXObject image = Pictures.firstImage(doc);
            assertEquals(COSName.JBIG2_DECODE, image.getCOSObject().getCOSName(COSName.FILTER));
            assertTrue(image.getCOSObject().getLength() < inputStreamLength);
            assertPixels(expected, image.getOpaqueImage(null, 1));
        }
        assertTrue(output.length < input.length, output.length + " !< " + input.length);
    }

    @Test
    void group4WithWrongColumnsIsLeftExactlyAsItWas() throws IOException {
        Bitmap bitmap = glyphsBitmap(600, 450, 11);
        try (PDDocument doc = new PDDocument()) {
            COSStream stream = manualCcitt(doc, bitmap, Codecs.g4(bitmap).data(), 1728, bitmap.height());
            pageWith(doc, stream, bitmap);
            byte[] before = raw(stream);
            LineArt.Result result = LineArt.convert(doc, LineArt.Options.defaults());
            assertEquals(0, result.converted(), result.toString());
            assertEquals(COSName.CCITTFAX_DECODE, stream.getCOSName(COSName.FILTER));
            assertArrayEquals(before, raw(stream));
            assertTrue(result.warnings().stream().anyMatch(w -> w.contains("could not be decoded faithfully")),
                    result.warnings().toString());
        }
    }

    @Test
    void truncatedGroup4IsLeftExactlyAsItWas() throws IOException {
        Bitmap bitmap = glyphsBitmap(600, 450, 11);
        byte[] g4 = Codecs.g4(bitmap).data();
        try (PDDocument doc = new PDDocument()) {
            COSStream stream = manualCcitt(doc, bitmap, Arrays.copyOf(g4, g4.length / 2), bitmap.width(),
                    bitmap.height());
            pageWith(doc, stream, bitmap);
            byte[] before = raw(stream);
            LineArt.Result result = LineArt.convert(doc, LineArt.Options.defaults());
            assertEquals(0, result.converted(), result.toString());
            assertEquals(COSName.CCITTFAX_DECODE, stream.getCOSName(COSName.FILTER));
            assertArrayEquals(before, raw(stream));
            assertTrue(result.warnings().stream().anyMatch(w -> w.contains("could not be decoded faithfully")),
                    result.warnings().toString());
        }
    }

    @Test
    void edgesMethodStillKeepsFaithfulGroup4Pixels() throws IOException {
        Bitmap bitmap = glyphsBitmap(600, 450, 11);
        try (PDDocument doc = ccittDocument(bitmap)) {
            LineArt.Result result = LineArt.convert(doc, LineArt.Options.imageMagickEdges(1));
            assertEquals(1, result.converted(), result.toString());
            assertEquals(COSName.JBIG2_DECODE, Pictures.firstImage(doc).getCOSObject().getCOSName(COSName.FILTER));
            assertPixels(bitmap, Pictures.firstImage(doc).getOpaqueImage(null, 1));
        }
    }

    @Test
    void inlineGroup4BecomesJbig2WithIdenticalPixels() throws IOException {
        Bitmap bitmap = glyphsBitmap(600, 450, 11);
        byte[] g4 = Codecs.g4(bitmap).data();
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(new PDRectangle(bitmap.width(), bitmap.height()));
            doc.addPage(page);
            page.setResources(new PDResources());
            ByteArrayOutputStream content = new ByteArrayOutputStream();
            content.write("q 600 0 0 450 0 0 cm BI /W 600 /H 450 /BPC 1 /CS /G /F /CCF /DP <</K -1 /Columns 600 /Rows 450>> ID "
                    .getBytes(StandardCharsets.ISO_8859_1));
            content.write(g4);
            content.write("\nEI Q".getBytes(StandardCharsets.ISO_8859_1));
            PDStream stream = new PDStream(doc);
            try (OutputStream os = stream.createOutputStream()) {
                os.write(content.toByteArray());
            }
            page.setContents(stream);
            long beforeLength = content.size();
            LineArt.Result result = LineArt.convert(doc, LineArt.Options.defaults());
            assertEquals(1, result.converted(), result.toString());
            String after = new String(doc.getPage(0).getContents().readAllBytes(), StandardCharsets.ISO_8859_1);
            assertTrue(after.contains("JBIG2Decode"), "inline image was not transcoded to JBIG2");
            assertTrue(after.length() < beforeLength, after.length() + " !< " + beforeLength);
            BufferedImage rendered = new org.apache.pdfbox.rendering.PDFRenderer(doc).renderImage(0, 1);
            assertPixels(bitmap, rendered);
        }
    }

    @Test
    void transcodeApiTouchesOnlyFaithfulGroup4() throws IOException {
        Bitmap bitmap = glyphsBitmap(600, 450, 11);
        try (PDDocument doc = ccittDocument(bitmap)) {
            PDImageXObject other = org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory.createFromImage(doc,
                    Pictures.drawing(120, 90, java.awt.Color.BLACK, java.awt.Color.WHITE, 4));
            try (PDPageContentStream cs = new PDPageContentStream(doc, doc.getPage(0))) {
                cs.drawImage(other, 0, 500, 120, 90);
            }
            byte[] otherBefore = raw(other.getCOSObject());
            List<COSStream> changed = LineArt.transcodeCcittG4ToJbig2(doc);
            assertEquals(1, changed.size());
            assertEquals(COSName.JBIG2_DECODE, changed.get(0).getCOSName(COSName.FILTER));
            assertArrayEquals(otherBefore, raw(other.getCOSObject()));
            assertPixels(bitmap, Pictures.firstImage(doc).getOpaqueImage(null, 1));
        }
    }

    @Test
    void transcodeApiLeavesPre14DocumentsAlone() throws IOException {
        Bitmap bitmap = glyphsBitmap(600, 450, 11);
        // PDFBox refuses version downgrades in memory, so stamp a 1.3 header on the saved bytes.
        java.io.ByteArrayOutputStream saved = new java.io.ByteArrayOutputStream();
        try (PDDocument doc = ccittDocument(bitmap)) {
            doc.save(saved);
        }
        byte[] bytes = saved.toByteArray();
        String head = new String(bytes, 0, 16, java.nio.charset.StandardCharsets.ISO_8859_1);
        int at = head.indexOf("%PDF-");
        assertTrue(at >= 0, head);
        System.arraycopy("1.3".getBytes(java.nio.charset.StandardCharsets.ISO_8859_1), 0, bytes, at + 5, 3);
        try (PDDocument doc = Loader.loadPDF(bytes)) {
            assertEquals(1.3f, doc.getVersion(), 0.01f);
            List<COSStream> changed = LineArt.transcodeCcittG4ToJbig2(doc);
            assertTrue(changed.isEmpty(), changed.toString());
            assertEquals(COSName.CCITTFAX_DECODE,
                    Pictures.firstImage(doc).getCOSObject().getCOSName(COSName.FILTER));
            assertPixels(bitmap, Pictures.firstImage(doc).getOpaqueImage(null, 1));
        }
    }

    @Test
    void group4ThatWouldGrowAsJbig2IsLeftAloneByTheApi() throws IOException {
        // Random noise compresses better as Group 4 than as JBIG2 here; pixels must survive either way.
        BufferedImage noise = new BufferedImage(257, 129, BufferedImage.TYPE_INT_RGB);
        java.util.Random random = new java.util.Random(7);
        for (int y = 0; y < noise.getHeight(); y++) {
            for (int x = 0; x < noise.getWidth(); x++) {
                noise.setRGB(x, y, random.nextBoolean() ? 0 : 0xFFFFFF);
            }
        }
        Bitmap bitmap = LineArt.binarize(noise, LineArt.Options.defaults().method(LineArt.Method.FIXED));
        boolean smaller = Codecs.jbig2(bitmap).data().length < Codecs.g4(bitmap).data().length;
        try (PDDocument doc = ccittDocument(bitmap)) {
            long before = Pictures.firstImage(doc).getCOSObject().getLength();
            List<COSStream> changed = LineArt.transcodeCcittG4ToJbig2(doc);
            assertEquals(smaller ? 1 : 0, changed.size());
            if (smaller) {
                assertTrue(Pictures.firstImage(doc).getCOSObject().getLength() < before);
            }
            assertPixels(bitmap, Pictures.firstImage(doc).getOpaqueImage(null, 1));
        }
    }

    static Bitmap glyphsBitmap(int w, int h, long seed) throws IOException {
        return LineArt.binarize(CodecsTest.glyphs(w, h, seed),
                LineArt.Options.defaults().method(LineArt.Method.FIXED));
    }

    static PDDocument ccittDocument(Bitmap bitmap) throws IOException {
        PDDocument doc = new PDDocument();
        PDImageXObject image = CCITTFactory.createFromImage(doc, bitmap.toImage());
        PDPage page = new PDPage(new PDRectangle(bitmap.width(), bitmap.height()));
        doc.addPage(page);
        PDResources resources = new PDResources();
        resources.put(COSName.getPDFName("Im1"), image);
        page.setResources(resources);
        try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
            cs.drawImage(image, 0, 0, bitmap.width(), bitmap.height());
        }
        return doc;
    }

    static COSStream manualCcitt(PDDocument doc, Bitmap bitmap, byte[] data, int columns, int rows)
            throws IOException {
        COSStream stream = doc.getDocument().createCOSStream();
        stream.setItem(COSName.TYPE, COSName.XOBJECT);
        stream.setItem(COSName.SUBTYPE, COSName.IMAGE);
        stream.setInt(COSName.WIDTH, bitmap.width());
        stream.setInt(COSName.HEIGHT, bitmap.height());
        stream.setInt(COSName.BITS_PER_COMPONENT, 1);
        stream.setItem(COSName.COLORSPACE, COSName.DEVICEGRAY);
        stream.setItem(COSName.FILTER, COSName.CCITTFAX_DECODE);
        COSDictionary parms = new COSDictionary();
        parms.setInt(COSName.K, -1);
        parms.setInt(COSName.COLUMNS, columns);
        parms.setInt(COSName.ROWS, rows);
        stream.setItem(COSName.DECODE_PARMS, parms);
        try (OutputStream os = stream.createRawOutputStream()) {
            os.write(data);
        }
        return stream;
    }

    static void pageWith(PDDocument doc, COSStream stream, Bitmap bitmap) throws IOException {
        PDPage page = new PDPage(new PDRectangle(bitmap.width(), bitmap.height()));
        doc.addPage(page);
        PDResources resources = new PDResources();
        resources.put(COSName.getPDFName("Im1"), new PDImageXObject(new PDStream(stream), resources));
        page.setResources(resources);
        PDImageXObject image = new PDImageXObject(new PDStream(stream), resources);
        try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
            cs.drawImage(image, 0, 0, bitmap.width(), bitmap.height());
        }
    }

    static byte[] raw(COSStream stream) throws IOException {
        try (var in = stream.createRawInputStream()) {
            return in.readAllBytes();
        }
    }

    static byte[] resource(String path) throws IOException {
        try (InputStream in = CcittJbig2Test.class.getResourceAsStream(path)) {
            assertNotNull(in, path);
            return in.readAllBytes();
        }
    }

    static boolean[][] darkPixels(BufferedImage image) {
        boolean[][] dark = new boolean[image.getHeight()][image.getWidth()];
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                dark[y][x] = Pictures.dark(image.getRGB(x, y));
            }
        }
        return dark;
    }

    static void assertPixels(Bitmap bitmap, BufferedImage image) {
        assertEquals(bitmap.width(), image.getWidth());
        assertEquals(bitmap.height(), image.getHeight());
        for (int y = 0; y < bitmap.height(); y++) {
            for (int x = 0; x < bitmap.width(); x++) {
                assertEquals(bitmap.ink(x, y), Pictures.dark(image.getRGB(x, y)), "at " + x + "," + y);
            }
        }
    }

    static void assertPixels(boolean[][] expected, BufferedImage image) {
        assertEquals(expected[0].length, image.getWidth());
        assertEquals(expected.length, image.getHeight());
        for (int y = 0; y < expected.length; y++) {
            for (int x = 0; x < expected[0].length; x++) {
                assertEquals(expected[y][x], Pictures.dark(image.getRGB(x, y)), "at " + x + "," + y);
            }
        }
    }
}

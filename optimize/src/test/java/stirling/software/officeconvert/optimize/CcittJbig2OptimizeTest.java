package stirling.software.officeconvert.optimize;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.awt.image.DataBufferByte;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Random;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.graphics.image.CCITTFactory;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CcittJbig2OptimizeTest {

    @TempDir
    Path dir;

    @Test
    void faithfulGroup4IsTranscodedToSmallerJbig2() throws IOException {
        BufferedImage page = scanPage(1200, 900, 11);
        Path in = dir.resolve("scan.pdf");
        Path out = dir.resolve("scan-optimized.pdf");
        saveCcitt(in, page, null);
        long ccittLength;
        try (PDDocument doc = Loader.loadPDF(in.toFile())) {
            ccittLength = firstImage(doc).getCOSObject().getLength();
            assertEquals(COSName.CCITTFAX_DECODE, firstImage(doc).getCOSObject().getCOSName(COSName.FILTER));
        }
        PdfOptimizer.Result result = PdfOptimizer.optimize(in, out,
                PdfOptimizer.Options.defaults().ccittJbig2(true));
        assertTrue(result.rewritten(), result.toString());
        assertTrue(result.outputBytes() < result.inputBytes(), result.toString());
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            PDImageXObject image = firstImage(doc);
            assertEquals(COSName.JBIG2_DECODE, image.getCOSObject().getCOSName(COSName.FILTER));
            assertTrue(image.getCOSObject().getLength() < ccittLength,
                    image.getCOSObject().getLength() + " !< " + ccittLength);
            assertPixels(page, image.getOpaqueImage(null, 1));
        }
    }

    @Test
    void fastEffortKeepsGroup4() throws IOException {
        Path in = dir.resolve("scan.pdf");
        Path out = dir.resolve("scan-fast.pdf");
        saveCcitt(in, scanPage(600, 450, 11), null);
        PdfOptimizer.optimize(in, out,
                PdfOptimizer.Options.defaults().ccittJbig2(true).effort(PdfOptimizer.Effort.FAST));
        assertFalse(containsJbig2(out), "FAST effort transcoded to JBIG2");
    }

    @Test
    void encryptedGroup4IsKept() throws IOException {
        Path in = dir.resolve("locked.pdf");
        Path out = dir.resolve("locked-optimized.pdf");
        saveCcitt(in, scanPage(600, 450, 11), "user");
        PdfOptimizer.Result result = PdfOptimizer.optimize(in, out,
                PdfOptimizer.Options.defaults().password("user").ccittJbig2(true));
        assertFalse(containsJbig2(out), "encrypted CCITT was transcoded: " + result);
        try (PDDocument doc = Loader.loadPDF(out.toFile(), "user")) {
            assertPixels(scanPage(600, 450, 11), firstImage(doc).getOpaqueImage(null, 1));
        }
    }

    @Test
    void transcodingIsOffByDefault() throws IOException {
        Path in = dir.resolve("scan.pdf");
        Path out = dir.resolve("scan-default.pdf");
        saveCcitt(in, scanPage(1200, 900, 11), null);
        PdfOptimizer.optimize(in, out, PdfOptimizer.Options.defaults());
        assertFalse(containsJbig2(out), "CCITT was transcoded to JBIG2 without opting in");
    }

    @Test
    void documentsBelowPdf14KeepTheirGroup4Streams() throws IOException {
        Path in = dir.resolve("old-scan.pdf");
        Path out = dir.resolve("old-scan-optimized.pdf");
        saveCcitt(in, scanPage(1200, 900, 11), null, 1.3f);
        PdfOptimizer.optimize(in, out, PdfOptimizer.Options.defaults().ccittJbig2(true));
        assertFalse(containsJbig2(out), "a pre-1.4 document was transcoded to JBIG2");
    }

    private static boolean containsJbig2(Path pdf) throws IOException {
        byte[] bytes = Files.readAllBytes(pdf);
        byte[] needle = "/JBIG2Decode".getBytes(java.nio.charset.StandardCharsets.ISO_8859_1);
        outer:
        for (int i = 0; i + needle.length <= bytes.length; i++) {
            for (int j = 0; j < needle.length; j++) {
                if (bytes[i + j] != needle[j]) {
                    continue outer;
                }
            }
            return true;
        }
        return false;
    }

    private static void saveCcitt(Path file, BufferedImage page, String password) throws IOException {
        saveCcitt(file, page, password, 0);
    }

    private static void saveCcitt(Path file, BufferedImage page, String password, float version) throws IOException {
        try (PDDocument doc = new PDDocument()) {
            if (password != null) {
                var policy = new org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy("owner", password,
                        new org.apache.pdfbox.pdmodel.encryption.AccessPermission());
                policy.setEncryptionKeyLength(128);
                doc.protect(policy);
            }
            PDImageXObject image = CCITTFactory.createFromImage(doc, page);
            PDPage p = new PDPage(new PDRectangle(page.getWidth(), page.getHeight()));
            doc.addPage(p);
            PDResources resources = new PDResources();
            resources.put(COSName.getPDFName("Im1"), image);
            p.setResources(resources);
            try (PDPageContentStream cs = new PDPageContentStream(doc, p)) {
                cs.drawImage(image, 0, 0, page.getWidth(), page.getHeight());
            }
            doc.save(file.toFile());
        }
        if (version > 0) {
            byte[] bytes = Files.readAllBytes(file);
            String head = new String(bytes, 0, 16, java.nio.charset.StandardCharsets.ISO_8859_1);
            int at = head.indexOf("%PDF-");
            assertTrue(at >= 0, head);
            String stamped = String.format(java.util.Locale.ROOT, "%.1f", version);
            System.arraycopy(stamped.getBytes(java.nio.charset.StandardCharsets.ISO_8859_1), 0, bytes, at + 5, 3);
            Files.write(file, bytes);
        }
    }

    private static PDImageXObject firstImage(PDDocument doc) throws IOException {
        PDPage page = doc.getPage(0);
        for (COSName name : page.getResources().getXObjectNames()) {
            if (page.getResources().getXObject(name) instanceof PDImageXObject image) {
                return image;
            }
        }
        throw new AssertionError("no image");
    }

    private static void assertPixels(BufferedImage expected, BufferedImage actual) {
        assertEquals(expected.getWidth(), actual.getWidth());
        assertEquals(expected.getHeight(), actual.getHeight());
        for (int y = 0; y < expected.getHeight(); y++) {
            for (int x = 0; x < expected.getWidth(); x++) {
                assertEquals(dark(expected.getRGB(x, y)), dark(actual.getRGB(x, y)), "at " + x + "," + y);
            }
        }
    }

    private static boolean dark(int rgb) {
        int r = (rgb >>> 16) & 0xFF;
        int g = (rgb >>> 8) & 0xFF;
        int b = rgb & 0xFF;
        return r + g + b < 384;
    }

    /** Repeated glyph-like shapes on white, as a binary (1-bit) scan page. */
    private static BufferedImage scanPage(int w, int h, long seed) {
        BufferedImage image = new BufferedImage(w, h, BufferedImage.TYPE_BYTE_BINARY);
        byte[] data = ((DataBufferByte) image.getRaster().getDataBuffer()).getData();
        java.util.Arrays.fill(data, (byte) 0xFF); // sample 1 renders white
        var raster = image.getRaster();
        Random random = new Random(seed);
        int[][] shapes = new int[12][];
        for (int i = 0; i < shapes.length; i++) {
            shapes[i] = new int[] {3 + random.nextInt(14), 4 + random.nextInt(18), random.nextInt()};
        }
        for (int y = 2; y + 24 < h; y += 26) {
            for (int x = 1; x + 20 < w; ) {
                int[] s = shapes[random.nextInt(shapes.length)];
                for (int dy = 0; dy < s[1]; dy++) {
                    for (int dx = 0; dx < s[0]; dx++) {
                        boolean edge = dx == 0 || dy == 0 || dx == s[0] - 1 || dy == s[1] - 1;
                        if (edge || ((s[2] >>> ((dx * 7 + dy * 3) & 31)) & 1) == 1) {
                            raster.setSample(x + dx, y + 20 - s[1] + dy, 0, 0);
                        }
                    }
                }
                x += s[0] + 1 + random.nextInt(4);
            }
            if (random.nextInt(3) == 0) {
                raster.setSample(random.nextInt(w), y + 22, 0, 0);
            }
        }
        // touch data so the buffer is not optimized away in spirit
        assertTrue(data.length > 0);
        return image;
    }
}

package stirling.software.officeconvert.optimize;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.zip.Deflater;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSObjectKey;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class XObjectDedupTest {

    @TempDir
    Path dir;

    private static final PdfOptimizer.Options REWRITE = PdfOptimizer.Options.defaults().alwaysRewrite(true);

    private static byte[] gradient(int width, int height) {
        byte[] pixels = new byte[width * height * 3];
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int at = (y * width + x) * 3;
                pixels[at] = (byte) (x * 4 + y);
                pixels[at + 1] = (byte) (x + y * 2);
                pixels[at + 2] = (byte) (255 - x * 2);
            }
        }
        return pixels;
    }

    private static byte[] flate(byte[] data) {
        return Deflate.zlib(data, 9, Deflater.DEFAULT_STRATEGY);
    }

    private RawPdf doc(String[] dicts, byte[][] streams) {
        StringBuilder resources = new StringBuilder();
        StringBuilder content = new StringBuilder();
        for (int i = 0; i < dicts.length; i++) {
            resources.append("/Im").append(i + 1).append(' ').append(5 + i).append(" 0 R");
            content.append("q 10 0 0 10 0 ").append(i * 15).append(" cm /Im").append(i + 1).append(" Do Q\n");
        }
        RawPdf r = new RawPdf();
        r.add("<</Type/Catalog/Pages 2 0 R>>");
        r.add("<</Type/Pages/Kids[3 0 R]/Count 1>>");
        r.add("<</Type/Page/Parent 2 0 R/MediaBox[0 0 200 200]/Resources<</XObject<<"
                + resources + ">>>>/Contents 4 0 R>>");
        r.add(RawPdf.stream("", content.toString()));
        for (int i = 0; i < dicts.length; i++) {
            r.objects.add(RawPdf.stream(dicts[i], streams[i]));
        }
        return r;
    }

    private static Map<String, COSObjectKey> xobjectKeys(Path pdf) throws IOException {
        Map<String, COSObjectKey> keys = new HashMap<>();
        try (PDDocument document = Loader.loadPDF(pdf.toFile())) {
            for (COSName name : document.getPage(0).getResources().getXObjectNames()) {
                PDImageXObject image = (PDImageXObject) document.getPage(0).getResources().getXObject(name);
                keys.put(name.getName(), image.getCOSObject().getKey());
            }
        }
        return keys;
    }

    private static byte[] decoded(Path pdf, String name) throws IOException {
        try (PDDocument document = Loader.loadPDF(pdf.toFile())) {
            PDImageXObject image = (PDImageXObject) document.getPage(0).getResources()
                    .getXObject(COSName.getPDFName(name));
            COSStream stream = image.getCOSObject();
            try (var in = stream.createInputStream()) {
                return in.readAllBytes();
            }
        }
    }

    @Test
    void duplicateImagesDifferingOnlyInDictOrderMerge() throws Exception {
        byte[] comp = flate(gradient(64, 64));
        String[] dicts = {
            "/Type/XObject/Subtype/Image/Width 64/Height 64/ColorSpace/DeviceRGB/BitsPerComponent 8/Filter/FlateDecode",
            "/Filter/FlateDecode/BitsPerComponent 8/ColorSpace/DeviceRGB/Height 64/Width 64/Subtype/Image/Type/XObject",
            "/Width 64/Type/XObject/Height 64/Subtype/Image/BitsPerComponent 8/ColorSpace/DeviceRGB/Filter/FlateDecode",
            "/Height 64/Width 64/ColorSpace/DeviceRGB/Type/XObject/Subtype/Image/Filter/FlateDecode/BitsPerComponent 8/Interpolate false",
        };
        String[] ten = new String[10];
        byte[][] streams = new byte[10][];
        for (int i = 0; i < 10; i++) {
            ten[i] = dicts[i % dicts.length];
            streams[i] = comp;
        }
        Path in = doc(ten, streams).write(dir, "permuted");
        Path out = dir.resolve("permuted-out.pdf");
        PdfOptimizer.Result result = PdfOptimizer.optimize(in, out, REWRITE);
        assertEquals(1, Pages.streams(out, "Image"), "ten identical images are stored once");
        assertTrue(result.mergedObjects() >= 9, "merged " + result.mergedObjects());
        assertTrue(result.outputBytes() < Files.size(in) / 2, result.outputBytes() + " of " + Files.size(in));
        assertEquals(1, new HashSet<>(xobjectKeys(out).values()).size(),
                "every Do name draws the one stored image");
        Pages.assertSameRendering(in, out);
    }

    @Test
    void duplicateImagesWithAbbreviatedKeysMerge() throws Exception {
        byte[] pixels = gradient(64, 64);
        String[] dicts = {
            "/Type/XObject/Subtype/Image/Width 64/Height 64/ColorSpace/DeviceRGB/BitsPerComponent 8",
            "/Type/XObject/Subtype/Image/W 64/H 64/CS/RGB/BPC 8",
            "/BPC 8/H 64/Type/XObject/CS/DeviceRGB/Subtype/Image/W 64/Interpolate false",
        };
        String[] nine = new String[9];
        byte[][] streams = new byte[9][];
        for (int i = 0; i < 9; i++) {
            nine[i] = dicts[i % dicts.length];
            streams[i] = pixels;
        }
        Path in = doc(nine, streams).write(dir, "abbreviated");
        Path out = dir.resolve("abbreviated-out.pdf");
        PdfOptimizer.Result result = PdfOptimizer.optimize(in, out, REWRITE);
        assertEquals(1, Pages.streams(out, "Image"), "abbreviated and long image keys describe one image");
        assertTrue(result.mergedObjects() >= 8, "merged " + result.mergedObjects());
        assertEquals(1, new HashSet<>(xobjectKeys(out).values()).size());
        assertArrayEquals(pixels, decoded(out, "Im1"));
        try (PDDocument document = Loader.loadPDF(out.toFile())) {
            PDImageXObject image = (PDImageXObject) document.getPage(0).getResources()
                    .getXObject(COSName.getPDFName("Im1"));
            assertEquals(64, image.getWidth());
            assertEquals(64, image.getHeight());
        }
    }

    @Test
    void nearDuplicateImagesWithDifferentColourSpaceStaySeparate() throws Exception {
        byte[] comp = flate(gradient(64, 64));
        String rgb = "/Type/XObject/Subtype/Image/Width 64/Height 64/ColorSpace/DeviceRGB/BitsPerComponent 8/Filter/FlateDecode";
        String gray = "/Type/XObject/Subtype/Image/Width 64/Height 64/ColorSpace/DeviceGray/BitsPerComponent 8/Filter/FlateDecode";
        String[] dicts = new String[10];
        byte[][] streams = new byte[10][];
        for (int i = 0; i < 10; i++) {
            dicts[i] = i < 5 ? rgb : gray;
            streams[i] = comp;
        }
        Path in = doc(dicts, streams).write(dir, "near-duplicate");
        Path out = dir.resolve("near-duplicate-out.pdf");
        PdfOptimizer.Result result = PdfOptimizer.optimize(in, out, REWRITE);
        assertEquals(2, Pages.streams(out, "Image"), "the colour space is part of an image's identity");
        assertTrue(result.mergedObjects() >= 8, "merged " + result.mergedObjects());
        Map<String, COSObjectKey> keys = xobjectKeys(out);
        Set<COSObjectKey> rgbKeys = new HashSet<>();
        Set<COSObjectKey> grayKeys = new HashSet<>();
        for (int i = 1; i <= 5; i++) {
            rgbKeys.add(keys.get("Im" + i));
        }
        for (int i = 6; i <= 10; i++) {
            grayKeys.add(keys.get("Im" + i));
        }
        assertEquals(1, rgbKeys.size());
        assertEquals(1, grayKeys.size());
        assertNotEquals(rgbKeys.iterator().next(), grayKeys.iterator().next());
    }

    @Test
    void imagesMergeOnlyWithinTheirSoftMaskGroup() throws Exception {
        byte[] comp = flate(gradient(64, 64));
        byte[] maskA = new byte[64];
        byte[] maskB = new byte[64];
        java.util.Arrays.fill(maskA, (byte) 200);
        java.util.Arrays.fill(maskB, (byte) 50);
        StringBuilder resources = new StringBuilder();
        StringBuilder content = new StringBuilder();
        for (int i = 0; i < 10; i++) {
            resources.append("/Im").append(i + 1).append(' ').append(5 + i).append(" 0 R");
            content.append("q 10 0 0 10 0 ").append(i * 15).append(" cm /Im").append(i + 1).append(" Do Q\n");
        }
        RawPdf r = new RawPdf();
        r.add("<</Type/Catalog/Pages 2 0 R>>");
        r.add("<</Type/Pages/Kids[3 0 R]/Count 1>>");
        r.add("<</Type/Page/Parent 2 0 R/MediaBox[0 0 200 200]/Resources<</XObject<<"
                + resources + ">>>>/Contents 4 0 R>>");
        r.add(RawPdf.stream("", content.toString()));
        String parent = "/Type/XObject/Subtype/Image/Width 64/Height 64/ColorSpace/DeviceRGB/BitsPerComponent 8/Filter/FlateDecode";
        for (int i = 0; i < 10; i++) {
            int mask = i < 5 ? 15 + i : 20 + i - 5;
            r.objects.add(RawPdf.stream(parent + "/SMask " + mask + " 0 R", comp));
        }
        String mask = "/Type/XObject/Subtype/Image/Width 8/Height 8/ColorSpace/DeviceGray/BitsPerComponent 8";
        for (int i = 0; i < 5; i++) {
            r.objects.add(RawPdf.stream(mask, maskA));
        }
        for (int i = 0; i < 5; i++) {
            r.objects.add(RawPdf.stream(mask, maskB));
        }
        Path in = r.write(dir, "smask");
        Path out = dir.resolve("smask-out.pdf");
        PdfOptimizer.Result result = PdfOptimizer.optimize(in, out, REWRITE);
        assertEquals(4, Pages.streams(out, "Image"), "two parents and two distinct masks are stored");
        assertTrue(result.mergedObjects() >= 16, "merged " + result.mergedObjects());
        Map<String, COSObjectKey> keys = xobjectKeys(out);
        assertEquals(1, new HashSet<>(java.util.List.of(keys.get("Im1"), keys.get("Im2"), keys.get("Im3"),
                keys.get("Im4"), keys.get("Im5"))).size());
        assertEquals(1, new HashSet<>(java.util.List.of(keys.get("Im6"), keys.get("Im7"), keys.get("Im8"),
                keys.get("Im9"), keys.get("Im10"))).size());
        assertNotEquals(keys.get("Im1"), keys.get("Im6"));
        try (PDDocument document = Loader.loadPDF(out.toFile())) {
            PDImageXObject a = (PDImageXObject) document.getPage(0).getResources()
                    .getXObject(COSName.getPDFName("Im1"));
            PDImageXObject b = (PDImageXObject) document.getPage(0).getResources()
                    .getXObject(COSName.getPDFName("Im6"));
            assertNotNull(a.getSoftMask());
            assertNotNull(b.getSoftMask());
            assertNotEquals(a.getSoftMask().getCOSObject().getKey(), b.getSoftMask().getCOSObject().getKey());
            assertArrayEquals(maskA, decodedMask(a));
            assertArrayEquals(maskB, decodedMask(b));
        }
        Pages.assertSameRendering(in, out);
    }

    private static byte[] decodedMask(PDImageXObject image) throws IOException {
        try (var in = image.getSoftMask().getCOSObject().createInputStream()) {
            return in.readAllBytes();
        }
    }

    @Test
    void abbreviatedFilterAndDecodeParmsMergeWhenKeptAsStored() throws Exception {
        byte[] pixels = new byte[48 * 48 * 3];
        new Random(42).nextBytes(pixels);
        byte[] comp = flate(pixels);
        // /Filter stays long (the /F abbreviation is not mapped for XObject dictionaries); the
        // abbreviated filter *name* /Fl and the /DP decode-parms abbreviation still merge.
        String shortParms = "/Type/XObject/Subtype/Image/Width 48/Height 48/ColorSpace/DeviceRGB/BitsPerComponent 8/Filter/Fl/DP<</P 1/C 144/G 3/BPC 8>>";
        String longParms = "/Type/XObject/Subtype/Image/Width 48/Height 48/ColorSpace/DeviceRGB/BitsPerComponent 8/Filter/Fl/DecodeParms<</Predictor 1/Columns 144/Colors 3/BitsPerComponent 8>>";
        String[] dicts = new String[10];
        byte[][] streams = new byte[10][];
        for (int i = 0; i < 10; i++) {
            dicts[i] = i % 2 == 0 ? shortParms : longParms;
            streams[i] = comp;
        }
        Path in = doc(dicts, streams).write(dir, "abbrev-filter");
        Path out = dir.resolve("abbrev-filter-out.pdf");
        PdfOptimizer.Options fast = PdfOptimizer.Options.defaults().alwaysRewrite(true)
                .effort(PdfOptimizer.Effort.FAST);
        PdfOptimizer.Result result = PdfOptimizer.optimize(in, out, fast);
        assertEquals(1, Pages.streams(out, "Image"), "abbreviated filter names describe the same stored stream");
        assertTrue(result.mergedObjects() >= 9, "merged " + result.mergedObjects());
        assertEquals(1, new HashSet<>(xobjectKeys(out).values()).size());
        assertArrayEquals(pixels, decoded(out, "Im1"));
    }
}

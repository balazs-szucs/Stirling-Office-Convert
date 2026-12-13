package stirling.software.officeconvert.optimize;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.jpx.JpxEncoder;

class JpxTuningTest {

    private static final PdfOptimizer.Options AT_150_DPI = PdfOptimizer.Options.defaults()
            .images(new PdfOptimizer.Images(150, 0.7f));

    @TempDir
    Path dir;

    @Test
    void aSmallJpegTwoThousandScreenImageIsRetunedSmallerAtEqualOrBetterDistortion() throws Exception {
        Path in = copyResource("/synth/jpx-tuning/input.pdf", "input.pdf");
        Path golden = copyResource("/synth/jpx-tuning/output.pdf", "golden.pdf");

        Path out = dir.resolve("out.pdf");
        PdfOptimizer.optimize(in, out, AT_150_DPI);

        byte[] tuned = imageBytes(out);
        byte[] expected = imageBytes(golden);
        byte[] original = imageBytes(in);

        assertEquals(COSName.JPX_DECODE, filters(onlyImage(out)).getLast());
        assertArrayEquals(expected, tuned);
        assertTrue(tuned.length < original.length, tuned.length + " >= input " + original.length);

        JpxEncoder.Planes before = JpxEncoder.planes(decodedOnlyImage(in));
        JpxEncoder.Planes after = JpxEncoder.planes(decodedOnlyImage(out));
        assertTrue(before.psnr(after) > 33, "psnr " + before.psnr(after));
        assertTrue(before.ssim(after) > 0.99, "ssim " + before.ssim(after));
    }

    private Path copyResource(String name, String file) throws Exception {
        Path target = dir.resolve(file);
        try (InputStream in = getClass().getResourceAsStream(name)) {
            assertNotNull(in, name);
            Files.copy(in, target);
        }
        return target;
    }

    private static byte[] imageBytes(Path pdf) throws Exception {
        try (PDDocument doc = Loader.loadPDF(pdf.toFile());
                InputStream in = new PDStream(onlyImage(doc)).createInputStream(List.of(COSName.JPX_DECODE.getName()))) {
            return in.readAllBytes();
        }
    }

    private static COSStream onlyImage(Path pdf) throws Exception {
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            return onlyImage(doc);
        }
    }

    private static COSStream onlyImage(PDDocument doc) throws Exception {
        PDResources resources = doc.getPage(0).getResources();
        for (COSName name : resources.getXObjectNames()) {
            if (resources.getXObject(name) instanceof PDImageXObject image) {
                return image.getCOSObject();
            }
        }
        throw new AssertionError("no image on the first page");
    }

    private static List<COSBase> filters(COSStream stream) {
        COSBase filter = stream.getDictionaryObject(COSName.FILTER);
        if (filter instanceof org.apache.pdfbox.cos.COSArray array) {
            java.util.List<COSBase> names = new java.util.ArrayList<>();
            array.forEach(names::add);
            return names;
        }
        return filter == null ? List.of() : List.of(filter);
    }

    private static BufferedImage decodedOnlyImage(Path pdf) throws Exception {
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            PDResources resources = doc.getPage(0).getResources();
            return ((PDImageXObject) resources.getXObject(resources.getXObjectNames().iterator().next())).getImage();
        }
    }
}

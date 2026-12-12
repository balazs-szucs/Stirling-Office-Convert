package stirling.software.officeconvert.optimize;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Pattern;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSNumber;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.graphics.shading.PDShading;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CmykInkTest {

    private static final PdfOptimizer.InkReduction FULL = new PdfOptimizer.InkReduction(1, 4);

    @TempDir
    Path dir;

    // -- arithmetic ----------------------------------------------------------

    @Test
    void fullGcrMovesTheGreyComponentIntoBlack() {
        assertArrayEquals(new float[] {0.4f, 0.2f, 0, 0.6f}, CmykInk.reduce(0.8f, 0.6f, 0.4f, 0.2f, 1, 4), 0.0001f);
        assertArrayEquals(new float[] {0.5f, 0.5f, 0.5f, 1}, CmykInk.reduce(0.5f, 0.5f, 0.5f, 1, 1, 4), 0.0001f);
    }

    @Test
    void partialGcrAndTotalLimitCompose() {
        // grey 0.7, K headroom 0.4 -> drop 0.4 -> (0.5,0.4,0.3,1.0), sum 2.2 scaled to 2
        assertArrayEquals(new float[] {0.4545f, 0.3636f, 0.2727f, 0.9091f},
                CmykInk.reduce(0.9f, 0.8f, 0.7f, 0.6f, 1, 2), 0.001f);
        assertArrayEquals(new float[] {0.75f, 0.75f, 0.75f, 0.75f}, CmykInk.reduce(1, 1, 1, 1, 0, 3), 0.0001f);
        assertArrayEquals(new float[] {0.8f, 0.6f, 0.4f, 0.2f}, CmykInk.reduce(0.8f, 0.6f, 0.4f, 0.2f, 0, 4),
                0.0001f);
    }

    @Test
    void invalidSettingsAreRejected() {
        assertThrows(IllegalArgumentException.class, () -> new PdfOptimizer.InkReduction(-0.1f, 4));
        assertThrows(IllegalArgumentException.class, () -> new PdfOptimizer.InkReduction(1.1f, 4));
        assertThrows(IllegalArgumentException.class, () -> new PdfOptimizer.InkReduction(0.5f, 0));
        assertThrows(IllegalArgumentException.class, () -> new PdfOptimizer.InkReduction(0.5f, 4.1f));
        assertThrows(IllegalArgumentException.class, () -> new PdfOptimizer.InkReduction(Float.NaN, 3));
    }

    // -- optimiser integration -------------------------------------------------

    @Test
    void deviceCmykOperatorsAreReduced() throws Exception {
        Path out = optimize(doc -> page(doc, "0.8 0.6 0.4 0.2 k 0 0 10 10 re f 0.5 0.5 0.5 0.5 K"), FULL);

        String content = content(out, 0);

        assertTrue(has(content, "0?\\.?4\\s+0?\\.?2\\s+0\\s+0?\\.?6\\s+k"), content);
        assertTrue(has(content, "(^|\\s)0\\s+0\\s+0\\s+1\\s+K"), content);
    }

    @Test
    void totalInkLimitAloneScalesRichBlack() throws Exception {
        Path out = optimize(doc -> page(doc, "1 1 1 1 k 0 0 10 10 re f"),
                new PdfOptimizer.InkReduction(0, 2));

        assertTrue(has(content(out, 0), "0?\\.?5\\s+0?\\.?5\\s+0?\\.?5\\s+0?\\.?5\\s+k"), content(out, 0));
    }

    @Test
    void deviceCmykScnIsReducedButSpotsAreKeptExactly() throws Exception {
        Path out = optimize(doc -> {
            PDPage page = page(doc, "/DeviceCMYK cs 0.8 0.6 0.4 0.2 scn 0 0 10 10 re f "
                    + "/SepCS cs 1 scn 0 20 10 10 re f /DevNCS cs 0.8 0.6 scn 0 40 10 10 re f");
            COSDictionary func = new COSDictionary();
            func.setInt(COSName.FUNCTION_TYPE, 2);
            func.setItem(COSName.DOMAIN, floats(0, 1));
            func.setItem(COSName.C0, floats(0, 0, 0, 0));
            func.setItem(COSName.C1, floats(0.9f, 0.4f, 0.2f, 0.1f));
            func.setInt(COSName.N, 1);
            COSArray sep = new COSArray();
            sep.add(COSName.SEPARATION);
            sep.add(COSName.getPDFName("SpotX"));
            sep.add(COSName.DEVICECMYK);
            sep.add(func);
            COSArray devn = new COSArray();
            devn.add(COSName.DEVICEN);
            COSArray names = new COSArray();
            names.add(COSName.getPDFName("Cyan"));
            names.add(COSName.getPDFName("Magenta"));
            devn.add(names);
            devn.add(COSName.DEVICECMYK);
            devn.add(func);
            COSDictionary spaces = new COSDictionary();
            spaces.setItem(COSName.getPDFName("SepCS"), sep);
            spaces.setItem(COSName.getPDFName("DevNCS"), devn);
            page.getResources().getCOSObject().setItem(COSName.COLORSPACE, spaces);
        }, FULL);

        String content = content(out, 0);

        assertTrue(has(content, "0?\\.?4\\s+0?\\.?2\\s+0\\s+0?\\.?6\\s+scn"), content);
        assertTrue(content.contains("/SepCS cs"), content);
        assertTrue(has(content, "(^|\\s)1\\s+scn"), content);
        assertTrue(has(content, "0?\\.?8\\s+0?\\.?6\\s+scn"), content);
    }

    @Test
    void cmykImageSamplesAreReduced() throws Exception {
        Path out = optimize(doc -> {
            PDPage page = page(doc, "q 20 0 0 20 0 0 cm /Im1 Do Q");
            COSStream image = doc.getDocument().createCOSStream();
            image.setItem(COSName.TYPE, COSName.XOBJECT);
            image.setItem(COSName.SUBTYPE, COSName.IMAGE);
            image.setInt(COSName.WIDTH, 2);
            image.setInt(COSName.HEIGHT, 1);
            image.setInt(COSName.BITS_PER_COMPONENT, 8);
            image.setItem(COSName.COLORSPACE, COSName.DEVICECMYK);
            image.setItem(COSName.DECODE, floats(0, 1, 0, 1, 0, 1, 0, 1));
            try (OutputStream os = image.createOutputStream()) {
                os.write(new byte[] {(byte) 204, (byte) 153, (byte) 102, (byte) 51, 0, 0, 0, 0});
            }
            COSDictionary xobjects = new COSDictionary();
            xobjects.setItem(COSName.getPDFName("Im1"), image);
            page.getResources().getCOSObject().setItem(COSName.XOBJECT, xobjects);
        }, FULL);

        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            COSDictionary xobjects = (COSDictionary) doc.getPage(0).getResources().getCOSObject()
                    .getDictionaryObject(COSName.XOBJECT);
            COSStream image = (COSStream) xobjects.getDictionaryObject(COSName.getPDFName("Im1"));
            byte[] samples;
            try (InputStream in = image.createInputStream()) {
                samples = in.readAllBytes();
            }
            assertArrayEquals(new byte[] {102, 51, 0, (byte) 153, 0, 0, 0, 0}, samples);
        }
    }

    @Test
    void inlineCmykImageIsReduced() throws Exception {
        byte[] head = ("q 10 0 0 10 0 0 cm BI /W 1 /H 1 /BPC 8 /CS /CMYK /D [0 1 0 1 0 1 0 1] ID ")
                .getBytes(StandardCharsets.ISO_8859_1);
        byte[] operators = new byte[head.length + 4 + 4];
        System.arraycopy(head, 0, operators, 0, head.length);
        operators[head.length] = (byte) 204;
        operators[head.length + 1] = (byte) 153;
        operators[head.length + 2] = (byte) 102;
        operators[head.length + 3] = (byte) 51;
        System.arraycopy("\nEI Q".getBytes(StandardCharsets.ISO_8859_1), 0, operators, head.length + 4, 4);

        Path out = optimize(doc -> page(doc, operators), FULL);

        String content = content(out, 0);
        assertTrue(content.contains("/AHx"), content);
        assertTrue(content.contains("66330099"), content);
    }

    @Test
    void exponentialShadingAndBackgroundAreReduced() throws Exception {
        Path out = optimize(doc -> {
            PDPage page = page(doc, "/Sh0 sh");
            COSDictionary function = new COSDictionary();
            function.setInt(COSName.FUNCTION_TYPE, 2);
            function.setItem(COSName.DOMAIN, floats(0, 1));
            function.setItem(COSName.C0, floats(1, 1, 1, 1));
            function.setItem(COSName.C1, floats(0.8f, 0.6f, 0.4f, 0.2f));
            function.setInt(COSName.N, 1);
            COSDictionary shading = new COSDictionary();
            shading.setInt(COSName.SHADING_TYPE, 2);
            shading.setItem(COSName.COLORSPACE, COSName.DEVICECMYK);
            shading.setItem(COSName.COORDS, floats(0, 0, 100, 0));
            shading.setItem(COSName.FUNCTION, function);
            shading.setItem(COSName.BACKGROUND, floats(1, 1, 1, 1));
            COSDictionary shadings = new COSDictionary();
            shadings.setItem(COSName.getPDFName("Sh0"), shading);
            page.getResources().getCOSObject().setItem(COSName.SHADING, shadings);
        }, new PdfOptimizer.InkReduction(1, 3));

        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            PDShading shading = doc.getPage(0).getResources().getShading(COSName.getPDFName("Sh0"));
            assertArrayEquals(new float[] {0.75f, 0.75f, 0.75f, 0.75f}, shading.evalFunction(new float[] {0}),
                    0.01f);
            assertArrayEquals(new float[] {0.4f, 0.2f, 0, 0.6f}, shading.evalFunction(new float[] {1}), 0.01f);
            COSArray background = (COSArray) shading.getCOSObject().getDictionaryObject(COSName.BACKGROUND);
            assertEquals(0.75f, ((COSNumber) background.getObject(0)).floatValue(), 0.001f);
            assertEquals(4, background.size());
        }
    }

    @Test
    void synthFixtureKeepsSpotsAndReducesDeviceCmyk() throws Exception {
        Path in = dir.resolve("fixture.pdf");
        try (InputStream fixture = CmykInkTest.class.getResourceAsStream("/synth/cmyk-ink-reduction/input.pdf")) {
            Files.copy(fixture, in);
        }
        Path out = dir.resolve("fixture-out.pdf");
        PdfOptimizer.optimize(in, out, PdfOptimizer.Options.defaults()
                .inkReduction(new PdfOptimizer.InkReduction(1, 3)));

        assertTrue(has(content(out, 0), "0?\\.?4\\s+0?\\.?2\\s+0\\s+0?\\.?6\\s+k"), content(out, 0));
        // page 3 is the spot page: both colour-setting sequences survive byte-for-byte in effect
        String spots = content(out, 2);
        assertTrue(spots.contains("/SepCS cs"), spots);
        assertTrue(has(spots, "/SepCS cs\\s+1\\s+scn"), spots);
        assertTrue(has(spots, "/DevNCS cs\\s+1\\s+\\.?5\\s+scn"), spots);
    }

    // -- helpers ---------------------------------------------------------------

    @FunctionalInterface
    private interface Builder {

        void build(PDDocument doc) throws Exception;
    }

    private Path optimize(Builder builder, PdfOptimizer.InkReduction ink) throws Exception {
        Path in = dir.resolve("in.pdf");
        try (PDDocument doc = new PDDocument()) {
            builder.build(doc);
            doc.save(in.toFile());
        }
        Path out = dir.resolve("out.pdf");
        PdfOptimizer.Result result = PdfOptimizer.optimize(in, out,
                PdfOptimizer.Options.defaults().inkReduction(ink));
        assertTrue(result.warnings().stream().noneMatch(w -> w.contains("could not be reduced")),
                () -> "warnings: " + result.warnings());
        return out;
    }

    private static PDPage page(PDDocument doc, String operators) throws Exception {
        return page(doc, operators.getBytes(StandardCharsets.ISO_8859_1));
    }

    private static PDPage page(PDDocument doc, byte[] operators) throws Exception {
        PDPage page = new PDPage();
        doc.addPage(page);
        page.setResources(new PDResources());
        COSStream content = doc.getDocument().createCOSStream();
        try (OutputStream os = content.createOutputStream()) {
            os.write(operators);
        }
        page.getCOSObject().setItem(COSName.CONTENTS, content);
        return page;
    }

    private static String content(Path pdf, int page) throws Exception {
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            return new String(doc.getPage(page).getContents().readAllBytes(), StandardCharsets.ISO_8859_1);
        }
    }

    private static boolean has(String content, String regex) {
        return Pattern.compile(regex).matcher(content).find();
    }

    private static COSArray floats(float... values) {
        COSArray array = new COSArray();
        array.setFloatArray(values);
        return array;
    }
}

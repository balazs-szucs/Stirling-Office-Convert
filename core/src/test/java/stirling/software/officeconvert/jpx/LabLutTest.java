package stirling.software.officeconvert.jpx;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.InputStream;
import java.util.Random;

import javax.imageio.ImageIO;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.junit.jupiter.api.Test;

class LabLutTest {

    @Test
    void gradientMatchesDirectPowConversion() {
        check(new int[] {8, 8, 8}, null, 512);
        check(new int[] {16, 16, 16}, null, 512);
        check(new int[] {8, 12, 16}, new long[] {100, 0, 170, 2048, 200, 24576}, 512);
        check(new int[] {12, 12, 12}, new long[] {255, 0, 255, 2048, 255, 2048}, 512);
    }

    @Test
    void systematicAndRandomSamplesMatchDirectPowConversion() {
        int[] depths = {8, 8, 8};
        int width = 256;
        for (int l = 0; l < 256; l += 15) {
            for (int a = 0; a < 256; a += 17) {
                int[][] rows = new int[3][width];
                for (int b = 0; b < width; b++) {
                    rows[0][b] = l;
                    rows[1][b] = a;
                    rows[2][b] = b;
                }
                assertRow(depths, null, rows, width);
            }
        }
        Random random = new Random(123123L);
        int[] deep = {16, 16, 16};
        int[][] rows = new int[3][4096];
        int[][] input = new int[3][4096];
        for (int c = 0; c < 3; c++) {
            for (int x = 0; x < rows[c].length; x++) {
                rows[c][x] = random.nextInt(65536);
                input[c][x] = rows[c][x];
            }
        }
        Conversions.lab(rows, deep.clone(), rows[0].length, null);
        for (int x = 0; x < rows[0].length; x++) {
            assertArrayEquals(direct(input[0][x], input[1][x], input[2][x], deep, null),
                    new int[] {rows[0][x], rows[1][x], rows[2][x]}, "at " + x);
        }
    }

    @Test
    void whiteAndBlackEndpointsAreExact() {
        int[] depths = {8, 8, 8};
        assertArrayEquals(new int[] {255, 255, 255}, convert(depths, null, 255, 128, 96));
        assertArrayEquals(new int[] {0, 0, 0}, convert(depths, null, 0, 128, 96));
        assertArrayEquals(new int[] {119, 119, 119}, convert(depths, null, 128, 128, 96));
        long[] params = {100, 0, 170, 128, 200, 96};
        assertArrayEquals(new int[] {255, 255, 255}, convert(depths, params, 255, 128, 96));
        assertArrayEquals(new int[] {0, 0, 0}, convert(depths, params, 0, 128, 96));
    }

    @Test
    void trioPdfJpxLabImageDecodesToOutputPng() throws Exception {
        BufferedImage expected;
        byte[] jp2;
        try (InputStream in = resource("/synth/lab-lut/output.png")) {
            expected = ImageIO.read(in);
        }
        assertNotNull(expected, "output.png");
        assertEquals(96, expected.getWidth());
        assertEquals(64, expected.getHeight());
        assertEquals(0, expected.getRGB(0, 0) & 0xFFFFFF);
        assertEquals(0xFFFFFF, expected.getRGB(95, 0) & 0xFFFFFF);
        assertEquals(0, expected.getRGB(0, 63) & 0xFFFFFF);
        assertEquals(0xFFFFFF, expected.getRGB(95, 63) & 0xFFFFFF);
        byte[] pdf;
        try (InputStream in = resource("/synth/lab-lut/input.pdf")) {
            pdf = in.readAllBytes();
        }
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            PDPage page = doc.getPage(0);
            Object xobject = page.getResources().getXObject(COSName.getPDFName("Im1"));
            assertTrue(xobject instanceof PDImageXObject, "Im1 is an image");
            PDImageXObject image = (PDImageXObject) xobject;
            assertEquals(96, image.getWidth());
            assertEquals(64, image.getHeight());
            assertEquals(COSName.JPX_DECODE, image.getCOSObject().getCOSName(COSName.FILTER));
            try (InputStream raw = image.getCOSObject().createRawInputStream()) {
                jp2 = raw.readAllBytes();
            }
        }
        BufferedImage decoded = JpxDecoder.decode(jp2).toBufferedImage();
        assertEquals(expected.getWidth(), decoded.getWidth());
        assertEquals(expected.getHeight(), decoded.getHeight());
        for (int y = 0; y < expected.getHeight(); y++) {
            for (int x = 0; x < expected.getWidth(); x++) {
                assertEquals(expected.getRGB(x, y), decoded.getRGB(x, y), "at " + x + "," + y);
            }
        }
    }

    private static InputStream resource(String name) {
        InputStream in = LabLutTest.class.getResourceAsStream(name);
        assertNotNull(in, name);
        return in;
    }

    private static void check(int[] depths, long[] params, int width) {
        int[][] rows = new int[3][width];
        int[][] input = new int[3][width];
        for (int x = 0; x < width; x++) {
            for (int c = 0; c < 3; c++) {
                int max = (1 << depths[c]) - 1;
                int v = switch (c) {
                    case 0 -> (int) Math.round((double) x / (width - 1) * max);
                    case 1 -> (int) Math.round(max * (0.25 + 0.5 * (double) x / (width - 1)));
                    default -> (int) Math.round(max * (0.75 - 0.5 * (double) x / (width - 1)));
                };
                rows[c][x] = v;
                input[c][x] = v;
            }
        }
        int[] out = Conversions.lab(rows, depths.clone(), width, params);
        assertArrayEquals(new int[] {8, 8, 8}, out);
        for (int x = 0; x < width; x++) {
            assertArrayEquals(direct(input[0][x], input[1][x], input[2][x], depths, params),
                    new int[] {rows[0][x], rows[1][x], rows[2][x]}, "at " + x);
        }
    }

    private static void assertRow(int[] depths, long[] params, int[][] rows, int width) {
        int[][] input = {rows[0].clone(), rows[1].clone(), rows[2].clone()};
        Conversions.lab(rows, depths.clone(), width, params);
        for (int x = 0; x < width; x++) {
            assertArrayEquals(direct(input[0][x], input[1][x], input[2][x], depths, params),
                    new int[] {rows[0][x], rows[1][x], rows[2][x]}, "at " + x);
        }
    }

    private static int[] convert(int[] depths, long[] params, int l, int a, int b) {
        int[][] rows = {{l}, {a}, {b}};
        Conversions.lab(rows, depths.clone(), 1, params);
        return new int[] {rows[0][0], rows[1][0], rows[2][0]};
    }

    // Direct conversion with Math.pow per channel, written out as the reference.
    private static int[] direct(int li, int ai, int bi, int[] depths, long[] params) {
        boolean given = params != null && params[0] > 0 && params[2] > 0 && params[4] > 0;
        double sl = (given ? params[0] : 100.0) / ((1 << depths[0]) - 1);
        double sa = (given ? params[2] : 170.0) / ((1 << depths[1]) - 1);
        double sb = (given ? params[4] : 200.0) / ((1 << depths[2]) - 1);
        double ol = given ? params[1] : 0;
        double oa = given ? params[3] : 1 << (depths[1] - 1);
        double ob = given ? params[5]
                : depths[2] >= 3 ? (1 << (depths[2] - 2)) + (1 << (depths[2] - 3)) : 1 << (depths[2] - 1);
        double l = (li - ol) * sl;
        double a = (ai - oa) * sa;
        double b = (bi - ob) * sb;
        double fy = (l + 16) / 116;
        double fx = fy + a / 500;
        double fz = fy - b / 200;
        double xx = 0.9642 * inverse(fx);
        double yy = inverse(fy);
        double zz = 0.8249 * inverse(fz);
        double rl = 3.1338561 * xx - 1.6168667 * yy - 0.4906146 * zz;
        double gl = -0.9787684 * xx + 1.9161415 * yy + 0.0334540 * zz;
        double bl = 0.0719453 * xx - 0.2289914 * yy + 1.4052427 * zz;
        return new int[] {gamma(rl), gamma(gl), gamma(bl)};
    }

    private static double inverse(double f) {
        double c = f * f * f;
        return c > 216.0 / 24389 ? c : (116 * f - 16) * 27 / 24389;
    }

    private static int gamma(double v) {
        double c = v <= 0.0031308 ? 12.92 * v : 1.055 * Math.pow(v, 1 / 2.4) - 0.055;
        return Math.clamp(Math.round(c * 255), 0, 255);
    }
}

package stirling.software.officeconvert.svg;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.geom.AffineTransform;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Random;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.PdfToSvg;

/**
 * Trimmed coordinate precision in PDF-to-SVG output. Path data was already emitted at
 * two decimal places with trailing zeros stripped; what remained at fixed five/six-place
 * precision were transform-matrix entries and gradient stop offsets. Those now use four
 * significant figures (bounded relative error at any magnitude) and two-place matrix
 * translations. The trio under {@code synth/svg-precision/} pins the output for a generated
 * vector-dense page, and the size/render numbers behind the choice are recorded in its README.
 */
class SvgPrecisionTest {

    @TempDir
    Path dir;

    private static String sig(double v) {
        StringBuilder sb = new StringBuilder();
        Num.appendSig(sb, v, 4);
        return sb.toString();
    }

    @Test
    void significantFiguresTrimButKeepRelativeAccuracy() {
        assertEquals("0", sig(0));
        assertEquals("0", sig(3.18e-8), "floating residue of zero stays zero, not 0.0000000318");
        assertEquals("1", sig(1));
        assertEquals("-1", sig(-1));
        assertEquals("0.3333", sig(0.3333333333));
        assertEquals("0.9107", sig(0.91071));
        assertEquals("0.00625", sig(0.00625), "small scales keep their digits: three places would read 0.006");
        assertEquals("-0.00083", sig(-0.00083));
        assertEquals("12.35", sig(12.3456));
        assertEquals("100", sig(100));
        assertEquals("10000", sig(9999.95));
        assertEquals("1", sig(0.99995));
        assertEquals("100", sig(99.995));
        assertEquals("0.000005", sig(5e-6));
        assertEquals("1235000", sig(1234567));
    }

    @Test
    void significantFiguresBoundRelativeErrorAtAnyMagnitude() {
        Random rnd = new Random(269);
        for (int i = 0; i < 20_000; i++) {
            double v = (1 + rnd.nextDouble() * 9) * Math.pow(10, -6 + rnd.nextInt(10));
            if (rnd.nextBoolean()) {
                v = -v;
            }
            double back = Double.parseDouble(sig(v));
            double rel = Math.abs(back - v) / Math.abs(v);
            // Half an ulp of the fourth digit: worst relative error 5e-4 (leading digit 1).
            assertTrue(rel <= 5.5e-4, v + " -> " + back + " rel=" + rel);
        }
    }

    @Test
    void matrixUsesSignificantFiguresForLinearPartAndTwoPlacesForTranslation() {
        StringBuilder sb = new StringBuilder();
        Num.matrix(sb, new AffineTransform(0.3333333, 0.00625, -0.00083, 1, 163.866, 458.404));
        assertEquals("matrix(0.3333 0.00625 -0.00083 1 163.87 458.4)", sb.toString());
    }

    private static byte[] resource(String name) throws Exception {
        try (InputStream in = SvgPrecisionTest.class.getResourceAsStream("/synth/svg-precision/" + name)) {
            assertTrue(in != null, "missing trio resource " + name);
            return in.readAllBytes();
        }
    }

    @Test
    void trioInputConvertsToTrioOutput() throws Exception {
        Path pdf = dir.resolve("input.pdf");
        Files.write(pdf, resource("input.pdf"));
        Path svg = dir.resolve("output.svg");
        PdfToSvg.convert(pdf, svg, PdfToSvg.Options.defaults());
        byte[] expected = resource("output.svg");
        assertEquals(new String(expected, StandardCharsets.UTF_8),
                Files.readString(svg), "the recorded FD269 output");
    }

    private static int decimals(String number) {
        int dot = number.indexOf('.');
        return dot < 0 ? 0 : number.length() - dot - 1;
    }

    private static int significantFigures(String number) {
        String s = number.replace("-", "").replace(".", "");
        int start = 0;
        while (start < s.length() - 1 && s.charAt(start) == '0') {
            start++;
        }
        int end = s.length();
        while (end > start + 1 && s.charAt(end - 1) == '0' && !number.contains(".")) {
            end--;
        }
        return Math.max(1, end - start);
    }

    private static final Pattern NUMBER = Pattern.compile("-?\\d+(?:\\.\\d+)?");

    @Test
    void trioOutputStaysWithinThePrecisionBudget() throws Exception {
        String svg = new String(resource("output.svg"), StandardCharsets.UTF_8);
        // Pre-fix output for this input was 63,679 bytes at five-place matrices.
        assertTrue(svg.getBytes(StandardCharsets.UTF_8).length < 63_679, "shorter than the five-place output");
        Matcher paths = Pattern.compile("d=\"([^\"]*)\"").matcher(svg);
        int pathNumbers = 0;
        while (paths.find()) {
            Matcher n = NUMBER.matcher(paths.group(1));
            while (n.find()) {
                pathNumbers++;
                assertTrue(decimals(n.group()) <= 2, "path coordinate " + n.group());
            }
        }
        assertTrue(pathNumbers > 1_000, "vector-dense fixture, got " + pathNumbers);
        // Image definitions by id, for the extent an image <use> matrix maps.
        java.util.Map<String, Double> imageExtents = new java.util.HashMap<>();
        Matcher defs = Pattern.compile("<image id=\"([^\"]+)\" width=\"([\\d.]+)\" height=\"([\\d.]+)\"").matcher(svg);
        while (defs.find()) {
            imageExtents.put(defs.group(1),
                    Math.max(Double.parseDouble(defs.group(2)), Double.parseDouble(defs.group(3))));
        }
        // Each matrix is checked inside its element, whose own attributes give the
        // local extent the matrix maps: run length for <text>, coordinates for
        // gradients and transformed paths, pixel size for <use>. Rounding a linear
        // entry moves a mapped point by at most half an ulp of its fourth digit
        // times that extent; translations and path points move by at most 0.005 pt.
        double boundPt = 0.005;
        int matrixCount = 0;
        Matcher elements = Pattern.compile("<(text|linearGradient|radialGradient|use|path|pattern)\\b[^>]*>").matcher(svg);
        while (elements.find()) {
            String tag = elements.group();
            Matcher m = Pattern.compile("matrix\\(([^)]*)\\)").matcher(tag);
            if (!m.find()) {
                continue;
            }
            matrixCount++;
            String[] parts = m.group(1).split(" ");
            assertEquals(6, parts.length);
            double extent = extent(tag, elements.group(1), imageExtents);
            for (int i = 0; i < 4; i++) {
                assertTrue(significantFigures(parts[i]) <= 4, "linear entry " + parts[i]);
                assertTrue(!parts[i].contains(".") || !parts[i].endsWith("0"),
                        "trailing zero kept in " + parts[i]);
                double entry = Math.abs(Double.parseDouble(parts[i]));
                if (entry > 0) {
                    int exp = (int) Math.floor(Math.log10(entry));
                    boundPt = Math.max(boundPt, 0.005 + extent * 0.5 * Math.pow(10, exp - 3));
                }
            }
            for (int i = 4; i < 6; i++) {
                assertTrue(decimals(parts[i]) <= 2, "translation " + parts[i]);
            }
        }
        assertTrue(matrixCount > 40, "matrix-dense fixture, got " + matrixCount);
        Matcher offsets = Pattern.compile("offset=\"([^\"]*)\"").matcher(svg);
        while (offsets.find()) {
            assertTrue(significantFigures(offsets.group(1)) <= 4, "stop offset " + offsets.group(1));
        }
        // At 150 dpi one pixel is 72/150 = 0.48 pt, so the analytic worst case must
        // stay within one pixel; the rendered proof (max channel diff 15/255,
        // mean |diff| 0.0085) is recorded in the trio README.
        assertTrue(boundPt < 0.48, "worst-case displacement " + boundPt + "pt at 150dpi");
    }

    private static double extent(String tag, String kind, java.util.Map<String, Double> imageExtents) {
        // The 612x792 page diagonal, used whenever the element carries no extent of its own.
        double fallback = 1000;
        switch (kind) {
            case "text" -> {
                Matcher x = Pattern.compile("\\sx=\"([^\"]*)\"").matcher(tag);
                double max = 0;
                if (x.find()) {
                    for (String token : x.group(1).split(" ")) {
                        max = Math.max(max, Math.abs(Double.parseDouble(token)));
                    }
                }
                return max > 0 ? max : fallback;
            }
            case "linearGradient", "radialGradient" -> {
                double max = 0;
                Matcher c = Pattern.compile("\\s(?:x1|y1|x2|y2|cx|cy|fx|fy|fr|r)=\"([\\d.-]+)\"").matcher(tag);
                while (c.find()) {
                    max = Math.max(max, Math.abs(Double.parseDouble(c.group(1))));
                }
                return max > 0 ? max : fallback;
            }
            case "use" -> {
                Matcher href = Pattern.compile("href=\"#([^\"]+)\"").matcher(tag);
                if (href.find()) {
                    Double size = imageExtents.get(href.group(1));
                    if (size != null) {
                        return size;
                    }
                }
                return fallback;
            }
            case "path" -> {
                Matcher d = Pattern.compile("\\sd=\"([^\"]*)\"").matcher(tag);
                double max = 0;
                if (d.find()) {
                    Matcher n = NUMBER.matcher(d.group(1));
                    while (n.find()) {
                        max = Math.max(max, Math.abs(Double.parseDouble(n.group())));
                    }
                }
                return max > 0 ? max : fallback;
            }
            default -> {
                return fallback;
            }
        }
    }
}

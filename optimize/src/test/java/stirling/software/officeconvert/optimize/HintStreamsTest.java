package stirling.software.officeconvert.optimize;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * A linearized PDF carries a linearization dictionary, a hint stream, and a second
 * (first-page) cross-reference section duplicating the main table. Rewriting such a
 * file must drop all three: the output is not linearized, has exactly one xref
 * stream, and no predictor overhead on tables too small to benefit from it. The
 * trio in {@code synth/hint-streams} pins the sizes; see its README for the
 * measurements (including the matching {@code qpdf --check} runs).
 */
class HintStreamsTest {

    @TempDir
    Path dir;

    private static final PdfOptimizer.Options REWRITE = PdfOptimizer.Options.defaults().alwaysRewrite(true);

    @Test
    void linearizedInputLosesHintStreamAndDuplicateTable() throws Exception {
        Path input = copyResource("input.pdf");
        Path expected = copyResource("output.pdf");
        assertTrue(contains(Files.readAllBytes(input), "/Linearized"),
                "fixture input must really be linearized");
        Path out = dir.resolve("optimized.pdf");
        PdfOptimizer.Result r = PdfOptimizer.optimize(input, out, REWRITE);
        assertTrue(r.rewritten(), r.warnings().toString());
        assertEquals(Files.size(expected), Files.size(out),
                "optimized size must match the committed output.pdf");
        assertTrue(Files.size(out) < Files.size(input),
                Files.size(out) + " must beat linearized input " + Files.size(input));
        String body = new String(Files.readAllBytes(out), StandardCharsets.ISO_8859_1);
        assertFalse(body.contains("/Linearized"), "output must not be linearized");
        assertFalse(body.contains("/XRefStm"), "output must not reference a hint-style second table");
        assertEquals(1, count(body, "/Type/XRef"), "exactly one xref stream, no duplicated table");
        assertSameDrawingToleratingAntialiasing(input, out);
    }

    @Test
    void tinyDocumentTableDropsLosingPredictor() throws Exception {
        Path in = RawPdf.page(RawPdf.helvetica("F1"), "BT /F1 24 Tf 20 100 Td (Tiny) Tj ET")
                .write(dir, "tiny");
        Path out = dir.resolve("tiny-optimized.pdf");
        PdfOptimizer.optimize(in, out, REWRITE);
        String body = new String(Files.readAllBytes(out), StandardCharsets.ISO_8859_1);
        assertTrue(body.contains("/Type/XRef"), body);
        assertFalse(body.contains("/DecodeParms"),
                "a handful of xref rows must not pay a predictor tag per row plus the dictionary");
        assertTrue(Files.size(out) < Files.size(in), Files.size(out) + " vs " + Files.size(in));
        Pages.assertSameRendering(in, out);
    }

    // MuPDF renders the trio input and output pixel-identically; PDFBox shades a
    // few edge pixels differently once the content numbers are rewritten, so the
    // trio gets a small per-page allowance instead of the exact comparison.
    private static void assertSameDrawingToleratingAntialiasing(Path expected, Path actual) throws Exception {
        java.util.List<int[]> want = Pages.render(expected);
        java.util.List<int[]> got = Pages.render(actual);
        assertEquals(want.size(), got.size(), "page count");
        for (int p = 0; p < want.size(); p++) {
            int[] a = want.get(p);
            int[] b = got.get(p);
            assertEquals(a.length, b.length, "page " + (p + 1) + " size");
            int differing = 0;
            int maxDelta = 0;
            for (int i = 0; i < a.length; i++) {
                if (a[i] != b[i]) {
                    differing++;
                    for (int shift = 16; shift >= 0; shift -= 8) {
                        maxDelta = Math.max(maxDelta,
                                Math.abs(((a[i] >>> shift) & 0xFF) - ((b[i] >>> shift) & 0xFF)));
                    }
                }
            }
            assertTrue(differing <= 64 && maxDelta <= 64,
                    "page " + (p + 1) + " differs in " + differing + " pixels, max channel delta " + maxDelta);
        }
    }

    private Path copyResource(String name) throws Exception {
        try (InputStream stream = getClass().getResourceAsStream("/synth/hint-streams/" + name)) {
            assertNotNull(stream, "missing test resource synth/hint-streams/" + name);
            Path target = dir.resolve(name);
            Files.copy(Objects.requireNonNull(stream), target);
            return target;
        }
    }

    private static boolean contains(byte[] bytes, String needle) {
        return new String(bytes, StandardCharsets.ISO_8859_1).contains(needle);
    }

    private static int count(String body, String needle) {
        int found = 0;
        int at = 0;
        while ((at = body.indexOf(needle, at)) >= 0) {
            found++;
            at += needle.length();
        }
        return found;
    }
}

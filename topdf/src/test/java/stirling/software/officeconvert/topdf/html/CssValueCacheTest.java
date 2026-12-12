package stirling.software.officeconvert.topdf.html;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Locale;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.topdf.OfficeToPdf;

/** Repeated CSS values are parsed once; context-dependent lengths are never served from the absolute cache. */
class CssValueCacheTest {

    @TempDir
    Path dir;

    // valueCacheCounts() order: colorParses, colorHits, lengthParses, lengthHits, alphaParses, alphaHits,
    // opacityParses, opacityHits
    private static final int COLOR_PARSES = 0;
    private static final int COLOR_HITS = 1;
    private static final int LENGTH_PARSES = 2;
    private static final int LENGTH_HITS = 3;
    private static final int ALPHA_PARSES = 4;
    private static final int ALPHA_HITS = 5;
    private static final int OPACITY_PARSES = 6;
    private static final int OPACITY_HITS = 7;

    @Test
    void repeatedColourLengthAlphaAndOpacityValuesAreParsedOncePerDistinctValue() {
        Css.clearValueCache();
        try {
            for (int i = 0; i < 1_000; i++) {
                assertEquals(0x123456, Css.color("#123456"));
                assertEquals(0x123456, Css.opaque("#123456"));
                assertEquals(0x808080, Css.color("rgb(0 0 0 / 50%)"), 0x010101);
                assertEquals(9f, Css.length("12px", 12, 100), 0.001);
                assertEquals(4f, Css.length("4pt", 12, 100), 0.001);
                assertEquals(0.5f, Css.alpha("rgba(18, 52, 86, 0.5)"), 0.001);
                assertEquals(0.95f, Css.opacity("0.95"), 0.001);
                assertEquals(0.5f, Css.opacity("50%"), 0.001);
            }
            long[] c = Css.valueCacheCounts();
            // two distinct flattened colours, one distinct opaque colour
            assertEquals(3, c[COLOR_PARSES], "colour parses");
            assertEquals(3_000 - 3, c[COLOR_HITS], "colour hits");
            assertEquals(2, c[LENGTH_PARSES], "length parses");
            assertEquals(2_000 - 2, c[LENGTH_HITS], "length hits");
            assertEquals(1, c[ALPHA_PARSES], "alpha parses");
            assertEquals(999, c[ALPHA_HITS], "alpha hits");
            assertEquals(2, c[OPACITY_PARSES], "opacity parses");
            assertEquals(2_000 - 2, c[OPACITY_HITS], "opacity hits");
        } finally {
            Css.clearValueCache();
        }
    }

    @Test
    void absoluteLengthsStayTheSameUnderAnyEmPercentOrRootSize() {
        Css.clearValueCache();
        try {
            assertEquals(9f, Css.length("12px", 12, 100), 0.001);
            Css.rootSize(99f);
            try {
                // a cached absolute length ignores em, percent and root size, and stays right
                assertEquals(9f, Css.length("12px", 999, 999), 0.001);
                assertEquals(4f, Css.length("4pt", 999, 999), 0.001);
                assertEquals(72f, Css.length("1in", 999, 999), 0.001);
                assertEquals(0f, Css.length("0", 999, 999), 0.001);
            } finally {
                Css.clearRootSize();
            }
            assertEquals(9f, Css.length("12px", 7, 0), 0.001);
            long[] c = Css.valueCacheCounts();
            assertTrue(c[LENGTH_HITS] >= 2, "absolute lengths should hit: hits=" + c[LENGTH_HITS]);
        } finally {
            Css.clearRootSize();
            Css.clearValueCache();
        }
    }

    @Test
    void emPercentAndRemLengthsAreParsedFreshForEachContext() {
        Css.clearValueCache();
        try {
            assertEquals(24f, Css.length("2em", 12, 0), 0.001);
            assertEquals(40f, Css.length("2em", 20, 0), 0.001);
            assertEquals(24f, Css.length("2em", 12, 0), 0.001);
            assertEquals(50f, Css.length("50%", 12, 100), 0.001);
            assertEquals(100f, Css.length("50%", 12, 200), 0.001);
            assertEquals(50f, Css.length("50%", 12, 100), 0.001);
            assertEquals(6f, Css.length("1ex", 12, 0), 0.001);
            assertEquals(10f, Css.length("1ex", 20, 0), 0.001);
            Css.rootSize(7.5f);
            try {
                assertEquals(15f, Css.length("2rem", 12, 0), 0.001);
                assertEquals(30f, Css.length("2rem", 12, 0) * 2, 0.001);
            } finally {
                Css.clearRootSize();
            }
            assertEquals(24f, Css.length("2rem", 12, 0), 0.001);
            // calc() with a contextual term follows the current context, and calc() with only
            // absolute terms is stable under any context
            assertEquals(19.5f, Css.length("calc(1em + 10px)", 12, 100), 0.01);
            assertEquals(27.5f, Css.length("calc(1em + 10px)", 20, 100), 0.01);
            assertEquals(12.5f, Css.length("calc(10px + 5pt)", 99, 100), 0.01);
            assertEquals(12.5f, Css.length("calc(10px + 5pt)", 1, 0), 0.01);

            long[] c = Css.valueCacheCounts();
            // 2em x3, 50% x3, 1ex x2, 2rem x3 and 2 calc() calls are all parsed fresh; the only hits
            // are the absolute tokens inside calc() (10px three times after its first parse, 5pt once)
            assertEquals(4, c[LENGTH_HITS], "only absolute tokens inside calc() may hit");
            assertTrue(c[LENGTH_PARSES] >= 11, "contextual lengths must be parsed each time, parses="
                    + c[LENGTH_PARSES]);
        } finally {
            Css.clearRootSize();
            Css.clearValueCache();
        }
    }

    @Test
    void uniqueValuesAreParsedEachTimeAndTheCacheStaysBounded() {
        Css.clearValueCache();
        try {
            for (int i = 0; i < 200; i++) {
                assertNotNull(Css.color(String.format(Locale.ROOT, "#%06x", i + 1)));
            }
            long[] c = Css.valueCacheCounts();
            assertEquals(200, c[COLOR_PARSES], "unique colour parses");
            assertEquals(0, c[COLOR_HITS], "unique colour hits");
            for (int i = 0; i < 200; i++) {
                Css.color(String.format(Locale.ROOT, "#%06x", i + 1));
            }
            c = Css.valueCacheCounts();
            assertEquals(200, c[COLOR_PARSES], "second pass parses");
            assertEquals(200, c[COLOR_HITS], "second pass hits");

            Css.clearValueCache();
            for (int i = 0; i < 9_000; i++) {
                Css.length(i + "px", 12, 100);
            }
            c = Css.valueCacheCounts();
            assertEquals(9_000, c[LENGTH_PARSES], "unique length parses");
            long parses = c[LENGTH_PARSES];
            Css.length("8999px", 12, 100);
            assertEquals(parses, Css.valueCacheCounts()[LENGTH_PARSES], "newest length should still be cached");
            Css.length("0px", 12, 100);
            assertEquals(parses + 1, Css.valueCacheCounts()[LENGTH_PARSES],
                    "eldest length should have been evicted from the bounded cache");
        } finally {
            Css.clearValueCache();
        }
    }

    private String convertToText(String name, byte[] html) throws IOException {
        Path in = Files.write(dir.resolve(name), html);
        Path out = dir.resolve(name + ".pdf");
        OfficeToPdf.convert(in, out, OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            return new PDFTextStripper().getText(doc);
        }
    }

    @Test
    void thousandsOfRepeatedlyStyledElementsLayOutAndLeaveNoCacheBehind() throws IOException {
        Css.clearValueCache();
        StringBuilder html = new StringBuilder("<!DOCTYPE html><html><body>");
        for (int i = 0; i < 3_000; i++) {
            String style;
            if (i % 100 == 50) {
                style = "color:#336699;background-color:rgb(18,52,86);margin:1em;padding:0.5em;"
                        + "border:2px solid #123456;font-size:1.2em";
            } else if (i % 10 == 9) {
                style = String.format(Locale.ROOT,
                        "color:rgb(%d,%d,%d);margin:%dpx;padding:2pt;border:1px solid #%06x;font-size:9pt",
                        i % 256, (i * 7) % 256, (i * 13) % 256, (i % 37) + 1, (i * 2654435761L) & 0xffffff);
            } else {
                style = "color:#336699;background-color:rgb(18,52,86);margin:12px 4pt 2mm 1px;"
                        + "padding:8px 6pt;border:1px solid #123456;font-size:10pt;opacity:0.95";
            }
            html.append("<div style=\"").append(style).append("\"><span>Item ").append(i)
                    .append("</span></div>");
        }
        html.append("</body></html>");
        // HtmlDocument.write lays out on this thread and clears the per-thread value cache in
        // its finally, so no counts (or entries) leak into the next conversion on this thread;
        // the hit counts during a layout are covered by the direct Css tests above
        Path in = Files.writeString(dir.resolve("repeated.html"), html.toString(), StandardCharsets.UTF_8);
        java.io.ByteArrayOutputStream docx = new java.io.ByteArrayOutputStream();
        long[] c;
        try {
            HtmlDocument.write(in, docx);
            c = Css.valueCacheCounts();
        } finally {
            Css.clearValueCache();
        }
        String document = "";
        try (java.util.zip.ZipInputStream z = new java.util.zip.ZipInputStream(
                new java.io.ByteArrayInputStream(docx.toByteArray()))) {
            for (java.util.zip.ZipEntry e; (e = z.getNextEntry()) != null; ) {
                if (e.getName().equals("word/document.xml")) {
                    document = new String(z.readAllBytes(), StandardCharsets.UTF_8);
                }
            }
        }
        assertTrue(document.contains("Item 0"), "first item missing from laid-out document");
        assertTrue(document.contains("Item 2999"), "last item missing from laid-out document");
        assertTrue(java.util.Arrays.stream(c).allMatch(v -> v == 0),
                "the value cache must be cleared when the layout ends: " + java.util.Arrays.toString(c));
    }

    @Test
    void theSynthFixtureConvertsWithItsRepeatedAndUniqueValues() throws IOException {
        byte[] html;
        try (InputStream in = getClass().getResourceAsStream("/synth/css-value-cache/input.html")) {
            assertNotNull(in, "synth fixture input.html");
            html = in.readAllBytes();
        }
        String text = convertToText("fixture.html", html);
        assertTrue(text.contains("Item 0"), text.substring(0, Math.min(200, text.length())));
        assertTrue(text.contains("Item 239"), "last fixture item missing");
        assertNotNull(getClass().getResourceAsStream("/synth/css-value-cache/output.pdf"), "fixture output.pdf");
        try (InputStream in = getClass().getResourceAsStream("/synth/css-value-cache/README.txt")) {
            assertNotNull(in, "fixture README.txt");
        }
    }
}

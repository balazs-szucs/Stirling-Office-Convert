package stirling.software.officeconvert.topdf.docx;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.topdf.OfficeToPdf;

class HyphenatorCacheTest {

    @TempDir
    Path dir;

    private static final String SENTENCE = "International organisations communicate responsibilities "
            + "internationally and the characteristically comprehensive administrative documentation "
            + "requirements considerably overwhelm everybody in the laboratory. ";

    private String textOf(Path pdf) throws IOException {
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            return new PDFTextStripper().getText(doc);
        }
    }

    private Path convert(String name, String html) throws IOException {
        Path in = dir.resolve(name + ".html");
        Files.writeString(in, html, StandardCharsets.UTF_8);
        Path out = dir.resolve(name + ".pdf");
        OfficeToPdf.convert(in, out, OfficeToPdf.Options.defaults());
        return out;
    }

    private static String html(String lang, String css, int paragraphs) {
        StringBuilder body = new StringBuilder();
        for (int i = 0; i < paragraphs; i++) {
            body.append("<p>").append(SENTENCE.repeat(6)).append("</p>");
        }
        return "<html lang=" + lang + "><head><style>p{width:150pt;" + css + "}</style></head><body>"
                + body + "</body></html>";
    }

    @Test
    void dictionaryLoadsOncePerLanguage() {
        Hyphenator us = Hyphenator.forLanguage("en-US");
        Hyphenator gb = Hyphenator.forLanguage("en-GB");
        assertNotNull(us);
        assertNotNull(gb);
        int loads = Hyphenator.loadCount();
        for (int i = 0; i < 50; i++) {
            assertSame(us, Hyphenator.forLanguage("en-US"));
            assertSame(us, Hyphenator.forLanguage("en"));
            assertSame(us, Hyphenator.forLanguage("en_US"));
            assertSame(gb, Hyphenator.forLanguage("en-GB"));
            assertSame(gb, Hyphenator.forLanguage("en-AU"));
            assertSame(gb, Hyphenator.forLanguage("en-nz"));
            assertNull(Hyphenator.forLanguage("de-DE"));
            assertNull(Hyphenator.forLanguage("fr"));
        }
        assertEquals(loads, Hyphenator.loadCount(), "dictionaries must be parsed once per language");
    }

    @Test
    void parallelConversionsShareOneInstancePerLanguage() throws Exception {
        Hyphenator us = Hyphenator.forLanguage("en-US");
        Hyphenator gb = Hyphenator.forLanguage("en-GB");
        int loads = Hyphenator.loadCount();
        int computed = Hyphenator.pointsComputed();
        Set<Hyphenator> seen = ConcurrentHashMap.newKeySet();
        try (ExecutorService pool = Executors.newFixedThreadPool(8)) {
            List<Future<?>> futures = new ArrayList<>();
            for (int t = 0; t < 8; t++) {
                futures.add(pool.submit(() -> {
                    for (int i = 0; i < 200; i++) {
                        seen.add(Hyphenator.forLanguage("en-US"));
                        seen.add(Hyphenator.forLanguage("en-GB"));
                        Hyphenator.forLanguage("en-US").points("parallelisationzz");
                    }
                    return null;
                }));
            }
            for (Future<?> f : futures) {
                f.get();
            }
        }
        assertEquals(Set.of(us, gb), seen);
        assertEquals(loads, Hyphenator.loadCount(), "parallel conversions must not reload dictionaries");
        assertEquals(computed + 1, Hyphenator.pointsComputed(),
                "points for one distinct word must be computed once, not once per thread");
    }

    @Test
    void pointsAreComputedOncePerWordAndReturnedAsClones() {
        Hyphenator us = Hyphenator.forLanguage("en-US");
        int computed = Hyphenator.pointsComputed();
        int[] first = us.points("counterexamplezz");
        assertEquals(computed + 1, Hyphenator.pointsComputed());
        int[] snapshot = first.clone();
        for (int i = 0; i < 100; i++) {
            assertArrayEquals(snapshot, us.points("counterexamplezz"));
            assertArrayEquals(snapshot, us.points("CounterExampleZZ"));
        }
        assertEquals(computed + 1, Hyphenator.pointsComputed(),
                "repeated words must reuse cached points across calls");
        if (first.length > 0) {
            first[0] = Integer.MAX_VALUE;
            assertArrayEquals(snapshot, us.points("counterexamplezz"),
                    "callers must not be able to mutate the shared cache");
        }
        assertTrue(us.points("laboratory").length > 0);
    }

    @Test
    void hyphenatedDocumentsReuseDictionaryAndPointsAcrossConversions() throws IOException {
        Hyphenator.forLanguage("en-US");
        Hyphenator.forLanguage("en-GB");
        int loads = Hyphenator.loadCount();

        String en = html("en", "hyphens:auto", 30);
        Path first = convert("cache-a", en);
        int computedAfterFirst = Hyphenator.pointsComputed();
        Path second = convert("cache-b", en);
        assertEquals(computedAfterFirst, Hyphenator.pointsComputed(),
                "second conversion of the same text must reuse cached points");
        assertEquals(loads, Hyphenator.loadCount());

        String hyphenated = textOf(first);
        assertEquals(hyphenated, textOf(second), "repeated conversions must produce the same text");
        assertTrue(hyphenated.matches("(?s).*[a-z]-\\R.*"), hyphenated);

        String british = textOf(convert("cache-gb", html("en-GB", "hyphens:auto", 30)));
        assertTrue(british.matches("(?s).*[a-z]-\\R.*"), british);
        assertEquals(loads, Hyphenator.loadCount(), "en-GB conversion must reuse the loaded dictionary");

        String german = textOf(convert("cache-de", html("de", "hyphens:auto", 30)));
        assertTrue(!german.matches("(?s).*[a-z]-\\R.*"), german);
        String manual = textOf(convert("cache-off", html("en", "", 30)));
        assertTrue(!manual.matches("(?s).*[a-z]-\\R.*"), manual);
    }

    @Test
    void synthFixtureRoundTrips() throws IOException {
        byte[] input;
        byte[] expected;
        try (InputStream in = HyphenatorCacheTest.class.getResourceAsStream(
                "/synth/hyphen-cache/input.html")) {
            assertNotNull(in, "synth input.html fixture");
            input = in.readAllBytes();
        }
        try (InputStream in = HyphenatorCacheTest.class.getResourceAsStream(
                "/synth/hyphen-cache/output.pdf")) {
            assertNotNull(in, "synth output.pdf fixture");
            expected = in.readAllBytes();
        }
        String converted = textOf(convert("fixture", new String(input, StandardCharsets.UTF_8)));
        Path expectedPdf = dir.resolve("expected.pdf");
        Files.write(expectedPdf, expected);
        assertEquals(textOf(expectedPdf), converted);
        assertTrue(converted.matches("(?s).*[a-z]-\\R.*"), converted);
    }
}

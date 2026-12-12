package stirling.software.officeconvert.pdfa;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Random;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.memory.Admission;

class ContentBudgetSampledTest {

    @TempDir
    Path dir;

    @Test
    void sampledPeakIsExactForHomogeneousAndSmallDocuments() throws Exception {
        Path many = writeFile("homogeneous.pdf", doc -> {
            for (int i = 0; i < 40; i++) {
                page(doc, "0 0 1 rg 10 10 100 100 re f 1 0 0 1 0 0 cm ".repeat(50) + i);
            }
        });
        Path small = writeFile("small.pdf", doc -> page(doc, "0 0 1 rg 10 10 100 100 re f"));
        for (Path file : java.util.List.of(many, small)) {
            try (PDDocument doc = Loader.loadPDF(file.toFile())) {
                long exact = ContentCache.run(() -> ContentBudget.peakBytes(doc));
                long sampled = ContentCache.run(() -> ContentBudget.sampledPeakBytes(doc));
                assertEquals(exact, sampled, file.getFileName().toString());
                assertTrue(exact > 0);
            }
        }
    }

    @Test
    void sampledPeakFindsTheLargestEncodedStream() throws Exception {
        Path file = writeFile("heterogeneous.pdf", doc -> {
            for (int i = 0; i < 60; i++) {
                page(doc, "0 0 1 rg 10 10 100 100 re f");
            }
            page(doc, "1 0 0 1 0 0 cm ".repeat(20_000));
        });
        try (PDDocument doc = Loader.loadPDF(file.toFile())) {
            long exact = ContentCache.run(() -> ContentBudget.peakBytes(doc));
            long sampled = ContentCache.run(() -> ContentBudget.sampledPeakBytes(doc));
            assertEquals(exact, sampled);
            assertTrue(exact > 1_000_000, "big page should dominate the peak, was " + exact);
        }
    }

    @Test
    void aCompressedStreamTheSampleMissesStillRefusesAtTheBudgetTheExactPeakRefusesAt() throws Exception {
        // 120 pages of incompressible text (large encoded streams) and one highly compressible page at index 7
        // whose decoded token value is large: the sample misses it, so only the near-budget exact fallback can
        // keep the admission decision the exact peak made.
        Random random = new Random(7);
        String filler = randomText(random, 48_000);
        Path file = writeFile("compressed-big.pdf", doc -> {
            for (int i = 0; i < 120; i++) {
                page(doc, i == 7 ? null : filler);
            }
            PDPage big = doc.getPages().get(7);
            big.getCOSObject().setItem(org.apache.pdfbox.cos.COSName.CONTENTS,
                    Hostile.repeated(doc, "1 0 0 1 0 0 cm\n", 150_000));
        });
        long size = Files.size(file);
        long exact;
        long sampled;
        try (PDDocument doc = Loader.loadPDF(file.toFile())) {
            exact = ContentCache.run(() -> ContentBudget.peakBytes(doc));
            sampled = ContentCache.run(() -> ContentBudget.sampledPeakBytes(doc));
        }
        assertTrue(sampled < exact, () -> "sample should miss the compressed page: sampled=" + sampled
                + " exact=" + exact);
        long exactEstimate = PdfToPdfA.estimate(size, exact);
        long sampledEstimate = PdfToPdfA.estimate(size, sampled);
        long maxHeap = Runtime.getRuntime().maxMemory();
        long target = (sampledEstimate + exactEstimate) / 2;
        int percent = (int) Math.max(10, Math.min(100, target * 100 / maxHeap));
        long budget = Math.max(Admission.BASE_BYTES, maxHeap / 100 * percent);
        assertTrue(budget > sampledEstimate && budget < exactEstimate,
                () -> "budget " + budget + " should separate sampled " + sampledEstimate + " and exact "
                        + exactEstimate + " (percent " + percent + ", heap " + maxHeap + ")");
        assertTrue(sampledEstimate > budget / 4, "sampled estimate should trigger the exact fallback");
        Admission.Limits saved = Admission.jvm().limits();
        Admission.configure(new Admission.Limits(percent, 0, Duration.ZERO, true));
        try {
            assertEquals(budget, Admission.jvm().status().budgetBytes());
            Path out = dir.resolve("refused.pdf");
            assertThrows(Admission.TooLarge.class, () -> PdfToPdfA.convert(file, out));
            assertFalse(Files.exists(out));
        } finally {
            Admission.configure(saved);
        }
    }

    @Test
    void withinLimitsRefusesTheSameOversizedContentAsPeakBytes() throws Exception {
        try (PDDocument doc = new PDDocument()) {
            PDPage page = Hostile.page(doc);
            page.getCOSObject().setItem(org.apache.pdfbox.cos.COSName.CONTENTS,
                    Hostile.repeated(doc, "0.5 0.5 m\n", 20_000_000));
            assertThrows(Decoded.TooLarge.class, () -> ContentCache.run(() -> ContentBudget.peakBytes(doc)));
            assertThrows(Decoded.TooLarge.class, () -> ContentBudget.withinLimits(doc));
        }
        try (PDDocument doc = new PDDocument()) {
            page(doc, "0 0 1 rg 10 10 100 100 re f");
            ContentBudget.withinLimits(doc);
            assertTrue(ContentCache.run(() -> ContentBudget.peakBytes(doc)) > 0);
        }
    }

    @Test
    void anAttachedPdfAWithOversizedContentIsNotCompliantButANormalOneIs() throws Exception {
        Path plain = Samples.write(dir, "s21_tagged");
        Path archive = dir.resolve("archive.pdf");
        PdfToPdfA.convert(plain, archive, PdfToPdfA.Options.defaults().level(PdfALevel.A1B));
        assertTrue(check(Files.readAllBytes(archive)));
        byte[] bomb;
        try (PDDocument doc = Loader.loadPDF(archive.toFile())) {
            Hostile.contentBomb(doc);
            try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                doc.save(out);
                bomb = out.toByteArray();
            }
        }
        // The exact peak refused this before conversion with the same TooLarge, which check() propagates.
        assertThrows(Decoded.TooLarge.class, () -> check(bomb));
    }

    @Test
    void tokensUpToMatchesTokensAndStopsAtTheLimit() {
        Random random = new Random(3);
        byte[] alphabet = " \n\r\t\f\0[]/(<>)a1.-".getBytes(StandardCharsets.ISO_8859_1);
        for (int run = 0; run < 100; run++) {
            byte[] content = new byte[random.nextInt(500)];
            for (int i = 0; i < content.length; i++) {
                content[i] = alphabet[random.nextInt(alphabet.length)];
            }
            long total = ContentTokens.tokens(content);
            assertEquals(total, ContentTokens.tokensUpTo(content, Long.MAX_VALUE));
            if (total > 4) {
                assertEquals(5, ContentTokens.tokensUpTo(content, 4));
            }
        }
    }

    @Test
    void aDocumentWellUnderTheBudgetStillConvertsWhenOversizeIsRefused() throws Exception {
        Path file = writeFile("admitted.pdf", doc -> {
            for (int i = 0; i < 30; i++) {
                page(doc, "0 0 1 rg 10 10 100 100 re f ".repeat(20) + i);
            }
        });
        Admission.Limits saved = Admission.jvm().limits();
        Admission.configure(new Admission.Limits(10, 0, Duration.ZERO, true));
        try {
            Path out = dir.resolve("admitted-out.pdf");
            var result = PdfToPdfA.convert(file, out);
            assertEquals(30, result.pages());
            assertTrue(Files.size(out) > 0);
        } finally {
            Admission.configure(saved);
        }
    }

    private boolean check(byte[] bytes) throws Exception {
        try (PDDocument doc = new PDDocument()) {
            COSStream stream = doc.getDocument().createCOSStream();
            try (var out = stream.createOutputStream()) {
                out.write(bytes);
            }
            return AttachedPdfA.check(stream, false);
        }
    }

    private static String randomText(Random random, int length) {
        StringBuilder text = new StringBuilder(length);
        String alphabet = "abcdefghijklmnopqrstuvwxyz ";
        for (int i = 0; i < length; i++) {
            text.append(alphabet.charAt(random.nextInt(alphabet.length())));
        }
        return text.toString();
    }

    private interface Body {
        void make(PDDocument doc) throws Exception;
    }

    private Path writeFile(String name, Body body) throws Exception {
        Path file = dir.resolve(name);
        try (PDDocument doc = new PDDocument()) {
            body.make(doc);
            doc.save(file.toFile());
        }
        return file;
    }

    private static void page(PDDocument doc, String content) throws Exception {
        PDPage page = Hostile.page(doc);
        if (content != null) {
            page.getCOSObject().setItem(org.apache.pdfbox.cos.COSName.CONTENTS, Hostile.stream(doc, content));
        }
    }
}

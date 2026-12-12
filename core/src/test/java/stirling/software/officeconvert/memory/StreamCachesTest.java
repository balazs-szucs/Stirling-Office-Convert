package stirling.software.officeconvert.memory;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Random;
import java.util.Set;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.io.IOUtils;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.filespecification.PDEmbeddedFile;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.extract.PdfFiles;

/** The hybrid stream cache behind every open: in memory up to an Admission-budget share, temp file past it. */
class StreamCachesTest {

    @TempDir Path dir;

    @Test
    void theInMemoryShareIsTheBudgetOverTheSlotsClamped() {
        long mib = 1L << 20;
        assertEquals(64 * mib, StreamCaches.inMemoryBytes(192L * mib, 3));
        assertEquals(16 * mib, StreamCaches.inMemoryBytes(64L * mib, 4));
        assertEquals(StreamCaches.MAX_IN_MEMORY_BYTES, StreamCaches.inMemoryBytes(4L << 30, 2));
        assertEquals(StreamCaches.MAX_IN_MEMORY_BYTES, StreamCaches.inMemoryBytes(Long.MAX_VALUE / 2, 1));
        assertEquals(StreamCaches.MIN_IN_MEMORY_BYTES, StreamCaches.inMemoryBytes(6L * mib, 1000));
        assertEquals(StreamCaches.MIN_IN_MEMORY_BYTES, StreamCaches.inMemoryBytes(0, 0));
        long live = StreamCaches.inMemoryBytes();
        assertTrue(live >= StreamCaches.MIN_IN_MEMORY_BYTES && live <= StreamCaches.MAX_IN_MEMORY_BYTES, live + "");
        assertThrows(IllegalArgumentException.class, () -> StreamCaches.create(0));
    }

    @Test
    void aSmallDocumentOpensAndSavesIdenticallyThroughPdfFiles() throws IOException {
        Path pdf = sample("small");
        String hybridText;
        byte[] hybridSaved;
        try (PDDocument doc = PdfFiles.open(pdf, null)) {
            assertEquals(3, doc.getNumberOfPages());
            hybridText = new PDFTextStripper().getText(doc);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            doc.save(out);
            hybridSaved = out.toByteArray();
        }
        try (PDDocument doc = Loader.loadPDF(pdf.toFile(), IOUtils.createTempFileOnlyStreamCache())) {
            assertEquals(hybridText, new PDFTextStripper().getText(doc));
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            doc.save(out);
            assertArrayEquals(hybridSaved, out.toByteArray());
        }
    }

    @Test
    void streamDataPastTheCapSpillsToAFileAndSurvivesASave() throws IOException {
        byte[] data = new byte[256 << 10];
        new Random(42).nextBytes(data);
        Set<String> before = scratchFiles();
        byte[] saved;
        try (PDDocument doc = new PDDocument(StreamCaches.create(8 << 10));
                ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDPage page = new PDPage();
            doc.addPage(page);
            PDEmbeddedFile stream = new PDEmbeddedFile(doc, new ByteArrayInputStream(data));
            page.setContents(stream);
            Set<String> spilled = scratchFiles();
            spilled.removeAll(before);
            assertFalse(spilled.isEmpty(), "expected a PDFBox scratch file past the in-memory cap");
            assertArrayEquals(data, stream.createInputStream().readAllBytes());
            doc.save(out);
            saved = out.toByteArray();
        }
        try (PDDocument doc = Loader.loadPDF(saved, null, null, null, IOUtils.createTempFileOnlyStreamCache())) {
            assertArrayEquals(data, doc.getPage(0).getContents().readAllBytes());
        }
    }

    private Path sample(String name) throws IOException {
        Path file = dir.resolve(name + ".pdf");
        try (PDDocument doc = new PDDocument()) {
            for (int i = 0; i < 3; i++) {
                PDPage page = new PDPage();
                doc.addPage(page);
                try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                    cs.beginText();
                    cs.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                    cs.newLineAtOffset(72, 720);
                    cs.showText("page " + i);
                    cs.endText();
                }
            }
            try (OutputStream out = Files.newOutputStream(file)) {
                doc.save(out);
            }
        }
        return file;
    }

    private static Set<String> scratchFiles() throws IOException {
        Set<String> names = new HashSet<>();
        Path tmp = Path.of(System.getProperty("java.io.tmpdir"));
        try (var stream = Files.list(tmp)) {
            stream.filter(p -> p.getFileName().toString().startsWith("PDFBox"))
                    .forEach(p -> names.add(p.getFileName().toString()));
        }
        return names;
    }
}

package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;
import java.util.zip.ZipFile;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.extract.PdfFiles;
import stirling.software.officeconvert.testing.DamagedPdf;

/**
 * A truncated PDF salvaged into blank pages used to convert to EPUB/AZW3 with rc=0
 * and an empty book. Ebook conversions of such recovered, zero-content documents must
 * refuse instead; DOCX and every other salvage behaviour stay as they were. The fixture
 * trio lives in {@code synth/empty-book} (see its README): {@code input.pdf} is cut
 * mid-stream, {@code output.epub} is the control book made from the intact PDF.
 */
class PdfToEbookEmptyBookTest {

    @TempDir Path dir;

    private Path resource(String name) throws IOException {
        Path in = dir.resolve(name);
        try (InputStream stream = getClass().getResourceAsStream("/synth/empty-book/" + name)) {
            assertNotNull(stream, () -> "missing fixture synth/empty-book/" + name);
            Files.copy(stream, in);
        }
        return in;
    }

    private static String chapter(Path epub) throws IOException {
        try (ZipFile zip = new ZipFile(epub.toFile())) {
            var entry = zip.getEntry("OEBPS/text/ch1.xhtml");
            assertNotNull(entry, () -> "no first chapter in " + epub);
            return new String(zip.getInputStream(entry).readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private void assertNoPartFiles() throws IOException {
        try (Stream<Path> files = Files.list(dir)) {
            assertTrue(files.noneMatch(p -> p.getFileName().toString().endsWith(".part")),
                    "a refused conversion left a partial file behind");
        }
    }

    @Test
    void truncatedPdfIsRefusedForEpubAndAzw3WithoutOutput() throws IOException {
        Path input = resource("input.pdf");
        for (String ext : new String[] {"epub", "azw3"}) {
            Path out = dir.resolve("truncated." + ext);
            IOException e = assertThrows(IOException.class, () -> OfficeConvert.convert(input, out), ext);
            assertTrue(e.getMessage().contains("no readable content"),
                    ext + " refusal should say why: " + e.getMessage());
            assertFalse(e instanceof UnsupportedFormatException, ext + " must not be miscalled unsupported: " + e);
            assertFalse(Files.exists(out), ext + " output file must not be created");
        }
        assertNoPartFiles();
    }

    @Test
    void loadedTruncatedPdfIsRefusedToAStreamToo() throws IOException {
        Path input = resource("input.pdf");
        try (PDDocument doc = PdfFiles.open(input, null)) {
            assertNotNull(PdfFiles.repairs(doc).salvaged(), "fixture must take the salvage path");
            IOException e = assertThrows(IOException.class,
                    () -> PdfToEpub.convert(doc, new ByteArrayOutputStream(), PdfToDocx.Options.defaults()));
            assertTrue(e.getMessage().contains("no readable content"), e.getMessage());
            assertThrows(IOException.class,
                    () -> PdfToAzw3.convert(doc, new ByteArrayOutputStream(), PdfToDocx.Options.defaults()));
        }
    }

    @Test
    void docxConversionOfTheTruncatedPdfIsUnchanged() throws IOException {
        Path input = resource("input.pdf");
        Path docx = dir.resolve("truncated.docx");
        OfficeConvert.convert(input, docx);
        assertTrue(Files.exists(docx) && Files.size(docx) > 0, "DOCX salvage semantics must not change");
    }

    @Test
    void salvagedPdfWithReadableContentStillMakesABook() throws IOException {
        Path salvaged = DamagedPdf.hello().without(5).write(dir.resolve("salvaged.pdf"));
        Path epub = dir.resolve("salvaged.epub");
        OfficeConvert.convert(salvaged, epub);
        assertTrue(chapter(epub).contains("Hello PDF-world!"), chapter(epub));
        Path azw3 = dir.resolve("salvaged.azw3");
        OfficeConvert.convert(salvaged, azw3);
        assertTrue(Files.exists(azw3) && Files.size(azw3) > 0);
    }

    @Test
    void validSmallPdfStillMakesBooks() throws IOException {
        Path valid = DamagedPdf.hello().write(dir.resolve("small.pdf"));
        Path epub = dir.resolve("small.epub");
        OfficeConvert.convert(valid, epub);
        assertTrue(chapter(epub).contains("Hello PDF-world!"), chapter(epub));
        Path azw3 = dir.resolve("small.azw3");
        OfficeConvert.convert(valid, azw3);
        assertTrue(Files.exists(azw3) && Files.size(azw3) > 0);
    }

    @Test
    void validBlankPdfStillMakesAnEpub() throws IOException {
        // The refusal is scoped to recovered documents; an intact blank PDF keeps converting.
        Path blank = dir.resolve("blank.pdf");
        try (PDDocument doc = new PDDocument()) {
            doc.addPage(new PDPage(PDRectangle.LETTER));
            doc.save(blank.toFile());
        }
        Path epub = dir.resolve("blank.epub");
        OfficeConvert.convert(blank, epub);
        assertTrue(Files.exists(epub) && Files.size(epub) > 0);
    }

    @Test
    void controlEpubInTheFixtureIsARealBook() throws IOException {
        Path control = resource("output.epub");
        String chapter;
        try (ZipFile zip = new ZipFile(control.toFile())) {
            assertEquals("mimetype", zip.entries().nextElement().getName());
            chapter = chapter(control);
        }
        assertTrue(chapter.contains("Chapter 1: First chapter body marker."), chapter);
        assertTrue(chapter.contains("Chapter 2:") && chapter.contains("Second chapter body"), chapter);
        assertTrue(chapter.contains("Chapter 3:") && chapter.contains("Third chapter body marker."), chapter);
    }
}

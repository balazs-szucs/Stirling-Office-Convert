package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** A Sound or Movie annotation cannot be carried into DOCX or EPUB, so the conversion must name
 * it (subtype, page and, for several on one page, the count) in a left-out warning instead of dropping
 * it silently. The poster appearance may still be drawn. RichMedia is a different loss and a
 * hidden or no-view annotation is not shown in the first place, so neither is named here. */
class MediaAnnotsWarningsTest {

    @TempDir Path dir;

    @Test
    void docxAndEpubNameTheSoundAndMovieAnnotationsLeftOut() throws IOException {
        Path pdf = synthPdf();
        List<String> expected = expectedWarnings();

        for (String ext : new String[] {"docx", "epub"}) {
            Path out = dir.resolve("media-annots." + ext);
            OfficeConvert.Result result =
                    OfficeConvert.convertWithResult(pdf, out, OfficeConvert.Settings.defaults());
            assertEquals(2, result.pages(), ext + ": " + result);
            assertTrue(result.partial(), ext + ": " + result);
            assertEquals(expected, result.warnings(), ext);
            assertTrue(result.warnings().stream().noneMatch(w -> w.contains("RichMedia")), ext + ": " + result);
            String text = zipText(Files.readAllBytes(out));
            assertTrue(text.contains("Media annotations probe page"), ext);
            assertFalse(text.contains("FAKE-AUDIO"), ext + " must not carry the sound stream");
            if ("docx".equals(ext)) {
                // The posters are still drawn as page artwork; only the sound and the movie are left out.
                String lower = text.toLowerCase(Locale.ROOT);
                assertTrue(lower.contains("00b300"), "green Sound poster drawn in DOCX:\n" + text);
                assertTrue(lower.contains("0000ff"), "blue Movie poster drawn in DOCX:\n" + text);
            }
        }
    }

    @Test
    void aStreamedDocxConversionNamesThemToo() throws IOException {
        List<String> expected = expectedWarnings();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (PDDocument doc = Loader.loadPDF(synthPdf().toFile())) {
            OfficeConvert.Result result = OfficeConvert.convertWithResult(doc, out, OfficeConvert.Format.DOCX,
                    OfficeConvert.Settings.defaults());
            assertTrue(result.partial(), result::toString);
            assertEquals(expected, result.warnings());
        }
        assertTrue(out.size() > 0);
    }

    @Test
    void onlyTheConvertedPagesAreNamed() throws IOException {
        Path out = dir.resolve("page-two.docx");
        OfficeConvert.Result result = OfficeConvert.convertWithResult(synthPdf(), out,
                OfficeConvert.Settings.defaults().pages(2, 2));
        assertEquals(1, result.pages(), result::toString);
        assertTrue(result.partial(), result::toString);
        assertEquals(expectedWarnings().subList(2, 4), result.warnings());
        String text = zipText(Files.readAllBytes(out));
        assertTrue(text.contains("Media annotations without posters"));
        assertFalse(text.contains("Media annotations probe page"));
    }

    @Test
    void hiddenAndNoViewSoundAnnotationsAreNotNamed() throws IOException {
        // The fixture carries a hidden Sound annotation on page 1 and a no-view one on page 2: neither
        // is shown, so neither is warned about, and the exact warning list above has no room for them.
        OfficeConvert.Result result = OfficeConvert.convertWithResult(synthPdf(), dir.resolve("again.docx"),
                OfficeConvert.Settings.defaults());
        assertEquals(expectedWarnings(), result.warnings());
        assertTrue(result.warnings().stream().noneMatch(w -> w.contains("Hidden") || w.contains("No-view")),
                result::toString);
    }

    private Path synthPdf() throws IOException {
        Path pdf = dir.resolve("input.pdf");
        try (InputStream in = MediaAnnotsWarningsTest.class.getResourceAsStream("/synth/media-annots/input.pdf")) {
            assertNotNull(in, "synth fixture /synth/media-annots/input.pdf");
            Files.write(pdf, in.readAllBytes());
        }
        return pdf;
    }

    private static List<String> expectedWarnings() throws IOException {
        try (InputStream in = MediaAnnotsWarningsTest.class.getResourceAsStream("/synth/media-annots/expected.txt")) {
            assertNotNull(in, "synth expected warnings /synth/media-annots/expected.txt");
            return new String(in.readAllBytes(), StandardCharsets.UTF_8).lines()
                    .map(String::strip)
                    .filter(line -> !line.isEmpty())
                    .toList();
        }
    }

    private static String zipText(byte[] zip) throws IOException {
        StringBuilder text = new StringBuilder();
        try (ZipInputStream entries = new ZipInputStream(new ByteArrayInputStream(zip))) {
            for (ZipEntry entry; (entry = entries.getNextEntry()) != null;) {
                text.append('\n').append(new String(entries.readAllBytes(), StandardCharsets.ISO_8859_1));
            }
        }
        return text.toString();
    }
}

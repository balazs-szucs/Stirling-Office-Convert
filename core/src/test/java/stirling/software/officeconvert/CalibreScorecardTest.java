package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.html.EpubWriter;

/** PDF /Subject and /Keywords become EPUB dc:subject entries (Calibre parity). */
class CalibreScorecardTest {

    @TempDir
    Path dir;

    private static byte[] resource(String name) throws IOException {
        try (InputStream in = CalibreScorecardTest.class.getResourceAsStream("/synth/calibre-scorecard/" + name)) {
            assertNotNull(in, "missing synth resource " + name);
            return in.readAllBytes();
        }
    }

    private static String opfOf(Path epub) throws IOException {
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(Files.readAllBytes(epub)))) {
            for (ZipEntry entry; (entry = zip.getNextEntry()) != null; ) {
                if (entry.getName().equals("OEBPS/content.opf")) {
                    return new String(zip.readAllBytes(), StandardCharsets.UTF_8);
                }
            }
        }
        throw new AssertionError("no OEBPS/content.opf in " + epub);
    }

    @Test
    void pdfSubjectAndKeywordsBecomeEpubSubjects() throws IOException {
        Path pdf = dir.resolve("input.pdf");
        Files.write(pdf, resource("input.pdf"));
        Path epub = dir.resolve("out.epub");
        OfficeConvert.convert(pdf, epub);
        String opf = opfOf(epub);
        String expected = new String(resource("output.txt"), StandardCharsets.UTF_8);
        int at = -1;
        for (String line : expected.lines().filter(s -> !s.isBlank()).toList()) {
            int next = opf.indexOf(line.strip());
            assertTrue(next > at, "subject line missing or out of order: " + line + "\n" + opf);
            at = next;
        }
    }

    @Test
    void pdfWithoutSubjectOrKeywordsEmitsNoSubject() throws IOException {
        Path pdf = dir.resolve("plain.pdf");
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage();
            doc.addPage(page);
            try (PDPageContentStream content = new PDPageContentStream(doc, page)) {
                content.beginText();
                content.setFont(new PDType1Font(Standard14Fonts.FontName.TIMES_ROMAN), 12);
                content.newLineAtOffset(72, 720);
                content.showText("No subject metadata on this page.");
                content.endText();
            }
            doc.getDocumentInformation().setTitle("Plain");
            doc.save(pdf.toFile());
        }
        Path epub = dir.resolve("plain.epub");
        OfficeConvert.convert(pdf, epub);
        assertFalse(opfOf(epub).contains("<dc:subject>"));
    }

    @Test
    void bookSubjectsAreCleanedAndDeduped() {
        var book = new EpubWriter.Book(null, null, EbookOptions.defaults(),
                Arrays.asList(" alpha ", "", null, "alpha", "beta"));
        assertEquals(List.of("alpha", "beta"), book.subjects());
        assertEquals(List.of(), new EpubWriter.Book(null, null, EbookOptions.defaults()).subjects());
    }
}

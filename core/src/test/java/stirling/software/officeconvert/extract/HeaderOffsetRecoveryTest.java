package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.OfficeConvert;
import stirling.software.officeconvert.UnsupportedFormatException;
import stirling.software.officeconvert.testing.DamagedPdf;

/** A PDF whose first line is garbage, destroyed or lost: pdfinfo and MuPDF recover these. */
class HeaderOffsetRecoveryTest {

    @TempDir Path dir;

    private static byte[] garbage(int count) {
        byte[] junk = new byte[count];
        Arrays.fill(junk, (byte) 'G');
        for (int i = 0; i < count; i += 17) {
            junk[i] = '\n';
        }
        junk[1] = 0;
        junk[2] = 1;
        return junk;
    }

    private static byte[] concat(byte[] head, byte[] body) {
        byte[] joined = Arrays.copyOf(head, head.length + body.length);
        System.arraycopy(body, 0, joined, head.length, body.length);
        return joined;
    }

    private Path write(String name, byte[] bytes) throws IOException {
        Path in = dir.resolve(name);
        Files.write(in, bytes);
        return in;
    }

    private String toText(Path in) throws IOException {
        Path out = in.resolveSibling(in.getFileName() + ".txt");
        OfficeConvert.convert(in, out);
        return Files.readString(out);
    }

    @Test
    void aHeaderDestroyedInPlaceStillConverts() throws IOException {
        byte[] bytes = DamagedPdf.hello().bytes();
        Arrays.fill(bytes, 0, 8, (byte) 'X'); // same length: xref offsets stay valid
        assertEquals("Hello PDF-world!\n", toText(write("destroyed.pdf", bytes)));
    }

    @Test
    void garbageBeforeTheHeaderStillConverts() throws IOException {
        byte[] bytes = concat(garbage(100), DamagedPdf.hello().bytes());
        assertEquals("Hello PDF-world!\n", toText(write("prefixed.pdf", bytes)));
    }

    @Test
    void aLostHeaderLineWithUnmarkedPagesStillConverts() throws IOException {
        // Dropping "%PDF-1.4\n" leaves the binary comment line and offsets 9 too high; without /Type/Page Salvage has no leaf to
        byte[] bytes = DamagedPdf.hello()
                .object(2, "<< /Parent 1 0 R /MediaBox [0 0 612 792] /Resources 3 0 R /Contents [4 0 R] >>")
                .bytes();
        bytes = Arrays.copyOfRange(bytes, 9, bytes.length);
        assertEquals("Hello PDF-world!\n", toText(write("lost-header.pdf", bytes)));
    }

    @Test
    void aWhollyLostHeaderWithUnmarkedPagesStillConverts() throws IOException {
        byte[] bytes = DamagedPdf.hello()
                .object(2, "<< /Parent 1 0 R /MediaBox [0 0 612 792] /Resources 3 0 R /Contents [4 0 R] >>")
                .bytes();
        bytes = Arrays.copyOfRange(bytes, 15, bytes.length); // file now starts at "1 0 obj"
        Path in = write("no-header.pdf", bytes);
        try (PDDocument doc = PdfFiles.open(in, null)) {
            assertEquals(1, doc.getNumberOfPages());
            assertEquals("Hello PDF-world!", new PDFTextStripper().getText(doc).strip());
        }
    }

    @Test
    void theGarbagePrefixedFixtureConvertsToItsText() throws IOException {
        Path in = dir.resolve("garbage-prefixed.pdf");
        try (InputStream resource = getClass().getResourceAsStream("/synth/header-offset/garbage-prefixed.pdf")) {
            Files.copy(resource, in);
        }
        String expected;
        try (InputStream resource = getClass().getResourceAsStream("/synth/header-offset/out.txt")) {
            expected = new String(resource.readAllBytes(), StandardCharsets.UTF_8);
        }
        assertEquals(expected, toText(in));
    }

    @Test
    void plainTextIsStillNotAPdf() throws IOException {
        Path in = Files.writeString(dir.resolve("plain.pdf"), "Just some plain text.\n");
        UnsupportedFormatException e = assertThrows(UnsupportedFormatException.class,
                () -> PdfFiles.open(in, null));
        assertEquals("The PDF could not be opened: the file is not a PDF", e.getMessage());
    }

    @Test
    void anUnrecoverablePdfBodyIsNotCalledANonPdf() throws IOException {
        byte[] bytes = DamagedPdf.hello()
                .without(5)
                .object(2, "<< /Parent 1 0 R /MediaBox [0 0 612 792] /Resources 3 0 R /Contents [4 0 R] >>")
                .bytes();
        bytes = Arrays.copyOfRange(bytes, 9, bytes.length);
        Path in = write("unrecoverable.pdf", bytes);
        IOException e = assertThrows(IOException.class, () -> PdfFiles.open(in, null));
        assertFalse(e instanceof UnsupportedFormatException, e.toString());
        assertTrue(e.getMessage().startsWith("The PDF could not be opened"), e.getMessage());
    }
}

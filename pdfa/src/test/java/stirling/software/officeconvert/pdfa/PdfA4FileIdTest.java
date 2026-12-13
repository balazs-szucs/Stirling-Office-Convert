package stirling.software.officeconvert.pdfa;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSString;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * PDF/A-4 file identifiers (ISO 19005-4, 6.1.3; ISO 32000-2, 14.4): the trailer {@code /ID} shall be an array
 * of two byte strings, and veraPDF fails a missing or empty ID. A usable source ID is preserved verbatim
 * (permanent and changing identifiers may differ, and no length is prescribed); a missing, malformed or
 * empty-element ID is replaced with a fresh pair. See {@code src/test/resources/synth/pdfa4-id/} for the
 * fixture trio.
 */
class PdfA4FileIdTest {

    private static final byte[] CONTROL_ID = hex("0123456789ABCDEF0123456789ABCDEF");

    @TempDir
    Path dir;

    @Test
    void synthTrioEmptyIdIsRegeneratedAndUsableIdIsPreserved() throws Exception {
        Path input = Path.of(getClass().getResource("/synth/pdfa4-id/input.pdf").toURI());
        Path expected = Path.of(getClass().getResource("/synth/pdfa4-id/output.pdf").toURI());
        try (PDDocument d = Loader.loadPDF(Files.readAllBytes(input))) {
            COSArray id = d.getDocument().getDocumentID();
            assertNotNull(id);
            assertEquals(0, bytes(id, 0).length);
            assertEquals(0, bytes(id, 1).length);
        }

        Path out = dir.resolve("trio-a4.pdf");
        PdfToPdfA.convert(input, out, PdfToPdfA.Options.defaults().level(PdfALevel.A4));
        VeraPdf.assertCompliant(out, PdfALevel.A4);
        try (PDDocument d = Loader.loadPDF(out.toFile())) {
            assertEquals(2.0f, d.getVersion());
            COSArray id = d.getDocument().getDocumentID();
            assertNotNull(id);
            assertEquals(16, bytes(id, 0).length);
            assertArrayEquals(bytes(id, 0), bytes(id, 1));
            String xmp = new String(d.getDocumentCatalog().getMetadata().toByteArray(), StandardCharsets.UTF_8);
            assertTrue(xmp.contains("<pdfaid:part>4</pdfaid:part>"), xmp);
            assertTrue(xmp.contains("<pdfaid:rev>2020</pdfaid:rev>"), xmp);
            assertFalse(xmp.contains("pdfaid:conformance"), xmp);
        }

        VeraPdf.assertCompliant(expected, PdfALevel.A4);
        try (PDDocument d = Loader.loadPDF(Files.readAllBytes(expected))) {
            COSArray id = d.getDocument().getDocumentID();
            assertNotNull(id);
            assertArrayEquals(CONTROL_ID, bytes(id, 0));
            assertArrayEquals(CONTROL_ID, bytes(id, 1));
        }
    }

    @Test
    void emptyElementAndMissingIdsAreRegeneratedDifferingIdsArePreserved() throws Exception {
        assertRegenerated("/ID[<> <BBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBB>]");
        assertRegenerated("/ID[<AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA> <>]");
        assertRegenerated("");

        Path in = write("differing", "/ID[<AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA><BBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBB>]");
        Path out = dir.resolve("differing-a4.pdf");
        PdfToPdfA.convert(in, out, PdfToPdfA.Options.defaults().level(PdfALevel.A4));
        VeraPdf.assertCompliant(out, PdfALevel.A4);
        try (PDDocument d = Loader.loadPDF(out.toFile())) {
            COSArray id = d.getDocument().getDocumentID();
            assertNotNull(id);
            assertArrayEquals(hex("AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"), bytes(id, 0));
            assertArrayEquals(hex("BBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBB"), bytes(id, 1));
        }
    }

    private void assertRegenerated(String trailerExtra) throws Exception {
        Path in = write("regen-" + trailerExtra.hashCode(), trailerExtra);
        Path out = dir.resolve("regen-" + trailerExtra.hashCode() + "-a4.pdf");
        PdfToPdfA.convert(in, out, PdfToPdfA.Options.defaults().level(PdfALevel.A4));
        try (PDDocument d = Loader.loadPDF(out.toFile())) {
            COSArray id = d.getDocument().getDocumentID();
            assertNotNull(id);
            assertEquals(2, id.size());
            assertEquals(16, bytes(id, 0).length);
            assertArrayEquals(bytes(id, 0), bytes(id, 1));
        }
    }

    private Path write(String name, String trailerExtra) throws Exception {
        RawPdf raw = RawPdf.page(RawPdf.helvetica(), "BT /F1 12 Tf 72 700 Td (Id) Tj ET");
        raw.trailerExtra = trailerExtra;
        Path in = dir.resolve(name + ".pdf");
        Files.write(in, raw.bytes());
        return in;
    }

    private static byte[] bytes(COSArray id, int index) {
        return assertInstanceOf(COSString.class, id.getObject(index)).getBytes();
    }

    private static byte[] hex(String hex) {
        byte[] out = new byte[hex.length() / 2];
        for (int i = 0; i < out.length; i++) {
            out[i] = (byte) Integer.parseInt(hex.substring(2 * i, 2 * i + 2), 16);
        }
        return out;
    }
}

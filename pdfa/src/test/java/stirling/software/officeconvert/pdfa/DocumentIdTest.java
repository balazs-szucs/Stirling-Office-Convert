package stirling.software.officeconvert.pdfa;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HexFormat;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSString;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.encryption.AccessPermission;
import org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Trailer {@code /ID} semantics on the PDF/A rewrite, one element at a time: element 0 is the
 * permanent identifier and element 1 the revision identifier. A usable element (non-empty byte
 * string, any length) is preserved byte-for-byte; a broken element is minted at 16 bytes without
 * touching the other one, and when element 0 is unusable both elements are minted equal.
 * The empty pair is the veraPDF corpus shape 6-1-3-t01-fail-b (trio in
 * {@code synth/doc-id/}); it used to survive conversion and fail 6.1.3-1 silently.
 */
class DocumentIdTest {

    private static final String H16 = "0123456789abcdef0123456789abcdef";

    @TempDir
    Path dir;

    @Test
    void emptyTrailerIdPairIsMinted() throws Exception {
        Path in;
        try (InputStream resource = getClass().getResourceAsStream("/synth/doc-id/input.pdf")) {
            assertNotNull(resource, "synth trio input.pdf missing from test resources");
            in = dir.resolve("trio-input.pdf");
            Files.copy(resource, in);
        }
        for (PdfALevel level : new PdfALevel[] {PdfALevel.A1B, PdfALevel.A2B}) {
            Path out = convert(in, "empty-pair-" + level, level);
            VeraPdf.assertCompliant(out, level);
            byte[][] ids = ids(out);
            assertEquals(2, ids.length);
            assertEquals(16, ids[0].length);
            assertArrayEquals(ids[0], ids[1], "a minted permanent ID starts with equal elements");
        }
    }

    @Test
    void singleEmptyElementIsMintedWithoutTouchingTheOtherElement() throws Exception {
        Path firstEmpty = convertShape("empty-first", "/ID[<>" + hex(H16) + "]");
        assertEquals(16, ids(firstEmpty)[0].length);
        assertArrayEquals(ids(firstEmpty)[0], ids(firstEmpty)[1],
                "no usable permanent ID, so the pair is minted equal as at creation");
        VeraPdf.assertCompliant(firstEmpty, PdfALevel.A2B);

        Path secondEmpty = convertShape("empty-second", "/ID[" + hex(H16) + "<>]");
        assertArrayEquals(bytes(H16), ids(secondEmpty)[0]);
        assertEquals(16, ids(secondEmpty)[1].length);
        VeraPdf.assertCompliant(secondEmpty, PdfALevel.A2B);
    }

    @Test
    void validPairsArePreservedByteForByteAtAnyLength() throws Exception {
        String[][] shapes = {
            {"short1", "/ID[<AB><CD>]", "ab", "cd"},
            {"long17", "/ID[<0123456789ABCDEF0123456789ABCDEF00><0123456789ABCDEF0123456789ABCDEF00>]",
                H16 + "00", H16 + "00"},
            {"divergent", "/ID[<AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA><BBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBB>]",
                "aa".repeat(16), "bb".repeat(16)},
        };
        for (String[] shape : shapes) {
            Path out = convertShape(shape[0], shape[1]);
            assertArrayEquals(bytes(shape[2]), ids(out)[0], shape[0] + " element 0");
            assertArrayEquals(bytes(shape[3]), ids(out)[1], shape[0] + " element 1");
            VeraPdf.assertCompliant(out, PdfALevel.A2B);
        }
        Path literal = convertShape("literal", "/ID[(permanentidvalue)(revisionidvalue!)]");
        assertArrayEquals("permanentidvalue".getBytes(StandardCharsets.US_ASCII), ids(literal)[0]);
        assertArrayEquals("revisionidvalue!".getBytes(StandardCharsets.US_ASCII), ids(literal)[1]);
        VeraPdf.assertCompliant(literal, PdfALevel.A2B);
    }

    @Test
    void brokenSecondElementDoesNotDestroyThePermanentId() throws Exception {
        for (String[] shape : new String[][] {
            {"second-int", "/ID[" + hex(H16) + " 7]"},
            {"second-name", "/ID[" + hex(H16) + "/Name]"},
        }) {
            Path out = convertShape(shape[0], shape[1]);
            assertArrayEquals(bytes(H16), ids(out)[0], shape[0] + " must keep the permanent ID");
            assertEquals(16, ids(out)[1].length, shape[0] + " element 1 minted");
            VeraPdf.assertCompliant(out, PdfALevel.A2B);
        }
    }

    @Test
    void unusablePermanentIdMintsAnEqualPair() throws Exception {
        for (String[] shape : new String[][] {
            {"missing", ""},
            {"first-int", "/ID[7 " + hex(H16) + "]"},
            {"not-array", "/ID" + hex(H16)},
        }) {
            Path out = convertShape(shape[0], shape[1]);
            byte[][] ids = ids(out);
            assertEquals(16, ids[0].length, shape[0]);
            assertArrayEquals(ids[0], ids[1], shape[0] + " minted pair is equal");
            VeraPdf.assertCompliant(out, PdfALevel.A2B);
        }
    }

    @Test
    void wrongSizedArrayIsNormalizedKeepingUsableElements() throws Exception {
        Path one = convertShape("one-elem", "/ID[" + hex(H16) + "]");
        assertArrayEquals(bytes(H16), ids(one)[0]);
        assertEquals(16, ids(one)[1].length);
        VeraPdf.assertCompliant(one, PdfALevel.A2B);

        Path three = convertShape("three-elem", "/ID[" + hex(H16) + hex("bb".repeat(16)) + hex(H16) + "]");
        assertArrayEquals(bytes(H16), ids(three)[0]);
        assertArrayEquals(bytes("bb".repeat(16)), ids(three)[1]);
        VeraPdf.assertCompliant(three, PdfALevel.A2B);
    }

    @Test
    void encryptedInputKeepsItsPermanentIdOnceEncryptionIsStripped() throws Exception {
        Path in = dir.resolve("locked.pdf");
        try (PDDocument d = new PDDocument()) {
            Hostile.plainPage(d);
            AccessPermission none = new AccessPermission();
            none.setCanPrint(false);
            d.protect(new StandardProtectionPolicy("owner", "", none));
            d.save(in.toFile());
        }
        byte[] permanent;
        try (PDDocument d = Loader.loadPDF(in.toFile(), "")) {
            permanent = ((COSString) d.getDocument().getDocumentID().getObject(0)).getBytes();
        }
        Path out = dir.resolve("unlocked.pdf");
        PdfToPdfA.Result result = PdfToPdfA.convert(in, out);
        assertTrue(result.warnings().stream().anyMatch(w -> w.contains("encryption")), result.warnings().toString());
        assertArrayEquals(permanent, ids(out)[0], "the permanent ID survives, encryption does not");
        try (PDDocument d = Loader.loadPDF(out.toFile())) {
            assertFalse(d.isEncrypted());
        }
        VeraPdf.assertCompliant(out, PdfALevel.A2B);
    }

    private Path convertShape(String name, String trailerExtra) throws Exception {
        RawPdf raw = RawPdf.page(RawPdf.helvetica(), "BT /F1 12 Tf 72 700 Td (FD69HELLO) Tj ET");
        raw.trailerExtra = trailerExtra;
        return convert(Hostile.write(dir, name, raw), name, PdfALevel.A2B);
    }

    private Path convert(Path in, String name, PdfALevel level) throws Exception {
        Path out = dir.resolve(name + ".pdf");
        PdfToPdfA.convert(in, out, PdfToPdfA.Options.defaults().level(level));
        return out;
    }

    private static byte[][] ids(Path pdf) throws Exception {
        try (PDDocument d = Loader.loadPDF(pdf.toFile())) {
            COSArray id = d.getDocument().getDocumentID();
            assertNotNull(id, "trailer /ID missing in output");
            assertEquals(2, id.size(), "output /ID must have exactly two elements");
            return new byte[][] {((COSString) id.getObject(0)).getBytes(),
                ((COSString) id.getObject(1)).getBytes()};
        }
    }

    private static String hex(String lowerHex) {
        return "<" + lowerHex.toUpperCase(java.util.Locale.ROOT) + ">";
    }

    private static byte[] bytes(String lowerHex) {
        return HexFormat.of().parseHex(lowerHex);
    }
}

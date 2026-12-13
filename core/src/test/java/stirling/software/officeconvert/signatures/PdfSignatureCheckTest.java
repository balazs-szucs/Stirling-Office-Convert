package stirling.software.officeconvert.signatures;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.signatures.PdfSignatureCheck.DigestStatus;
import stirling.software.officeconvert.signatures.PdfSignatureCheck.Report;
import stirling.software.officeconvert.signatures.PdfSignatureCheck.Signature;
import stirling.software.officeconvert.signatures.PdfSignatureCheck.SignatureStatus;
import stirling.software.officeconvert.testing.DamagedPdf;

class PdfSignatureCheckTest {

    @TempDir Path dir;

    private static byte[] fixture(String name) throws IOException {
        String resource = "/synth/sigcheck/" + name;
        try (InputStream in = PdfSignatureCheckTest.class.getResourceAsStream(resource)) {
            assertNotNull(in, "missing test fixture " + resource);
            return in.readAllBytes();
        }
    }

    private static Signature only(Report report) {
        assertTrue(report.signed(), report.toString());
        assertEquals(1, report.signatures().size(), report.toString());
        return report.signatures().get(0);
    }

    @Test
    void detachedSha256SignaturePassesInternalChecks() throws IOException {
        Report report = PdfSignatureCheck.check(fixture("detached-valid.pdf"));
        Signature sig = only(report);
        assertEquals("Signature1", sig.fieldName());
        assertEquals("Adobe.PPKLite", sig.filter());
        assertEquals("adbe.pkcs7.detached", sig.subFilter());
        assertEquals("FD487 Test Signer", sig.signerName());
        assertTrue(sig.byteRangeWellFormed(), sig.notes().toString());
        assertEquals(0, sig.trailingUncoveredBytes(), sig.notes().toString());
        assertEquals("SHA-256", sig.digestAlgorithm());
        assertEquals(DigestStatus.MATCH, sig.digestStatus(), sig.notes().toString());
        assertEquals(SignatureStatus.VALID, sig.signatureStatus(), sig.notes().toString());
        assertNotNull(sig.signerSubject(), sig.notes().toString());
        assertTrue(sig.signerSubject().contains("CN=FD487 Test Signer"), sig.signerSubject());
        assertNotNull(sig.cmsSigningTime(), sig.notes().toString());
        assertTrue(sig.checksPass(), sig.notes().toString());
        assertTrue(report.allChecksPass());
    }

    @Test
    void tamperedContentBreaksTheDigestMatch() throws IOException {
        Signature sig = only(PdfSignatureCheck.check(fixture("detached-tampered.pdf")));
        assertTrue(sig.byteRangeWellFormed(), sig.notes().toString());
        assertEquals(DigestStatus.MISMATCH, sig.digestStatus(), sig.notes().toString());
        // The signed attributes themselves are untouched, so the CMS
        // signature over them still verifies; the digest verdict is what
        // catches the changed content.
        assertEquals(SignatureStatus.VALID, sig.signatureStatus(), sig.notes().toString());
        assertFalse(sig.checksPass());
    }

    @Test
    void sha1EncapsulatedDigestFormIsChecked() throws IOException {
        Signature sig = only(PdfSignatureCheck.check(fixture("sha1-valid.pdf")));
        assertEquals("adbe.pkcs7.sha1", sig.subFilter());
        assertEquals("SHA-1", sig.digestAlgorithm());
        assertEquals(DigestStatus.MATCH, sig.digestStatus(), sig.notes().toString());
        assertEquals(SignatureStatus.VALID, sig.signatureStatus(), sig.notes().toString());
        assertTrue(sig.checksPass(), sig.notes().toString());
        assertTrue(sig.notes().stream().anyMatch(n -> n.contains("weak digest")), sig.notes().toString());
    }

    @Test
    void unsignedFieldReportsNoSignatures() throws IOException {
        Report report = PdfSignatureCheck.check(fixture("unsigned.pdf"));
        assertFalse(report.signed());
        assertTrue(report.signatures().isEmpty());
        assertFalse(report.allChecksPass());
    }

    @Test
    void pathAndBytesAgree() throws IOException {
        Path in = dir.resolve("signed.pdf");
        Files.write(in, fixture("detached-valid.pdf"));
        assertEquals(
                PdfSignatureCheck.check(Files.readAllBytes(in)), PdfSignatureCheck.check(in));
    }

    @Test
    void zeroedContentsIsReportedNotPassed() throws IOException {
        byte[] bytes = fixture("detached-valid.pdf");
        int from = indexOf(bytes, "/Contents<") + "/Contents<".length();
        int to = indexOf(bytes, ">", from);
        Arrays.fill(bytes, from, to, (byte) '0');
        Signature sig = only(PdfSignatureCheck.check(bytes));
        assertTrue(sig.byteRangeWellFormed(), sig.notes().toString());
        assertEquals(DigestStatus.UNKNOWN, sig.digestStatus(), sig.notes().toString());
        assertEquals(SignatureStatus.UNKNOWN, sig.signatureStatus(), sig.notes().toString());
        assertNull(sig.signerSubject());
        assertFalse(sig.checksPass());
        assertTrue(sig.notes().stream().anyMatch(n -> n.contains("placeholder")), sig.notes().toString());
    }

    @Test
    void byteRangePastTheEndOfTheFileIsNotWellFormed() throws IOException {
        byte[] bytes = fixture("detached-valid.pdf");
        int at = indexOf(bytes, "/ByteRange [") + "/ByteRange [".length();
        String token = "0 0000000623 0000017009 9999999999";
        System.arraycopy(token.getBytes(StandardCharsets.US_ASCII), 0, bytes, at, token.length());
        Signature sig = only(PdfSignatureCheck.check(bytes));
        assertFalse(sig.byteRangeWellFormed(), sig.notes().toString());
        assertEquals(-1, sig.trailingUncoveredBytes());
        assertEquals(DigestStatus.UNKNOWN, sig.digestStatus(), sig.notes().toString());
        assertFalse(sig.checksPass());
        assertTrue(sig.notes().stream().anyMatch(n -> n.contains("runs past")), sig.notes().toString());
    }

    @Test
    void bytesAppendedAfterSigningAreReportedAsUncovered() throws IOException {
        byte[] valid = fixture("detached-valid.pdf");
        byte[] extra = "\n% appended\n".getBytes(StandardCharsets.US_ASCII);
        assertEquals(12, extra.length);
        byte[] grown = Arrays.copyOf(valid, valid.length + extra.length);
        System.arraycopy(extra, 0, grown, valid.length, extra.length);
        Signature sig = only(PdfSignatureCheck.check(grown));
        assertEquals(12, sig.trailingUncoveredBytes(), sig.notes().toString());
        assertEquals(DigestStatus.MATCH, sig.digestStatus(), sig.notes().toString());
        assertTrue(sig.notes().stream().anyMatch(n -> n.contains("not covered by this")), sig.notes().toString());
    }

    @Test
    void permsOnlySignatureIsFoundWithoutAField() throws IOException {
        byte[] bytes = DamagedPdf.hello()
                .object(5, "<< /Pages 1 0 R /Type /Catalog /Perms << /DocMDP 6 0 R >> >>")
                .object(6, "<< /Type /Sig /Filter /Adobe.PPKLite /SubFilter /adbe.pkcs7.detached"
                        + " /ByteRange [0 0000000000 0000000000 0000000000] /Contents<0000> >>")
                .bytes();
        int contentsAt = indexOf(bytes, "/Contents<") + "/Contents<".length() - 1;
        int gapEnd = indexOf(bytes, ">", contentsAt) + 1;
        String token = "0 " + String.format("%010d", contentsAt) + " "
                + String.format("%010d", gapEnd) + " " + String.format("%010d", bytes.length - gapEnd);
        int at = indexOf(bytes, "/ByteRange [") + "/ByteRange [".length();
        System.arraycopy(token.getBytes(StandardCharsets.US_ASCII), 0, bytes, at, token.length());
        Signature sig = only(PdfSignatureCheck.check(bytes));
        assertNull(sig.fieldName());
        assertEquals("adbe.pkcs7.detached", sig.subFilter());
        assertTrue(sig.byteRangeWellFormed(), sig.notes().toString());
        assertEquals(DigestStatus.UNKNOWN, sig.digestStatus(), sig.notes().toString());
        assertFalse(sig.checksPass());
    }

    @Test
    void emptyAndNonPdfInputIsRefused() {
        assertThrows(IOException.class, () -> PdfSignatureCheck.check(new byte[0]));
        assertThrows(IOException.class,
                () -> PdfSignatureCheck.check("not a pdf".getBytes(StandardCharsets.US_ASCII)));
        assertThrows(NullPointerException.class, () -> PdfSignatureCheck.check((byte[]) null));
    }

    private static int indexOf(byte[] bytes, String needle) {
        return indexOf(bytes, needle, 0);
    }

    private static int indexOf(byte[] bytes, String needle, int from) {
        byte[] looking = needle.getBytes(StandardCharsets.ISO_8859_1);
        for (int i = Math.max(from, 0); i + looking.length <= bytes.length; i++) {
            boolean match = true;
            for (int j = 0; j < looking.length; j++) {
                if (bytes[i + j] != looking[j]) {
                    match = false;
                    break;
                }
            }
            if (match) {
                return i;
            }
        }
        return -1;
    }
}

package stirling.software.officeconvert.optimize;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * A document security store (DSS) with its VRI revocation information must survive
 * optimization. An unsigned DSS is preserved verbatim (contents) through a rewrite; a signed
 * LTV document is left byte-for-byte unchanged, with the DSS named in the warning.
 */
class LtvPreservationTest {

    @TempDir
    Path dir;

    private static final PdfOptimizer.Options REWRITE = PdfOptimizer.Options.defaults().alwaysRewrite(true);

    private static final String VRI_KEY = "0123456789ABCDEF0123456789ABCDEF01234567";

    private static final Path TRIO = Path.of("src/test/resources/synth/ltv");

    private record Dss(List<byte[]> certs, List<byte[]> ocsps, List<byte[]> crls,
            String vriKey, List<byte[]> vriCerts, List<byte[]> vriOcsps, List<byte[]> vriCrls, String tu) {}

    private static List<byte[]> decoded(COSDictionary holder, String key) throws IOException {
        COSArray array = (COSArray) holder.getDictionaryObject(COSName.getPDFName(key));
        List<byte[]> out = new ArrayList<>();
        if (array != null) {
            for (int i = 0; i < array.size(); i++) {
                COSStream s = (COSStream) array.getObject(i);
                out.add(s.createInputStream().readAllBytes());
            }
        }
        return out;
    }

    private static Dss dss(Path pdf) throws IOException {
        try (PDDocument d = Loader.loadPDF(pdf.toFile())) {
            COSDictionary cat = d.getDocumentCatalog().getCOSObject();
            COSDictionary store = (COSDictionary) cat.getDictionaryObject(COSName.getPDFName("DSS"));
            assertNotNull(store, "catalog /DSS missing in " + pdf);
            COSDictionary vri = (COSDictionary) store.getDictionaryObject(COSName.getPDFName("VRI"));
            assertNotNull(vri, "DSS /VRI missing");
            assertEquals(1, vri.keySet().size(), "expected one VRI entry");
            COSName key = vri.keySet().iterator().next();
            COSDictionary entry = (COSDictionary) vri.getDictionaryObject(key);
            String tu = entry.getString(COSName.getPDFName("TU"));
            return new Dss(decoded(store, "Certs"), decoded(store, "OCSPs"), decoded(store, "CRLs"),
                    key.getName(), decoded(entry, "Cert"), decoded(entry, "OCSP"), decoded(entry, "CRL"), tu);
        }
    }

    private static void assertBytes(List<byte[]> expected, List<byte[]> actual, String what) {
        assertEquals(expected.size(), actual.size(), what + " count");
        for (int i = 0; i < expected.size(); i++) {
            assertArrayEquals(expected.get(i), actual.get(i), what + " stream " + i + " bytes changed");
        }
    }

    private static void assertSameDss(Dss expected, Dss actual) {
        assertBytes(expected.certs(), actual.certs(), "DSS/Certs");
        assertBytes(expected.ocsps(), actual.ocsps(), "DSS/OCSPs");
        assertBytes(expected.crls(), actual.crls(), "DSS/CRLs");
        assertEquals(expected.vriKey(), actual.vriKey(), "VRI key");
        assertBytes(expected.vriCerts(), actual.vriCerts(), "VRI/Cert");
        assertBytes(expected.vriOcsps(), actual.vriOcsps(), "VRI/OCSP");
        assertBytes(expected.vriCrls(), actual.vriCrls(), "VRI/CRL");
        assertEquals(expected.tu(), actual.tu(), "VRI/TU");
    }

    @Test
    void unsignedDssSurvivesRewriteVerbatim() throws Exception {
        Path in = TRIO.resolve("input.pdf");
        assertTrue(Files.exists(in), "synth trio input missing");
        Path out = dir.resolve("out.pdf");
        PdfOptimizer.Result r = PdfOptimizer.optimize(in, out, REWRITE);
        assertTrue(r.rewritten(), "expected a rewrite, warnings=" + r.warnings());
        assertSameDss(dss(in), dss(out));
        Pages.assertSameRendering(in, out);
    }

    @Test
    void synthTrioOutputIsTheOptimizedInput() throws Exception {
        Path in = TRIO.resolve("input.pdf");
        Path expected = TRIO.resolve("output.pdf");
        assertTrue(Files.exists(expected), "synth trio output missing; see README.txt");
        assertTrue(Files.readString(TRIO.resolve("README.txt"), StandardCharsets.UTF_8).contains("DSS"));
        assertSameDss(dss(in), dss(expected));
        Pages.assertSameRendering(in, expected);
        // And the trio output is what this build produces from the input now.
        Path out = dir.resolve("trio.pdf");
        PdfOptimizer.optimize(in, out, REWRITE);
        assertSameDss(dss(expected), dss(out));
        Pages.assertSameRendering(expected, out);
    }

    @Test
    void signedLtvDocumentIsLeftUnchangedAndTheDssIsNamed() throws Exception {
        Path in = signedLtv();
        Path out = dir.resolve("signed-out.pdf");
        PdfOptimizer.Result r = PdfOptimizer.optimize(in, out, REWRITE);
        assertFalse(r.rewritten(), "a signed LTV document must not be rewritten");
        assertArrayEquals(Files.readAllBytes(in), Files.readAllBytes(out), "signed bytes changed");
        assertEquals(1, r.warnings().size(), r.warnings().toString());
        String warning = r.warnings().get(0);
        assertTrue(warning.contains("signed"), warning);
        assertTrue(warning.contains("document security store (DSS/LTV revocation information)"), warning);
        assertSameDss(dss(in), dss(out));
    }

    private Path signedLtv() throws IOException {
        String content = "BT /F1 12 Tf 20 700 Td (Signed LTV probe page) Tj ET";
        RawPdf raw = new RawPdf();
        raw.add("<</Type/Catalog/Pages 2 0 R/DSS 5 0 R/AcroForm 14 0 R/Perms<</DocMDP 15 0 R>>>>");
        raw.add("<</Type/Pages/Kids[3 0 R]/Count 1>>");
        raw.add("<</Type/Page/Parent 2 0 R/MediaBox[0 0 612 792]"
                + "/Resources<</Font<</F1 13 0 R>>>>/Contents 4 0 R/Annots[16 0 R]>>");
        raw.add(RawPdf.stream("", content));
        raw.add("<</Type/DSS/Certs[6 0 R]/OCSPs[7 0 R]/CRLs[8 0 R]/VRI<</" + VRI_KEY + " 9 0 R>>>>");
        raw.add(RawPdf.stream("", "FAKE-CERT-DER-0001-DSS-CERT-BYTES".repeat(3)));
        raw.add(RawPdf.stream("", "FAKE-OCSP-RESPONSE-DSS-OCSP-BYTES".repeat(3)));
        raw.add(RawPdf.stream("", "FAKE-CRL-DSS-CRL-BYTES".repeat(3)));
        raw.add("<</Cert[10 0 R]/OCSP[11 0 R]/CRL[12 0 R]/TU(D:20261213000000Z)>>");
        raw.add(RawPdf.stream("", "FAKE-VRI-CERT-BYTES-101010".repeat(3)));
        raw.add(RawPdf.stream("", "FAKE-VRI-OCSP-BYTES-202020".repeat(3)));
        raw.add(RawPdf.stream("", "FAKE-VRI-CRL-BYTES-303030".repeat(3)));
        raw.add("<</Type/Font/Subtype/Type1/BaseFont/Helvetica/Encoding/WinAnsiEncoding>>");
        raw.add("<</Fields[16 0 R]/SigFlags 3/DA(/Helv 0 Tf 0 g)>>");
        raw.add("<</Type/Sig/Filter/Adobe.PPKLite/SubFilter/adbe.pkcs7.detached"
                + "/ByteRange[0 100 200 50]/Contents<" + "00".repeat(32) + ">/M(D:20261213000000Z)>>");
        raw.add("<</Type/Annot/Subtype/Widget/FT/Sig/T(signature)/V 15 0 R"
                + "/Rect[0 0 100 20]/P 3 0 R>>");
        Path in = dir.resolve("signed-ltv.pdf");
        Files.write(in, raw.bytes());
        return in;
    }
}

package stirling.software.officeconvert.pdfa;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSInteger;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.cos.COSString;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * DSS/LTV revocation information and PDF/A conversion.
 * Unsigned DSS is preserved verbatim; when the signature it validates is stripped, the DSS
 * must go with it (its VRI keys are hashes of the removed signature Contents) and be named
 * in the warning instead of being left orphaned.
 */
class LtvPreservationTest {

    @TempDir
    Path dir;

    private static final COSName DSS = COSName.getPDFName("DSS");

    private static final String VRI_KEY = "0123456789ABCDEF0123456789ABCDEF01234567";

    @Test
    void unsignedDssIsPreservedVerbatim() throws Exception {
        Path in = dir.resolve("unsigned-ltv.pdf");
        writeDoc(in, false);
        Path out = dir.resolve("unsigned-out.pdf");
        PdfToPdfA.Result r = PdfToPdfA.convert(in, out, PdfToPdfA.Options.defaults().level(PdfALevel.A2B));
        assertTrue(r.warnings().stream().noneMatch(w -> w.contains("document security store")),
                "unsigned DSS must not be reported removed: " + r.warnings());
        try (PDDocument d = Loader.loadPDF(out.toFile())) {
            COSDictionary store = store(d);
            assertNotNull(store, "catalog /DSS lost");
            assertEquals(List.of("FAKE-CERT-DER-0001-DSS-CERT-BYTES".repeat(3)), texts(store, "Certs"));
            COSDictionary vri = (COSDictionary) store.getDictionaryObject(COSName.getPDFName("VRI"));
            assertNotNull(vri);
            assertEquals(1, vri.keySet().size());
            COSDictionary entry = (COSDictionary) vri.getDictionaryObject(COSName.getPDFName(VRI_KEY));
            assertNotNull(entry, "VRI entry keyed by signature hash lost");
            assertEquals("D:20261213000000Z", entry.getString(COSName.getPDFName("TU")));
            assertEquals(List.of("FAKE-VRI-CERT-BYTES-101010".repeat(3)), texts(entry, "Cert"));
        }
    }

    @Test
    void signedDssIsRemovedWithItsSignatureAndNamed() throws Exception {
        Path in = dir.resolve("signed-ltv.pdf");
        writeDoc(in, true);
        Path out = dir.resolve("signed-out.pdf");
        PdfToPdfA.Result r = PdfToPdfA.convert(in, out, PdfToPdfA.Options.defaults().level(PdfALevel.A2B));
        assertTrue(r.warnings().stream().anyMatch(w -> w.contains("Removed digital signatures")
                        && w.contains("document security store (DSS/LTV revocation information)")),
                "warning must name the removed DSS/LTV data: " + r.warnings());
        try (PDDocument d = Loader.loadPDF(out.toFile())) {
            COSDictionary cat = d.getDocumentCatalog().getCOSObject();
            assertNull(cat.getDictionaryObject(DSS),
                    "DSS/VRI for a removed signature must not be left orphaned");
            assertNull(cat.getDictionaryObject(COSName.PERMS));
        }
    }

    private static COSDictionary store(PDDocument d) {
        return (COSDictionary) d.getDocumentCatalog().getCOSObject().getDictionaryObject(DSS);
    }

    private static List<String> texts(COSDictionary holder, String key) throws Exception {
        COSArray array = (COSArray) holder.getDictionaryObject(COSName.getPDFName(key));
        List<String> out = new ArrayList<>();
        if (array != null) {
            for (int i = 0; i < array.size(); i++) {
                out.add(new String(((COSStream) array.getObject(i)).createInputStream().readAllBytes(),
                        StandardCharsets.ISO_8859_1));
            }
        }
        return out;
    }

    private static COSStream fakeStream(PDDocument d, String data) throws Exception {
        COSStream s = d.getDocument().createCOSStream();
        try (OutputStream o = s.createOutputStream()) {
            o.write(data.getBytes(StandardCharsets.ISO_8859_1));
        }
        return s;
    }

    private static COSArray streams(PDDocument d, String... datas) throws Exception {
        COSArray a = new COSArray();
        for (String data : datas) {
            a.add(fakeStream(d, data));
        }
        return a;
    }

    private static void writeDoc(Path in, boolean signed) throws Exception {
        try (PDDocument d = new PDDocument()) {
            PDPage p = DocumentSamples.page(d, "LTV DSS probe page");
            COSDictionary cat = d.getDocumentCatalog().getCOSObject();

            COSDictionary entry = new COSDictionary();
            entry.setItem(COSName.getPDFName("Cert"), streams(d, "FAKE-VRI-CERT-BYTES-101010".repeat(3)));
            entry.setItem(COSName.getPDFName("OCSP"), streams(d, "FAKE-VRI-OCSP-BYTES-202020".repeat(3)));
            entry.setItem(COSName.getPDFName("CRL"), streams(d, "FAKE-VRI-CRL-BYTES-303030".repeat(3)));
            entry.setString(COSName.getPDFName("TU"), "D:20261213000000Z");
            COSDictionary vri = new COSDictionary();
            vri.setItem(COSName.getPDFName(VRI_KEY), entry);

            COSDictionary store = new COSDictionary();
            store.setItem(COSName.TYPE, DSS);
            store.setItem(COSName.CERTS, streams(d, "FAKE-CERT-DER-0001-DSS-CERT-BYTES".repeat(3)));
            store.setItem(COSName.getPDFName("OCSPs"), streams(d, "FAKE-OCSP-RESPONSE-DSS-OCSP-BYTES".repeat(3)));
            store.setItem(COSName.getPDFName("CRLs"), streams(d, "FAKE-CRL-DSS-CRL-BYTES".repeat(3)));
            store.setItem(COSName.getPDFName("VRI"), vri);
            cat.setItem(DSS, store);

            if (signed) {
                COSDictionary sig = new COSDictionary();
                sig.setItem(COSName.TYPE, COSName.SIG);
                sig.setItem(COSName.FILTER, COSName.getPDFName("Adobe.PPKLite"));
                sig.setItem(COSName.SUB_FILTER, COSName.getPDFName("adbe.pkcs7.detached"));
                COSArray range = new COSArray();
                for (int v : new int[] {0, 100, 200, 50}) {
                    range.add(COSInteger.get(v));
                }
                sig.setItem(COSName.BYTERANGE, range);
                sig.setItem(COSName.CONTENTS, new COSString(new byte[32]));
                COSDictionary field = DocumentSamples.annot("Widget", 50, 700);
                field.setItem(COSName.FT, COSName.SIG);
                field.setString(COSName.T, "signature");
                field.setItem(COSName.V, sig);
                COSDictionary ap = new COSDictionary();
                ap.setItem(COSName.N, ObjectSamples.form(d, "0 0 100 20 re S"));
                field.setItem(COSName.AP, ap);
                COSArray annots = new COSArray();
                annots.add(field);
                p.getCOSObject().setItem(COSName.ANNOTS, annots);
                COSDictionary acro = new COSDictionary();
                COSArray fields = new COSArray();
                fields.add(field);
                acro.setItem(COSName.FIELDS, fields);
                acro.setInt(COSName.getPDFName("SigFlags"), 3);
                cat.setItem(COSName.ACRO_FORM, acro);
                COSDictionary perms = new COSDictionary();
                perms.setItem("DocMDP", sig);
                cat.setItem(COSName.PERMS, perms);
            }
            d.save(in.toFile());
        }
    }
}

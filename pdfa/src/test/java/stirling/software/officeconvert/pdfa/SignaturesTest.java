package stirling.software.officeconvert.pdfa;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class SignaturesTest {

    @TempDir
    Path dir;

    @ParameterizedTest
    @EnumSource(value = PdfALevel.class, names = {"A1B", "A2B"})
    void signedFieldsBecomePartOfThePageAndTheSignatureGoes(PdfALevel level) throws Exception {
        Path in = RuleSamples.write(dir, "d02_signature");
        Path out = dir.resolve("out.pdf");
        PdfToPdfA.convert(in, out, PdfToPdfA.Options.defaults().level(level));
        try (PDDocument d = Loader.loadPDF(out.toFile())) {
            assertTrue(d.getPage(0).getAnnotations().isEmpty());
            assertNull(d.getDocumentCatalog().getCOSObject().getDictionaryObject(COSName.PERMS));
            var acro = d.getDocumentCatalog().getAcroForm(null);
            assertTrue(acro == null || acro.getFields().isEmpty());
        }
        assertTrue(ColourRenderingTest.differing(ColourRenderingTest.render(in), ColourRenderingTest.render(out)) < 0.001);
    }

    private Path raw(String name, String catalog, String... objects) throws Exception {
        RawPdf r = RawPdf.page("", "0 0 1 rg 10 10 50 50 re f");
        r.set(1, catalog);
        for (String object : objects) {
            r.add(object);
        }
        return Hostile.write(dir, name, r);
    }

    @Test
    void corruptSignatureValueIsRemovedAndReported() throws Exception {
        // SG08: /FT /Sig whose /V is a string, not a signature dictionary.
        Path in = raw("corrupt-v",
                "<</Type/Catalog/Pages 2 0 R/AcroForm<</Fields[5 0 R]/SigFlags 3>>>>",
                "<</FT/Sig/T(Signature1)/V(not-a-dict)/Rect[0 0 0 0]/Subtype/Widget/Type/Annot>>");
        Path out = dir.resolve("corrupt-v-out.pdf");
        var result = PdfToPdfA.convert(in, out);
        assertTrue(result.warnings().stream().anyMatch(w -> w.contains("Removed digital signatures")),
                result.warnings().toString());
        try (PDDocument d = Loader.loadPDF(out.toFile())) {
            COSDictionary cat = d.getDocumentCatalog().getCOSObject();
            var acro = (COSDictionary) cat.getDictionaryObject(COSName.ACRO_FORM);
            assertTrue(acro == null || !acro.containsKey(COSName.getPDFName("SigFlags")),
                    "SigFlags must not claim signatures that were removed");
        }
    }

    @Test
    void dssIsRemovedWithTheSignaturesItValidated() throws Exception {
        Path in = raw("with-dss",
                "<</Type/Catalog/Pages 2 0 R/AcroForm<</Fields[5 0 R]/SigFlags 3>>"
                        + "/DSS<</Certs[7 0 R]/OCSPs[]/VRI<</ABC<< /Cert[7 0 R]>>>>>>",
                "<</FT/Sig/T(Timestamp1)/V 6 0 R/Rect[0 0 0 0]/Subtype/Widget/Type/Annot>>",
                "<</Type/DocTimeStamp/Filter/Adobe.PPKLite/ByteRange[0 10 20 10]/Contents<00>>>",
                RawPdf.stream("", "CERT"));
        Path out = dir.resolve("with-dss-out.pdf");
        var result = PdfToPdfA.convert(in, out);
        assertTrue(result.warnings().stream().anyMatch(w -> w.contains("/DSS")),
                result.warnings().toString());
        try (PDDocument d = Loader.loadPDF(out.toFile())) {
            assertFalse(d.getDocumentCatalog().getCOSObject().containsKey(COSName.getPDFName("DSS")),
                    "a dangling /DSS must not survive signature removal");
        }
    }

    @Test
    void orphanDssWithoutSignatureIsRemovedAndReported() throws Exception {
        Path in = raw("orphan-dss",
                "<</Type/Catalog/Pages 2 0 R/DSS<</Certs[]/VRI<</ABC<< /Cert[]>>>>>>");
        Path out = dir.resolve("orphan-dss-out.pdf");
        var result = PdfToPdfA.convert(in, out);
        assertTrue(result.warnings().stream().anyMatch(w -> w.contains("/DSS")),
                result.warnings().toString());
        try (PDDocument d = Loader.loadPDF(out.toFile())) {
            assertFalse(d.getDocumentCatalog().getCOSObject().containsKey(COSName.getPDFName("DSS")));
        }
    }
}

package stirling.software.officeconvert.optimize;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.interactive.digitalsignature.PDSignature;
import org.apache.pdfbox.pdmodel.interactive.form.PDAcroForm;
import org.apache.pdfbox.pdmodel.interactive.form.PDSignatureField;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Signed PDFs through the optimizer (policy): any document carrying a signature dictionary is copied
 * byte-identically with a warning, whatever its DocMDP permission, because the optimizer rewrites the whole
 * file and would stale every /ByteRange. Fixtures in {@code synth/signed-optimize} carry a self-consistent
 * /ByteRange (the whole file except the /Contents hex string), so the post-conversion check is meaningful:
 * the covered bytes of the input must still be the covered bytes of the output.
 */
class SignedOptimizeTest {

    @TempDir
    Path dir;

    private static final List<String> FIXTURES = List.of("docmdp-p1.pdf", "docmdp-p2.pdf", "docmdp-p3.pdf",
            "plain-signed.pdf");

    private static byte[] fixture(String name) throws Exception {
        try (InputStream in = SignedOptimizeTest.class.getResourceAsStream("/synth/signed-optimize/" + name)) {
            assertTrue(in != null, "fixture " + name + " is on the test classpath");
            return in.readAllBytes();
        }
    }

    @Test
    void fixturesCarryASelfConsistentByteRange() throws Exception {
        for (String name : FIXTURES) {
            byte[] pdf = fixture(name);
            List<long[]> ranges = byteRanges(pdf);
            assertEquals(1, ranges.size(), name + " has exactly one signature");
            long[] r = ranges.get(0);
            assertEquals(0, r[0], name);
            assertEquals(pdf.length, r[2] + r[3], name + ": covered bytes reach end of file");
            String gap = new String(pdf, (int) r[1], (int) (r[2] - r[1]), StandardCharsets.ISO_8859_1);
            assertTrue(gap.startsWith("<") && gap.endsWith(">") && gap.length() > 2,
                    name + ": the uncovered gap is the /Contents hex string");
        }
    }

    @Test
    void signedDocumentsAreCopiedUnchangedWithAWarning() throws Exception {
        for (String name : FIXTURES) {
            byte[] input = fixture(name);
            Path in = dir.resolve(name);
            Files.write(in, input);
            for (PdfOptimizer.Options options : new PdfOptimizer.Options[] {PdfOptimizer.Options.defaults(),
                    PdfOptimizer.Options.defaults().alwaysRewrite(true)}) {
                Path out = dir.resolve("out-" + name);
                PdfOptimizer.Result result = PdfOptimizer.optimize(in, out, options);
                assertFalse(result.rewritten(), name);
                assertTrue(result.warnings().stream().anyMatch(w -> w.contains("signed")),
                        name + ": " + result.warnings());
                byte[] output = Files.readAllBytes(out);
                assertArrayEquals(input, output, name + ": output is the input, byte for byte");
                assertEquals(coveredDigests(input), coveredDigests(output),
                        name + ": /ByteRange still covers the same bytes");
            }
        }
    }

    @Test
    void theDocumentApiRefusesSignedDocuments() throws Exception {
        // The stream API cannot hand back the caller's original bytes (it only ever had the document),
        // and any save of the loaded document already invalidates the signature, so it must refuse
        // rather than write a resaved copy whose /ByteRange points at the wrong bytes.
        for (String name : FIXTURES) {
            byte[] input = fixture(name);
            Path in = dir.resolve(name);
            Files.write(in, input);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try (PDDocument doc = Loader.loadPDF(in.toFile())) {
                IOException thrown = assertThrows(IOException.class,
                        () -> PdfOptimizer.optimize(doc, out, PdfOptimizer.Options.defaults().alwaysRewrite(true)));
                assertTrue(thrown.getMessage().contains("signed"), name + ": " + thrown.getMessage());
                assertTrue(thrown.getMessage().contains("file API"), name + ": " + thrown.getMessage());
            }
            assertEquals(0, out.size(), name + ": nothing is written");
        }
    }

    @Test
    void aByteRangeAloneMarksTheFileSigned() throws Exception {
        RawPdf r = RawPdf.page("", "0    0 1 rg 10 10 50 50 re f");
        r.set(1, "<</Type/Catalog/Pages 2 0 R/AcroForm<</Fields[5 0 R]/SigFlags 3>>>>");
        r.add("<</FT/Sig/T(Signature1)/V 6 0 R/Rect[0 0 0 0]/Subtype/Widget/Type/Annot>>");
        r.add("<</Filter/Adobe.PPKLite/ByteRange[0 10 20 10]>>");
        assertCopiedUnchanged(r.write(dir, "byterange-alone"));
    }

    @Test
    void anOrphanSignatureDictionaryStillMarksTheFileSigned() throws Exception {
        RawPdf r = RawPdf.page("", "0    0 1 rg 10 10 50 50 re f");
        r.set(1, "<</Type/Catalog/Pages 2 0 R/AcroForm<</Fields[5 0 R]/SigFlags 3>>>>");
        r.add("<</FT/Sig/T(Signature1)/Rect[0 0 0 0]/Subtype/Widget/Type/Annot>>");
        r.add("<</Type/Sig/Filter/Adobe.PPKLite/ByteRange[0 10 20 10]/Contents<00>>>");
        assertCopiedUnchanged(r.write(dir, "orphan"));
    }

    @Test
    void aSignaturePackedInAnObjectStreamStillMarksTheFileSigned() throws Exception {
        Path in = packedSigned();
        assertCopiedUnchanged(in);
    }

    private void assertCopiedUnchanged(Path in) throws Exception {
        Path out = dir.resolve(in.getFileName() + ".out.pdf");
        PdfOptimizer.Result result = PdfOptimizer.optimize(in, out,
                PdfOptimizer.Options.defaults().alwaysRewrite(true));
        assertFalse(result.rewritten(), in.toString());
        assertTrue(result.warnings().stream().anyMatch(w -> w.contains("signed")),
                in + ": " + result.warnings());
        assertArrayEquals(Files.readAllBytes(in), Files.readAllBytes(out), in.toString());
    }

    private Path packedSigned() throws Exception {
        Path in = dir.resolve("packed.pdf");
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage();
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.addRect(10, 10, 50, 50);
                cs.fill();
            }
            PDAcroForm form = new PDAcroForm(doc);
            doc.getDocumentCatalog().setAcroForm(form);
            PDSignatureField field = new PDSignatureField(form);
            PDSignature signature = new PDSignature();
            signature.setFilter(PDSignature.FILTER_ADOBE_PPKLITE);
            signature.setSubFilter(PDSignature.SUBFILTER_ADBE_PKCS7_DETACHED);
            signature.setByteRange(new int[] {0, 10, 20, 10});
            field.setValue(signature);
            form.getFields().add(field);
            doc.save(in.toFile());
        }
        String saved = new String(Files.readAllBytes(in), StandardCharsets.ISO_8859_1);
        assertTrue(saved.contains("/ObjStm"), "the saved document packs objects into an object stream");
        return in;
    }

    private static List<String> coveredDigests(byte[] pdf) {
        List<String> digests = new ArrayList<>();
        for (long[] r : byteRanges(pdf)) {
            MessageDigest md = digest();
            md.update(pdf, (int) r[0], (int) r[1]);
            md.update(pdf, (int) r[2], (int) r[3]);
            digests.add(HexFormat.of().formatHex(md.digest()));
        }
        return digests;
    }

    private static MessageDigest digest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new AssertionError(e);
        }
    }

    private static List<long[]> byteRanges(byte[] pdf) {
        String text = new String(pdf, StandardCharsets.ISO_8859_1);
        List<long[]> ranges = new ArrayList<>();
        Matcher m = Pattern.compile("ByteRange\\s*\\[\\s*(\\d+)\\s+(\\d+)\\s+(\\d+)\\s+(\\d+)\\s*\\]").matcher(text);
        while (m.find()) {
            ranges.add(new long[] {Long.parseLong(m.group(1)), Long.parseLong(m.group(2)),
                    Long.parseLong(m.group(3)), Long.parseLong(m.group(4))});
        }
        return ranges;
    }
}

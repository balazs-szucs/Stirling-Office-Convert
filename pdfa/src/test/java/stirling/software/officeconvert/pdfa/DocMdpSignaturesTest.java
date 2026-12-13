package stirling.software.officeconvert.pdfa;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class DocMdpSignaturesTest {

    @TempDir
    Path dir;

    // The synth trio is kept with the optimizer fixtures; both modules test the same files.
    private Path trio(int level) {
        return Path.of("../optimize/src/test/resources/synth/docmdp/docmdp-p" + level + ".pdf");
    }

    @Test
    void docMdpP1IsRefusedRatherThanRewritten() throws Exception {
        Path out = dir.resolve("p1.pdf");
        IOException e = assertThrows(IOException.class,
                () -> PdfToPdfA.convert(trio(1), out, PdfToPdfA.Options.defaults()));
        assertTrue(e.getMessage().contains("DocMDP"), e.getMessage());
        assertTrue(e.getMessage().contains("P=1"), e.getMessage());
        assertFalse(Files.exists(out), "a refused conversion writes no output");
    }

    @ParameterizedTest
    @ValueSource(ints = {2, 3})
    void docMdpP2AndP3AreRemovedWithTheirLevelNamed(int level) throws Exception {
        Path out = dir.resolve("p" + level + ".pdf");
        PdfToPdfA.Result result = PdfToPdfA.convert(trio(level), out, PdfToPdfA.Options.defaults());
        String text = new String(Files.readAllBytes(out), StandardCharsets.ISO_8859_1);
        assertFalse(text.contains("/Perms"), "no stale certification is left behind");
        assertFalse(text.contains("DocMDP"));
        assertTrue(result.warnings().stream().anyMatch(w -> w.contains("DocMDP") && w.contains("P=" + level)),
                result.warnings().toString());
        try (PDDocument d = Loader.loadPDF(out.toFile())) {
            assertTrue(d.getDocumentCatalog().getCOSObject().getDictionaryObject(COSName.PERMS) == null);
        }
    }

    @Test
    void aBarePermsDocMdpEntryIsRefusedEvenWithoutASignatureDictionary() throws Exception {
        Path out = dir.resolve("bare.pdf");
        IOException e = assertThrows(IOException.class,
                () -> PdfToPdfA.convert(bare(), out, PdfToPdfA.Options.defaults()));
        assertTrue(e.getMessage().contains("DocMDP") && e.getMessage().contains("P=1"), e.getMessage());
        assertFalse(Files.exists(out));
    }

    @Test
    void aLevelLessPermsDocMdpEntryIsRemovedWithAWarningRatherThanLeftBehind() throws Exception {
        RawPdf r = RawPdf.page("", "0    0 1 rg 10 10 50 50 re f");
        r.set(1, "<</Type/Catalog/Pages 2 0 R/Perms<</DocMDP 5 0 R>>>>");
        r.add("<</Filter/Adobe.PPKLite>>");
        Path in = dir.resolve("docmdp-level-less.pdf");
        Files.write(in, r.bytes());
        Path out = dir.resolve("level-less.pdf");
        PdfToPdfA.Result result = PdfToPdfA.convert(in, out, PdfToPdfA.Options.defaults());
        String text = new String(Files.readAllBytes(out), StandardCharsets.ISO_8859_1);
        assertFalse(text.contains("/Perms"), "no stale certification is left behind");
        assertTrue(result.warnings().stream().anyMatch(w -> w.contains("DocMDP")), result.warnings().toString());
    }

    private Path bare() throws IOException {
        RawPdf r = RawPdf.page("", "0    0 1 rg 10 10 50 50 re f");
        r.set(1, "<</Type/Catalog/Pages 2 0 R/AcroForm<</Fields[5 0 R]/SigFlags 3>>/Perms<</DocMDP 6 0 R>>>>");
        r.add("<</FT/Sig/T(Signature1)/V 6 0 R/Rect[0 0 0 0]/Subtype/Widget/Type/Annot>>");
        r.add("<</Reference[<</Type/SigRef/TransformMethod/DocMDP/TransformParams<</Type/TransformParams/P 1/V/1.2>>"
                + "/DigestMethod/SHA1>>]>>");
        Path in = dir.resolve("docmdp-bare.pdf");
        Files.write(in, r.bytes());
        return in;
    }
}

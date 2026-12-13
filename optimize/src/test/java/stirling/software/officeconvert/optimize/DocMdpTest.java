package stirling.software.officeconvert.optimize;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class DocMdpTest {

    @TempDir
    Path dir;

    private Path trio(int level) throws IOException {
        Path in = dir.resolve("docmdp-p" + level + ".pdf");
        try (InputStream stream = getClass().getResourceAsStream("/synth/docmdp/docmdp-p" + level + ".pdf")) {
            assertTrue(stream != null, "synth fixture docmdp-p" + level + ".pdf");
            Files.copy(stream, in);
        }
        return in;
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 2, 3})
    void certifiedDocumentsAreLeftUnchangedAndNameTheirDocMdpLevel(int level) throws Exception {
        Path in = trio(level);
        Path out = dir.resolve("out-p" + level + ".pdf");
        PdfOptimizer.Result result = PdfOptimizer.optimize(in, out,
                PdfOptimizer.Options.defaults().alwaysRewrite(true));
        assertFalse(result.rewritten());
        assertArrayEquals(Files.readAllBytes(in), Files.readAllBytes(out));
        assertTrue(result.warnings().stream().anyMatch(w -> w.contains("DocMDP") && w.contains("P=" + level)),
                result.warnings().toString());
    }

    @Test
    void aBarePermsDocMdpEntryIsACertificationEvenWithoutASignatureDictionary() throws Exception {
        Path in = bare(1, false);
        Path out = dir.resolve("bare-out.pdf");
        PdfOptimizer.Result result = PdfOptimizer.optimize(in, out,
                PdfOptimizer.Options.defaults().alwaysRewrite(true));
        assertFalse(result.rewritten());
        assertArrayEquals(Files.readAllBytes(in), Files.readAllBytes(out));
        assertTrue(result.warnings().stream().anyMatch(w -> w.contains("DocMDP") && w.contains("P=1")),
                result.warnings().toString());
    }

    @Test
    void aPermsDocMdpEntryWithoutALevelIsLeftUnchanged() throws Exception {
        RawPdf r = RawPdf.page("", "0    0 1 rg 10 10 50 50 re f");
        r.set(1, "<</Type/Catalog/Pages 2 0 R/Perms<</DocMDP 5 0 R>>>>");
        r.add("<</Filter/Adobe.PPKLite>>");
        Path in = r.write(dir, "docmdp-level-less");
        Path out = dir.resolve("level-less-out.pdf");
        PdfOptimizer.Result result = PdfOptimizer.optimize(in, out,
                PdfOptimizer.Options.defaults().alwaysRewrite(true));
        assertFalse(result.rewritten());
        assertArrayEquals(Files.readAllBytes(in), Files.readAllBytes(out));
        assertTrue(result.warnings().stream().anyMatch(w -> w.contains("DocMDP")), result.warnings().toString());
    }

    @Test
    void transformParametersMayBeIndirect() throws Exception {
        Path in = bare(1, true);
        Path out = dir.resolve("indirect-out.pdf");
        PdfOptimizer.Result result = PdfOptimizer.optimize(in, out,
                PdfOptimizer.Options.defaults().alwaysRewrite(true));
        assertFalse(result.rewritten());
        assertTrue(result.warnings().stream().anyMatch(w -> w.contains("DocMDP") && w.contains("P=1")),
                result.warnings().toString());
    }

    private Path bare(int level, boolean indirectParams) throws IOException {
        String params = indirectParams ? "7 0 R" : "<</Type/TransformParams/P " + level + "/V/1.2>>";
        RawPdf r = RawPdf.page("", "0    0 1 rg 10 10 50 50 re f");
        r.set(1, "<</Type/Catalog/Pages 2 0 R/AcroForm<</Fields[5 0 R]/SigFlags 3>>/Perms<</DocMDP 6 0 R>>>>");
        r.add("<</FT/Sig/T(Signature1)/V 6 0 R/Rect[0 0 0 0]/Subtype/Widget/Type/Annot>>");
        r.add("<</Reference[<</Type/SigRef/TransformMethod/DocMDP/TransformParams" + params
                + "/DigestMethod/SHA1>>]>>");
        if (indirectParams) {
            r.add("<</Type/TransformParams/P " + level + "/V/1.2>>");
        }
        return r.write(dir, indirectParams ? "docmdp-indirect" : "docmdp-bare");
    }
}

package stirling.software.officeconvert.optimize;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * A page object that is absent from the cross-reference table (in a gap, marked free, or only reachable with an
 * out-of-range generation) must not be rewritten as a null page-tree kid: the optimizer either rebuilds the page
 * tree by scanning the file or fails loudly.
 */
class BrokenPageTreeRewriteTest {

    @TempDir
    Path dir;

    @Test
    void pageMissingFromCrossReferenceIsRecoveredByScanning() throws Exception {
        for (String mode : List.of("gap", "free", "contents")) {
            Path input = dir.resolve("page-" + mode + ".pdf");
            Files.write(input, brokenPage(mode, "RecoveredCountedPage"));
            Path output = dir.resolve("page-" + mode + "-optimized.pdf");
            PdfOptimizer.optimize(input, output, PdfOptimizer.Options.defaults());
            try (PDDocument document = Loader.loadPDF(output.toFile())) {
                assertTrue(new PDFTextStripper().getText(document).contains("RecoveredCountedPage"),
                        () -> mode + ": optimized output lost the page");
            }
        }
    }

    @Test
    void pageWithOutOfRangeGenerationIsNotRewrittenAsNullKid() throws Exception {
        Path input = dir.resolve("page-generation.pdf");
        Files.write(input, brokenPage("generation", "UnreachableCountedPage"));
        Path output = dir.resolve("page-generation-optimized.pdf");
        assertThrows(IOException.class,
                () -> PdfOptimizer.optimize(input, output, PdfOptimizer.Options.defaults()));
        assertFalse(Files.exists(output));
    }

    private enum Damage {
        GAP, FREE, GENERATION, CONTENTS
    }

    private static byte[] brokenPage(String mode, String marker) throws IOException {
        int pageGeneration = mode.equals("generation") ? 70000 : 0;
        String content = "BT /F1 12 Tf 40 100 Td (" + marker + ") Tj ET";
        List<String> bodies = List.of(
                "<</Type/Catalog/Pages 2 0 R>>",
                "<</Type/Pages/Kids[3 " + pageGeneration + " R]/Count 1/MediaBox[0 0 200 200]>>",
                "<</Type/Page/Parent 2 0 R/MediaBox[0 0 200 200]/Resources<</Font<</F1 5 0 R>>>>/Contents 4 0 R>>",
                RawPdf.stream("", content),
                "<</Type/Font/Subtype/Type1/BaseFont/Helvetica/Encoding/WinAnsiEncoding>>");
        StringBuilder out = new StringBuilder("%PDF-1.4\n");
        List<Long> offsets = new ArrayList<>();
        for (int i = 0; i < bodies.size(); i++) {
            offsets.add((long) out.length());
            int generation = i == 2 ? pageGeneration : 0;
            out.append(i + 1).append(' ').append(generation).append(" obj\n").append(bodies.get(i))
                    .append("\nendobj\n");
        }
        long xref = out.length();
        Damage damage = Damage.valueOf(mode.toUpperCase());
        out.append("xref\n");
        if (damage == Damage.GAP) {
            out.append("0 3\n0000000000 65535 f\r\n");
            entry(out, offsets.get(0));
            entry(out, offsets.get(1));
            out.append("5 1\n");
            entry(out, offsets.get(4));
        } else {
            out.append("0 6\n0000000000 65535 f\r\n");
            for (int i = 0; i < bodies.size(); i++) {
                if (damage == Damage.FREE && i == 2) {
                    out.append("0000000000 65535 f\r\n");
                } else if (damage == Damage.CONTENTS && i == 3) {
                    out.append("0000000000 65535 f\r\n");
                } else if (damage == Damage.GENERATION && i == 2) {
                    out.append(String.format("%010d 70000 n\r\n", offsets.get(i)));
                } else {
                    entry(out, offsets.get(i));
                }
            }
        }
        out.append("trailer\n<</Size 6/Root 1 0 R>>\nstartxref\n").append(xref).append("\n%%EOF\n");
        return out.toString().getBytes(StandardCharsets.ISO_8859_1);
    }

    private static void entry(StringBuilder out, long offset) {
        out.append(String.format("%010d 00000 n\r\n", offset));
    }
}

package stirling.software.officeconvert.optimize;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.extract.Salvage;

/** MU01 s18 through the optimize salvage path: the rebuilt file must carry a header. */
class HeaderlessSalvageTest {

    @TempDir Path dir;

    /** The s18 synth shape from mu01-xrefsalvage: catalog/pages/page/font/content, no header, no xref. */
    static String headerlessFragment() {
        String content = "BT /F1 24 Tf 100 700 Td (HelloMu01) Tj ET\n";
        return "1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n"
                + "2 0 obj\n<< /Type /Pages /Kids [3 0 R] /Count 1 >>\nendobj\n"
                + "3 0 obj\n<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] /Resources 4 0 R /Contents 5 0 R >>\nendobj\n"
                + "4 0 obj\n<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>\nendobj\n"
                + "5 0 obj\n<< /Length " + content.length() + " >>\nstream\n" + content + "endstream\nendobj\n";
    }

    private Path write(String name, String text) throws IOException {
        Path file = dir.resolve(name);
        Files.write(file, text.getBytes(StandardCharsets.ISO_8859_1));
        return file;
    }

    @Test
    void salvageRebuildsAHeaderlessFragmentWithASyntheticHeader() throws Exception {
        Path input = write("s18-no-header-noxref.pdf", headerlessFragment());
        Path output = dir.resolve("s18-rebuilt.pdf");
        assertEquals(1, Salvage.rebuild(input, output).pages());
        byte[] rebuilt = Files.readAllBytes(output);
        assertTrue(new String(rebuilt, 0, 5, StandardCharsets.ISO_8859_1).equals("%PDF-"),
                "rebuilt file must start with a %PDF- header");
        try (PDDocument document = Loader.loadPDF(output.toFile())) {
            assertEquals(1, document.getNumberOfPages());
            assertEquals("HelloMu01", new PDFTextStripper().getText(document).strip());
        }
    }

    @Test
    void optimizeRecoversAHeaderlessFragmentEndToEnd() throws Exception {
        Path input = write("s18-optimize.pdf", headerlessFragment());
        Path output = dir.resolve("s18-optimized.pdf");
        var result = PdfOptimizer.optimize(input, output);
        assertTrue(result.rewritten(), "default optimize must not copy the headerless input back verbatim");
        byte[] optimized = Files.readAllBytes(output);
        assertTrue(new String(optimized, 0, 5, StandardCharsets.ISO_8859_1).equals("%PDF-"));
        try (PDDocument document = Loader.loadPDF(output.toFile())) {
            assertEquals(1, document.getNumberOfPages());
            assertEquals("HelloMu01", new PDFTextStripper().getText(document).strip());
        }
    }

    @Test
    void garbageWithoutPdfStructureIsNotSalvaged() throws Exception {
        Path input = write("garbage.pdf", "<html>not a pdf</html>\njust some text, no objects here\n");
        assertNull(Salvage.rebuild(input, dir.resolve("garbage-rebuilt.pdf")));
        IOException error = assertThrows(IOException.class,
                () -> PdfOptimizer.optimize(input, dir.resolve("garbage-optimized.pdf")));
        assertTrue(error.getMessage().contains("the file is not a PDF"), error.getMessage());
    }
}

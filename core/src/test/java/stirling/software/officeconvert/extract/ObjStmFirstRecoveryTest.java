package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ObjStmFirstRecoveryTest {

    @TempDir Path dir;

    private static byte[] fixture() throws IOException {
        try (InputStream in = ObjStmFirstRecoveryTest.class
                .getResourceAsStream("/synth/objstm-first-lie/input.pdf")) {
            assertNotNull(in, "synth/objstm-first-lie/input.pdf");
            return in.readAllBytes();
        }
    }

    private Path write(String name, byte[] bytes) throws IOException {
        Path file = dir.resolve(name);
        Files.write(file, bytes);
        return file;
    }

    private static String textOf(Path file) throws IOException {
        try (PDDocument doc = PdfFiles.open(file, null)) {
            assertEquals(5, doc.getNumberOfPages());
            return new PDFTextStripper().getText(doc);
        }
    }

    @Test
    void aZeroFirstIsRecovered() throws IOException {
        String text = textOf(write("first-zero.pdf", fixture()));
        assertTrue(text.contains("SEED13PAGE0"), text);
    }

    @Test
    void aShiftedFirstIsRecovered() throws IOException {
        byte[] bytes = new String(fixture(), StandardCharsets.ISO_8859_1)
                .replace("/First 00", "/First 67").getBytes(StandardCharsets.ISO_8859_1);
        String text = textOf(write("first-67.pdf", bytes));
        assertTrue(text.contains("SEED13PAGE0"), text);
    }

    @Test
    void aHugeFirstIsRecovered() throws IOException {
        byte[] bytes = new String(fixture(), StandardCharsets.ISO_8859_1)
                .replace("/First 00", "/First 99").getBytes(StandardCharsets.ISO_8859_1);
        String text = textOf(write("first-99.pdf", bytes));
        assertTrue(text.contains("SEED13PAGE0"), text);
    }
}

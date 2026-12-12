package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.testing.DamagedPdf;

class SalvageTailTest {

    @TempDir Path dir;

    private static String latin(byte[] data) {
        return new String(data, StandardCharsets.ISO_8859_1);
    }

    private static byte[] concat(byte[] left, String right) {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        out.writeBytes(left);
        out.writeBytes(right.getBytes(StandardCharsets.ISO_8859_1));
        return out.toByteArray();
    }

    @Test
    void anAppendedPayloadIsDroppedFromTheRebuiltCopy() throws IOException {
        byte[] damaged = DamagedPdf.hello().without(5).bytes();
        Path in = Files.write(dir.resolve("appended.pdf"),
                concat(damaged, "PK\u0003\u0004tail-payload-marker"));
        Path out = dir.resolve("rebuilt.pdf");
        Salvage.Rebuilt rebuilt = Salvage.rebuild(in, out);
        assertNotNull(rebuilt);
        assertEquals(1, rebuilt.pages());
        assertFalse(latin(Files.readAllBytes(out)).contains("tail-payload-marker"));
    }

    @Test
    void aFakeObjectInTheTailDoesNotBecomeAPage() throws IOException {
        byte[] damaged = DamagedPdf.hello().without(5).bytes();
        String fakePage = "\n9 0 obj\n<< /Type /Page /Parent 1 0 R /MediaBox [0 0 10 10] >>\nendobj\n";
        Path in = Files.write(dir.resolve("fake-tail.pdf"), concat(damaged, fakePage));
        Path out = dir.resolve("rebuilt.pdf");
        Salvage.Rebuilt rebuilt = Salvage.rebuild(in, out);
        assertNotNull(rebuilt);
        assertEquals(1, rebuilt.pages());
        assertFalse(latin(Files.readAllBytes(out)).contains("9 0 obj"));
    }

    @Test
    void aFileWithoutAnEndMarkerIsStillRebuiltWhole() throws IOException {
        String text = latin(DamagedPdf.hello().without(5).bytes());
        int eof = text.lastIndexOf("%%EOF");
        assertTrue(eof > 0);
        Path in = Files.write(dir.resolve("truncated.pdf"),
                text.substring(0, eof).getBytes(StandardCharsets.ISO_8859_1));
        Path out = dir.resolve("rebuilt.pdf");
        Salvage.Rebuilt rebuilt = Salvage.rebuild(in, out);
        assertNotNull(rebuilt);
        assertEquals(1, rebuilt.pages());
    }
}

package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SalvageGen65535Test {

    @TempDir
    Path dir;

    private String rebuild(String pdf) throws IOException {
        Path in = dir.resolve("in.pdf");
        Path out = dir.resolve("out.pdf");
        Files.writeString(in, pdf, StandardCharsets.ISO_8859_1);
        Salvage.Rebuilt rebuilt = Salvage.rebuild(in, out);
        assertNotNull(rebuilt);
        assertEquals(1, rebuilt.pages());
        return Files.readString(out, StandardCharsets.ISO_8859_1);
    }

    @Test
    void pageAtGeneration65535IsRecovered() throws IOException {
        String pdf = "%PDF-1.4\n"
                + "1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n"
                + "2 0 obj\n<< /Type /Pages /Kids [3 65535 R] /Count 1 >>\nendobj\n"
                + "3 65535 obj\n<< /Type /Page /Parent 2 0 R /MediaBox [0 0 200 200] >>\nendobj\n"
                + "trailer << /Size 4 /Root 1 0 R >>\nstartxref\n9999\n%%EOF\n";
        String out = rebuild(pdf);
        assertTrue(out.contains("3 65535 obj"), out);
    }

    @Test
    void pagesAtGeneration65535IsRecovered() throws IOException {
        String pdf = "%PDF-1.4\n"
                + "1 0 obj\n<< /Type /Catalog /Pages 2 65535 R >>\nendobj\n"
                + "2 65535 obj\n<< /Type /Pages /Kids [3 0 R] /Count 1 >>\nendobj\n"
                + "3 0 obj\n<< /Type /Page /Parent 2 65535 R /MediaBox [0 0 200 200] >>\nendobj\n"
                + "trailer << /Size 4 /Root 1 0 R >>\nstartxref\n9999\n%%EOF\n";
        String out = rebuild(pdf);
        // salvage re-emits the surviving Pages node at its scanned number+generation
        assertTrue(out.contains("2 65535 obj\n<</Type/Pages"), out);
    }
}

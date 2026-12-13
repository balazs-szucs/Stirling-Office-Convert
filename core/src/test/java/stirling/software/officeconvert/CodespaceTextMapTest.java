package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CodespaceTextMapTest {

    @TempDir Path dir;

    @Test
    void mixedCodespaceFontExtractsByLongestMatch() throws Exception {
        Path pdf = dir.resolve("codespace.pdf");
        try (InputStream in = getClass().getResourceAsStream("/synth/codespace/input.pdf")) {
            assertNotNull(in, "synth/codespace/input.pdf missing from test resources");
            Files.copy(in, pdf);
        }
        Path txt = dir.resolve("codespace.txt");
        PdfToText.convert(pdf, txt, PdfToDocx.Options.defaults());
        String extracted = Files.readString(txt, StandardCharsets.UTF_8);
        List<String> lines = extracted.lines().map(String::trim).filter(s -> !s.isEmpty()).toList();
        List<String> expected;
        try (InputStream in = getClass().getResourceAsStream("/synth/codespace/output.txt")) {
            assertNotNull(in, "synth/codespace/output.txt missing from test resources");
            String want = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            expected = want.lines().map(String::trim).filter(s -> !s.isEmpty()).toList();
        }
        assertEquals(expected, lines, extracted);
    }
}

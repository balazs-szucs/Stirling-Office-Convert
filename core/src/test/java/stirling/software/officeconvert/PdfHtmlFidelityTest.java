package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PdfHtmlFidelityTest {

    @TempDir Path dir;

    // Bullet glyph and item text sharing one borderless cell (empty second column) is a list, not a table.
    @Test
    void indentedListsStayListsNotTables() throws IOException {
        Path pdf = dir.resolve("lists.pdf");
        try (InputStream in = PdfHtmlFidelityTest.class.getResourceAsStream("/synth/fid-list-table/input.pdf")) {
            assertNotNull(in, "synth fixture missing");
            Files.copy(in, pdf);
        }
        Path out = dir.resolve("lists.html");
        OfficeConvert.convert(pdf, out);
        String html = Files.readString(out, StandardCharsets.UTF_8);
        assertTrue(html.contains("<ul class=\"list\">"), html);
        assertTrue(html.contains("Passports and travel documents"), html);
        assertTrue(html.contains("Morning Routine Steps"), html);
        assertFalse(html.contains("<table"), html);
    }
}

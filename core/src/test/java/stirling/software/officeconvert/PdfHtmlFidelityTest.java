package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PdfHtmlFidelityTest {

    @TempDir Path dir;

    // The paragraph after a figure must not repeat the figure's height as its top margin.
    @Test
    void captionAfterFigureKeepsItsOwnGap() throws IOException {
        Path pdf = dir.resolve("figure.pdf");
        try (InputStream in = PdfHtmlFidelityTest.class.getResourceAsStream("/synth/fid-image-caption/input.pdf")) {
            assertNotNull(in, "synth fixture missing");
            Files.copy(in, pdf);
        }
        Path out = dir.resolve("figure.html");
        OfficeConvert.convert(pdf, out);
        String html = Files.readString(out, StandardCharsets.UTF_8);
        assertTrue(html.contains("<img"), html);
        assertTrue(html.contains("https://example.org/project"), html);
        Matcher m = Pattern.compile("margin-top:([0-9.]+)pt[^>]*>Figure caption").matcher(html);
        assertTrue(m.find(), html);
        float gap = Float.parseFloat(m.group(1));
        assertTrue(gap < 30, "caption gap " + gap + "pt in " + html);
    }
}

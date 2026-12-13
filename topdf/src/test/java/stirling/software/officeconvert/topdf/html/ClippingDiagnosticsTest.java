package stirling.software.officeconvert.topdf.html;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;

import javax.imageio.ImageIO;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.topdf.OfficeToPdf;

/** Content a box or the page edge clips used to vanish without a word; now each clip is named in the warnings. */
class ClippingDiagnosticsTest {

    @TempDir
    Path dir;

    record Pdf(String text, OfficeToPdf.Result result) {}

    Pdf convert(String name, String html) throws IOException {
        Path in = Files.writeString(dir.resolve(name + ".html"), html, StandardCharsets.UTF_8);
        Path out = dir.resolve(name + ".pdf");
        OfficeToPdf.Result r = OfficeToPdf.convert(in, out,
                OfficeToPdf.Options.defaults().timeout(java.time.Duration.ofMinutes(2)));
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            return new Pdf(new PDFTextStripper().getText(doc), r);
        }
    }

    static String png(int w, int h) throws IOException {
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                img.setRGB(x, y, x * 255 / w << 16 | y * 255 / h << 8 | 0x80);
            }
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, "png", out);
        return "data:image/png;base64," + Base64.getEncoder().encodeToString(out.toByteArray());
    }

    // The trailer /ID is seeded from the intermediate package's bytes, which carry their own timestamps,
    // so it differs between runs of even one converter; every other byte is the layout.
    private static byte[] withoutId(byte[] pdf) {
        byte[] copy = pdf.clone();
        String head = new String(copy, StandardCharsets.ISO_8859_1);
        int at = head.indexOf("/ID [<");
        if (at < 0) {
            return copy;
        }
        for (int i = at + "/ID [<".length(); i < copy.length && copy[i] != ']'; i++) {
            if (copy[i] >= '0' && copy[i] <= '9' || copy[i] >= 'A' && copy[i] <= 'F'
                    || copy[i] >= 'a' && copy[i] <= 'f') {
                copy[i] = '0';
            }
        }
        return copy;
    }

    private static boolean clipped(OfficeToPdf.Result r, String kind) {
        return r.warnings().stream().anyMatch(w -> w.contains("Clipped about") && w.contains(kind)
                && w.contains(" pt "));
    }

    @Test
    void anImageWiderThanThePageAtTheSmallestScaleIsNamed() throws IOException {
        Pdf pdf = convert("wide-image", "<img src='" + png(8, 8) + "' style='width:2000px;height:20px'><p>after</p>");
        assertTrue(clipped(pdf.result(), "image"), pdf.result().warnings().toString());
        assertTrue(pdf.text().contains("after"), pdf.text());
    }

    @Test
    void aBlockWiderThanThePageAtTheSmallestScaleIsNamed() throws IOException {
        Pdf pdf = convert("wide-block", "<div style='width:2000px'>FIXED_WIDTH_TEXT here</div><p>after</p>");
        assertTrue(clipped(pdf.result(), "div"), pdf.result().warnings().toString());
        assertTrue(pdf.text().contains("FIXED_WIDTH_TEXT"), pdf.text());
    }

    @Test
    void aPreformattedLineWiderThanThePageAtTheSmallestScaleIsNamed() throws IOException {
        Pdf pdf = convert("pre-long", "<pre>" + "x".repeat(300) + "</pre><p>after</p>");
        assertTrue(clipped(pdf.result(), "preformatted line"), pdf.result().warnings().toString());
    }

    @Test
    void contentPastAFixedHeightIsNamedAndNotShown() throws IOException {
        Pdf pdf = convert("fixed-height", "<div style='height:18px;overflow:hidden'>"
                + "<p>alpha beta gamma delta epsilon zeta eta theta iota kappa lambda mu nu xi omicron pi rho sigma tau</p>"
                + "<p>SECOND_PARAGRAPH_MARKER should be hidden</p></div><p>AFTER_MARKER</p>");
        assertTrue(pdf.result().warnings().stream().anyMatch(w -> w.contains("Clipped about")
                && w.contains("div") && w.contains("pt") && w.contains("not shown")),
                pdf.result().warnings().toString());
        assertFalse(pdf.text().contains("SECOND_PARAGRAPH_MARKER"), pdf.text());
        assertTrue(pdf.text().contains("AFTER_MARKER"), pdf.text());
    }

    @Test
    void contentCutByALineClampIsNamed() throws IOException {
        Pdf pdf = convert("line-clamp", "<div style='overflow:hidden;-webkit-line-clamp:1'>"
                + "<p>alpha beta gamma delta epsilon zeta eta theta iota kappa lambda mu nu xi omicron pi rho sigma tau upsilon phi</p></div>"
                + "<p>AFTER_MARKER</p>");
        assertTrue(pdf.result().warnings().stream().anyMatch(w -> w.contains("Cut about")
                && w.contains("div") && w.contains("pt")), pdf.result().warnings().toString());
        assertTrue(pdf.text().contains("\u2026"), pdf.text());
        assertTrue(pdf.text().contains("AFTER_MARKER"), pdf.text());
    }

    @Test
    void contentThatShrinksToFitOrFitsIsNotNamed() throws IOException {
        Pdf moderate = convert("moderate-image",
                "<img src='" + png(8, 8) + "' style='width:900px;height:20px'><p>after</p>");
        assertFalse(clipped(moderate.result(), "image"), moderate.result().warnings().toString());
        Pdf plain = convert("plain", "<p>hello world ordinary paragraph text</p>");
        assertTrue(plain.result().warnings().stream()
                .noneMatch(w -> w.contains("Clipped about") || w.contains("Cut about")),
                plain.result().warnings().toString());
    }

    @Test
    void theSyntheticPageConvertsByteIdenticallyToBeforeTheWarnings() throws IOException {
        Path input = Path.of("src/test/resources/synth/clipping-diagnostics/input.html");
        Path golden = Path.of("src/test/resources/synth/clipping-diagnostics/output.pdf");
        assertTrue(Files.exists(input), "no synthetic input at " + input.toAbsolutePath());
        assertTrue(Files.exists(golden), "no golden output at " + golden.toAbsolutePath());
        OfficeToPdf.Options fixed = OfficeToPdf.Options.defaults()
                .timeout(java.time.Duration.ofMinutes(2))
                .clock(Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC));
        Path first = dir.resolve("first.pdf");
        Path second = dir.resolve("second.pdf");
        OfficeToPdf.Result r = OfficeToPdf.convert(input, first, fixed);
        OfficeToPdf.convert(input, second, fixed);
        byte[] expected = withoutId(Files.readAllBytes(golden));
        assertArrayEquals(expected, withoutId(Files.readAllBytes(first)), "layout changed with the warnings");
        assertArrayEquals(expected, withoutId(Files.readAllBytes(second)), "conversion is not deterministic");
        assertTrue(clipped(r, "image"), r.warnings().toString());
        assertTrue(r.warnings().stream().anyMatch(w -> w.contains("div") && w.contains("not shown")),
                r.warnings().toString());
        try (PDDocument doc = Loader.loadPDF(first.toFile())) {
            String text = new PDFTextStripper().getText(doc);
            assertFalse(text.contains("SECOND_PARAGRAPH_MARKER"), text);
            assertTrue(text.contains("AFTER_MARKER"), text);
            assertEquals(1, doc.getNumberOfPages());
        }
    }
}

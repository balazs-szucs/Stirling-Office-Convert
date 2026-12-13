package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.extract.PageSamples;
import stirling.software.officeconvert.json.Json;
import stirling.software.officeconvert.json.JsonWriter;

/**
 * The statistics pass and the emission pass share one read of each sampled page: a page kept from
 * the first pass is not read, parsed and built again for the second. PDF to JSON and PDF to HTML
 * both go through that pipeline, so the counters are asserted on the JSON sink.
 */
class HtmlJsonModelWalkTest {

    private static final PDType1Font REGULAR = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
    private static final PDType1Font BOLD = new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD);
    private static final PDType1Font ITALIC = new PDType1Font(Standard14Fonts.FontName.TIMES_ITALIC);

    @TempDir Path dir;

    private record Walks(long read, long sampled, long cached, long reused) {

        static Walks now() {
            return new Walks(PdfToDocx.PAGES_READ.get(), PdfToDocx.SAMPLED_READ.get(),
                    PdfToDocx.SAMPLED_CACHED.get(), PdfToDocx.CACHED_REUSED.get());
        }

        Walks since(Walks before) {
            return new Walks(read - before.read(), sampled - before.sampled(), cached - before.cached(),
                    reused - before.reused());
        }
    }

    @Test
    void longDocumentSampledPagesServeBothPasses() throws IOException {
        Path pdf = densePdf(dir.resolve("long.pdf"), 60, 25);
        Path out = dir.resolve("long.json");
        Walks before = Walks.now();
        OfficeConvert.convert(pdf, out);
        Walks walks = Walks.now().since(before);

        assertEquals(sampledPages(0, 59), walks.sampled(), walks.toString());
        assertTrue(walks.cached() > 0, walks.toString());
        assertEquals(walks.cached(), walks.reused(), walks.toString());
        assertEquals(walks.sampled() + 60 - walks.reused(), walks.read(), walks.toString());

        String json = Files.readString(out, StandardCharsets.UTF_8);
        Map<?, ?> root = (Map<?, ?>) Json.parse(json);
        assertEquals(JsonWriter.FORMAT, root.get("format"));
        assertEquals(1.0, root.get("version"));
        Map<String, Integer> types = new HashMap<>();
        countTypes(root.get("body"), types);
        assertEquals(60, types.getOrDefault("table", 0), types.toString());
        assertEquals(60, types.getOrDefault("image", 0), types.toString());
        assertTrue(json.contains("North") && json.contains("1,200"), json);
    }

    @Test
    void shortDocumentAlreadyReadsEachPageOnce() throws IOException {
        Path pdf = densePdf(dir.resolve("short.pdf"), 3, 5);
        Path out = dir.resolve("short.json");
        Walks before = Walks.now();
        OfficeConvert.convert(pdf, out);
        Walks walks = Walks.now().since(before);

        assertEquals(new Walks(3, 3, 3, 3), walks);
    }

    @Test
    void trioFixtureConvertsByteIdentically() throws IOException {
        Path pdf = dir.resolve("input.pdf");
        byte[] expected;
        try (InputStream in = HtmlJsonModelWalkTest.class.getResourceAsStream("/synth/htmljson-model/input.pdf")) {
            assertNotNull(in);
            Files.copy(in, pdf);
        }
        try (InputStream in = HtmlJsonModelWalkTest.class.getResourceAsStream("/synth/htmljson-model/output.json")) {
            assertNotNull(in);
            expected = in.readAllBytes();
        }
        Path out = dir.resolve("output.json");
        Walks before = Walks.now();
        OfficeConvert.convert(pdf, out);
        Walks walks = Walks.now().since(before);

        assertArrayEquals(expected, Files.readAllBytes(out));
        assertEquals(sampledPages(0, 44), walks.sampled(), walks.toString());
        assertTrue(walks.reused() > 0, walks.toString());
        assertEquals(walks.sampled() + 45 - walks.reused(), walks.read(), walks.toString());
    }

    private static long sampledPages(int first, int last) {
        Set<Integer> pages = new HashSet<>();
        for (int[] run : PageSamples.runs(first, last)) {
            for (int i = run[0]; i <= run[1]; i++) {
                pages.add(i);
            }
        }
        return pages.size();
    }

    private static void countTypes(Object node, Map<String, Integer> types) {
        if (node instanceof Map<?, ?> map) {
            if (map.get("type") instanceof String type) {
                types.merge(type, 1, Integer::sum);
            }
            map.values().forEach(v -> countTypes(v, types));
        } else if (node instanceof List<?> list) {
            list.forEach(v -> countTypes(v, types));
        }
    }

    private static Path densePdf(Path target, int pages, int lines) throws IOException {
        try (PDDocument doc = new PDDocument()) {
            BufferedImage imagePixels = new BufferedImage(48, 32, BufferedImage.TYPE_INT_RGB);
            for (int y = 0; y < 32; y++) {
                for (int x = 0; x < 48; x++) {
                    imagePixels.setRGB(x, y, (x * 5 << 16) | (y * 8 << 8) | 0x40);
                }
            }
            PDImageXObject image = LosslessFactory.createFromImage(doc, imagePixels);
            for (int p = 0; p < pages; p++) {
                PDPage page = new PDPage(PDRectangle.LETTER);
                doc.addPage(page);
                try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                    text(cs, BOLD, 18, 72, 720, "Dense heading page " + (p + 1));
                    float y = 690;
                    for (int i = 0; i < lines; i++) {
                        text(cs, i % 7 == 0 ? ITALIC : REGULAR, 11, 72, y,
                                "Line " + i + " of page " + (p + 1) + " the quick brown fox jumps over 12345");
                        y -= 14;
                    }
                    float top = y - 10;
                    cs.setLineWidth(0.75f);
                    for (int r = 0; r <= 3; r++) {
                        cs.moveTo(72, top - 18 * r);
                        cs.lineTo(372, top - 18 * r);
                    }
                    for (float x : new float[] {72, 222, 372}) {
                        cs.moveTo(x, top);
                        cs.lineTo(x, top - 54);
                    }
                    cs.stroke();
                    text(cs, REGULAR, 10, 77, top - 14, "North");
                    text(cs, REGULAR, 10, 227, top - 14, "1,200");
                    text(cs, REGULAR, 10, 77, top - 32, "South");
                    text(cs, REGULAR, 10, 227, top - 32, "950");
                    cs.drawImage(image, 430, top - 54, 48, 32);
                }
            }
            doc.save(target.toFile());
        }
        return target;
    }

    private static void text(PDPageContentStream cs, PDType1Font font, float size, float x, float y, String s)
            throws IOException {
        cs.beginText();
        cs.setFont(font, size);
        cs.newLineAtOffset(x, y);
        cs.showText(s);
        cs.endText();
    }
}

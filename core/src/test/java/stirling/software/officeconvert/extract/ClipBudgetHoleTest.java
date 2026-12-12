package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.rendering.ImageType;
import org.junit.jupiter.api.Test;

/**
 * Synthesized pc09 probes (storytold/pdfcraft clipping-path historic issues):
 * a glyph centred in the hole of an even-odd (W*) donut clip must not be read,
 * at any segment count. The plain and sub-budget controls pass; the over-budget
 * case is the discrimination: ClipPath replaces a clip with more than 5000
 * segments by its bounding rectangle, so the hole is lost for extraction even
 * though the same page still renders with the hole (PDFBox/PageDrawer path).
 */
class ClipBudgetHoleTest {

    @Test
    void holeInEvenOddClipIsNotRead() throws IOException {
        try (PDDocument doc = page("q 20 20 160 160 re 60 60 80 80 re W* n " + text("RING", 30, 70)
                + text("HOLE", 90, 95) + "Q " + text("AFTER", 30, 185))) {
            String read = read(doc);
            assertTrue(read.contains("RING"), read);
            assertFalse(read.contains("HOLE"), read);
            assertTrue(read.contains("AFTER"), read);
        }
    }

    @Test
    void holeInSubBudgetEvenOddClipIsNotRead() throws IOException {
        try (PDDocument doc = page(donut(1000) + "W* n " + text("RING", 30, 70)
                + text("HOLE", 90, 95) + "Q " + text("AFTER", 30, 185))) {
            String read = read(doc);
            assertTrue(read.contains("RING"), read);
            assertFalse(read.contains("HOLE"), read);
        }
    }

    @Test
    void holeInOverBudgetEvenOddClipIsNotRead() throws IOException {
        try (PDDocument doc = page(donut(1400) + "W* n " + text("RING", 30, 70)
                + text("HOLE", 90, 95) + "Q " + text("AFTER", 30, 185))) {
            String read = read(doc);
            assertTrue(read.contains("RING"), read);
            assertFalse(read.contains("HOLE"), "over-budget W* clip lost its hole: " + read);
            assertTrue(read.contains("AFTER"), read);
        }
    }

    @Test
    void overBudgetEvenOddClipStillRendersItsHole() throws Exception {
        try (PDDocument doc = page(donut(1400) + "W* n 1 0 0 rg 0 0 200 200 re f Q")) {
            BufferedImage img = new GuardedRenderer(doc, "pc09").draw(0, 1.0f, ImageType.RGB);
            assertEquals(0xff0000, img.getRGB(40, 99) & 0xffffff, "ring pixel must be red");
            assertEquals(0xffffff, img.getRGB(100, 99) & 0xffffff, "hole pixel must stay white");
        }
    }

    private static String donut(int pointsPerSide) {
        StringBuilder sb = new StringBuilder("q ");
        for (int side = 0; side < 4; side++) {
            for (int i = 0; i < pointsPerSide; i++) {
                double t = (double) i / pointsPerSide;
                double x;
                double y;
                switch (side) {
                    case 0 -> {
                        x = 20 + 160 * t;
                        y = 20;
                    }
                    case 1 -> {
                        x = 180;
                        y = 20 + 160 * t;
                    }
                    case 2 -> {
                        x = 180 - 160 * t;
                        y = 180;
                    }
                    default -> {
                        x = 20;
                        y = 180 - 160 * t;
                    }
                }
                sb.append(String.format(Locale.ROOT, "%.2f %.2f %s ", x, y, side == 0 && i == 0 ? "m" : "l"));
            }
        }
        return sb.append("h 60 60 80 80 re ").toString();
    }

    private static String text(String s, int x, int y) {
        return "BT /F1 12 Tf " + x + " " + y + " Td (" + s + ") Tj ET ";
    }

    private static PDDocument page(String content) throws IOException {
        PDDocument document = new PDDocument();
        PDPage page = new PDPage(new PDRectangle(200, 200));
        PDResources resources = new PDResources();
        resources.put(COSName.getPDFName("F1"), new PDType1Font(Standard14Fonts.FontName.HELVETICA));
        page.setResources(resources);
        document.addPage(page);
        PDStream stream = new PDStream(document);
        try (OutputStream out = stream.createOutputStream()) {
            out.write(content.getBytes(StandardCharsets.US_ASCII));
        }
        page.setContents(stream);
        return document;
    }

    private static String read(PDDocument document) throws IOException {
        List<PageData> pages = new ArrayList<>();
        new PageReader(document).read(0, 0, false, pages::add);
        PageData page = pages.getFirst();
        return Stream.concat(page.glyphs().stream(), page.hidden().stream())
                .sorted((a, b) -> Float.compare(a.baseline, b.baseline))
                .map(g -> g.text)
                .collect(Collectors.joining());
    }
}

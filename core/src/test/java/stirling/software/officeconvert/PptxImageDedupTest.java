package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.imageio.ImageIO;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.model.Picture;
import stirling.software.officeconvert.pptx.PptxWriter;

/**
 * PPTX media dedup: one large picture drawn on many slides is stored as a
 * single ppt/media part that every slide references, however it arrives
 * (one shared XObject, separate XObjects with the same pixels, at different
 * drawn sizes, or identical bytes under different keys at the writer).
 */
class PptxImageDedupTest {

    @TempDir Path dir;

    private static final int SLIDES = 8;

    private static final int UNIQUE_IMAGES = 2;

    private static BufferedImage gradient(int seed, int width, int height) {
        BufferedImage img = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int r = Math.min(255, (x * 255 + seed * 37) / width);
                int g = Math.min(255, (y * 255 + seed * 91) / height);
                int b = Math.min(255, ((x + y + seed * 53) * 255) / (width + height));
                img.setRGB(x, y, r << 16 | g << 8 | b);
            }
        }
        return img;
    }

    private static byte[] png(BufferedImage img) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, "png", out);
        return out.toByteArray();
    }

    /**
     * Eight slides: the repeated 1600x1200 gradient drawn four times as one
     * shared XObject at 480pt wide, then four times as separate XObjects
     * carrying the same pixels, alternating 480pt and 200pt wide (the small
     * draws subsample differently, so their encodings would differ). The
     * last two slides also carry one unique picture each.
     */
    static Path synthPdf(Path target) throws IOException {
        BufferedImage repeated = gradient(1, 1600, 1200);
        List<PDImageXObject> uniques = new ArrayList<>();
        try (PDDocument doc = new PDDocument()) {
            PDImageXObject shared = LosslessFactory.createFromImage(doc, repeated);
            for (int u = 0; u < UNIQUE_IMAGES; u++) {
                uniques.add(LosslessFactory.createFromImage(doc, gradient(10 + u * 7, 800, 600)));
            }
            for (int p = 0; p < SLIDES; p++) {
                PDPage page = new PDPage(SlideFixtures.WIDE);
                doc.addPage(page);
                try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                    SlideFixtures.text(cs, SlideFixtures.SANS, 20, 60, 500, "Slide " + (p + 1));
                    if (p < 4) {
                        cs.drawImage(shared, 100, 80, 480, 360);
                    } else {
                        PDImageXObject copy = LosslessFactory.createFromImage(doc, repeated);
                        float wide = p % 2 == 0 ? 480 : 200;
                        cs.drawImage(copy, 100, 80, wide, wide * 3 / 4);
                    }
                    if (p >= SLIDES - UNIQUE_IMAGES) {
                        cs.drawImage(uniques.get(p - (SLIDES - UNIQUE_IMAGES)), 620, 300, 200, 150);
                    }
                }
            }
            doc.getDocumentInformation().setTitle("Pptx media dedup synth");
            doc.save(target.toFile());
        }
        return target;
    }

    private static List<String> mediaTargets(Map<String, byte[]> parts, int slide) {
        String rels = SlideFixtures.text(parts, "ppt/slides/_rels/slide" + slide + ".xml.rels");
        assertNotNull(rels, "slide" + slide + " rels");
        List<String> targets = new ArrayList<>();
        Matcher m = Pattern.compile("Target=\"\\.\\./media/([^\"]+)\"").matcher(rels);
        while (m.find()) {
            targets.add(m.group(1));
        }
        return targets;
    }

    private static void assertSingleCopy(Map<String, byte[]> parts, Path pptx) throws IOException {
        List<String> media = parts.keySet().stream().filter(n -> n.startsWith("ppt/media/")).sorted().toList();
        assertEquals(1 + UNIQUE_IMAGES, media.size(), media.toString());

        // No two stored parts carry the same bytes (over-dedup would merge uniques).
        for (int i = 0; i < media.size(); i++) {
            for (int j = i + 1; j < media.size(); j++) {
                assertFalse(Arrays.equals(parts.get(media.get(i)), parts.get(media.get(j))),
                        media.get(i) + " duplicates " + media.get(j));
            }
        }

        // Every slide references the first slide's repeated picture: one part identity.
        String repeated = mediaTargets(parts, 1).get(0);
        assertTrue(media.contains("ppt/media/" + repeated), repeated);
        for (int slide = 1; slide <= SLIDES; slide++) {
            assertTrue(mediaTargets(parts, slide).contains(repeated), "slide " + slide + " rels");
            assertTrue(SlideFixtures.text(parts, "ppt/slides/slide" + slide + ".xml").contains("<p:pic>"),
                    "slide " + slide + " picture");
        }

        // The uniques stay separate parts on only their own slides.
        Set<String> uniqueTargets = new LinkedHashSet<>();
        for (int slide = SLIDES - UNIQUE_IMAGES + 1; slide <= SLIDES; slide++) {
            for (String target : mediaTargets(parts, slide)) {
                if (!target.equals(repeated)) {
                    uniqueTargets.add(target);
                }
            }
        }
        assertEquals(UNIQUE_IMAGES, uniqueTargets.size(), uniqueTargets.toString());

        // Size win: the package is far smaller than one copy per placement.
        long repeatedBytes = parts.get("ppt/media/" + repeated).length;
        assertTrue(Files.size(pptx) < (long) SLIDES * repeatedBytes,
                "pptx " + Files.size(pptx) + " vs " + SLIDES + " copies of " + repeatedBytes);
    }

    @Test
    void repeatedLargeImageIsStoredOnceAcrossSlides() throws IOException {
        Path pdf = synthPdf(dir.resolve("repeated.pdf"));
        Path pptx = dir.resolve("repeated.pptx");
        PdfToPptx.convert(pdf, pptx, PdfToPptx.Options.defaults());
        assertSingleCopy(SlideFixtures.parts(Files.readAllBytes(pptx)), pptx);
    }

    @Test
    void synthFixtureConvertsToSingleCopyImages() throws IOException {
        try (InputStream in = PptxImageDedupTest.class.getResourceAsStream("/synth/pptx-media/input.pdf")) {
            assertNotNull(in, "synth/pptx-media/input.pdf fixture");
            Path pdf = dir.resolve("fixture.pdf");
            Files.copy(in, pdf);
            Path pptx = dir.resolve("fixture.pptx");
            PdfToPptx.convert(pdf, pptx, PdfToPptx.Options.defaults());
            assertSingleCopy(SlideFixtures.parts(Files.readAllBytes(pptx)), pptx);
        }
    }

    @Test
    void writerStoresIdenticalBytesOnceUnderAnyKey() throws IOException {
        byte[] png = png(gradient(1, 160, 120));
        byte[] other = png(gradient(2, 160, 120));
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Picture.MediaRef first;
        Picture.MediaRef unique;
        try (PptxWriter writer = new PptxWriter(out)) {
            first = writer.media(png, "png", 160, 120, "first");
            // Same array object, then a copy with the same bytes, under new keys.
            assertEquals(first, writer.media(png, "png", 160, 120, "same-array"));
            assertEquals(first, writer.media(Arrays.copyOf(png, png.length), "png", 160, 120, "same-bytes-copy"));
            assertEquals(first, writer.media("same-bytes-copy"));
            unique = writer.media(other, "png", 160, 120, "unique");
            assertNotEquals(first, unique);
        }
        Map<String, byte[]> parts = new LinkedHashMap<>(SlideFixtures.parts(out.toByteArray()));
        List<String> media = parts.keySet().stream().filter(n -> n.startsWith("ppt/media/")).sorted().toList();
        assertEquals(2, media.size(), media.toString());
        assertEquals(media.get(0), "ppt/media/" + first.name());
        assertTrue(Arrays.equals(png, parts.get("ppt/media/" + first.name())));
    }
}

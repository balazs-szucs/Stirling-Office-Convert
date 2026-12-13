package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import javax.imageio.ImageIO;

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

import stirling.software.officeconvert.html.EpubWriter;
import stirling.software.officeconvert.model.Picture;
import stirling.software.officeconvert.sink.MediaStore;

/**
 * EPUB media dedup: identical encoded images are stored once however they arrive
 * (same XObject, separate XObjects with the same pixels, or distinct keys at the
 * sink), and every placement references that first copy.
 */
class EpubImageDedupTest {

    @TempDir Path dir;

    private static final int SHARED_DRAWS = 10;
    private static final int DISTINCT_DRAWS = 10;
    private static final int UNIQUE_IMAGES = 3;

    private static BufferedImage gradient(int seed) {
        BufferedImage img = new BufferedImage(160, 120, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < img.getHeight(); y++) {
            for (int x = 0; x < img.getWidth(); x++) {
                int r = (x * 255 + seed * 37) / img.getWidth();
                int g = (y * 255 + seed * 91) / img.getHeight();
                int b = ((x + y + seed * 53) * 255) / (img.getWidth() + img.getHeight());
                img.setRGB(x, y, Math.min(255, r) << 16 | Math.min(255, g) << 8 | Math.min(255, b));
            }
        }
        return img;
    }

    private static byte[] png(BufferedImage img) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, "png", out);
        return out.toByteArray();
    }

    private static void text(PDPageContentStream cs, PDType1Font font, float size, float x, float y, String s)
            throws IOException {
        cs.beginText();
        cs.setFont(font, size);
        cs.newLineAtOffset(x, y);
        cs.showText(s);
        cs.endText();
    }

    /** Shared drawing x10, ten look-alike XObjects x1 each, three unique images x1 each. */
    static Path synthPdf(Path target) throws IOException {
        BufferedImage repeated = gradient(1);
        try (PDDocument doc = new PDDocument()) {
            PDImageXObject shared = LosslessFactory.createFromImage(doc, repeated);
            List<PDImageXObject> uniques = new ArrayList<>();
            for (int u = 0; u < UNIQUE_IMAGES; u++) {
                uniques.add(LosslessFactory.createFromImage(doc, gradient(10 + u * 7)));
            }
            int total = SHARED_DRAWS + DISTINCT_DRAWS + UNIQUE_IMAGES;
            int perPage = 5;
            int pages = (total + perPage - 1) / perPage;
            for (int p = 0; p < pages; p++) {
                PDPage page = new PDPage(PDRectangle.A4);
                doc.addPage(page);
                try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                    text(cs, new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD), 18, 72, 760,
                            "Page " + (p + 1));
                    for (int i = 0; i < perPage; i++) {
                        int n = p * perPage + i;
                        if (n >= total) {
                            break;
                        }
                        PDImageXObject pic;
                        if (n < SHARED_DRAWS) {
                            pic = shared;
                        } else if (n < SHARED_DRAWS + DISTINCT_DRAWS) {
                            // A separate XObject carrying the same pixels.
                            pic = LosslessFactory.createFromImage(doc, repeated);
                        } else {
                            pic = uniques.get(n - SHARED_DRAWS - DISTINCT_DRAWS);
                        }
                        cs.drawImage(pic, 72 + i * 95, 400, 90, 68);
                    }
                    text(cs, new PDType1Font(Standard14Fonts.FontName.TIMES_ROMAN), 12, 72, 120,
                            "Body text page " + (p + 1) + " with enough words to flow normally here.");
                }
            }
            doc.getDocumentInformation().setTitle("Epub image dedup synth");
            doc.save(target.toFile());
        }
        return target;
    }

    private static Map<String, byte[]> parts(Path epub) throws IOException {
        Map<String, byte[]> parts = new java.util.LinkedHashMap<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(Files.readAllBytes(epub)))) {
            for (ZipEntry e; (e = zip.getNextEntry()) != null; ) {
                parts.put(e.getName(), zip.readAllBytes());
            }
        }
        return parts;
    }

    private static Map<String, Integer> imageRefs(Map<String, byte[]> parts) {
        Map<String, Integer> refs = new HashMap<>();
        StringBuilder xhtml = new StringBuilder();
        for (Map.Entry<String, byte[]> part : parts.entrySet()) {
            if (part.getKey().endsWith(".xhtml")) {
                xhtml.append(new String(part.getValue(), StandardCharsets.UTF_8));
            }
        }
        String all = xhtml.toString();
        for (String name : parts.keySet()) {
            if (name.startsWith("OEBPS/images/p")) {
                String file = "../" + name.substring("OEBPS/".length());
                int count = 0;
                for (int at = 0; (at = all.indexOf(file, at)) >= 0; at += file.length()) {
                    count++;
                }
                refs.put(file, count);
            }
        }
        return refs;
    }

    @Test
    void repeatedImageIsStoredOnceAndUniqueImagesOnceEach() throws IOException {
        Path pdf = synthPdf(dir.resolve("repeated.pdf"));
        Path epub = dir.resolve("repeated.epub");
        OfficeConvert.convert(pdf, epub);
        Map<String, byte[]> parts = parts(epub);

        List<String> images = parts.keySet().stream().filter(n -> n.startsWith("OEBPS/images/p")).sorted().toList();
        assertEquals(1 + UNIQUE_IMAGES, images.size(), parts.keySet().toString());
        // No two entries carry the same bytes (over-dedup would merge the uniques).
        List<byte[]> bodies = images.stream().map(parts::get).toList();
        for (int i = 0; i < bodies.size(); i++) {
            for (int j = i + 1; j < bodies.size(); j++) {
                assertFalse(Arrays.equals(bodies.get(i), bodies.get(j)), "entries " + i + " and " + j);
            }
        }
        Map<String, Integer> refs = imageRefs(parts);
        assertEquals(List.of(SHARED_DRAWS + DISTINCT_DRAWS),
                refs.values().stream().filter(c -> c > 1).toList());
        assertEquals(UNIQUE_IMAGES, refs.values().stream().filter(c -> c == 1).count());

        String opf = new String(parts.get("OEBPS/content.opf"), StandardCharsets.UTF_8);
        long manifestImages = opf.lines().filter(line -> line.contains("href=\"images/p")).count();
        assertEquals(images.size(), manifestImages, opf);
        for (String name : parts.keySet()) {
            if (name.endsWith(".xhtml")) {
                assertFalse(new String(parts.get(name), StandardCharsets.UTF_8).contains("data:image"), name);
            }
        }
    }

    @Test
    void synthFixtureConvertsToSingleCopyImages() throws IOException {
        try (InputStream in = EpubImageDedupTest.class.getResourceAsStream("/synth/epub-images/input.pdf")) {
            assertNotNull(in, "synth/epub-images/input.pdf fixture");
            Path pdf = dir.resolve("fixture.pdf");
            Files.copy(in, pdf);
            Path epub = dir.resolve("fixture.epub");
            OfficeConvert.convert(pdf, epub);
            Map<String, byte[]> parts = parts(epub);
            long images = parts.keySet().stream().filter(n -> n.startsWith("OEBPS/images/p")).count();
            assertEquals(1 + UNIQUE_IMAGES, images, parts.keySet().toString());
            Map<String, Integer> refs = imageRefs(parts);
            assertTrue(refs.values().contains(SHARED_DRAWS + DISTINCT_DRAWS), refs.toString());
        }
    }

    @Test
    void sameBytesUnderDifferentKeysShareOneMediaRef() throws IOException {
        byte[] png = png(gradient(1));
        byte[] other = png(gradient(2));
        try (MediaStore store = new MediaStore(Pictures.COMPACT)) {
            Picture.MediaRef first = store.add(png, "png", 160, 120, "first");
            // Same array object under a new key, then a copy with the same bytes.
            assertEquals(first, store.add(png, "png", 160, 120, "same-array"));
            assertEquals(first, store.add(Arrays.copyOf(png, png.length), "png", 160, 120, "same-bytes-copy"));
            assertEquals(first, store.get("same-bytes-copy"));
            assertEquals(1, store.all().size());
            assertArrayEquals(png, store.bytes(first));

            Picture.MediaRef unique = store.add(other, "png", 160, 120, "unique");
            assertNotEquals(first, unique);
            assertEquals(2, store.all().size());
        }
    }

    @Test
    void epubWriterHandsBackTheFirstRefForIdenticalBytes() throws IOException {
        byte[] png = png(gradient(1));
        byte[] other = png(gradient(3));
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (EpubWriter writer = new EpubWriter(out, Pictures.COMPACT)) {
            Picture.MediaRef first = writer.media(png, "png", 160, 120, "first");
            assertEquals(first, writer.media(Arrays.copyOf(png, png.length), "png", 160, 120, "copy"));
            assertEquals(first, writer.media(png, "png", 160, 120, "again"));
            assertNotEquals(first, writer.media(other, "png", 160, 120, "unique"));
        }
        assertTrue(out.size() > 0);
    }
}

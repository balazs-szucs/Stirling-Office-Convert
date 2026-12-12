package stirling.software.officeconvert.topdf;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import javax.imageio.ImageIO;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CbzBookTest {

    @TempDir
    Path dir;

    private static byte[] image(Color c, int w, int h, String fmt) throws IOException {
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(c);
        g.fillRect(0, 0, w, h);
        g.dispose();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, fmt, out);
        return out.toByteArray();
    }

    private static byte[] utf8(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    private static Map<String, byte[]> pages() throws IOException {
        Map<String, byte[]> p = new LinkedHashMap<>();
        p.put("p1-red.png", image(new Color(220, 20, 20), 121, 181, "png"));
        p.put("p2-green.png", image(new Color(20, 200, 20), 122, 182, "png"));
        p.put("p3-yellow.jpg", image(new Color(230, 200, 20), 123, 183, "jpeg"));
        p.put("p10-blue.png", image(new Color(20, 20, 220), 124, 184, "png"));
        return p;
    }

    private static final String COMICINFO = "<?xml version=\"1.0\" encoding=\"utf-8\"?><ComicInfo>"
            + "<Title>EA19 Probe Tale</Title><Series>EA19 Test Series</Series><Volume>3</Volume><Number>7</Number>"
            + "<Writer>Ada Writer</Writer><Penciller>Bob Pencil</Penciller><Publisher>ProbePress</Publisher>"
            + "<PageCount>4</PageCount><LanguageISO>en</LanguageISO><Manga>No</Manga>"
            + "<Year>2026</Year><Month>12</Month><Day>12</Day></ComicInfo>";

    private Path cbz(String name, Map<String, byte[]> pages, boolean info) throws IOException {
        Path f = dir.resolve(name);
        try (OutputStream os = Files.newOutputStream(f); ZipOutputStream zip = new ZipOutputStream(os)) {
            // scrambled physical order: neither lexical nor natural
            for (String entry : new String[] {"p10-blue.png", "p2-green.png", "p3-yellow.jpg", "p1-red.png"}) {
                if (pages.containsKey(entry)) {
                    zip.putNextEntry(new ZipEntry(entry));
                    zip.write(pages.get(entry));
                    zip.closeEntry();
                }
            }
            if (info) {
                zip.putNextEntry(new ZipEntry("ComicInfo.xml"));
                zip.write(utf8(COMICINFO));
                zip.closeEntry();
            }
        }
        return f;
    }

    private static String dominantColour(PDDocument doc, int page) throws IOException {
        BufferedImage rendered = new org.apache.pdfbox.rendering.PDFRenderer(doc).renderImage(page, 0.5f);
        int[] votes = new int[4];
        for (int y = 0; y < rendered.getHeight(); y += 2) {
            for (int x = 0; x < rendered.getWidth(); x += 2) {
                int rgb = rendered.getRGB(x, y);
                int r = rgb >> 16 & 0xFF;
                int g = rgb >> 8 & 0xFF;
                int b = rgb & 0xFF;
                if (r > 150 && g < 90 && b < 90) {
                    votes[0]++;
                } else if (g > 140 && r < 90 && b < 90) {
                    votes[1]++;
                } else if (r > 150 && g > 140 && b < 90) {
                    votes[2]++;
                } else if (b > 150 && r < 90 && g < 90) {
                    votes[3]++;
                }
            }
        }
        int best = 0;
        for (int i = 1; i < votes.length; i++) {
            if (votes[i] > votes[best]) {
                best = i;
            }
        }
        assertTrue(votes[best] > 20, "page " + page + " has no dominant page colour: "
                + java.util.Arrays.toString(votes));
        return List.of("RED", "GREEN", "YELLOW", "BLUE").get(best);
    }

    @Test
    void comicPagesConvertInNaturalOrderWithComicInfoMetadata() throws IOException {
        assertEquals(OfficeToPdf.Format.HTML, OfficeToPdf.Format.of(dir.resolve("a.cbz")));
        assertTrue(OfficeToPdf.Format.recognises(dir.resolve("a.cbz")));
        Path in = cbz("comic.cbz", pages(), true);
        Path out = dir.resolve("comic.pdf");
        OfficeToPdf.Result r = OfficeToPdf.convert(in, out,
                OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        assertEquals(4, r.pages());
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            assertEquals(4, doc.getNumberOfPages());
            assertEquals("EA19 Test Series #7", doc.getDocumentInformation().getTitle());
            assertEquals("Ada Writer", doc.getDocumentInformation().getAuthor());
            List<String> order = new java.util.ArrayList<>();
            for (int i = 0; i < doc.getNumberOfPages(); i++) {
                order.add(dominantColour(doc, i));
            }
            assertEquals(List.of("RED", "GREEN", "YELLOW", "BLUE"), order);
        }
    }

    @Test
    void comicWithoutComicInfoStillConverts() throws IOException {
        Path in = cbz("bare.cbz", pages(), false);
        Path out = dir.resolve("bare.pdf");
        OfficeToPdf.convert(in, out, OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            assertEquals(4, doc.getNumberOfPages());
            String title = doc.getDocumentInformation().getTitle();
            assertTrue(title == null || title.isEmpty(), String.valueOf(title));
        }
    }

    @Test
    void comicDeclaredAsEpubStreamConvertsByContent() throws IOException {
        Path in = cbz("stream.cbz", pages(), true);
        try (var stream = Files.newInputStream(in); ByteArrayOutputStream sink = new ByteArrayOutputStream()) {
            OfficeToPdf.Result r = OfficeToPdf.convert(stream, OfficeToPdf.Format.EPUB, sink,
                    OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
            assertEquals(4, r.pages());
        }
    }

    @Test
    void naturalOrderComparesDigitRunsNumerically() {
        assertTrue(CbzBook.natural("p2.png", "p10.png") < 0);
        assertTrue(CbzBook.natural("p10.png", "p2.png") > 0);
        assertEquals(0, Integer.signum(CbzBook.natural("p2.png", "p2.png")));
        assertTrue(CbzBook.natural("a/p3.jpg", "a/p10.jpg") < 0);
        assertFalse(CbzBook.natural("p2.png", "p10.png") > 0);
    }

    @Test
    void aComicArchiveWithoutPageImagesIsRefused() throws IOException {
        Path in = dir.resolve("empty.cbz");
        try (OutputStream os = Files.newOutputStream(in); ZipOutputStream zip = new ZipOutputStream(os)) {
            zip.putNextEntry(new ZipEntry("ComicInfo.xml"));
            zip.write(utf8(COMICINFO));
            zip.closeEntry();
        }
        try (HtmlPackage pkg = HtmlPackage.open(in)) {
            assertFalse(CbzBook.is(pkg));
            IOException ex = assertThrows(IOException.class, () -> CbzBook.read(pkg));
            assertTrue(ex.getMessage().contains("no page images"), ex.getMessage());
        }
        assertThrows(IOException.class, () -> OfficeToPdf.convert(in, dir.resolve("empty.pdf"),
                OfficeToPdf.Options.defaults().allowPackages(true)));
    }

    @Test
    void aZipWithAnHtmlPageIsStillAWebPageNotAComic() throws IOException {
        Path in = dir.resolve("both.zip");
        try (OutputStream os = Files.newOutputStream(in); ZipOutputStream zip = new ZipOutputStream(os)) {
            zip.putNextEntry(new ZipEntry("index.html"));
            zip.write(utf8("<html><body><h1>Web Page Marker</h1><p>Text page.</p></body></html>"));
            zip.closeEntry();
            zip.putNextEntry(new ZipEntry("ComicInfo.xml"));
            zip.write(utf8(COMICINFO));
            zip.closeEntry();
            zip.putNextEntry(new ZipEntry("p1-red.png"));
            zip.write(image(new Color(220, 20, 20), 121, 181, "png"));
            zip.closeEntry();
        }
        Path out = dir.resolve("both.pdf");
        OfficeToPdf.convert(in, out, OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2))
                .allowPackages(true));
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            assertTrue(new PDFTextStripper().getText(doc).contains("Web Page Marker"));
        }
    }
}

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

    private Path cbz(String name, Map<String, byte[]> entries) throws IOException {
        Path f = dir.resolve(name);
        try (OutputStream os = Files.newOutputStream(f); ZipOutputStream zip = new ZipOutputStream(os)) {
            for (Map.Entry<String, byte[]> e : entries.entrySet()) {
                zip.putNextEntry(new ZipEntry(e.getKey()));
                zip.write(e.getValue());
                zip.closeEntry();
            }
        }
        return f;
    }

    private Path comicCbz(String name, boolean info) throws IOException {
        Map<String, byte[]> p = pages();
        Map<String, byte[]> scrambled = new LinkedHashMap<>();
        for (String entry : new String[] {"p10-blue.png", "p2-green.png", "p3-yellow.jpg", "p1-red.png"}) {
            scrambled.put(entry, p.get(entry));
        }
        if (info) {
            scrambled.put("ComicInfo.xml", utf8(COMICINFO));
        }
        return cbz(name, scrambled);
    }

    private static String dominantColour(PDDocument doc, int page) throws IOException {
        BufferedImage rendered = new org.apache.pdfbox.rendering.PDFRenderer(doc).renderImage(page, 0.5f);
        int[] votes = new int[6];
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
                } else if (r > 150 && b > 150 && g < 90) {
                    votes[4]++;
                } else if (g > 150 && b > 150 && r < 90) {
                    votes[5]++;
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
        return List.of("RED", "GREEN", "YELLOW", "BLUE", "MAGENTA", "CYAN").get(best);
    }

    private List<String> colours(Path pdf) throws IOException {
        List<String> order = new java.util.ArrayList<>();
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            for (int i = 0; i < doc.getNumberOfPages(); i++) {
                order.add(dominantColour(doc, i));
            }
        }
        return order;
    }

    @Test
    void comicPagesConvertInNaturalOrderWithComicInfoMetadata() throws IOException {
        assertEquals(OfficeToPdf.Format.HTML, OfficeToPdf.Format.of(dir.resolve("a.cbz")));
        assertTrue(OfficeToPdf.Format.recognises(dir.resolve("a.cbz")));
        Path in = comicCbz("comic.cbz", true);
        Path out = dir.resolve("comic.pdf");
        OfficeToPdf.Result r = OfficeToPdf.convert(in, out,
                OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        assertEquals(4, r.pages());
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            assertEquals(4, doc.getNumberOfPages());
            assertEquals("EA19 Probe Tale", doc.getDocumentInformation().getTitle());
            assertEquals("Ada Writer", doc.getDocumentInformation().getAuthor());
        }
        assertEquals(List.of("RED", "GREEN", "YELLOW", "BLUE"), colours(out));
    }

    @Test
    void zeroPaddedMixedFolderAndSpacedNamesKeepPageOrder() throws IOException {
        Map<String, byte[]> padded = new LinkedHashMap<>();
        padded.put("010.png", image(new Color(20, 20, 220), 124, 184, "png"));
        padded.put("001.png", image(new Color(220, 20, 20), 121, 181, "png"));
        padded.put("020.png", image(new Color(220, 20, 220), 125, 185, "png"));
        padded.put("002.png", image(new Color(20, 200, 20), 122, 182, "png"));
        Path out1 = dir.resolve("padded.pdf");
        OfficeToPdf.convert(cbz("padded.cbz", padded), out1,
                OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        assertEquals(List.of("RED", "GREEN", "BLUE", "MAGENTA"), colours(out1));

        Map<String, byte[]> mixed = new LinkedHashMap<>();
        mixed.put("10.png", image(new Color(20, 20, 220), 124, 184, "png"));
        mixed.put("02.png", image(new Color(20, 200, 20), 122, 182, "png"));
        mixed.put("1.png", image(new Color(220, 20, 20), 121, 181, "png"));
        mixed.put("3.png", image(new Color(230, 200, 20), 123, 183, "png"));
        Path out2 = dir.resolve("mixed.pdf");
        OfficeToPdf.convert(cbz("mixed.cbz", mixed), out2,
                OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        assertEquals(List.of("RED", "GREEN", "YELLOW", "BLUE"), colours(out2));

        Map<String, byte[]> folders = new LinkedHashMap<>();
        folders.put("ch10/01.png", image(new Color(220, 20, 220), 125, 185, "png"));
        folders.put("ch2/02.png", image(new Color(20, 200, 20), 122, 182, "png"));
        folders.put("ch1/01.png", image(new Color(220, 20, 20), 121, 181, "png"));
        folders.put("ch2/01.png", image(new Color(230, 200, 20), 123, 183, "png"));
        Path outFolders = dir.resolve("folders.pdf");
        OfficeToPdf.convert(cbz("folders.cbz", folders), outFolders,
                OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        assertEquals(List.of("RED", "YELLOW", "GREEN", "MAGENTA"), colours(outFolders));

        Map<String, byte[]> spaced = new LinkedHashMap<>();
        spaced.put("page 10.png", image(new Color(20, 20, 220), 124, 184, "png"));
        spaced.put("page 1.png", image(new Color(220, 20, 20), 121, 181, "png"));
        spaced.put("page 2.png", image(new Color(20, 200, 20), 122, 182, "png"));
        Path out3 = dir.resolve("spaced.pdf");
        OfficeToPdf.convert(cbz("spaced.cbz", spaced), out3,
                OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        assertEquals(List.of("RED", "GREEN", "BLUE"), colours(out3));
    }

    @Test
    void junkEntriesAreSkippedNotReadAsPages() throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put("__MACOSX/._p1.png", image(new Color(20, 20, 220), 999, 999, "png"));
        entries.put(".DS_Store", utf8("junk"));
        entries.put("p2-green.png", image(new Color(20, 200, 20), 122, 182, "png"));
        entries.put("Thumbs.db", new byte[] {0, 1, 2});
        entries.put("._p2.png", image(new Color(20, 20, 220), 999, 999, "png"));
        entries.put(".hidden.png", image(new Color(20, 20, 220), 999, 999, "png"));
        entries.put("notes.txt", utf8("not a page"));
        entries.put("p1-red.png", image(new Color(220, 20, 20), 121, 181, "png"));
        entries.put("ComicInfo.xml", utf8(COMICINFO));
        Path out = dir.resolve("junk.pdf");
        OfficeToPdf.convert(cbz("junk.cbz", entries), out,
                OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        assertEquals(List.of("RED", "GREEN"), colours(out));
    }

    @Test
    void everySupportedPictureFormatConverts() throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put("01.png", image(new Color(220, 20, 20), 101, 151, "png"));
        entries.put("02.jpg", image(new Color(20, 200, 20), 102, 152, "jpeg"));
        entries.put("03.gif", image(new Color(20, 20, 220), 103, 153, "gif"));
        entries.put("04.bmp", image(new Color(230, 200, 20), 104, 154, "bmp"));
        // the WebP ImageIO plugin reads but cannot write, so embed a 4x4 magenta lossless WebP literal
        entries.put("05.webp", java.util.Base64.getDecoder().decode("UklGRh4AAABXRUJQVlA4TBEAAAAvA8AAAAdQinKXu/+BiOh/AAA="));
        Path out = dir.resolve("formats.pdf");
        OfficeToPdf.convert(cbz("formats.cbz", entries), out,
                OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        assertEquals(List.of("RED", "GREEN", "BLUE", "YELLOW", "MAGENTA"), colours(out));
    }

    @Test
    void landscapeSpreadGetsALandscapePage() throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put("01.png", image(new Color(220, 20, 20), 400, 600, "png"));
        entries.put("02.jpg", image(new Color(20, 200, 20), 1200, 800, "jpeg"));
        entries.put("03.png", image(new Color(230, 200, 20), 400, 600, "png"));
        Path out = dir.resolve("spread.pdf");
        OfficeToPdf.convert(cbz("spread.cbz", entries), out,
                OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            assertEquals(3, doc.getNumberOfPages());
            assertTrue(doc.getPage(0).getMediaBox().getHeight() > doc.getPage(0).getMediaBox().getWidth());
            assertTrue(doc.getPage(1).getMediaBox().getWidth() > doc.getPage(1).getMediaBox().getHeight());
            assertTrue(doc.getPage(2).getMediaBox().getHeight() > doc.getPage(2).getMediaBox().getWidth());
        }
    }

    private static double rightmostFraction(PDDocument doc, int page, java.util.function.IntPredicate wanted)
            throws IOException {
        BufferedImage rendered = new org.apache.pdfbox.rendering.PDFRenderer(doc).renderImage(page, 1f);
        int rightmost = -1;
        for (int y = 0; y < rendered.getHeight(); y += 2) {
            for (int x = rendered.getWidth() - 1; x >= 0; x--) {
                if (wanted.test(rendered.getRGB(x, y) & 0xFFFFFF)) {
                    rightmost = Math.max(rightmost, x);
                    break;
                }
            }
        }
        assertTrue(rightmost >= 0, "page " + page + " has no pixel of the wanted colour");
        return rightmost / (double) rendered.getWidth();
    }

    @Test
    void landscapeSpreadFillsTheLandscapeWidthAndTheNextPortraitStaysPortraitWidth() throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put("01.png", image(new Color(220, 20, 20), 400, 600, "png"));
        entries.put("02.jpg", image(new Color(20, 200, 20), 1200, 800, "jpeg"));
        entries.put("03.png", image(new Color(230, 200, 20), 400, 600, "png"));
        Path out = dir.resolve("spread-fill.pdf");
        OfficeToPdf.convert(cbz("spread-fill.cbz", entries), out,
                OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            assertEquals(3, doc.getNumberOfPages());
            double spread = rightmostFraction(doc, 1,
                    rgb -> (rgb >> 8 & 0xFF) > 140 && (rgb >> 16 & 0xFF) < 90 && (rgb & 0xFF) < 90);
            assertTrue(spread > 0.9, "spread picture ends at fraction " + spread + " of the landscape page");
            double portrait = rightmostFraction(doc, 2,
                    rgb -> (rgb >> 16 & 0xFF) > 150 && (rgb >> 8 & 0xFF) > 140 && (rgb & 0xFF) < 90);
            assertTrue(portrait > 0.85 && portrait < 0.99,
                    "following portrait picture ends at fraction " + portrait + " of the portrait page");
        }
    }

    @Test
    void undrawnPicturePagesRefuseTheArchiveNamingThem() throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put("01-valid.png", image(new Color(220, 20, 20), 121, 181, "png"));
        entries.put("02-page.avif", image(new Color(20, 200, 20), 122, 182, "png"));
        entries.put("03-page.tif", image(new Color(20, 20, 220), 123, 183, "tiff"));
        IOException ex = assertThrows(IOException.class, () -> OfficeToPdf.convert(
                cbz("undrawn.cbz", entries), dir.resolve("undrawn.pdf"),
                OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2))));
        assertTrue(ex.getMessage().contains("02-page.avif"), ex.getMessage());
        assertTrue(ex.getMessage().contains("03-page.tif"), ex.getMessage());
    }

    @Test
    void unreadablePageRefusesNamingIt() throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put("p1.png", image(new Color(220, 20, 20), 121, 181, "png"));
        entries.put("p2.png", utf8("this is not a png at all"));
        entries.put("p3.png", image(new Color(20, 200, 20), 122, 182, "png"));
        IOException ex = assertThrows(IOException.class, () -> OfficeToPdf.convert(
                cbz("corrupt.cbz", entries), dir.resolve("corrupt.pdf"),
                OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2))));
        assertTrue(ex.getMessage().contains("p2.png"), ex.getMessage());
    }

    @Test
    void cbrArchivesRefusePlainlyByNameAndByContent() throws IOException {
        assertEquals(OfficeToPdf.Format.HTML, OfficeToPdf.Format.of(dir.resolve("a.cbr")));
        assertTrue(OfficeToPdf.Format.recognises(dir.resolve("a.cbr")));
        byte[] rar = new byte[] {'R', 'a', 'r', '!', 0x1A, 0x07, 0x01, 0x00, 1, 2, 3};
        Path cbr = dir.resolve("comic.cbr");
        Files.write(cbr, rar);
        IOException ex = assertThrows(IOException.class, () -> OfficeToPdf.convert(cbr,
                dir.resolve("cbr.pdf"), OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2))));
        assertTrue(ex.getMessage().contains("RAR") && ex.getMessage().contains("CBZ"), ex.getMessage());
        Path renamed = dir.resolve("comic-as-cbz.cbz");
        Files.write(renamed, rar);
        IOException ex2 = assertThrows(IOException.class, () -> OfficeToPdf.convert(renamed,
                dir.resolve("renamed.pdf"), OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2))));
        assertTrue(ex2.getMessage().contains("RAR"), ex2.getMessage());
    }

    @Test
    void cbtArchivesRefusePlainlyByName() throws IOException {
        assertEquals(OfficeToPdf.Format.HTML, OfficeToPdf.Format.of(dir.resolve("a.cbt")));
        assertTrue(OfficeToPdf.Format.recognises(dir.resolve("a.cbt")));
        Path cbt = dir.resolve("comic.cbt");
        Files.write(cbt, utf8("not a tar at all; the name alone refuses it"));
        IOException ex = assertThrows(IOException.class, () -> OfficeToPdf.convert(cbt,
                dir.resolve("cbt.pdf"), OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2))));
        assertTrue(ex.getMessage().contains("CBT") && ex.getMessage().contains("CBZ"), ex.getMessage());
    }

    @Test
    void titleFallsBackToSeriesAndNumberFromASubfolder() throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put("p1.png", image(new Color(220, 20, 20), 121, 181, "png"));
        entries.put("meta/ComicInfo.xml", utf8("<?xml version=\"1.0\"?><ComicInfo><Series>Sub Series</Series>"
                + "<Number>9</Number><Writer>Sub Writer</Writer></ComicInfo>"));
        Path out = dir.resolve("fallback.pdf");
        OfficeToPdf.convert(cbz("fallback.cbz", entries), out,
                OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            assertEquals("Sub Series #9", doc.getDocumentInformation().getTitle());
            assertEquals("Sub Writer", doc.getDocumentInformation().getAuthor());
        }
    }

    @Test
    void comicWithoutComicInfoStillConverts() throws IOException {
        Path in = comicCbz("bare.cbz", false);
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
        Path in = comicCbz("stream.cbz", true);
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
        assertTrue(CbzBook.natural("001.png", "010.png") < 0);
        assertTrue(CbzBook.natural("ch2/01.png", "ch10/01.png") < 0);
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

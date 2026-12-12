package stirling.software.officeconvert.topdf;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import javax.imageio.ImageIO;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CbzToPdfTest {

    @TempDir
    Path dir;

    private static byte[] picture(int w, int h, Color c, String format) throws IOException {
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(c);
        g.fillRect(0, 0, w, h);
        g.dispose();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, format, out);
        return out.toByteArray();
    }

    private Path cbz(String name) throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put("10.png", picture(60, 80, Color.RED, "png"));
        entries.put("2.jpg", picture(40, 50, Color.BLUE, "jpeg"));
        entries.put("notes.txt", "not a page".getBytes(StandardCharsets.UTF_8));
        entries.put("__MACOSX/._1.png", picture(9, 9, Color.BLACK, "png"));
        entries.put("1.png", picture(30, 40, Color.GREEN, "png"));
        entries.put("ComicInfo.xml", ("<?xml version=\"1.0\"?><ComicInfo><Title>The Test Comic</Title>"
                + "<Series>Test Series</Series><Writer>A. Artist</Writer></ComicInfo>")
                .getBytes(StandardCharsets.UTF_8));
        Path file = dir.resolve(name);
        try (OutputStream os = Files.newOutputStream(file); ZipOutputStream zip = new ZipOutputStream(os)) {
            for (Map.Entry<String, byte[]> e : entries.entrySet()) {
                zip.putNextEntry(new ZipEntry(e.getKey()));
                zip.write(e.getValue());
                zip.closeEntry();
            }
        }
        return file;
    }

    private static List<String> imageSizes(PDDocument doc) throws IOException {
        List<String> sizes = new ArrayList<>();
        for (int i = 0; i < doc.getNumberOfPages(); i++) {
            var page = doc.getPage(i);
            for (var name : page.getResources().getXObjectNames()) {
                if (page.getResources().getXObject(name) instanceof PDImageXObject img) {
                    sizes.add(img.getWidth() + "x" + img.getHeight());
                }
            }
        }
        return sizes;
    }

    @Test
    void comicArchiveReadsOnePicturePerPageInNaturalOrder() throws IOException {
        Path out = dir.resolve("comic.pdf");
        OfficeToPdf.convert(cbz("comic.cbz"), out,
                OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            assertEquals(List.of("30x40", "40x50", "60x80"), imageSizes(doc));
            assertEquals("The Test Comic", doc.getDocumentInformation().getTitle());
            assertEquals("A. Artist", doc.getDocumentInformation().getAuthor());
        }
    }

    @Test
    void comicArchiveNamedZipNeedsPackagesAllowed() throws IOException {
        Path zipped = cbz("comic.zip");
        assertThrows(IOException.class, () -> OfficeToPdf.convert(zipped, dir.resolve("refused.pdf"),
                OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2))));
        Path out = dir.resolve("allowed.pdf");
        OfficeToPdf.convert(zipped, out,
                OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)).allowPackages(true));
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            assertTrue(imageSizes(doc).size() >= 3, imageSizes(doc).toString());
            assertEquals("The Test Comic", doc.getDocumentInformation().getTitle());
        }
    }

    @Test
    void comicArchiveWithoutPicturesIsRefused() throws IOException {
        Path file = dir.resolve("empty.cbz");
        try (OutputStream os = Files.newOutputStream(file); ZipOutputStream zip = new ZipOutputStream(os)) {
            zip.putNextEntry(new ZipEntry("ComicInfo.xml"));
            zip.write("<ComicInfo/>".getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        IOException ex = assertThrows(IOException.class,
                () -> OfficeToPdf.convert(file, dir.resolve("empty.pdf"),
                        OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2))));
        assertTrue(ex.getMessage() != null && ex.getMessage().contains("no page pictures"), ex.getMessage());
    }
}

package stirling.software.officeconvert.topdf;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.imageio.ImageIO;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** MOBI6 hirecindex: the hi-res record (same first-image-relative numbering as
 *  recindex) wins over recindex; a hirecindex that is not a picture falls back. */
class MobiHiRecTest {

    @TempDir
    Path dir;

    private static byte[] png(Color c) throws IOException {
        BufferedImage img = new BufferedImage(60, 80, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(c);
        g.fillRect(0, 0, 60, 80);
        g.dispose();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, "png", out);
        return out.toByteArray();
    }

    private record Fixture(byte[] red, byte[] green) {}

    private Fixture book(String imgTag) throws IOException {
        byte[] red = png(Color.RED);
        byte[] green = png(Color.GREEN);
        String text = "<html><body><p>MARKER</p><p>" + imgTag + "</p></body></html>";
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        List<byte[]> chunks = MobiWriter.chunks(bytes);
        MobiWriter w = MobiWriter.create();
        for (byte[] c : chunks) {
            w.add(MobiWriter.withTrailing(c));
        }
        int firstImage = w.add(red);
        w.add(green);
        w.add("NOPE".getBytes(StandardCharsets.US_ASCII));
        byte[] exth = MobiWriter.exth(MobiHeader.EXTH_AUTHOR, "A. Writer", MobiHeader.EXTH_TITLE, "HiRec Book");
        w.records.set(0, MobiWriter.header(MobiHeader.NONE, bytes.length, chunks.size(), 0, 6, firstImage, -1, 0,
                3, -1, 0, -1, -1, exth));
        Files.write(dir.resolve("hirec.mobi"), w.build("BOOKMOBI"));
        return new Fixture(red, green);
    }

    private byte[] inlineImage() throws IOException {
        Ebook book = MobiBook.read(dir.resolve("hirec.mobi"));
        String html = book.book().html();
        Matcher img = Pattern.compile("<img[^>]*src=\"/([^\"]+)\"").matcher(html);
        assertTrue(img.find(), html);
        return book.assets().read(img.group(1));
    }

    @Test
    void hirecindexBeatsRecindex() throws IOException {
        Fixture f = book("<img recindex=\"00001\" hirecindex=\"00002\">");
        assertArrayEquals(f.green(), inlineImage());
    }

    @Test
    void hirecindexWithZeroRecindex() throws IOException {
        Fixture f = book("<img recindex=\"00000\" hirecindex=\"00002\">");
        assertArrayEquals(f.green(), inlineImage());
    }

    @Test
    void hirecindexWithoutRecindex() throws IOException {
        Fixture f = book("<img hirecindex=\"00002\">");
        assertArrayEquals(f.green(), inlineImage());
    }

    @Test
    void recindexAloneStillReads() throws IOException {
        Fixture f = book("<img recindex=\"00001\">");
        assertArrayEquals(f.red(), inlineImage());
    }

    @Test
    void nonPictureHirecindexFallsBackToRecindex() throws IOException {
        Fixture f = book("<img recindex=\"00001\" hirecindex=\"00003\">");
        assertArrayEquals(f.red(), inlineImage());
    }
}

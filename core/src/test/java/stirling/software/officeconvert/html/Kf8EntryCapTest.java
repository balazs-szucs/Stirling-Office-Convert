package stirling.software.officeconvert.html;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class Kf8EntryCapTest {

    @TempDir
    Path dir;

    private static byte[] epub(String chapterEntry, boolean lieAboutChapterSize) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            zip.putNextEntry(new ZipEntry("OEBPS/content.opf"));
            zip.write(("<?xml version=\"1.0\"?><package><metadata><dc:title>T</dc:title><dc:language>en</dc:language>"
                    + "</metadata><manifest><item id=\"c1\" href=\"c1.xhtml\" media-type=\"application/xhtml+xml\"/></manifest>"
                    + "<spine><itemref idref=\"c1\"/></spine></package>").getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
            zip.putNextEntry(new ZipEntry("OEBPS/styles/book.css"));
            zip.write(new byte[0]);
            zip.closeEntry();
            zip.putNextEntry(new ZipEntry(chapterEntry));
            zip.write("<html><head><title>t</title></head><body><p>chapter body</p></body></html>"
                    .getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        byte[] zip = bytes.toByteArray();
        if (!lieAboutChapterSize) {
            return zip;
        }
        ByteBuffer buffer = ByteBuffer.wrap(zip).order(ByteOrder.LITTLE_ENDIAN);
        int at = 0;
        byte[] name = chapterEntry.getBytes(StandardCharsets.UTF_8);
        while (at + 4 <= zip.length) {
            int sig = buffer.getInt(at);
            if (sig != 0x02014b50) {
                at++;
                continue;
            }
            int nameLen = buffer.getShort(at + 28) & 0xffff;
            boolean match = nameLen == name.length;
            for (int i = 0; match && i < nameLen; i++) {
                match = zip[at + 46 + i] == name[i];
            }
            if (match) {
                buffer.putInt(at + 24, 600_000_000);
                return zip;
            }
            at += 46 + nameLen + (buffer.getShort(at + 30) & 0xffff) + (buffer.getShort(at + 32) & 0xffff);
        }
        throw new IllegalStateException("chapter entry not found in central directory");
    }

    @Test
    void anEntryDeclaringPastTheCapIsRefusedBeforeInflation() throws Exception {
        Path book = dir.resolve("lie.epub");
        Files.write(book, epub("OEBPS/c1.xhtml", true));
        IOException thrown = assertThrows(IOException.class,
                () -> Kf8Writer.write(book, new ByteArrayOutputStream()));
        assertTrue(thrown.getMessage().contains("over 512 MB"), thrown.getMessage());
    }

    @Test
    void anHonestSmallBookStillConverts() throws Exception {
        Path book = dir.resolve("small.epub");
        Files.write(book, epub("OEBPS/c1.xhtml", false));
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Kf8Writer.write(book, out);
        assertTrue(out.size() > 0);
    }
}

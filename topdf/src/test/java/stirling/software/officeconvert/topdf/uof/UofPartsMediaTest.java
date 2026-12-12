package stirling.software.officeconvert.topdf.uof;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Random;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class UofPartsMediaTest {

    @TempDir Path dir;

    @Test
    void jpegMediaIsStored() throws IOException {
        byte[] jpeg = new byte[1 << 15];
        new Random(5).nextBytes(jpeg);
        jpeg[0] = (byte) 0xff;
        jpeg[1] = (byte) 0xd8;
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (UofParts parts = new UofParts(out)) {
            assertEquals("rImg1", parts.media(jpeg, "jpeg"));
            parts.add("word/document.xml", "<w:document/>");
        }
        Path file = dir.resolve("uof.zip");
        Files.write(file, out.toByteArray());
        try (ZipFile zip = new ZipFile(file.toFile())) {
            ZipEntry image = zip.getEntry("word/media/image1.jpeg");
            assertEquals(ZipEntry.STORED, image.getMethod());
            try (var in = zip.getInputStream(image)) {
                assertArrayEquals(jpeg, in.readAllBytes());
            }
            assertEquals(ZipEntry.DEFLATED, zip.getEntry("word/document.xml").getMethod());
        }
    }
}

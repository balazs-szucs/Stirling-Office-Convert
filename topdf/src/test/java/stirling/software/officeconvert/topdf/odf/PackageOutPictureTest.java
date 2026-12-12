package stirling.software.officeconvert.topdf.odf;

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

class PackageOutPictureTest {

    @TempDir Path dir;

    @Test
    void jpegPicturesAreStoredAndMarkupDeflates() throws IOException {
        byte[] jpeg = new byte[1 << 16];
        new Random(3).nextBytes(jpeg);
        jpeg[0] = (byte) 0xff;
        jpeg[1] = (byte) 0xd8;
        jpeg[2] = (byte) 0xff;
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        PackageOut pkg = new PackageOut(out);
        String name = pkg.picture("word/media/", jpeg);
        // Normal-size markup (over ZipParts' 128-byte tiny-part threshold, stored under fd141) deflates.
        pkg.xml("word/document.xml", "application/xml", "<w:document>" + "x".repeat(200) + "</w:document>");
        pkg.finish();
        Path file = dir.resolve("pkg.zip");
        Files.write(file, out.toByteArray());
        try (ZipFile zip = new ZipFile(file.toFile())) {
            ZipEntry image = zip.getEntry(name);
            assertEquals(ZipEntry.STORED, image.getMethod(), name);
            try (var in = zip.getInputStream(image)) {
                assertArrayEquals(jpeg, in.readAllBytes());
            }
            assertEquals(ZipEntry.DEFLATED, zip.getEntry("word/document.xml").getMethod());
        }
    }
}

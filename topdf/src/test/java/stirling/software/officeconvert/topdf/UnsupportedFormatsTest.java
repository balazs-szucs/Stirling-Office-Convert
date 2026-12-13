package stirling.software.officeconvert.topdf;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.apache.poi.poifs.filesystem.POIFSFileSystem;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class UnsupportedFormatsTest {

    @TempDir
    Path dir;

    private String refusal(String name, byte[] data) throws IOException {
        Path in = Files.write(dir.resolve(name), data);
        IOException e = assertThrows(IOException.class, () -> OfficeToPdf.convert(in, dir.resolve(name + ".pdf")));
        return e.getMessage();
    }

    @Test
    void knownFormatsAreNamedByExtension() throws IOException {
        assertTrue(refusal("letter.wpd", new byte[] {1, 2, 3}).contains("WordPerfect"));
        assertTrue(refusal("flyer.pub", new byte[] {1, 2, 3}).contains("Publisher"));
        assertTrue(refusal("plan.vsd", new byte[] {1, 2, 3}).contains("Visio"));
        assertTrue(refusal("budget.wk1", new byte[] {1, 2, 3}).contains("Lotus"));
    }

    @Test
    void aMisnamedFileIsNamedByItsContent() throws IOException {
        assertTrue(refusal("letter.doc", new byte[] {(byte) 0xFF, 'W', 'P', 'C', 16, 0, 0, 0, 1, 10})
                .contains("WordPerfect"));
        ByteArrayOutputStream ole = new ByteArrayOutputStream();
        try (POIFSFileSystem fs = new POIFSFileSystem()) {
            fs.createDocument(new ByteArrayInputStream(new byte[64]), "Quill");
            fs.createDocument(new ByteArrayInputStream(new byte[64]), "Contents");
            fs.writeFilesystem(ole);
        }
        assertTrue(refusal("flyer.doc", ole.toByteArray()).contains("Publisher"));
    }

    @Test
    void hangulDocumentsAreNamedByTheirContent() throws IOException {
        ByteArrayOutputStream zip = new ByteArrayOutputStream();
        try (ZipOutputStream z = new ZipOutputStream(zip)) {
            z.putNextEntry(new ZipEntry("Contents/content.hpf"));
            z.write(new byte[16]);
            z.closeEntry();
            z.putNextEntry(new ZipEntry("Contents/section0.xml"));
            z.write(new byte[16]);
            z.closeEntry();
        }
        assertTrue(refusal("letter.docx", zip.toByteArray()).contains("Hangul"));
        assertTrue(refusal("letter.zip", zip.toByteArray()).contains("Hangul"));
        ByteArrayOutputStream ole = new ByteArrayOutputStream();
        try (POIFSFileSystem fs = new POIFSFileSystem()) {
            fs.createDocument(new ByteArrayInputStream(new byte[64]), "FileHeader");
            fs.createDocument(new ByteArrayInputStream(new byte[64]), "DocInfo");
            fs.writeFilesystem(ole);
        }
        assertTrue(refusal("letter.doc", ole.toByteArray()).contains("Hangul"));
        assertTrue(refusal("letter3.doc", "HWP Document File V3.00 \u001a\u0001\u0002\u0003\u0004\u0005"
                .getBytes(StandardCharsets.ISO_8859_1)).contains("Hangul"));
    }
}


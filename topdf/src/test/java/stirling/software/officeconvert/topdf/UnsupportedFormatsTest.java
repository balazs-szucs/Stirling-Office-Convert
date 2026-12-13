package stirling.software.officeconvert.topdf;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
        assertTrue(refusal("book.pdf", new byte[] {1, 2, 3}).contains("PDF"));
        assertTrue(refusal("book.djvu", new byte[] {1, 2, 3}).contains("DjVu"));
        assertTrue(refusal("help.chm", new byte[] {1, 2, 3}).contains("CHM"));
        assertTrue(refusal("comic.cbz", new byte[] {1, 2, 3}).contains("Comic"));
        assertTrue(refusal("comic.cbr", new byte[] {1, 2, 3}).contains("Comic"));
        assertTrue(refusal("book.lit", new byte[] {1, 2, 3}).contains("LIT"));
        assertTrue(refusal("book.lrf", new byte[] {1, 2, 3}).contains("LRF"));
        assertTrue(refusal("book.tcr", new byte[] {1, 2, 3}).contains("TCR"));
        assertTrue(refusal("doc.xps", new byte[] {1, 2, 3}).contains("XPS"));
        assertTrue(refusal("book.opf", new byte[] {1, 2, 3}).contains("OPF"));
    }

    @Test
    void calibreEbookAliasesAreRoutedLikeTheirFormats() {
        assertEquals(OfficeToPdf.Format.EPUB, OfficeToPdf.Format.of(Path.of("a.kepub")));
        for (String ext : new String[] {"pobi", "updb", "xhtm", "shtm", "shtml"}) {
            assertEquals(OfficeToPdf.Format.HTML, OfficeToPdf.Format.of(Path.of("a." + ext)), ext);
        }
        assertTrue(OfficeToPdf.Format.recognises(Path.of("a.pobi")));
        assertTrue(OfficeToPdf.Format.recognises(Path.of("a.xhtm")));
        assertTrue(OfficeToPdf.Format.recognises(Path.of("a.updb")));
        assertFalse(OfficeToPdf.Format.recognises(Path.of("a.kepub")));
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
    void ebookFormatsAreNamedByTheirContent() throws IOException {
        byte[] djvu = new byte[32];
        System.arraycopy("AT&TFORM".getBytes(StandardCharsets.ISO_8859_1), 0, djvu, 0, 8);
        System.arraycopy("DJVU".getBytes(StandardCharsets.ISO_8859_1), 0, djvu, 12, 4);
        assertTrue(refusal("scan.docx", djvu).contains("DjVu"));
        assertTrue(refusal("scan.txt", djvu).contains("DjVu"));
        assertTrue(refusal("help.docx", "ITSFprobe".getBytes(StandardCharsets.ISO_8859_1)).contains("CHM"));
        assertTrue(refusal("book.docx", "ITOLITLSprobe".getBytes(StandardCharsets.ISO_8859_1)).contains("LIT"));
        assertTrue(refusal("book.txt", "!!8-Bit!!probe".getBytes(StandardCharsets.ISO_8859_1)).contains("TCR"));
        assertTrue(refusal("paper.txt", "%PDF-1.4 probe".getBytes(StandardCharsets.ISO_8859_1)).contains("PDF"));
        assertTrue(refusal("book.docx", "SNBP000Bprobe".getBytes(StandardCharsets.ISO_8859_1)).contains("SNB"));
    }

    @Test
    void comicAndXpsPackagesAreNamedByTheirEntries() throws IOException {
        assertTrue(refusal("comic.zip", zip("ComicInfo.xml", "<ComicInfo/>")).contains("Comic"));
        assertTrue(refusal("comic.epub", zip("ComicInfo.xml", "<ComicInfo/>")).contains("Comic"));
        assertTrue(refusal("comic.docx", zip("comics.txt", "issue.cbz: Probe\n")).contains("Comic"));
        assertTrue(refusal("doc.epub", zip("FixedDocumentSequence.fdseq", "<FixedDocumentSequence/>"))
                .contains("XPS"));
        assertTrue(refusal("doc.zip", zip("FixedDocumentSequence.fdseq", "<FixedDocumentSequence/>"))
                .contains("XPS"));
    }

    private static byte[] zip(String name, String content) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            zip.putNextEntry(new ZipEntry(name));
            zip.write(content.getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        return bytes.toByteArray();
    }
}


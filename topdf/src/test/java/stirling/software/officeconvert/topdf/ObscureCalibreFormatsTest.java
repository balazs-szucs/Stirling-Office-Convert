package stirling.software.officeconvert.topdf;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.topdf.testing.ZipBytes;

/** Obscure Calibre book archives (TXTZ, CBC/CBZ comics) and UOF 2.0 packages are refused by name,
 * whether the name or the content gives the kind away. */
class ObscureCalibreFormatsTest {

    private static final String OPF = "<package><metadata><dc:title xmlns:dc=\"http://purl.org/dc/elements/1.1/\">"
            + "Synth</dc:title></metadata></package>";

    private static final String UOF2 = "<uof:UOF_0000 xmlns:uof=\"http://schemas.uof.org/cn/2009/uof\"/>";

    @TempDir
    Path dir;

    private String refusal(String name, byte[] data) throws IOException {
        return refusal(name, data, false);
    }

    private String refusal(String name, byte[] data, boolean allowPackages) throws IOException {
        Path in = Files.write(dir.resolve(name), data);
        OfficeToPdf.Options options = OfficeToPdf.Options.defaults();
        if (allowPackages) {
            options = options.allowPackages(true);
        }
        OfficeToPdf.Options given = options;
        IOException e = assertThrows(IOException.class,
                () -> OfficeToPdf.convert(in, dir.resolve(name + ".pdf"), given));
        return e.getMessage();
    }

    private static byte[] txtz() {
        return new ZipBytes().add("index.txt", "# Chapter\n\nSynth body.\n").add("metadata.opf", OPF).bytes();
    }

    private static byte[] txtzTitleOnly() {
        return new ZipBytes().add("metadata.opf", OPF).bytes();
    }

    private static byte[] cbz() {
        return new ZipBytes().add("p1.png", new byte[] {(byte) 0x89, 'P', 'N', 'G'})
                .add("ComicInfo.xml", "<ComicInfo><Title>Synth</Title></ComicInfo>").bytes();
    }

    private static byte[] cbc() {
        return new ZipBytes().add("comics.txt", "one.cbz:Chapter One\n").add("one.cbz", cbz()).bytes();
    }

    private static byte[] cbcTitleOnly() {
        return new ZipBytes().add("comics.txt", "one.cbz:Chapter One\n").bytes();
    }

    private static byte[] uof2(String entry) {
        return new ZipBytes().add(entry, UOF2).add("content.xml", "<x/>").bytes();
    }

    private static byte[] palm(String type) {
        byte[] head = new byte[78 + 8];
        byte[] name = "Synth".getBytes(StandardCharsets.ISO_8859_1);
        System.arraycopy(name, 0, head, 0, name.length);
        byte[] kind = type.getBytes(StandardCharsets.ISO_8859_1);
        System.arraycopy(kind, 0, head, 60, kind.length);
        head[77] = 1;
        head[82] = (byte) (78 + 8);
        return Arrays.copyOf(head, 128);
    }

    @Test
    void zippedTextIsNamedByTitleAndByContent() throws IOException {
        assertTrue(refusal("book.txtz", new byte[] {1, 2, 3}).contains("zipped text"));
        assertTrue(refusal("book.txtrz", new byte[] {1, 2, 3}).contains("zipped text"));
        for (String name : new String[] {"book.zip", "book.epub", "book.txt", "book.docx"}) {
            assertTrue(refusal(name, txtz()).contains("zipped text"), name);
        }
        assertTrue(refusal("book.zip", txtz(), true).contains("zipped text"));
    }

    @Test
    void comicArchivesAreNamedByTitleAndByContent() throws IOException {
        assertTrue(refusal("book.cbz", new byte[] {1, 2, 3}).contains("comic archive"));
        assertTrue(refusal("book.cbc", new byte[] {1, 2, 3}).contains("comic book collection"));
        for (String name : new String[] {"book.zip", "book.epub", "book.txt", "book.docx"}) {
            assertTrue(refusal(name, cbc()).contains("comic book collection"), name);
            assertTrue(refusal(name, cbz()).contains("comic archive"), name);
        }
        assertTrue(refusal("book.zip", cbc(), true).contains("comic book collection"));
        assertTrue(refusal("book.zip", cbcTitleOnly()).contains("comic book collection"));
    }

    @Test
    void uof2VariantsAreNamedByContent() throws IOException {
        for (String entry : new String[] {"uof.xml", "folder/uof.xml", "UOF.XML", "./uof.xml"}) {
            assertTrue(refusal("book.uot", uof2(entry)).contains("UOF 2.0"), entry);
            assertTrue(refusal("book.zip", uof2(entry)).contains("UOF 2.0"), entry);
            assertTrue(refusal("book.epub", uof2(entry)).contains("UOF 2.0"), entry);
        }
    }

    @Test
    void palmBooksAreNamedByTheirType() throws IOException {
        assertTrue(refusal("book.pdb", palm("DataPPrs")).contains("eReader"));
        assertTrue(refusal("book.pdb", palm("DataPlkr")).contains("Plucker"));
        assertTrue(refusal("book.docx", palm("PNRdPPrs")).contains("eReader"));
    }

    @Test
    void metadataAloneIsNotNamedZippedText() throws IOException {
        // A lone metadata.opf is also how other zip packages start; it stays the generic package refusal.
        String message = refusal("book.zip", txtzTitleOnly(), true);
        assertTrue(message.contains("ZIP"), message);
    }

    @Test
    void anHtmlPackageStillConverts() throws IOException {
        byte[] html = new ZipBytes()
                .add("index.html", "<html><body><p>FD406 html package</p></body></html>")
                .add("metadata.opf", OPF).add("notes.txt", "a note").bytes();
        Path in = Files.write(dir.resolve("page.zip"), html);
        OfficeToPdf.convert(in, dir.resolve("page.pdf"), OfficeToPdf.Options.defaults().allowPackages(true));
        assertTrue(Files.exists(dir.resolve("page.pdf")));
    }
}

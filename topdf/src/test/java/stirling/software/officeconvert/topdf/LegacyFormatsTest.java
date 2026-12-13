package stirling.software.officeconvert.topdf;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Legacy eBook containers Calibre reads (LIT, PalmDB books, SNB, TCR, CBC, LRF): SOC does not convert them, so each
 * one must be refused by the name of the format it actually is, whatever the file is called. */
class LegacyFormatsTest {

    @TempDir
    Path dir;

    private String refusal(String name, byte[] data) throws IOException {
        Path in = Files.write(dir.resolve(name), data);
        IOException e = assertThrows(IOException.class, () -> OfficeToPdf.convert(in, dir.resolve(name + ".pdf")));
        return e.getMessage();
    }

    private static byte[] lit() {
        byte[] b = new byte[512];
        System.arraycopy("ITOLITLS".getBytes(StandardCharsets.ISO_8859_1), 0, b, 0, 8);
        b[8] = 1;
        return b;
    }

    private static byte[] snb() {
        byte[] b = new byte[300];
        System.arraycopy("SNBP000B".getBytes(StandardCharsets.ISO_8859_1), 0, b, 0, 8);
        b[10] = (byte) 0x80;
        return b;
    }

    private static byte[] tcr() {
        byte[] text = "Hello TCR\n".getBytes(StandardCharsets.ISO_8859_1);
        int[] codes = new int[256];
        boolean[] seen = new boolean[256];
        byte[][] entries = new byte[256][];
        ByteArrayOutputStream coded = new ByteArrayOutputStream();
        int next = 0;
        for (byte c : text) {
            int at = c & 0xFF;
            if (!seen[at]) {
                seen[at] = true;
                entries[next] = new byte[] {c};
                codes[at] = next++;
            }
            coded.write(codes[at]);
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes("!!8-Bit!!".getBytes(StandardCharsets.ISO_8859_1));
        for (byte[] entry : entries) {
            out.write(entry == null ? 0 : entry.length);
            if (entry != null) {
                out.writeBytes(entry);
            }
        }
        out.writeBytes(coded.toByteArray());
        return out.toByteArray();
    }

    private static byte[] lrf() {
        byte[] b = new byte[512];
        b[0] = 'L';
        b[2] = 'R';
        b[4] = 'F';
        b[8] = (byte) 0x84;
        b[9] = 0x03;
        return b;
    }

    private static byte[] cbc() throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try (ZipOutputStream z = new ZipOutputStream(bos)) {
            z.putNextEntry(new ZipEntry("comics.txt"));
            z.write("inner.cbz:Synth Comic\n".getBytes(StandardCharsets.UTF_8));
            z.closeEntry();
            z.putNextEntry(new ZipEntry("inner.cbz"));
            z.write(new byte[] {1, 2, 3});
            z.closeEntry();
        }
        return bos.toByteArray();
    }

    private static byte[] pdb(String identity) {
        MobiWriter w = MobiWriter.create();
        w.records.set(0, new byte[16]);
        return w.build(identity);
    }

    @Test
    void correctlyNamedLegacyBooksAreNamed() throws IOException {
        assertTrue(refusal("book.lit", lit()).contains("LIT"));
        assertTrue(refusal("book.snb", snb()).contains("SNB"));
        assertTrue(refusal("book.tcr", tcr()).contains("TCR"));
        assertTrue(refusal("book.lrf", lrf()).contains("LRF"));
        assertTrue(refusal("book.cbc", cbc()).contains("Comic"));
    }

    @Test
    void legacyBooksAreNamedByContentWhateverTheyAreCalled() throws IOException {
        for (String name : new String[] {"book.docx", "book.doc", "book.html", "book.txt"}) {
            assertTrue(refusal(name, lit()).contains("LIT"), name);
            assertTrue(refusal(name, snb()).contains("SNB"), name);
            assertTrue(refusal(name, tcr()).contains("TCR"), name);
            assertTrue(refusal(name, lrf()).contains("LRF"), name);
        }
        for (String name : new String[] {"book.docx", "book.zip", "book.epub", "book.htmlz"}) {
            String message = refusal(name, cbc());
            assertTrue(message.contains("Comic"), name + ": " + message);
        }
    }

    @Test
    void palmBooksAreNamedByTheirIdentity() throws IOException {
        assertTrue(refusal("book.pdb", pdb("PNPdPPrs")).contains("eReader"));
        assertTrue(refusal("book.pdb", pdb("PNRdPPrs")).contains("eReader"));
        assertTrue(refusal("book.pdb", pdb(".pdfADBE")).contains(".pdfADBE"));
        assertTrue(refusal("book.pdb", pdb("DataPlkr")).contains("Plucker"));
        assertTrue(refusal("book.pdb", pdb("BOOKMTIT")).contains("Haodoo"));
        assertTrue(refusal("book.pdb", pdb("BOOKMTIU")).contains("Haodoo"));
        String tome = refusal("book.pdb", pdb("ToRaTRPW"));
        assertTrue(tome.contains("PalmDB") && tome.contains("ToRaTRPW"), tome);
        assertTrue(refusal("book.updb", pdb("PNPdPPrs")).contains("eReader"));
        for (String name : new String[] {"book.docx", "book.html", "book.txt"}) {
            assertTrue(refusal(name, pdb("PNPdPPrs")).contains("eReader"), name);
            assertTrue(refusal(name, pdb("DataPlkr")).contains("Plucker"), name);
        }
    }

    @Test
    void supportedPalmBooksStillConvertAsPdbAndUpdb() throws IOException {
        byte[] text = "First line of the memo\nSecond line of the memo\n".getBytes(StandardCharsets.UTF_8);
        MobiWriter w = MobiWriter.create();
        w.add(MobiWriter.palmDoc(text));
        byte[] r0 = new byte[16];
        MobiWriter.put16(r0, 0, MobiHeader.PALMDOC);
        MobiWriter.put32(r0, 4, text.length);
        MobiWriter.put16(r0, 8, 1);
        w.records.set(0, r0);
        byte[] book = w.build("TEXtREAd");
        for (String name : new String[] {"memo.pdb", "memo.updb"}) {
            Path in = Files.write(dir.resolve(name), book);
            Path out = dir.resolve(name + ".pdf");
            OfficeToPdf.convert(in, out);
            try (PDDocument doc = Loader.loadPDF(out.toFile())) {
                String read = new PDFTextStripper().getText(doc);
                assertTrue(read.contains("First line") && read.contains("Second line"), name + ": " + read);
            }
        }
    }

    @Test
    void plainHtmlAndTextStillConvert() throws IOException {
        Path html = Files.writeString(dir.resolve("page.html"), "<html><body><p>hello html</p></body></html>");
        assertTrue(OfficeToPdf.convert(html, dir.resolve("page.pdf")).pages() >= 1);
        Path text = Files.writeString(dir.resolve("note.txt"), "hello text\n");
        assertTrue(OfficeToPdf.convert(text, dir.resolve("note.pdf")).pages() >= 1);
    }

    @Test
    void fixtureHeadersAreRefusedByName() throws IOException {
        byte[] expected;
        try (InputStream in = getClass().getResourceAsStream("/synth/legacy-formats/expected.txt")) {
            assertTrue(in != null, "synth/legacy-formats/expected.txt");
            expected = in.readAllBytes();
        }
        for (String line : new String(expected, StandardCharsets.UTF_8).split("\n")) {
            String trimmed = line.strip();
            if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                continue;
            }
            String[] parts = trimmed.split("\t");
            byte[] data;
            try (InputStream in = getClass().getResourceAsStream("/synth/legacy-formats/" + parts[0])) {
                assertTrue(in != null, parts[0]);
                data = in.readAllBytes();
            }
            String message = refusal("renamed.docx", data);
            assertTrue(message.contains(parts[1]), parts[0] + ": " + message);
        }
    }
}

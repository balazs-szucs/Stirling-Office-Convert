package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.testing.DamagedPdf;

/**
 * Chimeras: a complete second PDF after the first document's {@code %%EOF} (concatenated, or
 * stored inside an appended zip). PDFium, Poppler, MuPDF, qpdf, Ghostscript and pdf.js all show
 * the last document; PDFBox alone kept the first, so conversions presented pages no viewer shows.
 */
class ChimeraPdfTest {

    @TempDir Path dir;

    private static byte[] doc(String shown) {
        String content = "1. 0. 0. 1. 50. 700. cm\nBT\n/F0 36 Tf\n(" + shown + ") Tj\nET\n";
        return DamagedPdf.hello().content(content).bytes();
    }

    private static String text(PDDocument doc) throws IOException {
        return new PDFTextStripper().getText(doc).strip();
    }

    private String shown(byte[] pdf) throws IOException {
        Path file = Files.write(Files.createTempFile(dir, "chimera-", ".pdf"), pdf);
        try (PDDocument doc = PdfFiles.open(file, null)) {
            return text(doc);
        }
    }

    private static byte[] concat(byte[] a, byte[] b) {
        byte[] both = new byte[a.length + b.length];
        System.arraycopy(a, 0, both, 0, a.length);
        System.arraycopy(b, 0, both, a.length, b.length);
        return both;
    }

    private static byte[] zipStored(byte[] member) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            ZipEntry entry = new ZipEntry("inner.pdf");
            entry.setMethod(ZipEntry.STORED);
            entry.setSize(member.length);
            CRC32 crc = new CRC32();
            crc.update(member);
            entry.setCrc(crc.getValue());
            zip.putNextEntry(entry);
            zip.write(member);
            zip.closeEntry();
        }
        return out.toByteArray();
    }

    @Test
    void aSecondHeaderAfterTheFirstEofShowsTheLastDocument() throws IOException {
        assertEquals("Second-Page", shown(concat(doc("First-Page"), doc("Second-Page"))));
        assertEquals("First-Page", shown(concat(doc("Second-Page"), doc("First-Page"))));
    }

    @Test
    void aPdfStoredInAnAppendedZipShowsTheLastDocument() throws IOException {
        String shown = shown(concat(doc("First-Page"), zipStored(doc("Second-Page"))));
        assertEquals("Second-Page", shown);
    }

    @Test
    void htmlAfterTheEofIsNotShown() throws IOException {
        byte[] pdf = concat(doc("First-Page"),
                "<html><body>Parasite-Text</body></html>\n".getBytes(StandardCharsets.ISO_8859_1));
        assertEquals("First-Page", shown(pdf));
    }

    @Test
    void aHeaderTokenInACommentIsNotASleeperDocument() throws IOException {
        String content = "1. 0. 0. 1. 50. 700. cm\nBT\n/F0 36 Tf\n(Only-Page) Tj\nET\n";
        byte[] pdf = DamagedPdf.hello().header("%PDF-1.4\n% a %PDF-9.9 token in a comment\n").content(content)
                .bytes();
        assertEquals("Only-Page", shown(pdf));
    }

    @Test
    void anEmbeddedPdfAttachmentStaysAnAttachment() throws IOException {
        byte[] inner = doc("Inner-Attachment");
        String content = "1. 0. 0. 1. 50. 700. cm\nBT\n/F0 36 Tf\n(Host-Page) Tj\nET\n";
        DamagedPdf host = DamagedPdf.hello().content(content)
                .object(5, "<< /Pages 1 0 R /Type /Catalog /AF 6 0 R >>")
                .object(6, "<< /Type /Filespec /F (inner.pdf) /EF << /F 7 0 R >> >>")
                .object(7, "<< /Type /EmbeddedFile /Subtype /application#2Fpdf /Length " + inner.length
                        + " >>\nstream\n" + new String(inner, StandardCharsets.ISO_8859_1) + "\nendstream");
        assertEquals("Host-Page", shown(host.bytes()));
    }

    private static long fullScans() {
        return PdfFiles.CHIMERA_FULL_SCANS.get();
    }

    @Test
    void anOrdinaryPdfIsNotWholeFileScanned() throws IOException {
        long before = fullScans();
        assertEquals("Only-Page", shown(doc("Only-Page")));
        assertEquals(before, fullScans(), "an ordinary PDF whose final startxref resolves from 0 scans nothing");
    }

    @Test
    void anIdenticalLayoutChimeraIsStillSlicedFromTheTail() throws IOException {
        // Same byte layout, different text: the second document's startxref also resolves
        // from offset 0 (onto the first document's xref), so only the tail-window header
        // check can tell the chimera apart from an ordinary file.
        assertEquals(doc("AAAA-Page").length, doc("BBBB-Page").length);
        long before = fullScans();
        assertEquals("BBBB-Page", shown(concat(doc("AAAA-Page"), doc("BBBB-Page"))));
        assertEquals(before, fullScans(), "the tail window alone decides this chimera");
    }

    @Test
    void aBrokenFinalStartxrefFallsBackToTheWholeFileScan() throws IOException {
        String base = new String(doc("Only-Page"), StandardCharsets.ISO_8859_1);
        int marker = base.lastIndexOf("startxref\n");
        long value = Long.parseLong(base.substring(marker + 10, base.indexOf('\n', marker + 10)).strip());
        String broken = base.substring(0, marker + 10) + (value + 5) + base.substring(base.indexOf('\n', marker + 10));
        long before = fullScans();
        assertEquals("Only-Page", shown(broken.getBytes(StandardCharsets.ISO_8859_1)));
        assertTrue(fullScans() > before, "an unresolvable final startxref pays for the fallback scan");
    }

    @Test
    void aGenuineIncrementStillReplacesTheEarlierRevision() throws IOException {
        byte[] base = doc("First-Page");
        String baseText = new String(base, StandardCharsets.ISO_8859_1);
        int marker = baseText.lastIndexOf("startxref\n");
        long prev = Long.parseLong(baseText.substring(marker + 10, baseText.indexOf('\n', marker + 10)).strip());
        String content = "1. 0. 0. 1. 50. 700. cm\nBT\n/F0 36 Tf\n(Revised-Page) Tj\nET\n";
        String update = "4 0 obj\n<< /Length " + content.getBytes(StandardCharsets.ISO_8859_1).length
                + " >>\nstream\n" + content + "\nendstream\nendobj\n";
        long xref = (long) base.length + update.getBytes(StandardCharsets.ISO_8859_1).length;
        String tail = "xref\n4 1\n" + String.format("%010d 00000 n\r\n", base.length)
                + "trailer\n<< /Root 5 0 R /Size 6 /Prev " + prev + " >>\nstartxref\n" + xref + "\n%%EOF\n";
        String shown = shown(concat(base, (update + tail).getBytes(StandardCharsets.ISO_8859_1)));
        assertEquals("Revised-Page", shown);
        assertTrue(shown.indexOf("First") < 0);
    }
}

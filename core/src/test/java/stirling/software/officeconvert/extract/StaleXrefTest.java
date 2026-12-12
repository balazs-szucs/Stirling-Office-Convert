package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipFile;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.PdfToDocx;

/**
 * Incremental metadata updates whose newest xref entries do not point at the
 * revision they name. A metadata editor that records entry offsets before an
 * XMP packet grows (or reuses the base offsets) leaves entries that still land
 * on a valid object header (the old revision): the parser followed them
 * literally and the conversion silently carried the old title and author,
 * in document info, XMP, and the DOCX core properties alike.
 */
class StaleXrefTest {

    @TempDir Path dir;

    private static final String CONTENT = "BT /F1 24 Tf 100 700 Td (LX07 stale xref text) Tj ET\n";
    private static final String XMP_V1 = xmp("Base Title", "Ann Base");
    private static final String XMP_V2 = xmp("Updated Title", "Uma Updated");
    private static final String INFO_V1 =
            "<< /Title (Base Title) /Author (Ann Base) /Creator (LX07 Test) /Producer (LX07 Test) >>";
    private static final String INFO_V2 =
            "<< /Title (Updated Title) /Author (Uma Updated) /Creator (LX07 Test) /Producer (LX07 Test) >>";

    private static String xmp(String title, String creator) {
        return "<?xpacket begin=\"id\"?>"
                + "<x:xmpmeta xmlns:x=\"adobe:ns:meta/\">"
                + "<rdf:RDF xmlns:rdf=\"http://www.w3.org/1999/02/22-rdf-syntax-ns#\">"
                + "<rdf:Description rdf:about=\"\" xmlns:dc=\"http://purl.org/dc/elements/1.1/\">"
                + "<dc:title><rdf:Alt><rdf:li xml:lang=\"x-default\">" + title + "</rdf:li></rdf:Alt></dc:title>"
                + "<dc:creator><rdf:Seq><rdf:li>" + creator + "</rdf:li></rdf:Seq></dc:creator>"
                + "</rdf:Description></rdf:RDF></x:xmpmeta>"
                + "<?xpacket end=\"w\"?>";
    }

    private static String metadataObject(String xmpBody) {
        return "5 0 obj\n<< /Type /Metadata /Subtype /XML /Length "
                + xmpBody.getBytes(StandardCharsets.ISO_8859_1).length + " >>\nstream\n"
                + xmpBody + "\nendstream\nendobj\n";
    }

    private record Base(byte[] data, int[] offsets, int xrefPos) {}

    private static Base basePdf() {
        String[] bodies = {
            "1 0 obj\n<< /Type /Catalog /Pages 2 0 R /Metadata 5 0 R >>\nendobj\n",
            "2 0 obj\n<< /Type /Pages /Kids [3 0 R] /Count 1 >>\nendobj\n",
            "3 0 obj\n<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] "
                    + "/Resources << /Font << /F1 4 0 R >> >> /Contents 6 0 R >>\nendobj\n",
            "4 0 obj\n<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>\nendobj\n",
            metadataObject(XMP_V1),
            "6 0 obj\n<< /Length " + CONTENT.getBytes(StandardCharsets.ISO_8859_1).length + " >>\nstream\n"
                    + CONTENT + "endstream\nendobj\n",
            "7 0 obj\n" + INFO_V1 + "\nendobj\n",
        };
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        write(out, "%PDF-1.7\n%\u00e2\u00e3\u00cf\u00d3\n");
        int[] offsets = new int[bodies.length];
        for (int i = 0; i < bodies.length; i++) {
            offsets[i] = out.size();
            write(out, bodies[i]);
        }
        int xref = out.size();
        StringBuilder tail = new StringBuilder("xref\n0 8\n0000000000 65535 f \n");
        for (int offset : offsets) {
            tail.append(String.format("%010d 00000 n \n", offset));
        }
        tail.append("trailer\n<< /Size 8 /Root 1 0 R /Info 7 0 R >>\nstartxref\n")
                .append(xref).append("\n%%EOF\n");
        write(out, tail.toString());
        return new Base(out.toByteArray(), offsets, xref);
    }

    private enum Mode { CORRECT, STALE_BASE_OFFSETS, SHIFTED_PLUS_29 }

    /** Appends an incremental revision of objects 5 and 7 with entry offsets recorded per mode. */
    private static byte[] withUpdate(Base base, Mode mode) {
        String body5 = metadataObject(XMP_V2);
        String body7 = "7 0 obj\n" + INFO_V2 + "\nendobj\n";
        int start = base.data().length;
        int actual5 = start;
        int actual7 = start + body5.getBytes(StandardCharsets.ISO_8859_1).length;
        int xrefPos = actual7 + body7.getBytes(StandardCharsets.ISO_8859_1).length;
        int rec5;
        int rec7;
        switch (mode) {
            case CORRECT -> {
                rec5 = actual5;
                rec7 = actual7;
            }
            case STALE_BASE_OFFSETS -> {
                rec5 = base.offsets()[4];
                rec7 = base.offsets()[6];
            }
            default -> {
                rec5 = actual5 + 29;
                rec7 = actual7 + 29;
            }
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(base.data());
        write(out, body5);
        write(out, body7);
        write(out, "xref\n5 1\n" + String.format("%010d 00000 n \n", rec5)
                + "7 1\n" + String.format("%010d 00000 n \n", rec7)
                + "trailer\n<< /Size 8 /Root 1 0 R /Info 7 0 R /Prev " + base.xrefPos() + " >>\n"
                + "startxref\n" + xrefPos + "\n%%EOF\n");
        return out.toByteArray();
    }

    private static void write(ByteArrayOutputStream out, String text) {
        out.writeBytes(text.getBytes(StandardCharsets.ISO_8859_1));
    }

    private Path writePdf(String name, byte[] data) throws Exception {
        Path file = dir.resolve(name);
        Files.write(file, data);
        return file;
    }

    private static void assertTextAndLatestMetadata(Path pdf) throws Exception {
        try (PDDocument doc = PdfFiles.open(pdf, null)) {
            assertEquals(1, doc.getNumberOfPages());
            assertEquals("Updated Title", doc.getDocumentInformation().getTitle());
            assertEquals("Uma Updated", doc.getDocumentInformation().getAuthor());
            String packet = new String(doc.getDocumentCatalog().getMetadata().toByteArray(),
                    StandardCharsets.UTF_8);
            assertTrue(packet.contains("Updated Title"), packet);
            assertTrue(packet.contains("Uma Updated"), packet);
            assertTrue(new PDFTextStripper().getText(doc).contains("LX07 stale xref text"));
        }
    }

    @Test
    void staleBaseOffsetsResolveToLatestRevision() throws Exception {
        Path pdf = writePdf("stale.pdf", withUpdate(basePdf(), Mode.STALE_BASE_OFFSETS));
        assertTextAndLatestMetadata(pdf);
    }

    @Test
    void staleBaseOffsetsConvertWithLatestCoreProperties() throws Exception {
        Path pdf = writePdf("stale-convert.pdf", withUpdate(basePdf(), Mode.STALE_BASE_OFFSETS));
        Path docx = dir.resolve("stale-convert.docx");
        PdfToDocx.convert(pdf, docx, PdfToDocx.Options.defaults());
        String core;
        try (ZipFile zip = new ZipFile(docx.toFile())) {
            core = new String(zip.getInputStream(zip.getEntry("docProps/core.xml")).readAllBytes(),
                    StandardCharsets.UTF_8);
        }
        assertTrue(core.contains("<dc:title>Updated Title</dc:title>"), core);
        assertTrue(core.contains("<dc:creator>Uma Updated</dc:creator>"), core);
    }

    @Test
    void shiftedEntriesWithCorrectStartxrefStillReadLatest() throws Exception {
        Path pdf = writePdf("shifted.pdf", withUpdate(basePdf(), Mode.SHIFTED_PLUS_29));
        assertTextAndLatestMetadata(pdf);
    }

    @Test
    void correctIncrementalUpdateStillResolvesLatest() throws Exception {
        Path pdf = writePdf("correct.pdf", withUpdate(basePdf(), Mode.CORRECT));
        assertTextAndLatestMetadata(pdf);
    }

    @Test
    void singleRevisionDocumentIsUnchanged() throws Exception {
        Path pdf = writePdf("base.pdf", basePdf().data());
        try (PDDocument doc = PdfFiles.open(pdf, null)) {
            assertEquals("Base Title", doc.getDocumentInformation().getTitle());
            assertEquals("Ann Base", doc.getDocumentInformation().getAuthor());
        }
    }
}

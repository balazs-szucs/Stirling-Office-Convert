package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.Deflater;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SalvageObjStmFirstTest {

    @TempDir Path dir;

    @Test
    void anObjectStreamWhoseFirstEntryLiesIsRebuiltFromItsHeader() throws IOException {
        Path in = dir.resolve("first-lie.pdf");
        Files.write(in, lyingFirst());
        try (PDDocument doc = PdfFiles.open(in, null)) {
            assertEquals(1, doc.getNumberOfPages());
            assertEquals("Hello PDF-world!", new PDFTextStripper().getText(doc).strip());
            assertNotNull(PdfFiles.repairs(doc).salvaged());
        }
    }

    /** Catalog, pages, page and font packed in an object stream declared with /First 0. */
    private static byte[] lyingFirst() throws IOException {
        String[] objects = {
            "<</Pages 3 0 R/Type/Catalog>>",
            "<</Kids[4 0 R]/Count 1/Type/Pages>>",
            "<</Contents 6 0 R/MediaBox[0 0 612 792]/Parent 3 0 R"
                    + "/Resources<</Font<</F1 5 0 R>>>>/Type/Page>>",
            "<</BaseFont/Helvetica/Subtype/Type1/Type/Font>>"
        };
        StringBuilder head = new StringBuilder();
        StringBuilder body = new StringBuilder();
        for (int i = 0; i < objects.length; i++) {
            head.append(i + 2).append(' ').append(body.length()).append(' ');
            body.append(objects[i]).append('\n');
        }
        byte[] packed = deflate((head + body.toString()).getBytes(StandardCharsets.ISO_8859_1));
        String content = "BT /F1 24 Tf 50 700 Td (Hello PDF-world!) Tj ET";
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        write(out, "%PDF-1.5\n%âãÏÓ\n");
        long stm = out.size();
        write(out, "1 0 obj\n<</Type/ObjStm/N 4/First 0/Length " + packed.length
                + "/Filter/FlateDecode>>\nstream\n");
        out.writeBytes(packed);
        write(out, "\nendstream\nendobj\n");
        long bodies = out.size();
        byte[] stream = content.getBytes(StandardCharsets.ISO_8859_1);
        write(out, "6 0 obj\n<</Length " + stream.length + ">>\nstream\n");
        out.writeBytes(stream);
        write(out, "\nendstream\nendobj\n");
        long xref = out.size();
        StringBuilder table = new StringBuilder("xref\n0 7\n0000000000 65535 f\r\n");
        table.append(String.format("%010d 00000 n\r\n", stm));
        table.append("0000000000 65535 f\r\n".repeat(4));
        table.append(String.format("%010d 00000 n\r\n", bodies));
        write(out, table.toString());
        write(out, "trailer\n<</Size 7/Root 2 0 R>>\nstartxref\n" + xref + "\n%%EOF\n");
        return out.toByteArray();
    }

    private static byte[] deflate(byte[] data) {
        Deflater deflater = new Deflater();
        deflater.setInput(data);
        deflater.finish();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[256];
        while (!deflater.finished()) {
            out.writeBytes(java.util.Arrays.copyOf(buffer, deflater.deflate(buffer)));
        }
        deflater.end();
        return out.toByteArray();
    }

    private static void write(ByteArrayOutputStream out, String s) {
        out.writeBytes(s.getBytes(StandardCharsets.ISO_8859_1));
    }
}

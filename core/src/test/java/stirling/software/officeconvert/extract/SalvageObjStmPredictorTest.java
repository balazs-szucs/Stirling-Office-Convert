package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.TreeMap;
import java.util.zip.Deflater;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * An object stream may carry FlateDecode data with a PNG predictor in its
 * DecodeParms. Salvage must undo the predictor when unpacking, or a catalog
 * packed in such a stream stays invisible and the rebuild finds no pages.
 */
class SalvageObjStmPredictorTest {

    @TempDir Path dir;

    private static byte[] deflate(byte[] raw) {
        Deflater d = new Deflater();
        d.setInput(raw);
        d.finish();
        byte[] out = new byte[raw.length + 64];
        int n = d.deflate(out);
        d.end();
        return java.util.Arrays.copyOf(out, n);
    }

    private static String latin1(byte[] bytes) {
        return new String(bytes, StandardCharsets.ISO_8859_1);
    }

    /** Catalog, Pages and Page packed in an ObjStm; broken xref forces the salvage scan.
     * parmsMode: 0 = inline DecodeParms, 1 = indirect DecodeParms resolved from object 7,
     * 2 = indirect DecodeParms referencing a missing object. */
    private Path damaged(boolean predictor) throws IOException {
        return damaged(predictor, 0);
    }

    private Path damaged(boolean predictor, int parmsMode) throws IOException {
        TreeMap<Integer, String> packed = new TreeMap<>();
        packed.put(1, "<< /Kids [2 0 R] /Type /Pages /Count 1 >>");
        packed.put(2, "<< /Parent 1 0 R /MediaBox [0 0 612 792] /Resources 3 0 R /Type /Page /Contents [4 0 R] >>");
        packed.put(5, "<< /Pages 1 0 R /Type /Catalog >>");
        StringBuilder header = new StringBuilder();
        StringBuilder bodies = new StringBuilder();
        for (var e : packed.entrySet()) {
            header.append(e.getKey()).append(' ').append(bodies.length()).append(' ');
            bodies.append(e.getValue()).append('\n');
        }
        String content = header + bodies.toString();
        byte[] contentBytes = content.getBytes(StandardCharsets.ISO_8859_1);
        byte[] streamData;
        String parms = "";
        if (predictor) {
            // Predictor 15 (optimum PNG): one row, filter byte 0 (None) before the row.
            ByteArrayOutputStream encoded = new ByteArrayOutputStream();
            encoded.write(0);
            encoded.write(contentBytes, 0, contentBytes.length);
            streamData = deflate(encoded.toByteArray());
            parms = switch (parmsMode) {
                case 1 -> " /DecodeParms 7 0 R";
                case 2 -> " /DecodeParms 99 0 R";
                default -> " /DecodeParms << /Predictor 15 /Columns " + contentBytes.length + " >>";
            };
        } else {
            streamData = deflate(contentBytes);
        }
        String objStm = "<< /Type /ObjStm /N " + packed.size() + " /First " + header.length()
                + " /Length " + streamData.length + " /Filter /FlateDecode" + parms + " >>\nstream\n"
                + latin1(streamData) + "\nendstream";
        StringBuilder pdf = new StringBuilder("%PDF-1.5\n%\u00e2\u00e3\u00cf\u00d3\n");
        pdf.append("3 0 obj\n<< /Font << /F0 << /BaseFont /Times-Italic /Subtype /Type1 /Type /Font >> >> >>\nendobj\n");
        String hello = "1. 0. 0. 1. 50. 700. cm\nBT\n/F0 36. Tf\n(Hello PDF-world!) Tj\nET\n";
        pdf.append("4 0 obj\n<< /Length ").append(hello.getBytes(StandardCharsets.ISO_8859_1).length)
                .append(" >>\nstream\n").append(hello).append("\nendstream\nendobj\n");
        if (predictor && parmsMode == 1) {
            pdf.append("7 0 obj\n<< /Predictor 15 /Columns ").append(contentBytes.length).append(" >>\nendobj\n");
        }
        pdf.append("6 0 obj\n").append(objStm).append("\nendobj\n");
        pdf.append("trailer\n<< /Root 5 0 R /Size 8 >>\nstartxref\n0\n%%EOF\n");
        Path in = Files.createTempFile(dir, "objstm-", ".pdf");
        Files.writeString(in, pdf.toString(), StandardCharsets.ISO_8859_1);
        return in;
    }

    private void assertRebuilds(boolean predictor) throws IOException {
        Path out = Files.createTempFile(dir, "rebuilt-", ".pdf");
        var rebuilt = Salvage.rebuild(damaged(predictor), out);
        assertNotNull(rebuilt, "rebuild returned null (predictor=" + predictor + ")");
        assertEquals(1, rebuilt.pages());
        try (PDDocument doc = PdfFiles.openUnrepaired(out, null)) {
            assertEquals(1, doc.getNumberOfPages());
            assertEquals("Hello PDF-world!", new PDFTextStripper().getText(doc).strip());
        }
    }

    @Test
    void aPlainObjectStreamIsUnpacked() throws IOException {
        assertRebuilds(false);
    }

    @Test
    void anObjectStreamWithAPngPredictorIsUnpacked() throws IOException {
        assertRebuilds(true);
    }

    @Test
    void anObjectStreamWithAnIndirectPredictorParmsIsUnpacked() throws IOException {
        Path out = Files.createTempFile(dir, "rebuilt-", ".pdf");
        var rebuilt = Salvage.rebuild(damaged(true, 1), out);
        assertNotNull(rebuilt, "rebuild returned null for indirect DecodeParms");
        assertEquals(1, rebuilt.pages());
        try (PDDocument doc = PdfFiles.openUnrepaired(out, null)) {
            assertEquals("Hello PDF-world!", new PDFTextStripper().getText(doc).strip());
        }
    }

    @Test
    void anObjectStreamWithAMissingIndirectParmsStaysPacked() throws IOException {
        Path out = Files.createTempFile(dir, "rebuilt-", ".pdf");
        assertNull(Salvage.rebuild(damaged(true, 2), out));
    }
}

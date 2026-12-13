package stirling.software.officeconvert.optimize;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.Deflater;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SalvageIoTest {

    @TempDir Path dir;

    @Test
    void optimizeSalvagesAMissingCatalogObjectStreamFile() throws Exception {
        Path in = dir.resolve("no-catalog.pdf");
        Path out = dir.resolve("optimized.pdf");
        Files.write(in, damagedObjectStream());
        var result = PdfOptimizer.optimize(in, out, PdfOptimizer.Options.defaults().alwaysRewrite(true));
        assertTrue(result.rewritten(), result.warnings().toString());
        assertTrue(result.warnings().stream().anyMatch(warning -> warning.contains("page tree was rebuilt")),
                result.warnings().toString());
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            assertEquals(3, doc.getNumberOfPages());
            String text = new PDFTextStripper().getText(doc).replaceAll("\\s+", " ");
            assertEquals(3, text.split("SalvageIO recovered").length - 1, text);
        }
    }

    private static byte[] damagedObjectStream() {
        byte[] payload = objectStreamPayload();
        byte[] raw = deflate(payload);
        int first = new String(payload, StandardCharsets.ISO_8859_1).indexOf("<</Type/Pages");
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        write(out, "%PDF-1.5\n");
        write(out, "4 0 obj\n<</Length 52>>stream\nBT /F1 24 Tf 50 700 Td (SalvageIO recovered) Tj ET\nendstream\nendobj\n");
        write(out, "5 0 obj\n<</Type/Font/Subtype/Type1/BaseFont/Helvetica>>\nendobj\n");
        write(out, "6 0 obj\n<</Type/ObjStm/N 24/First " + first + "/Length " + raw.length
                + "/Filter/FlateDecode>>stream\n");
        out.writeBytes(raw);
        write(out, "\nendstream\nendobj\n");
        return out.toByteArray();
    }

    private static byte[] objectStreamPayload() {
        List<Integer> numbers = new ArrayList<>();
        List<String> bodies = new ArrayList<>();
        numbers.add(10);
        bodies.add("<</Type/Pages/Kids[20 0 R 21 0 R 22 0 R]/Count 3/MediaBox[0 0 612 792]>>");
        for (int p = 20; p <= 22; p++) {
            numbers.add(p);
            bodies.add("<</Type/Page/Parent 10 0 R/MediaBox[0 0 612 792]/Resources<</Font<</F1 5 0 R>>>>/Contents 4 0 R>>");
        }
        for (int i = 0; i < 20; i++) {
            numbers.add(100 + i);
            bodies.add("<</Type/Font/Subtype/Type1/BaseFont/Helvetica/Pad (" + filler(i, 1000) + ")>>");
        }
        StringBuilder header = new StringBuilder();
        int offset = 0;
        for (int i = 0; i < bodies.size(); i++) {
            header.append(numbers.get(i)).append(' ').append(offset).append(' ');
            offset += bodies.get(i).length() + 1;
        }
        StringBuilder content = new StringBuilder(header);
        for (int i = 0; i < bodies.size(); i++) {
            if (i > 0) {
                content.append('\n');
            }
            content.append(bodies.get(i));
        }
        return content.toString().getBytes(StandardCharsets.ISO_8859_1);
    }

    private static String filler(int i, int length) {
        StringBuilder s = new StringBuilder(length);
        long seed = 1234567L + i * 2654435761L;
        for (int j = 0; j < length; j++) {
            seed = seed * 6364136223846793005L + 1442695040888963407L;
            s.append((char) ('a' + (int) ((seed >>> 33) % 26)));
        }
        return s.toString();
    }

    private static byte[] deflate(byte[] data) {
        Deflater deflater = new Deflater();
        deflater.setInput(data);
        deflater.finish();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[1 << 16];
        while (!deflater.finished()) {
            out.write(buffer, 0, deflater.deflate(buffer));
        }
        deflater.end();
        return out.toByteArray();
    }

    private static void write(ByteArrayOutputStream out, String s) {
        out.writeBytes(s.getBytes(StandardCharsets.ISO_8859_1));
    }
}

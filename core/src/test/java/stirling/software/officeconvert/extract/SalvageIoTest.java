package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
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
    void aTruncatedXrefFileIsRecoveredByteForByte() throws Exception {
        byte[] input = resource("/synth/salvage-io/input.pdf");
        byte[] expected = resource("/synth/salvage-io/output.pdf");
        Path in = dir.resolve("input.pdf");
        Path out = dir.resolve("output.pdf");
        Files.write(in, input);
        assertEquals(1, Salvage.rebuild(in, out).pages());
        assertArrayEquals(expected, Files.readAllBytes(out));
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            assertEquals(1, doc.getNumberOfPages());
        }
    }

    @Test
    void aLargeObjectStreamIsCopiedThroughSalvage() throws Exception {
        byte[] payload = objectStreamPayload(800, 2000);
        byte[] file = damagedObjectStream(deflate(payload), 804, first(payload), true, true);
        Path in = dir.resolve("large.pdf");
        Path out = dir.resolve("large-rebuilt.pdf");
        Files.write(in, file);
        Salvage.Rebuilt rebuilt = Salvage.rebuild(in, out);
        assertNotNull(rebuilt);
        assertEquals(3, rebuilt.pages());
        assertEquals(804, rebuilt.unpacked());
        String written = Files.readString(out, StandardCharsets.ISO_8859_1);
        assertTrue(written.contains(filler(0, 2000)), "packed filler is emitted verbatim");
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            assertEquals(3, doc.getNumberOfPages());
            assertEquals(3, text(doc).split("SalvageIO recovered").length - 1);
        }
    }

    @Test
    void aTruncatedFlateObjectStreamKeepsEarlierMembersOnly() throws Exception {
        byte[] payload = objectStreamPayload(10, 500);
        byte[] raw = deflate(payload);
        byte[] truncated = Arrays.copyOf(raw, (int) (raw.length * 0.55));
        Path in = dir.resolve("truncated-flate.pdf");
        Path out = dir.resolve("truncated-flate-rebuilt.pdf");
        Files.write(in, damagedObjectStream(truncated, 14, first(payload), true, false));
        Salvage.Rebuilt rebuilt = Salvage.rebuild(in, out);
        assertNotNull(rebuilt);
        assertEquals(3, rebuilt.pages());
        assertEquals(9, rebuilt.unpacked());
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            assertEquals(3, doc.getNumberOfPages());
            assertTrue(text(doc).contains("SalvageIO recovered"));
        }
    }

    @Test
    void aCorruptFlateObjectStreamKeepsTheSamePrefixAsBefore() throws Exception {
        byte[] payload = objectStreamPayload(200, 2000);
        byte[] raw = deflate(payload);
        raw[raw.length / 2] = (byte) (raw[raw.length / 2] ^ 0xFF);
        Path in = dir.resolve("corrupt-flate.pdf");
        Path out = dir.resolve("corrupt-flate-rebuilt.pdf");
        Files.write(in, damagedObjectStream(raw, 204, first(payload), true, true));
        Salvage.Rebuilt rebuilt = Salvage.rebuild(in, out);
        assertNotNull(rebuilt);
        assertEquals(3, rebuilt.pages());
        assertEquals(203, rebuilt.unpacked());
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            assertEquals(3, doc.getNumberOfPages());
        }
    }

    @Test
    void anEncryptedInputIsStillRefused() throws Exception {
        byte[] payload = objectStreamPayload(2, 500);
        ByteArrayOutputStream file = new ByteArrayOutputStream();
        file.writeBytes(damagedObjectStream(deflate(payload), 6, first(payload), true, true));
        write(file, "8 0 obj\n<</Filter/Standard/Encrypt 9 0 R>>\nendobj\n");
        Path in = dir.resolve("encrypted.pdf");
        Path out = dir.resolve("encrypted-rebuilt.pdf");
        Files.write(in, file.toByteArray());
        assertNull(Salvage.rebuild(in, out));
        assertFalse(Files.exists(out));
    }

    @Test
    void aMissingCatalogSalvagesThroughPdfFiles() throws Exception {
        byte[] payload = objectStreamPayload(50, 1000);
        Path in = dir.resolve("no-catalog.pdf");
        Files.write(in, damagedObjectStream(deflate(payload), 54, first(payload), false, true));
        try (PDDocument doc = PdfFiles.openAsStored(in, null)) {
            assertEquals(3, doc.getNumberOfPages());
            Salvage.Rebuilt salvaged = PdfFiles.repairs(doc).salvaged();
            assertNotNull(salvaged);
            assertEquals(3, salvaged.pages());
            assertEquals(54, salvaged.unpacked());
        }
    }

    private static byte[] resource(String name) throws IOException {
        try (var in = SalvageIoTest.class.getResourceAsStream(name)) {
            assertNotNull(in, name);
            return in.readAllBytes();
        }
    }

    private static String text(PDDocument doc) throws IOException {
        return new PDFTextStripper().getText(doc).replaceAll("\\s+", " ");
    }

    private static int first(byte[] payload) {
        return new String(payload, StandardCharsets.ISO_8859_1).indexOf("<</Type/Pages");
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

    private static byte[] objectStreamPayload(int fillers, int fillerLength) {
        List<Integer> numbers = new ArrayList<>();
        List<String> bodies = new ArrayList<>();
        numbers.add(10);
        bodies.add("<</Type/Pages/Kids[20 0 R 21 0 R 22 0 R]/Count 3/MediaBox[0 0 612 792]>>");
        for (int p = 20; p <= 22; p++) {
            numbers.add(p);
            bodies.add("<</Type/Page/Parent 10 0 R/MediaBox[0 0 612 792]/Resources<</Font<</F1 5 0 R>>>>/Contents 4 0 R>>");
        }
        for (int i = 0; i < fillers; i++) {
            numbers.add(100 + i);
            bodies.add("<</Type/Font/Subtype/Type1/BaseFont/Helvetica/Pad (" + filler(i, fillerLength) + ")>>");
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

    private static byte[] damagedObjectStream(byte[] raw, int members, int first, boolean catalog, boolean endStream) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        write(out, "%PDF-1.5\n");
        if (catalog) {
            write(out, "1 0 obj\n<</Type/Catalog/Pages 10 0 R>>\nendobj\n");
        }
        write(out, "4 0 obj\n<</Length 52>>stream\nBT /F1 24 Tf 50 700 Td (SalvageIO recovered) Tj ET\nendstream\nendobj\n");
        write(out, "5 0 obj\n<</Type/Font/Subtype/Type1/BaseFont/Helvetica>>\nendobj\n");
        write(out, "6 0 obj\n<</Type/ObjStm/N " + members + "/First " + first + "/Length " + raw.length
                + "/Filter/FlateDecode>>stream\n");
        out.writeBytes(raw);
        if (endStream) {
            write(out, "\nendstream\nendobj\n");
        }
        return out.toByteArray();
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

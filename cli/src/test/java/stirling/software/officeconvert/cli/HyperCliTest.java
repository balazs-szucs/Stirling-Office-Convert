package stirling.software.officeconvert.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.encryption.AccessPermission;
import org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class HyperCliTest {

    @TempDir
    Path dir;

    private record Result(int code, String out, String err) {}

    private static Result run(String... args) {
        PrintStream originalOut = System.out;
        PrintStream originalErr = System.err;
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        try {
            System.setOut(new PrintStream(out, true, StandardCharsets.UTF_8));
            System.setErr(new PrintStream(err, true, StandardCharsets.UTF_8));
            return new Result(Main.run(args), out.toString(StandardCharsets.UTF_8),
                    err.toString(StandardCharsets.UTF_8));
        } finally {
            System.setOut(originalOut);
            System.setErr(originalErr);
        }
    }

    private Path textPdf() throws Exception {
        Path in = dir.resolve("hyper-text.pdf");
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.A4);
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.beginText();
                cs.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                cs.newLineAtOffset(72, 720);
                cs.showText("Hyper CLI text");
                cs.endText();
            }
            doc.save(in.toFile());
        }
        return in;
    }

    @Test
    void presetRunPrintsHyperLines() throws Exception {
        Path in = textPdf();
        Path out = dir.resolve("hyper-out.pdf");
        Result result = run(in.toString(), out.toString(), "--preset", "medium");
        assertEquals(0, result.code(), result.err());
        assertTrue(result.out().contains("bytes ("), result.out());
        assertTrue(result.out().contains("% smaller)"), result.out());
        assertTrue(Files.exists(out));
        assertTrue(Files.size(out) <= Files.size(in));
    }

    @Test
    void defaultOutputName() throws Exception {
        Path in = textPdf();
        Result result = run(in.toString(), "--preset", "low");
        assertEquals(0, result.code(), result.err());
        Path expected = dir.resolve("hyper-text-compressed.pdf");
        assertTrue(Files.exists(expected), result.out());
    }

    @Test
    void usageErrorsExit2() throws Exception {
        Path in = textPdf();
        assertEquals(2, run("--preset", "medium").code());
        assertTrue(run("--preset", "medium").err().contains("an input PDF is required"));
        Result badPreset = run(in.toString(), "--preset", "ultra");
        assertEquals(2, badPreset.code());
        assertTrue(badPreset.err().contains("--preset expects one of low, medium, high, lossless"), badPreset.err());
        Result badMrc = run(in.toString(), "--mrc", "sometimes");
        assertEquals(2, badMrc.code());
        assertTrue(badMrc.err().contains("--mrc expects off, auto or force"), badMrc.err());
        for (String bad : new String[] {"0", "1GB", ".5MB", "-5"}) {
            Result r = run(in.toString(), "--target-size", bad);
            assertEquals(2, r.code(), bad + " -> " + r.err());
        }
        assertTrue(run(in.toString(), "--target-size", "0").err()
                .contains("--target-size must be greater than zero"));
        assertEquals(2, run(in.toString(), "--report").code());
        assertTrue(run(in.toString(), "--report").err().contains("--report expects a file path"));
        Result badSet = run(in.toString(), "--set", "noequals");
        assertEquals(2, badSet.code());
        assertTrue(badSet.err().contains("--set expects key=value"), badSet.err());
        Result unknown = run(in.toString(), "--preset", "medium", "--frobnicate");
        assertEquals(2, unknown.code());
        assertTrue(unknown.err().contains("unknown flag --frobnicate"), unknown.err());
        assertEquals(0, run("--help").code());
        assertEquals(0, run("--preset", "medium", "--help").code());
        assertEquals(0, run("--version").code());
    }

    @Test
    void resolveOptionsPrintsJson() {
        Result result = run("--preset", "medium", "--set", "subsetFonts=yes", "--resolve-options");
        assertEquals(0, result.code(), result.err());
        assertTrue(result.out().contains("\"subsetFonts\":false"), result.out());
        assertTrue(result.out().contains("\"imageQuality\":50"), result.out());
        Result clamped = run("--preset", "medium", "--set", "imageQuality=500", "--resolve-options");
        assertTrue(clamped.out().contains("\"imageQuality\":100"), clamped.out());
        Result q40 = run("--preset", "medium", "--set", "imageQuality=40", "--resolve-options");
        assertTrue(q40.out().contains("\"imageQuality\":40"), q40.out());
        Result unknownKey = run("--preset", "medium", "--set", "bogusKey=1", "--resolve-options");
        assertEquals(0, unknownKey.code(), unknownKey.err());
        assertFalse(unknownKey.out().contains("bogusKey"), unknownKey.out());
    }

    @Test
    void encryptedWithoutPasswordExits1() throws Exception {
        Path in = dir.resolve("hyper-secret.pdf");
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.A4);
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.beginText();
                cs.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                cs.newLineAtOffset(72, 720);
                cs.showText("Secret");
                cs.endText();
            }
            doc.protect(new StandardProtectionPolicy("ownerpw", "userpw", new AccessPermission()));
            doc.save(in.toFile());
        }
        Path out = dir.resolve("hyper-secret-out.pdf");
        Result result = run(in.toString(), out.toString(), "--preset", "medium");
        assertEquals(1, result.code(), result.err());
        assertTrue(result.err().contains("the PDF is encrypted and needs a password"), result.err());
        assertFalse(Files.exists(out));
    }
}

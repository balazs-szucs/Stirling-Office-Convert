package stirling.software.officeconvert.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The CLI prints the conversion's warnings: damage already in the PDF is named as such, not left as a bare OK. */
class DamagedInputCliTest {

    @TempDir Path dir;

    record Result(int code, String out, String err) {}

    private static Result run(String... args) {
        PrintStream oldOut = System.out;
        PrintStream oldErr = System.err;
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        try {
            System.setOut(new PrintStream(out, true, StandardCharsets.UTF_8));
            System.setErr(new PrintStream(err, true, StandardCharsets.UTF_8));
            return new Result(Main.run(args), out.toString(StandardCharsets.UTF_8),
                    err.toString(StandardCharsets.UTF_8));
        } finally {
            System.setOut(oldOut);
            System.setErr(oldErr);
        }
    }

    @Test
    void aPdfWhoseSecondPageStreamIsDamagedConvertsWithAWarningSayingSo() throws Exception {
        String text = "BT /F1 24 Tf 72 720 Td (FirstPageText) Tj ET";
        String garbage = "garbage-garbage-not-zlib";
        String pdf = "%PDF-1.4\n"
                + "1 0 obj\n<</Type/Catalog/Pages 2 0 R>>\nendobj\n"
                + "2 0 obj\n<</Type/Pages/Kids[3 0 R 4 0 R]/Count 2/MediaBox[0 0 612 792]>>\nendobj\n"
                + "3 0 obj\n<</Type/Page/Parent 2 0 R/MediaBox[0 0 612 792]/Contents 5 0 R"
                + "/Resources<</Font<</F1 7 0 R>>>>>>\nendobj\n"
                + "4 0 obj\n<</Type/Page/Parent 2 0 R/MediaBox[0 0 612 792]/Contents 6 0 R"
                + "/Resources<</Font<</F1 7 0 R>>>>>>\nendobj\n"
                + "5 0 obj\n<</Length " + text.length() + ">>\nstream\n" + text + "\nendstream\nendobj\n"
                + "6 0 obj\n<</Filter/FlateDecode/Length " + garbage.length()
                + ">>\nstream\n" + garbage + "\nendstream\nendobj\n"
                + "7 0 obj\n<</Type/Font/Subtype/Type1/BaseFont/Helvetica/Encoding/WinAnsiEncoding>>\nendobj\n";
        Path in = dir.resolve("broken-stream.pdf");
        Files.write(in, pdf.getBytes(StandardCharsets.ISO_8859_1));
        Path out = dir.resolve("broken-stream.docx");
        Result result = run(in.toString(), "-o", out.toString(), "--overwrite");
        assertEquals(0, result.code(), result.err());
        assertTrue(Files.exists(out));
        assertTrue(result.err().contains("damaged content stream"), result.err());
        assertTrue(result.err().contains("warning:"), result.err());
    }
}

package stirling.software.officeconvert.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The CLI surfaces the JavaScript warnings its conversions produce, in every mode that drops or keeps it. */
class JsActionsCliTest {

    @TempDir Path dir;

    static final Path IN = Path.of("../core/src/test/resources/synth/js-actions/input.pdf").toAbsolutePath();

    record Result(int code, String out, String err) {}

    private static Result run(String... args) {
        PrintStream oldOut = System.out;
        PrintStream oldErr = System.err;
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        try {
            System.setOut(new PrintStream(out, true, StandardCharsets.UTF_8));
            System.setErr(new PrintStream(err, true, StandardCharsets.UTF_8));
            int code = Main.run(args);
            return new Result(code, out.toString(StandardCharsets.UTF_8), err.toString(StandardCharsets.UTF_8));
        } finally {
            System.setOut(oldOut);
            System.setErr(oldErr);
        }
    }

    @Test
    void convertingToTextWarnsByNameAboutTheJavaScriptLeftOut() throws Exception {
        Path out = dir.resolve("out.txt");
        Result r = run(IN.toString(), "-o", out.toString());
        assertEquals(0, r.code(), r.err());
        assertEquals("Visible text FD452\n\nSecond line here\n", Files.readString(out));
        assertTrue(r.err().contains("warning: input.pdf: Document JavaScript was left out"), r.err());
        assertTrue(r.err().contains("Page JavaScript triggers were left out"), r.err());
        assertTrue(r.err().contains("JavaScript actions on links, annotations or form fields were left out"), r.err());
        assertFalse(Files.readString(out).contains("app.alert"));
    }

    @Test
    void optimizingSaysTheJavaScriptWasKept() throws Exception {
        Path out = dir.resolve("out.optimized.pdf");
        Result r = run(IN.toString(), "--optimize", "-o", out.toString());
        assertEquals(0, r.code(), r.err());
        assertTrue(r.err().contains("JavaScript actions were kept in the rewritten PDF"), r.err());
    }

    @Test
    void pdfaSaysByNameWhichJavaScriptItRemoved() throws Exception {
        Path out = dir.resolve("out.pdfa.pdf");
        Result r = run(IN.toString(), "--pdfa", "2b", "-o", out.toString());
        assertEquals(0, r.code(), r.err());
        assertTrue(r.err().contains("Removed document JavaScript triggers"), r.err());
        assertTrue(r.err().contains("Removed a JavaScript action"), r.err());
    }
}

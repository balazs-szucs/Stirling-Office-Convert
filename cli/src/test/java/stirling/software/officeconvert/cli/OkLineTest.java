package stirling.software.officeconvert.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class OkLineTest {

    @TempDir
    Path dir;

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
    void aNewlineInAFileNameStaysOneStatusLine() throws Exception {
        Path pdf = helloPdf(dir.resolve("line\nbreak.pdf"));
        Result ok = run(pdf.toString(), "-o", dir.resolve("o.txt").toString());
        assertEquals(0, ok.code(), ok.err());
        assertEquals(1, ok.out().strip().lines().count(), ok.out());
        assertTrue(ok.out().contains("line break.pdf"), ok.out());
        Path bad = Files.writeString(dir.resolve("bad\nname.pdf"), "not a pdf");
        Result fail = run(bad.toString(), "-o", dir.resolve("bad.txt").toString());
        assertEquals(1, fail.code(), fail.err());
        assertEquals(1, fail.err().strip().lines().count(), fail.err());
        assertTrue(fail.err().startsWith("FAIL ") && fail.err().contains("bad name.pdf"), fail.err());
    }

    @Test
    void aControlCharacterInAnArgumentStaysOneErrorLine() {
        Result r = run("in.pdf", "--format", "a\nbc");
        assertEquals(2, r.code(), r.err());
        assertEquals(2, r.err().strip().lines().count(), r.err());
        assertTrue(r.err().contains("unknown output format 'a b c'"), r.err());
    }

    private static Path helloPdf(Path file) throws IOException {
        try (PDDocument doc = new PDDocument();
                InputStream font = PDDocument.class.getResourceAsStream(
                        "/org/apache/pdfbox/resources/ttf/LiberationSans-Regular.ttf")) {
            PDPage page = new PDPage();
            doc.addPage(page);
            PDType0Font f = PDType0Font.load(doc, font);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.beginText();
                cs.setFont(f, 14);
                cs.newLineAtOffset(72, 700);
                cs.showText("Hello PDF");
                cs.endText();
            }
            doc.save(file.toFile());
        }
        return file;
    }
}

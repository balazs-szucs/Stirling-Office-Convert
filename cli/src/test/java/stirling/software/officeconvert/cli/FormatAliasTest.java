package stirling.software.officeconvert.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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

class FormatAliasTest {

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
    void aliasedFormatsAndOutputsConvert() throws Exception {
        Path pdf = helloPdf(dir.resolve("in.pdf"));
        Result md = run(pdf.toString(), "--format", "markdown", "-o", dir.resolve("a.md").toString(), "-q");
        assertEquals(0, md.code(), md.err());
        assertTrue(Files.readString(dir.resolve("a.md")).contains("Hello PDF"));
        Result htm = run(pdf.toString(), "--format", "htm", "-o", dir.resolve("a.htm").toString(), "-q");
        assertEquals(0, htm.code(), htm.err());
        assertTrue(Files.size(dir.resolve("a.htm")) > 0);
        Result namedMarkdown = run(pdf.toString(), "-o", dir.resolve("b.markdown").toString(), "-q");
        assertEquals(0, namedMarkdown.code(), namedMarkdown.err());
        assertTrue(Files.readString(dir.resolve("b.markdown")).contains("Hello PDF"));
        Path xht = Files.writeString(dir.resolve("page.xht"), "<html><body><h1>Hello Xht</h1></body></html>");
        Result page = run(xht.toString(), "-o", dir.resolve("page.pdf").toString(), "-q");
        assertEquals(0, page.code(), page.err());
        assertTrue(Files.size(dir.resolve("page.pdf")) > 0);
    }

    @Test
    void aFormatThatFightsTheOutputNameIsRefused() throws Exception {
        Path pdf = helloPdf(dir.resolve("in.pdf"));
        Result clash = run(pdf.toString(), "--format", "docx", "-o", dir.resolve("o.txt").toString());
        assertEquals(2, clash.code(), clash.err());
        assertTrue(clash.err().contains("--format docx does not match the output extension .txt"), clash.err());
        assertFalse(Files.exists(dir.resolve("o.txt")));
        Result aliasMatch = run(pdf.toString(), "--format", "markdown", "-o", dir.resolve("o.md").toString(), "-q");
        assertEquals(0, aliasMatch.code(), aliasMatch.err());
        Result noExtension = run(pdf.toString(), "-o", dir.resolve("out").toString());
        assertEquals(2, noExtension.code(), noExtension.err());
        assertTrue(noExtension.err().contains("with an extension"), noExtension.err());
        assertFalse(noExtension.err().contains("unknown output format ''"), noExtension.err());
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

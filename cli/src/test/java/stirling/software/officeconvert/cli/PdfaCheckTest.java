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
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.apache.pdfbox.pdmodel.encryption.AccessPermission;
import org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.pdfa.PdfALevel;

/** --pdfa-check: check-only audit (one JSON report, writes nothing; exits 0/1/2, usage 64). */
class PdfaCheckTest {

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

    private Path helloPdf(Path file) throws IOException {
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

    private Path encryptedPdf(Path file) throws IOException {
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
            StandardProtectionPolicy policy = new StandardProtectionPolicy("owner-secret", "secret",
                    new AccessPermission());
            policy.setEncryptionKeyLength(128);
            doc.protect(policy);
            doc.save(file.toFile());
        }
        return file;
    }

    private Set<String> names() throws IOException {
        try (Stream<Path> listing = Files.list(dir)) {
            return listing.map(p -> p.getFileName().toString()).collect(Collectors.toSet());
        }
    }

    private static void assertCheckUsage(Result r, String fragment) {
        assertEquals(64, r.code(), r.err());
        assertEquals("", r.out().strip(), "usage errors write no report");
        assertTrue(r.err().contains(fragment), r.err());
    }

    @Test
    void parseAcceptsBothLevelForms() throws Exception {
        assertTrue(Args.parse(new String[] {"in.pdf", "--pdfa-check", "2b"}).pdfaCheck());
        assertEquals(PdfALevel.A2B, Args.parse(new String[] {"in.pdf", "--pdfa-check", "2b"}).pdfaLevel());
        assertTrue(Args.parse(new String[] {"in.pdf", "--pdfa", "2b", "--pdfa-check"}).pdfaCheck());
        assertEquals(PdfALevel.A2B, Args.parse(new String[] {"in.pdf", "--pdfa", "2b", "--pdfa-check"}).pdfaLevel());
    }

    @Test
    void aClaimedFileChecksCompliantAndWritesNothing() throws Exception {
        Path pdf = helloPdf(dir.resolve("in.pdf"));
        assertEquals(0, run(pdf.toString(), "--pdfa", "2b").code());
        Path claimed = dir.resolve("in.pdfa.pdf");
        assertTrue(Files.exists(claimed));
        Set<String> before = names();
        for (String[] args : new String[][] {
                {claimed.toString(), "--pdfa-check", "2b"},
                {claimed.toString(), "--pdfa", "2b", "--pdfa-check"}}) {
            Result r = run(args);
            assertEquals(0, r.code(), r.err() + r.out());
            assertEquals(1, r.out().strip().lines().count(), r.out());
            assertTrue(r.out().contains("\"mode\":\"check\""), r.out());
            assertTrue(r.out().contains("\"noIssuesFound\":true"), r.out());
            assertTrue(r.out().contains("\"issuesFound\":false"), r.out());
            assertFalse(r.out().contains("\"compliant\""), r.out());
            assertTrue(r.out().contains("\"findings\":0"), r.out());
            assertTrue(r.out().contains("\"level\":\"2b\""), r.out());
        }
        assertEquals(before, names(), "check mode must write nothing");
    }

    @Test
    void aPlainFileChecksNonCompliantAndWritesNothing() throws Exception {
        Path pdf = helloPdf(dir.resolve("plain.pdf"));
        Set<String> before = names();
        Result r = run(pdf.toString(), "--pdfa-check", "2b");
        assertEquals(1, r.code(), r.err() + r.out());
        assertTrue(r.out().contains("\"noIssuesFound\":false"), r.out());
        assertTrue(r.out().contains("\"issuesFound\":true"), r.out());
        assertFalse(r.out().contains("\"compliant\""), r.out());
        assertFalse(r.out().contains("\"findings\":0"), r.out());
        assertTrue(r.out().contains("\"code\":\"NOT_PDFA\""), r.out());
        assertEquals(before, names(), "check mode must write nothing");
    }

    @Test
    void unreadableAndPasswordFilesAreRejected() throws Exception {
        Path bytes = Files.writeString(dir.resolve("bytes.pdf"), "not a pdf");
        Result bad = run(bytes.toString(), "--pdfa-check", "2b");
        assertEquals(2, bad.code(), bad.err() + bad.out());
        assertTrue(bad.out().contains("\"ok\":false"), bad.out());
        assertTrue(bad.out().contains("\"errorCode\":\"PARSE_ERROR\""), bad.out());

        Path locked = encryptedPdf(dir.resolve("locked.pdf"));
        Result noPassword = run(locked.toString(), "--pdfa-check", "2b");
        assertEquals(2, noPassword.code(), noPassword.err() + noPassword.out());
        assertTrue(noPassword.out().contains("\"errorCode\":\"PASSWORD_REQUIRED\""), noPassword.out());
        Result withPassword = run(locked.toString(), "--pdfa-check", "2b", "--password", "secret");
        assertEquals(1, withPassword.code(), withPassword.err() + withPassword.out());
        assertTrue(withPassword.out().contains("\"noIssuesFound\":false"), withPassword.out());
        assertTrue(withPassword.out().contains("\"issuesFound\":true"), withPassword.out());
    }

    @Test
    void usageBatteryExits64AndMissingFileExits2() throws Exception {
        Path pdf = helloPdf(dir.resolve("in.pdf"));
        Path other = helloPdf(dir.resolve("other.pdf"));
        assertCheckUsage(run(pdf.toString(), other.toString(), "--pdfa-check", "2b"), "exactly one");
        assertCheckUsage(run(pdf.toString(), "--pdfa-check"), "needs a level");
        assertCheckUsage(run(pdf.toString(), "--pdfa-check", "9"), "needs a level");
        assertCheckUsage(run(pdf.toString(), "--pdfa-check", "2b", "-o", dir.resolve("x.pdf").toString()),
                "writes nothing");
        assertCheckUsage(run("-", "--pdfa-check", "2b"), "stdin");
        assertCheckUsage(run(dir.toString(), "--pdfa-check", "2b"), "exactly one");
        assertCheckUsage(run("https://example.com/x.pdf", "--pdfa-check", "2b"), "local PDF");

        Result missing = run(dir.resolve("missing.pdf").toString(), "--pdfa-check", "2b");
        assertEquals(2, missing.code(), missing.err());
        assertEquals("", missing.out().strip(), "a missing file gets no JSON report");
        assertTrue(missing.err().contains("cannot open"), missing.err());
    }
}

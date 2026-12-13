package stirling.software.officeconvert.topdf;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** FictionBook files in the wild often carry a DOCTYPE naming the FictionBook DTD
 *  ({@code <!DOCTYPE FictionBook SYSTEM "...">}). That bare declaration converts, as calibre's FB2 input
 *  accepts it; a DOCTYPE with an internal subset (entity declarations) is still refused. */
class Fb2DoctypeTest {

    @TempDir
    Path dir;

    private static final OfficeToPdf.Options OPTIONS = OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2));

    private static String book(String doctype) {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n" + doctype + "\n"
                + "<FictionBook xmlns=\"http://www.gribuser.ru/xml/fictionbook/2.0\" "
                + "xmlns:l=\"http://www.w3.org/1999/xlink\"><description><title-info>"
                + "<author><first-name>Anna</first-name><last-name>Writer</last-name></author>"
                + "<book-title>The Doctype Book</book-title><lang>en</lang></title-info></description>"
                + "<body><section id=\"c1\"><title><p>Doctype Chapter</p></title>"
                + "<p>Doctype paragraph text.<a l:href=\"#n1\" type=\"note\">1</a></p></section></body>"
                + "<body name=\"notes\"><section id=\"n1\"><title><p>1</p></title>"
                + "<p>The doctype footnote text.</p></section></body></FictionBook>";
    }

    private static final String SYSTEM =
            "<!DOCTYPE FictionBook SYSTEM \"http://www.gribuser.ru/xml/fictionbook/2.0/FictionBook.dtd\">";

    private static final String PUBLIC = "<!DOCTYPE FictionBook PUBLIC \"-//FB2//DTD\" \"http://example.invalid/fb2.dtd\">";

    private Path write(String name, byte[] bytes) throws IOException {
        Path file = dir.resolve(name);
        Files.write(file, bytes);
        return file;
    }

    private static byte[] utf8(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    private record Converted(String text, String title, String author) {}

    private Converted convert(Path in) throws IOException {
        Path out = dir.resolve(in.getFileName() + ".pdf");
        OfficeToPdf.convert(in, out, OPTIONS);
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            return new Converted(new PDFTextStripper().getText(doc),
                    doc.getDocumentInformation().getTitle(), doc.getDocumentInformation().getAuthor());
        }
    }

    @Test
    void bareSystemDoctypeConverts() throws IOException {
        Converted c = convert(write("system.fb2", utf8(book(SYSTEM))));
        assertTrue(c.text().contains("Doctype paragraph text."), c.text());
        assertTrue(c.text().contains("The doctype footnote text."), c.text());
        assertEquals("The Doctype Book", c.title());
        assertEquals("Anna Writer", c.author());
        assertTrue(Fb2Book.read(utf8(book(SYSTEM))).book().html().contains("Doctype paragraph text."));
    }

    @Test
    void barePublicDoctypeConvertsAndIsDetectedWithoutItsExtension() throws IOException {
        byte[] bytes = utf8(book(PUBLIC));
        assertTrue(Fb2Book.root(new ByteArrayInputStream(bytes)));
        Path in = write("book.html", bytes);
        assertTrue(Fb2Book.is(in));
        assertTrue(convert(in).text().contains("Doctype paragraph text."));
    }

    @Test
    void bareDoctypeInUtf16AndUtf32Converts() throws IOException {
        for (Charset charset : new Charset[] {StandardCharsets.UTF_16LE, StandardCharsets.UTF_16BE,
                Charset.forName("UTF-32LE"), Charset.forName("UTF-32BE")}) {
            String xml = book(SYSTEM).replace("encoding=\"UTF-8\"", "encoding=\"" + charset.name() + "\"");
            byte[] bytes = ("\uFEFF" + xml).getBytes(charset);
            assertTrue(Fb2Book.root(new ByteArrayInputStream(bytes)), charset.name());
            assertTrue(Fb2Book.read(bytes).book().html().contains("Doctype paragraph text."), charset.name());
        }
    }

    @Test
    void doctypeWithAnInternalSubsetIsStillRefused() throws IOException {
        Path secret = write("secret.txt", utf8("TOP SECRET"));
        String subset = "<!DOCTYPE FictionBook [<!ENTITY x SYSTEM \"" + secret.toUri() + "\">]>";
        byte[] bytes = utf8(book(subset).replace("<p>Doctype paragraph text.", "<p>&x; Doctype paragraph text."));
        assertFalse(Fb2Book.root(new ByteArrayInputStream(bytes)));
        assertThrows(IOException.class, () -> Fb2Book.read(bytes));
        Path in = write("xxe.fb2", bytes);
        IOException e = assertThrows(IOException.class, () -> OfficeToPdf.convert(in, dir.resolve("xxe.pdf"), OPTIONS));
        assertFalse(e.getMessage().contains("TOP SECRET"), e.getMessage());
    }

    @Test
    void internalSubsetWithoutEntitiesIsStillRefused() throws IOException {
        // any internal subset keeps the old refusal, even one declaring nothing usable
        byte[] bytes = utf8(book("<!DOCTYPE FictionBook [<!ELEMENT FictionBook ANY>]>"));
        assertFalse(Fb2Book.root(new ByteArrayInputStream(bytes)));
        assertThrows(IOException.class, () -> Fb2Book.read(bytes));
    }

    @Test
    void undefinedEntityUnderABareDoctypeIsRefused() throws IOException {
        byte[] bytes = utf8(book(SYSTEM).replace("<p>Doctype paragraph text.", "<p>&nosuch; Doctype paragraph text."));
        assertThrows(IOException.class, () -> Fb2Book.read(bytes));
    }

    @Test
    void bracketInsideAQuotedDoctypeIdentifierIsNoInternalSubset() throws IOException {
        // the '[' is inside the quoted SYSTEM identifier, so this is still a bare DOCTYPE
        String quoted = "<!DOCTYPE FictionBook SYSTEM \"http://example.invalid/fb2[1].dtd\">";
        assertTrue(convert(write("quoted.fb2", utf8(book(quoted)))).text().contains("Doctype paragraph text."));
    }

    @Test
    void doctypeTextInsideAPrologCommentIsNoInternalSubset() throws IOException {
        String commented = "<!-- <!DOCTYPE FictionBook [ -->\n" + SYSTEM;
        assertTrue(convert(write("commented.fb2", utf8(book(commented)))).text()
                .contains("Doctype paragraph text."));
    }

    @Test
    void internalSubsetInUtf16IsStillRefusedByThePreScan() throws IOException {
        String subset = "<!DOCTYPE FictionBook [<!ENTITY x \"y\">]>";
        byte[] bytes = ("\uFEFF" + book(subset)).getBytes(StandardCharsets.UTF_16LE);
        assertFalse(Fb2Book.root(new ByteArrayInputStream(bytes)));
        assertThrows(IOException.class, () -> Fb2Book.read(bytes));
    }

    @Test
    void synthTrio() throws IOException {
        Path input = resource("/synth/fb2-doctype/input.fb2");
        Path output = resource("/synth/fb2-doctype/output.pdf");
        Converted committed = textOf(output);
        assertTrue(committed.text().contains("Doctype paragraph text."), committed.text());
        assertEquals("The Doctype Book", committed.title());
        Converted converted = convert(input);
        assertTrue(converted.text().contains("Doctype paragraph text."), converted.text());
        assertTrue(converted.text().contains("The doctype footnote text."), converted.text());
        assertEquals("The Doctype Book", converted.title());
        assertEquals("Anna Writer", converted.author());
    }

    private Converted textOf(Path pdf) throws IOException {
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            return new Converted(new PDFTextStripper().getText(doc),
                    doc.getDocumentInformation().getTitle(), doc.getDocumentInformation().getAuthor());
        }
    }

    private Path resource(String name) throws IOException {
        try (InputStream in = getClass().getResourceAsStream(name)) {
            assertNotNull(in, name);
            Path copy = dir.resolve(Path.of(name).getFileName().toString());
            Files.copy(in, copy);
            return copy;
        }
    }
}

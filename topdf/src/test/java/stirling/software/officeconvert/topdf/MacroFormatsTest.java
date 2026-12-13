package stirling.software.officeconvert.topdf;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.topdf.io.ActiveContent;
import stirling.software.officeconvert.topdf.testing.Fixtures;
import stirling.software.officeconvert.topdf.testing.NoNetwork;

/** Macro-enabled Office packages (.docm/.dotm/.xlsm/.pptm) convert as ordinary documents: the VBA project is
 * never opened or run and does not reach the PDF, and the conversion says so with {@link
 * ActiveContent#MACRO_WARNING}. Templates without a macro project (.dotx/.xltx/.potx) convert as documents
 * with no such warning. */
class MacroFormatsTest {

    private static final String MARKER = "FD477-MACRO-STUB-NEVER-RENDERED";

    @TempDir
    Path dir;

    // The first conversion in a JVM scans the system fonts; that one-time cost belongs before NoNetwork starts
    // listening, not inside whichever macro test happens to convert first.
    @BeforeAll
    static void warmUp() {
        OfficeToPdf.warmUp(OfficeToPdf.Format.DOCX, OfficeToPdf.Format.XLSX, OfficeToPdf.Format.PPTX);
    }

    private record Converted(OfficeToPdf.Result result, String text) {}

    private Converted convert(String name, byte[] data) throws Exception {
        Path in = Files.write(dir.resolve(name), data);
        Path out = dir.resolve(name + ".pdf");
        OfficeToPdf.Result result = OfficeToPdf.convert(in, out);
        String text;
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            text = new PDFTextStripper().getText(doc);
        }
        return new Converted(result, text);
    }

    private static byte[] vbaStub() {
        byte[] marker = MARKER.getBytes(StandardCharsets.US_ASCII);
        byte[] stub = new byte[8 + marker.length];
        stub[0] = (byte) 0xD0;
        stub[1] = (byte) 0xCF;
        stub[2] = 0x11;
        stub[3] = (byte) 0xE0;
        System.arraycopy(marker, 0, stub, 8, marker.length);
        return stub;
    }

    /** Adds a stub {@code vbaProject.bin}, its content type and the relationship every Office reader follows. */
    private static void withVba(Fixtures.Zip z, String relSource, String vbaPart) {
        z.put(vbaPart, vbaStub());
        z.override("/" + vbaPart, "application/vnd.ms-office.vbaProject");
        z.relationship(relSource, "rIdVba477", Fixtures.MS_REL + "vbaProject",
                vbaPart.substring(vbaPart.lastIndexOf('/') + 1), false);
    }

    private void assertMacroDropped(Converted c, String... wanted) {
        for (String w : wanted) {
            assertTrue(c.text().contains(w), w + " in " + c.text());
        }
        assertFalse(c.text().contains(MARKER), "the VBA stub was rendered: " + c.text());
        assertEquals(1, c.result().warnings().stream().filter(ActiveContent.MACRO_WARNING::equals).count(),
                c.result().warnings().toString());
    }

    @Test
    void docmDropsItsVbaProjectWithTheNamedWarning() throws Exception {
        try (NoNetwork net = NoNetwork.start()) {
            Fixtures.Zip z = Fixtures.edit(Fixtures.docx("Macro document body"));
            z.put("[Content_Types].xml", z.text("[Content_Types].xml").replace(
                    "application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml",
                    "application/vnd.ms-word.document.macroEnabled.main+xml"));
            withVba(z, "/word/document.xml", "word/vbaProject.bin");
            assertMacroDropped(convert("book.docm", z.bytes()), "Macro document body");
            net.assertNothingConnected();
        }
    }

    @Test
    void dotmDropsItsVbaProjectWithTheNamedWarning() throws Exception {
        try (NoNetwork net = NoNetwork.start()) {
            Fixtures.Zip z = Fixtures.edit(Fixtures.docx("Macro template body"));
            z.put("[Content_Types].xml", z.text("[Content_Types].xml").replace(
                    "application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml",
                    "application/vnd.ms-word.template.macroEnabledTemplate.main+xml"));
            withVba(z, "/word/document.xml", "word/vbaProject.bin");
            assertMacroDropped(convert("book.dotm", z.bytes()), "Macro template body");
            net.assertNothingConnected();
        }
    }

    @Test
    void xlsmDropsItsVbaProjectWithTheNamedWarning() throws Exception {
        try (NoNetwork net = NoNetwork.start()) {
            Fixtures.Zip z = Fixtures.edit(Fixtures.xlsx(new String[][] {{"Macro workbook cell"}}));
            z.put("[Content_Types].xml", z.text("[Content_Types].xml").replace(
                    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml",
                    "application/vnd.ms-excel.sheet.macroEnabled.main+xml"));
            withVba(z, "/xl/workbook.xml", "xl/vbaProject.bin");
            assertMacroDropped(convert("book.xlsm", z.bytes()), "Macro workbook cell");
            net.assertNothingConnected();
        }
    }

    @Test
    void pptmDropsItsVbaProjectWithTheNamedWarning() throws Exception {
        try (NoNetwork net = NoNetwork.start()) {
            Fixtures.Zip z = Fixtures.edit(Fixtures.pptx("Macro slide body"));
            z.put("[Content_Types].xml", z.text("[Content_Types].xml").replace(
                    "application/vnd.openxmlformats-officedocument.presentationml.presentation.main+xml",
                    "application/vnd.ms-powerpoint.presentation.macroEnabled.main+xml"));
            withVba(z, "/ppt/presentation.xml", "ppt/vbaProject.bin");
            assertMacroDropped(convert("deck.pptm", z.bytes()), "Macro slide body");
            net.assertNothingConnected();
        }
    }

    @Test
    void templatesWithoutMacrosConvertAsDocumentsWithoutTheWarning() throws Exception {
        Fixtures.Zip dotx = Fixtures.edit(Fixtures.docx("Dotx template body"));
        dotx.put("[Content_Types].xml", dotx.text("[Content_Types].xml").replace(
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.template.main+xml"));
        Converted d = convert("tpl.dotx", dotx.bytes());
        assertTrue(d.text().contains("Dotx template body"), d.text());
        assertFalse(d.result().warnings().contains(ActiveContent.MACRO_WARNING),
                d.result().warnings().toString());

        Fixtures.Zip xltx = Fixtures.edit(Fixtures.xlsx(new String[][] {{"Xltx template cell"}}));
        xltx.put("[Content_Types].xml", xltx.text("[Content_Types].xml").replace(
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.template.main+xml"));
        Converted x = convert("tpl.xltx", xltx.bytes());
        assertTrue(x.text().contains("Xltx template cell"), x.text());
        assertFalse(x.result().warnings().contains(ActiveContent.MACRO_WARNING),
                x.result().warnings().toString());

        Fixtures.Zip potx = Fixtures.edit(Fixtures.pptx("Potx template slide"));
        potx.put("[Content_Types].xml", potx.text("[Content_Types].xml").replace(
                "application/vnd.openxmlformats-officedocument.presentationml.presentation.main+xml",
                "application/vnd.openxmlformats-officedocument.presentationml.template.main+xml"));
        Converted p = convert("tpl.potx", potx.bytes());
        assertTrue(p.text().contains("Potx template slide"), p.text());
        assertFalse(p.result().warnings().contains(ActiveContent.MACRO_WARNING),
                p.result().warnings().toString());
    }

    @Test
    void synthMacroFixtureConvertsToTheCommittedPdf() throws Exception {
        byte[] input;
        byte[] expected;
        try (InputStream in = getClass().getResourceAsStream("/synth/macros/input.docm")) {
            assertNotNull(in, "synth/macros/input.docm is missing");
            input = in.readAllBytes();
        }
        try (InputStream in = getClass().getResourceAsStream("/synth/macros/output.pdf")) {
            assertNotNull(in, "synth/macros/output.pdf is missing");
            expected = in.readAllBytes();
        }
        String expectedText;
        int expectedPages;
        try (PDDocument doc = Loader.loadPDF(expected)) {
            expectedText = new PDFTextStripper().getText(doc);
            expectedPages = doc.getNumberOfPages();
        }
        Converted c = convert("trio.docm", input);
        assertEquals(expectedPages, c.result().pages());
        assertTrue(c.text().contains("FD477 macro document"), c.text());
        assertTrue(expectedText.contains("FD477 macro document"), expectedText);
        assertFalse(c.text().contains(MARKER), c.text());
        assertTrue(c.result().warnings().contains(ActiveContent.MACRO_WARNING),
                c.result().warnings().toString());
    }
}

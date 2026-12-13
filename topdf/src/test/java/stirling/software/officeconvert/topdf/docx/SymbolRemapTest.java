package stirling.software.officeconvert.topdf.docx;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.topdf.OfficeToPdf;
import stirling.software.officeconvert.topdf.RenderJob;
import stirling.software.officeconvert.topdf.font.FontFace;
import stirling.software.officeconvert.topdf.font.FontLibrary;
import stirling.software.officeconvert.topdf.io.OfficeZip;
import stirling.software.officeconvert.topdf.pdf.PdfOutput;
import stirling.software.officeconvert.topdf.testing.Fixtures;
import stirling.software.officeconvert.topdf.testing.TestFonts;

class SymbolRemapTest {

    @TempDir
    Path dir;

    // One line per run in synth/symbol-remap/input.docx: ASCII tag, space, then the Unicode the symbol code means
    private static final List<String> EXPECTED = List.of(
            "SalphaPUA \u03B1",
            "Salpaha \u03B1",
            "SlePUA \u2264",
            "WcheckPUA \u2714",
            "WcheckFC \u2714",
            "WsqPUA \u25AA",
            "W2xPUA \u2717",
            "W2boxPUA \u25A1",
            "W3leftPUA \u2190",
            "W3triPUA \u25B2",
            "WebdotPUA \u25CF",
            "WebsqPUA \u25A0",
            "SymElemS \u03B1",
            "SymElemW \u2714",
            "SymElemW3 \u2190",
            "SymElemWeb \u25CF",
            "\u25AA BulletItem");

    @Test
    void symbolRunsBulletAndSymElementsExtractAsUnicodeWithoutSymbolFonts() throws Exception {
        byte[] docx = resource("input.docx");
        byte[] pdf = convert(docx);
        assertEquals(EXPECTED, lines(pdf));
    }

    @Test
    void theSyntheticOutputPdfExtractsAsTheSameUnicode() throws Exception {
        assertEquals(EXPECTED, lines(resource("output.pdf")));
    }

    @Test
    void aRealSymbolFaceIsNotRemappedOnlyFallbackFacesAre() throws Exception {
        // A genuinely installed Symbol face draws its own PUA codes; remapping them
        // to Unicode look-alikes would change the glyph, so the text is left alone
        Path realDir = Files.createDirectories(dir.resolve("real-symbol"));
        Files.write(realDir.resolve("Symbol.ttf"), TestFonts.renamed("Symbol"));
        FontFace real = FontLibrary.of(List.of(realDir)).exact("Symbol", false, false);
        assertEquals("\uF061", SymbolChars.remap("\uF061", real, false, c -> true));

        // The same code in a stand-in face is a fallback face and does remap: Symbol 'a' is alpha
        Path fallbackDir = Files.createDirectories(dir.resolve("fallback-symbol"));
        Files.write(fallbackDir.resolve("LiberationSans.ttf"), TestFonts.renamed("Liberation Sans"));
        FontFace fallback = FontLibrary.of(List.of(fallbackDir)).find("Symbol", false, false);
        assertEquals("\u03B1", SymbolChars.remap("a", fallback, false, c -> true));
    }

    // Converts with only the bundled Liberation Sans, as on a host without the symbol fonts installed
    private byte[] convert(byte[] docx) throws Exception {
        FontLibrary fonts = FontLibrary.of(List.of(Files.createDirectories(dir.resolve("nofonts"))));
        Path in = Fixtures.write(dir, "symbol-remap.docx", docx);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (OfficeZip zip = OfficeZip.open(in); PdfOutput output = new PdfOutput(fonts)) {
            RenderJob job = new RenderJob(zip, OfficeToPdf.Format.DOCX, OfficeToPdf.Options.defaults(), fonts, output);
            DocxRenderer.render(in, job);
            output.save(out);
        }
        return out.toByteArray();
    }

    private static byte[] resource(String name) throws Exception {
        try (InputStream in = SymbolRemapTest.class.getResourceAsStream("/synth/symbol-remap/" + name)) {
            assertNotNull(in, name);
            return in.readAllBytes();
        }
    }

    private static List<String> lines(byte[] pdf) throws Exception {
        String text;
        try (PDDocument document = Loader.loadPDF(pdf)) {
            text = new PDFTextStripper().getText(document);
        }
        return text.lines().map(String::strip).filter(line -> !line.isEmpty()).toList();
    }
}

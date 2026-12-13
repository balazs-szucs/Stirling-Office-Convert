package stirling.software.officeconvert.topdf;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFRun;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.topdf.font.FontSet;
import stirling.software.officeconvert.topdf.testing.TestFonts;

class FontPolicyTest {

    private static final String MISSING = "ZzMissingProbe4711";

    @TempDir
    Path dir;

    @Test
    void docxRunsInAMissingFontWarnWithTheirCount() throws Exception {
        Path in = docx(dir.resolve("in.docx"), 3);
        Path pdf = dir.resolve("out.pdf");
        OfficeToPdf.Result r = OfficeToPdf.convert(in, pdf, noSystemFonts());
        List<String> named = r.warnings().stream().filter(w -> w.contains(MISSING)).toList();
        assertEquals(1, named.size(), r.warnings().toString());
        assertTrue(named.get(0).contains("is not installed; using Liberation Sans"), named.toString());
        assertTrue(named.get(0).contains("3 affected runs"), named.toString());
        assertTrue(r.warnings().stream().noneMatch(w -> w.contains("Liberation Sans is not installed")),
                r.warnings().toString());
        String text = text(pdf);
        assertTrue(text.contains("Missing run 0") && text.contains("Missing run 2") && text.contains("Present run"),
                text);
    }

    @Test
    void htmlRunsInAMissingFontStillDrawWithTheDefaultFace() throws Exception {
        // An HTML stack where no family resolves keeps the converter's pre-existing
        // resolution (the default face), rather than passing the first named family
        // through as the requested family; the text is still drawn, never left blank
        Path in = dir.resolve("in.html");
        Files.writeString(in, "<!doctype html><html><head><style>body { font-family: '" + MISSING
                + "'; }</style></head><body><p>Html missing one</p><p>Html missing two</p></body></html>",
                StandardCharsets.UTF_8);
        Path pdf = dir.resolve("out.pdf");
        OfficeToPdf.Result r = OfficeToPdf.convert(in, pdf, noSystemFonts());
        assertTrue(r.warnings().stream().noneMatch(w -> w.contains(MISSING)), r.warnings().toString());
        String text = text(pdf);
        assertTrue(text.contains("Html missing one") && text.contains("Html missing two"), text);
    }

    @Test
    void aPresentFontAndAMetricCloneStaySilent() throws Exception {
        Path fonts = Files.createDirectories(dir.resolve("fonts"));
        Files.write(fonts.resolve("Carlito.ttf"), TestFonts.renamed("Carlito"));
        Path in = dir.resolve("in.docx");
        try (XWPFDocument doc = new XWPFDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            XWPFRun present = doc.createParagraph().createRun();
            present.setFontFamily("Liberation Sans");
            present.setText("Present run");
            XWPFRun clone = doc.createParagraph().createRun();
            clone.setFontFamily("Calibri");
            clone.setText("Clone run");
            doc.write(out);
            Files.write(in, out.toByteArray());
        }
        Path pdf = dir.resolve("out.pdf");
        OfficeToPdf.Result r = OfficeToPdf.convert(in, pdf,
                OfficeToPdf.Options.defaults().fonts(FontSet.builder().directory(fonts).systemFonts(false).build()));
        assertTrue(r.warnings().stream().noneMatch(w -> w.contains("is not installed")), r.warnings().toString());
        String text = text(pdf);
        assertTrue(text.contains("Present run") && text.contains("Clone run"), text);
    }

    @Test
    void glyphsNoFontHasStillWarnAsBoxesNotAsASubstitutedFont() throws Exception {
        Path in = dir.resolve("in.docx");
        try (XWPFDocument doc = new XWPFDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            XWPFRun run = doc.createParagraph().createRun();
            run.setFontFamily("Liberation Sans");
            run.setText("ሰላም ዓለም");
            doc.write(out);
            Files.write(in, out.toByteArray());
        }
        Path pdf = dir.resolve("out.pdf");
        OfficeToPdf.Result r = OfficeToPdf.convert(in, pdf, noSystemFonts());
        assertTrue(r.warnings().stream().anyMatch(w -> w.contains("Ethiopic script")), r.warnings().toString());
        assertTrue(r.warnings().stream().noneMatch(w -> w.contains("affected runs")), r.warnings().toString());
    }

    @Test
    void synthTrioConvertsTheSameAsItsOutputPdf() throws Exception {
        Path in = dir.resolve("input.docx");
        Files.write(in, resource("input.docx"));
        Path pdf = dir.resolve("out.pdf");
        OfficeToPdf.Result r = OfficeToPdf.convert(in, pdf, noSystemFonts());
        List<String> named = r.warnings().stream().filter(w -> w.contains(MISSING)).toList();
        assertEquals(1, named.size(), r.warnings().toString());
        assertTrue(named.get(0).contains("3 affected runs"), named.toString());
        Path kept = dir.resolve("output.pdf");
        Files.write(kept, resource("output.pdf"));
        assertEquals(text(kept), text(pdf));
    }

    private static byte[] resource(String name) throws Exception {
        try (InputStream in = FontPolicyTest.class.getResourceAsStream("/synth/font-policy/" + name)) {
            assertTrue(in != null, name);
            return in.readAllBytes();
        }
    }

    private OfficeToPdf.Options noSystemFonts() throws Exception {
        Path fonts = Files.createDirectories(dir.resolve("empty-fonts"));
        return OfficeToPdf.Options.defaults().fonts(FontSet.builder().directory(fonts).systemFonts(false).build());
    }

    private static Path docx(Path file, int missingRuns) throws Exception {
        try (XWPFDocument doc = new XWPFDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            for (int i = 0; i < missingRuns; i++) {
                XWPFRun run = doc.createParagraph().createRun();
                run.setFontFamily(MISSING);
                run.setText("Missing run " + i);
            }
            XWPFRun present = doc.createParagraph().createRun();
            present.setFontFamily("Liberation Sans");
            present.setText("Present run");
            doc.write(out);
            Files.write(file, out.toByteArray());
        }
        return file;
    }

    private static String text(Path pdf) throws Exception {
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            return new PDFTextStripper().getText(doc);
        }
    }
}

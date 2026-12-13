package stirling.software.officeconvert.topdf.docx;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.topdf.OfficeToPdf;
import stirling.software.officeconvert.topdf.font.FontSet;
import stirling.software.officeconvert.topdf.pdf.PdfCanvas;

/**
 * DOCX italic on a family with only a regular face (the bundled Liberation Sans under a
 * system-font-free {@link FontSet}) is drawn with the oblique shear, as LibreOffice synthesizes
 * it (Tm c = 0.346 there; 0.2126 here) and Word synthesizes a missing italic face.
 */
class DocxObliqueTest {

    @TempDir
    Path dir;

    private static final Pattern TM = Pattern.compile(
            "-?[0-9]+(?:\\.[0-9]+)? -?[0-9]+(?:\\.[0-9]+)? (-?[0-9]+(?:\\.[0-9]+)?) -?[0-9]+(?:\\.[0-9]+)?"
                    + " -?[0-9]+(?:\\.[0-9]+)? -?[0-9]+(?:\\.[0-9]+)? Tm");

    private static final String FONT = "<w:rFonts w:ascii=\"Arial\" w:hAnsi=\"Arial\"/>";
    private static final String SZ = "<w:sz w:val=\"48\"/><w:szCs w:val=\"48\"/>";

    private record Drawn(String text, List<Float> skews) {}

    private Drawn render(String name, String body) throws IOException {
        byte[] docx = new DocxDoc().body(body).bytes();
        Path in = dir.resolve(name + ".docx");
        java.nio.file.Files.write(in, docx);
        Path out = dir.resolve(name + ".pdf");
        OfficeToPdf.convert(in, out, OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2))
                .fonts(FontSet.builder().systemFonts(false).build()));
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            List<Float> skews = new ArrayList<>();
            for (int p = 0; p < doc.getNumberOfPages(); p++) {
                var contents = doc.getPage(p).getContents();
                if (contents == null) {
                    continue;
                }
                Matcher m = TM.matcher(new String(contents.readAllBytes(), StandardCharsets.ISO_8859_1));
                while (m.find()) {
                    skews.add(Float.parseFloat(m.group(1)));
                }
            }
            return new Drawn(new PDFTextStripper().getText(doc), skews);
        }
    }

    private static String run(String rpr, String text) {
        return "<w:r><w:rPr>" + rpr + "</w:rPr><w:t xml:space=\"preserve\">" + text + "</w:t></w:r>";
    }

    private static boolean skewed(float s) {
        return Math.abs(s - PdfCanvas.ITALIC_SKEW) < 0.001;
    }

    @Test
    void italicOnARegularOnlyFamilyIsSheared() throws IOException {
        String body = "<w:p>" + run(FONT + SZ, "plain ") + run(FONT + SZ + "<w:i/><w:iCs/>", "italicword")
                + run(FONT + SZ, " plain") + "</w:p>";
        Drawn drawn = render("italic", body);
        assertTrue(drawn.text().contains("italicword"), drawn.text());
        assertTrue(drawn.skews().stream().anyMatch(DocxObliqueTest::skewed), "" + drawn.skews());
        assertTrue(drawn.skews().stream().anyMatch(s -> Math.abs(s) < 0.001),
                "the plain runs stay upright: " + drawn.skews());
    }

    @Test
    void boldItalicOnARegularOnlyFamilyIsSheared() throws IOException {
        String body = "<w:p>" + run(FONT + SZ + "<w:b/><w:i/><w:bCs/><w:iCs/>", "bolditalicword") + "</w:p>";
        Drawn drawn = render("bolditalic", body);
        assertTrue(drawn.text().contains("bolditalicword"), drawn.text());
        assertTrue(drawn.skews().stream().anyMatch(DocxObliqueTest::skewed), "" + drawn.skews());
    }

    @Test
    void italicComplexScriptToggleAloneDoesNotShearLatin() throws IOException {
        // w:iCs governs complex-script runs; Latin text takes the w:i toggle, so iCs alone
        // leaves Latin upright (matching Word/LO slot rules).
        String body = "<w:p>" + run(FONT + SZ + "<w:iCs/>", "icsonly") + "</w:p>";
        Drawn drawn = render("ics", body);
        assertTrue(drawn.text().contains("icsonly"), drawn.text());
        assertTrue(drawn.skews().stream().allMatch(s -> Math.abs(s) < 0.001), "" + drawn.skews());
    }
}

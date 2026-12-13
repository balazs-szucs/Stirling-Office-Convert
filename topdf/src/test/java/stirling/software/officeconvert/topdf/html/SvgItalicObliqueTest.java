package stirling.software.officeconvert.topdf.html;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;

import stirling.software.officeconvert.topdf.OfficeToPdf;
import stirling.software.officeconvert.topdf.font.FontSet;
import stirling.software.officeconvert.topdf.pdf.PdfCanvas;

/**
 * Italic text whose family has only a regular face installed must be drawn oblique: the glyphs are
 * sheared by {@link PdfCanvas#ITALIC_SKEW} in their text matrix, as Chrome (0.25) and LibreOffice
 * (0.346) synthesize a missing italic face. These tests run against the bundled regular-only
 * Liberation Sans, so Arial italic has no genuine italic face to fall back to.
 */
class SvgItalicObliqueTest {

    private static final Pattern TM = Pattern.compile(
            "-?[0-9]+(?:\\.[0-9]+)? -?[0-9]+(?:\\.[0-9]+)? (-?[0-9]+(?:\\.[0-9]+)?) -?[0-9]+(?:\\.[0-9]+)?"
                    + " -?[0-9]+(?:\\.[0-9]+)? -?[0-9]+(?:\\.[0-9]+)? Tm");

    private static OfficeToPdf.Options bundledOnly() {
        return OfficeToPdf.Options.defaults().fonts(FontSet.builder().systemFonts(false).build());
    }

    private record Converted(String text, List<Float> skews) {}

    private static Converted convertHtml(String body) throws Exception {
        String page = "<style>@page{size:600pt 400pt;margin:40pt}body{font-family:Arial;font-size:24pt;margin:0}"
                + "p{margin:0 0 18pt}</style>";
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        OfficeToPdf.convert(new ByteArrayInputStream((page + body).getBytes(StandardCharsets.UTF_8)),
                OfficeToPdf.Format.HTML, out, bundledOnly());
        return read(out.toByteArray());
    }

    private static Converted read(byte[] pdf) throws Exception {
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            String text = new PDFTextStripper().getText(doc);
            List<Float> skews = new ArrayList<>();
            for (int p = 0; p < doc.getNumberOfPages(); p++) {
                var contents = doc.getPage(p).getContents();
                if (contents == null) {
                    continue;
                }
                String content = new String(contents.readAllBytes(), StandardCharsets.ISO_8859_1);
                Matcher m = TM.matcher(content);
                while (m.find()) {
                    skews.add(Float.parseFloat(m.group(1)));
                }
            }
            return new Converted(text, skews);
        }
    }

    private static void assertSkewed(Converted c, String label) {
        assertTrue(c.skews().stream().anyMatch(s -> Math.abs(s - PdfCanvas.ITALIC_SKEW) < 0.001),
                label + ": expected a Tm shear of " + PdfCanvas.ITALIC_SKEW + " in " + c.skews());
    }

    private static void assertUpright(Converted c, String label) {
        assertTrue(c.skews().stream().allMatch(s -> Math.abs(s) < 0.001),
                label + ": expected no Tm shear in " + c.skews());
    }

    @Test
    void htmlEmphasisOnARegularOnlyFamilyIsSheared() throws Exception {
        Converted c = convertHtml("<p>plain <em>italicword</em> plain</p>");
        assertTrue(c.text().contains("italicword"), c.text());
        assertSkewed(c, "em");
    }

    @Test
    void inlineSvgTextWithFontStyleAttributeIsSheared() throws Exception {
        Converted c = convertHtml("<svg width='400' height='60'><text x='0' y='40' font-family='Arial'"
                + " font-size='24' font-style='italic'>svgital</text></svg>");
        assertTrue(c.text().contains("svgital"), c.text());
        assertSkewed(c, "inline svg font-style attribute");
    }

    @Test
    void inlineSvgTextWithStyleAttributeIsSheared() throws Exception {
        Converted c = convertHtml("<svg width='400' height='60'><text x='0' y='40'"
                + " style='font-family:Arial;font-size:24px;font-style:italic'>svgital</text></svg>");
        assertTrue(c.text().contains("svgital"), c.text());
        assertSkewed(c, "inline svg style attribute");
    }

    @Test
    void inlineSvgTspanItalicIsSheared() throws Exception {
        Converted c = convertHtml("<svg width='400' height='60'><text x='0' y='40' font-family='Arial'"
                + " font-size='24'><tspan font-style='italic'>svgital</tspan></text></svg>");
        assertTrue(c.text().contains("svgital"), c.text());
        assertSkewed(c, "inline svg tspan");
    }

    @Test
    void inlineSvgUprightTextIsNotSheared() throws Exception {
        Converted c = convertHtml("<svg width='400' height='60'><text x='0' y='40' font-family='Arial'"
                + " font-size='24'>svgplain</text></svg>");
        assertTrue(c.text().contains("svgplain"), c.text());
        assertUpright(c, "inline svg upright");
    }

    @Test
    void standaloneSvgItalicTextIsSheared() throws Exception {
        String svg = "<svg xmlns='http://www.w3.org/2000/svg' width='400' height='60'>"
                + "<text x='0' y='40' font-family='Arial' font-size='24' font-style='italic'>svgital</text></svg>";
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        OfficeToPdf.convert(new ByteArrayInputStream(svg.getBytes(StandardCharsets.UTF_8)),
                OfficeToPdf.Format.SVG, out, bundledOnly());
        Converted c = read(out.toByteArray());
        assertTrue(c.text().contains("svgital"), c.text());
        assertSkewed(c, "standalone svg");
    }

    @Test
    void trioInputMatchesRecordedSkewAndText() throws Exception {
        // synth/oblique/output.txt records, per line, the extracted text and whether the run was
        // sheared; this keeps the fixture honest against the converter.
        String html;
        try (var in = getClass().getResourceAsStream("/synth/oblique/input.html")) {
            assertTrue(in != null, "synth/oblique/input.html is missing");
            html = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        OfficeToPdf.convert(new ByteArrayInputStream(html.getBytes(StandardCharsets.UTF_8)),
                OfficeToPdf.Format.HTML, out, bundledOnly());
        Converted c = read(out.toByteArray());
        assertTrue(c.text().contains("italicword"), c.text());
        assertTrue(c.text().contains("svgital"), c.text());
        assertTrue(c.text().contains("svgplain"), c.text());
        assertEquals(2, c.skews().stream().filter(s -> Math.abs(s - PdfCanvas.ITALIC_SKEW) < 0.001).count(),
                "exactly the em run and the svg italic label are sheared: " + c.skews());
    }
}

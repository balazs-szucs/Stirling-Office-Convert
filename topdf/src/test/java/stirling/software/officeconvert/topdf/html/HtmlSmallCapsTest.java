package stirling.software.officeconvert.topdf.html;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipInputStream;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.topdf.OfficeToPdf;

/**
 * CSS font-variant-caps: small-caps and all-small-caps were dropped in HTML (only the font-variant
 * shorthand was read, and all-small-caps capitals stayed full size). The Word renderer synthesises
 * small capitals as capitals at 80% size (see ParaItems), for every font, smcp or not.
 */
class HtmlSmallCapsTest {

    @TempDir
    Path dir;

    private record Chr(String u, float size) {}

    private List<Chr> chars(Path pdf) throws IOException {
        List<Chr> out = new ArrayList<>();
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            PDFTextStripper s = new PDFTextStripper() {
                @Override
                protected void writeString(String text, List<TextPosition> positions) {
                    for (TextPosition p : positions) {
                        // U+00A0 spacers the layout adds are not blank to Java, but they are not text here
                        if (p.getUnicode().codePoints().anyMatch(cp -> cp > 32 && cp != 0xA0)) {
                            out.add(new Chr(p.getUnicode(), p.getFontSizeInPt()));
                        }
                    }
                }
            };
            s.setSortByPosition(true);
            s.getText(doc);
        }
        return out;
    }

    private List<Chr> convert(String name, String html) throws IOException {
        Path in = Files.writeString(dir.resolve(name + ".html"), html, StandardCharsets.UTF_8);
        Path out = dir.resolve(name + ".pdf");
        OfficeToPdf.convert(in, out, OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        return chars(out);
    }

    private static String page(String inner) {
        return "<html><body style=\"font-size:20pt;font-family:sans-serif\">" + inner + "</body></html>";
    }

    private static void assertSizes(List<Chr> chars, String text, float... sizes) {
        assertEquals(text.length(), chars.size(), "chars: " + chars);
        for (int i = 0; i < sizes.length; i++) {
            assertEquals(text.charAt(i), chars.get(i).u().charAt(0), "char " + i);
            assertEquals(sizes[i], chars.get(i).size(), 0.6f,
                    text + " char " + i + " (" + chars.get(i).u() + ")");
        }
    }

    @Test
    void fontVariantCapsSmallCapsShrinksOnlyLowercase() throws IOException {
        List<Chr> cs = convert("capsprop", page("<p style=\"font-variant-caps:small-caps\">AaBb</p>"));
        assertSizes(cs, "AABB", 20, 16, 20, 16);
    }

    @Test
    void fontVariantCapsAllSmallCapsShrinksCapitalsToo() throws IOException {
        List<Chr> cs = convert("capsall", page("<p style=\"font-variant-caps:all-small-caps\">AaBb</p>"));
        assertSizes(cs, "AABB", 16, 16, 16, 16);
    }

    @Test
    void fontVariantShorthandKeepsSmallCapsAndAllSmallCaps() throws IOException {
        assertSizes(convert("varsmall", page("<p style=\"font-variant:small-caps\">Aa</p>")), "AA", 20, 16);
        assertSizes(convert("varall", page("<p style=\"font-variant:all-small-caps\">Aa</p>")), "AA", 16, 16);
    }

    @Test
    void fontShorthandCarriesSmallCapsAndAllSmallCaps() throws IOException {
        assertSizes(convert("fontsmall", page("<p style=\"font:small-caps 20pt sans-serif\">Aa</p>")), "AA", 20, 16);
        assertSizes(convert("fontall", page("<p style=\"font:all-small-caps 20pt sans-serif\">Aa</p>")), "AA", 16, 16);
    }

    @Test
    void capsInheritAndNormalResetsThem() throws IOException {
        List<Chr> cs = convert("inherit",
                page("<div style=\"font-variant-caps:small-caps\"><p>Aa</p>"
                        + "<p style=\"font-variant-caps:normal\">Aa</p></div>"));
        assertSizes(cs, "AAAa", 20, 16, 20, 20);
    }

    @Test
    void plainTextKeepsItsCaseAndSize() throws IOException {
        assertSizes(convert("plain", page("<p>AaBb</p>")), "AaBb", 20, 20, 20, 20);
    }

    @Test
    void petiteCapsStayNormalForNow() throws IOException {
        // No petite synthesis exists (the Word model has small-caps only); locked as normal, not small
        assertSizes(convert("petite", page("<p style=\"font-variant-caps:petite-caps\">Aa</p>")), "Aa", 20, 20);
    }

    private String docxXml(String name, String html) throws IOException {
        Path in = Files.writeString(dir.resolve(name + ".html"), html, StandardCharsets.UTF_8);
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        HtmlDocument.write(in, bos);
        try (ZipInputStream z = new ZipInputStream(new java.io.ByteArrayInputStream(bos.toByteArray()))) {
            for (java.util.zip.ZipEntry e; (e = z.getNextEntry()) != null;) {
                if (e.getName().equals("word/document.xml")) {
                    return new String(z.readAllBytes(), StandardCharsets.UTF_8);
                }
            }
        }
        throw new AssertionError("no document.xml");
    }

    @Test
    void allSmallCapsFoldsTheDocxTextSoWordShrinksCapitalsToo() throws IOException {
        String xml = docxXml("midall", page("<p style=\"font-variant-caps:all-small-caps\">AaBb</p>"));
        assertTrue(xml.contains("<w:smallCaps/>"), xml);
        assertTrue(xml.contains(">aabb<"), xml);
        String smallXml = docxXml("midsmall", page("<p style=\"font-variant-caps:small-caps\">AaBb</p>"));
        assertTrue(smallXml.contains("<w:smallCaps/>"), smallXml);
        assertTrue(smallXml.contains(">AaBb<"), smallXml);
    }

    // A standalone SVG file takes the vector text path (SvgText), whose per-character runs can
    // carry two sizes; inline SVG in HTML goes through the raster/label path, where a label is
    // one run at one size, so mixed small capitals cannot be represented there yet.
    private List<Chr> convertSvg(String name, String style) throws IOException {
        String svg = "<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"300\" height=\"120\">"
                + "<text x=\"0\" y=\"30\" font-size=\"20\">Aa</text>"
                + "<text x=\"0\" y=\"80\" font-size=\"20\" style=\"" + style + "\">Aa</text></svg>";
        Path in = Files.writeString(dir.resolve(name + ".svg"), svg, StandardCharsets.UTF_8);
        Path out = dir.resolve(name + ".pdf");
        OfficeToPdf.convert(in, out, OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        return chars(out);
    }

    @Test
    void svgTextSmallCapsShrinkLowercaseAtEightTenths() throws IOException {
        List<Chr> cs = convertSvg("svgcaps", "font-variant-caps:small-caps");
        assertEquals(4, cs.size(), "chars: " + cs);
        float plain = cs.get(0).size();
        assertEquals(plain, cs.get(1).size(), 0.6f, "svg plain Aa at one size");
        assertEquals(plain, cs.get(2).size(), 0.6f, "a capital keeps its size under small-caps");
        assertEquals(plain * 0.8f, cs.get(3).size(), 0.8f,
                "the lower case letter is set as a capital at 80%");
        assertEquals("A", cs.get(3).u(), "the lower case letter is drawn as a capital");
    }

    @Test
    void svgTextAllSmallCapsShrinkCapitalsToo() throws IOException {
        List<Chr> cs = convertSvg("svgall", "font-variant-caps:all-small-caps");
        assertEquals(4, cs.size(), "chars: " + cs);
        float plain = cs.get(0).size();
        assertEquals(plain * 0.8f, cs.get(2).size(), 0.8f, "the capital shrinks under all-small-caps");
        assertEquals(plain * 0.8f, cs.get(3).size(), 0.8f, "the lower case letter shrinks too");
        assertEquals("A", cs.get(3).u(), "the lower case letter is drawn as a capital");
    }

    @Test
    void svgTextFontVariantShorthandResetsCaps() throws IOException {
        List<Chr> cs = convertSvg("svgvar", "font-variant:all-small-caps");
        assertEquals(4, cs.size(), "chars: " + cs);
        float plain = cs.get(0).size();
        assertEquals(plain * 0.8f, cs.get(2).size(), 0.8f, "the font-variant shorthand carries all-small-caps");
        assertEquals(plain * 0.8f, cs.get(3).size(), 0.8f, "the lower case letter shrinks too");
    }

    @Test
    void theSynthFixtureKeepsEveryVariantSize() throws IOException {
        byte[] input;
        try (InputStream in = getClass().getResourceAsStream("/synth/small-caps/input.html")) {
            assertTrue(in != null, "synth fixture present");
            input = in.readAllBytes();
        }
        Path in = Files.write(dir.resolve("synth.html"), input);
        Path out = dir.resolve("synth.pdf");
        OfficeToPdf.convert(in, out, OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        List<Chr> cs = chars(out);
        // plain Aa | small AaBb | all AABB, in reading order
        assertEquals(10, cs.size(), "chars: " + cs);
        assertSizes(cs.subList(0, 2), "Aa", 20, 20);
        assertSizes(cs.subList(2, 6), "AABB", 20, 16, 20, 16);
        assertSizes(cs.subList(6, 10), "AABB", 16, 16, 16, 16);
    }
}

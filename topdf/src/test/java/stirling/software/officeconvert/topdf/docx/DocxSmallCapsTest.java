package stirling.software.officeconvert.topdf.docx;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.topdf.font.FontLibrary;

/**
 * w:smallCaps synthesis (audit: worked): lower case letters are set as capitals at 80% of
 * the run size, capitals and digits at full size, for every font, there is no smcp shaping
 * path, so a font that carries real small capitals still gets the scaled capitals.
 */
class DocxSmallCapsTest {

    private static final String FONT = "Liberation Sans";

    private static final String STYLES = "<w:docDefaults><w:rPrDefault><w:rPr><w:rFonts w:ascii=\"" + FONT
            + "\" w:hAnsi=\"" + FONT + "\"/><w:sz w:val=\"40\"/></w:rPr></w:rPrDefault><w:pPrDefault><w:pPr>"
            + "<w:spacing w:after=\"0\" w:line=\"240\" w:lineRule=\"auto\"/></w:pPr></w:pPrDefault></w:docDefaults>";

    @TempDir
    Path dir;

    private record Chr(String u, float size) {}

    private List<Chr> chars(DocxDoc.Rendered r) throws IOException {
        List<Chr> out = new ArrayList<>();
        try (PDDocument doc = r.open()) {
            PDFTextStripper s = new PDFTextStripper() {
                @Override
                protected void writeString(String text, List<TextPosition> positions) {
                    for (TextPosition p : positions) {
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

    private List<Chr> run(String name, String runPr, String text) throws IOException {
        String body = "<w:p><w:r>" + runPr + "<w:t xml:space=\"preserve\">" + text + "</w:t></w:r></w:p>";
        return chars(DocxDoc.render(dir, name, new DocxDoc().styles(STYLES).body(body).bytes()));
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
    void smallCapsScaleLowercaseCapitalsOnly() throws IOException {
        // w:sz 40 half-points = 20 pt; Word small capitals are 80%, rounded to the half point
        assertSizes(run("small", "<w:rPr><w:smallCaps/></w:rPr>", "AaBb1"), "AABB1", 20, 16, 20, 16, 20);
    }

    @Test
    void capsWinsOverSmallCapsAtFullSize() throws IOException {
        assertSizes(run("both", "<w:rPr><w:caps/><w:smallCaps/></w:rPr>", "Aa"), "AA", 20, 20);
    }

    @Test
    void plainLowercaseKeepsItsCase() throws IOException {
        assertSizes(run("plain", "", "Aa"), "Aa", 20, 20);
    }

    @Test
    void smallCapsOffByValueStaysPlain() throws IOException {
        assertSizes(run("off", "<w:rPr><w:smallCaps w:val=\"0\"/></w:rPr>", "Aa"), "Aa", 20, 20);
    }

    @Test
    void aFontWithSmcpStillGetsScaledCapitals() throws IOException {
        // STIX Two Text carries smcp and c2sc; there is no GSUB-feature shaping path, so the
        // synthesised scaled capitals are what every font gets (local probe, skipped elsewhere)
        assumeTrue(Files.isRegularFile(Path.of("/System/Library/Fonts/Supplemental/STIXTwoText.ttf")),
                "STIX Two Text not installed here");
        assumeTrue(FontLibrary.system().exact("STIX Two Text", false, false) != null, "STIX Two Text not found");
        String styles = STYLES.replace(FONT, "STIX Two Text");
        String body = "<w:p><w:r><w:rPr><w:smallCaps/></w:rPr><w:t>Aa</w:t></w:r></w:p>";
        List<Chr> cs = chars(DocxDoc.render(dir, "smcp",
                new DocxDoc().styles(styles).body(body).bytes()));
        assertSizes(cs, "AA", 20, 16);
    }
}

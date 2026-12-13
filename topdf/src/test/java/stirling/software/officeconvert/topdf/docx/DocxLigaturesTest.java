package stirling.software.officeconvert.topdf.docx;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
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

import stirling.software.officeconvert.topdf.font.Ligatures;

/** Latin ligatures from {@code w14:ligatures}: when a run asks for them and the font has the
 *  glyphs, fi/fl are drawn and embedded as one glyph (one extracted position whose text is
 *  "fi"), and the run's other settings keep f and i as separate glyphs. */
class DocxLigaturesTest {

    @TempDir
    Path dir;

    private static String family;

    private static final String W14 = "xmlns:w14=\"http://schemas.microsoft.com/office/word/2010/wordml\"";

    private static String ligatureRun(String family, String setting, String text) {
        String lig = setting == null ? ""
                : "<w14:ligatures " + W14 + " w14:val=\"" + setting + "\"/>";
        return "<w:p><w:r><w:rPr><w:rFonts w:ascii=\"" + family + "\" w:hAnsi=\"" + family + "\"/>"
                + "<w:sz w:val=\"28\"/>" + lig + "</w:rPr><w:t xml:space=\"preserve\">" + text
                + "</w:t></w:r></w:p>";
    }

    private DocxDoc.Rendered convert(String name, byte[] docx) throws IOException {
        return DocxDoc.render(dir, name, docx);
    }

    // The unicode of every glyph position, in reading order: a ligature is one position, "fi"
    private static List<String> glyphs(Path pdf) throws IOException {
        List<String> out = new ArrayList<>();
        try (PDDocument doc = Loader.loadPDF(Files.readAllBytes(pdf))) {
            PDFTextStripper stripper = new PDFTextStripper() {
                @Override
                protected void writeString(String text, List<TextPosition> positions) {
                    for (TextPosition p : positions) {
                        out.add(p.getUnicode());
                    }
                }
            };
            stripper.setSortByPosition(true);
            stripper.getText(doc);
        }
        return out;
    }

    // Some installed font that actually carries fi/fl glyphs; the candidates cover macOS and Linux
    private String ligatureFamily() throws IOException {
        if (family != null) {
            return family;
        }
        String[] candidates = {"Times New Roman", "Georgia", "Liberation Serif", "Tinos", "Noto Serif",
            "STIX Two Text", "Arial", "Caladea", "Carlito", "Liberation Sans"};
        for (String candidate : candidates) {
            byte[] docx = new DocxDoc().body(ligatureRun(candidate, "standard", "office")).bytes();
            List<String> glyphs = glyphs(convert("probe-" + candidate.replace(' ', '_'), docx).pdf());
            if (glyphs.contains("fi") || glyphs.contains("fl")) {
                family = candidate;
                return family;
            }
        }
        return null;
    }

    private String family() throws IOException {
        String found = ligatureFamily();
        assertNotNull(found, "no installed font ligates fi/fl, so the ligature setting cannot be exercised");
        return found;
    }

    @Test
    void standardLigaturesBecomeSingleGlyphs() throws IOException {
        String text = "office flavor waffle";
        byte[] docx = new DocxDoc().body(ligatureRun(family(), "standard", text)).bytes();
        DocxDoc.Rendered rendered = convert("standard", docx);
        List<String> glyphs = glyphs(rendered.pdf());
        assertTrue(glyphs.contains("fi"), glyphs.toString());
        assertTrue(glyphs.contains("fl"), glyphs.toString());
        assertTrue(rendered.text().contains("office"), rendered.text());
        assertTrue(rendered.text().contains("flavor"), rendered.text());
    }

    @Test
    void withoutSettingFiStaysTwoGlyphs() throws IOException {
        byte[] docx = new DocxDoc().body(ligatureRun(family(), null, "office")).bytes();
        DocxDoc.Rendered rendered = convert("unset", docx);
        List<String> glyphs = glyphs(rendered.pdf());
        assertFalse(glyphs.contains("fi"), glyphs.toString());
        assertTrue(glyphs.contains("f") && glyphs.contains("i"), glyphs.toString());
        assertTrue(rendered.text().contains("office"), rendered.text());
    }

    @Test
    void noneSettingKeepsSeparateGlyphs() throws IOException {
        byte[] docx = new DocxDoc().body(ligatureRun(family(), "none", "office")).bytes();
        List<String> glyphs = glyphs(convert("none", docx).pdf());
        assertFalse(glyphs.contains("fi"), glyphs.toString());
    }

    @Test
    void discretionaryOnlyDoesNotApplyStandardLigatures() throws IOException {
        byte[] docx = new DocxDoc().body(ligatureRun(family(), "discretional", "office")).bytes();
        List<String> glyphs = glyphs(convert("discretional", docx).pdf());
        assertFalse(glyphs.contains("fi"), glyphs.toString());
    }

    @Test
    void standardContextualAppliesStandardLigatures() throws IOException {
        byte[] docx = new DocxDoc().body(ligatureRun(family(), "standardContextual", "office")).bytes();
        List<String> glyphs = glyphs(convert("standardcontextual", docx).pdf());
        assertTrue(glyphs.contains("fi"), glyphs.toString());
    }

    @Test
    void docDefaultsSettingApplies() throws IOException {
        String styles = "<w:docDefaults><w:rPrDefault><w:rPr><w14:ligatures " + W14
                + " w14:val=\"standard\"/></w:rPr></w:rPrDefault></w:docDefaults>";
        byte[] docx = new DocxDoc().styles(styles)
                .body(ligatureRun(family(), null, "office")).bytes();
        List<String> glyphs = glyphs(convert("defaults", docx).pdf());
        assertTrue(glyphs.contains("fi"), glyphs.toString());
    }

    @Test
    void settingValuesParse() {
        assertEquals(0, Ligatures.parse("none"));
        assertEquals(Ligatures.STANDARD, Ligatures.parse("standard"));
        assertEquals(Ligatures.STANDARD | Ligatures.CONTEXTUAL, Ligatures.parse("standardContextual"));
        assertEquals(Ligatures.DISCRETIONARY, Ligatures.parse("discretional"));
        assertEquals(Ligatures.DISCRETIONARY, Ligatures.parse("discretionary"));
        assertEquals(Ligatures.HISTORICAL, Ligatures.parse("historical"));
        assertEquals(15, Ligatures.parse("all"));
        assertEquals(-1, Ligatures.parse("bogus"));
        assertEquals(-1, Ligatures.parse(null));
    }

    @Test
    void synthTrio() throws IOException {
        Path input = resource("/synth/ligatures/input.docx");
        Path output = resource("/synth/ligatures/output.pdf");
        assertTrue(glyphs(output).contains("fi"), "trio output.pdf should draw the fi ligature");
        List<String> glyphs = glyphs(convert("trio", Files.readAllBytes(input)).pdf());
        assertTrue(glyphs.contains("fi"), glyphs.toString());
        assertTrue(glyphs.contains("fl"), glyphs.toString());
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

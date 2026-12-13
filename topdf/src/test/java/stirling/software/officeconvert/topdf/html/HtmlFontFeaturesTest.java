package stirling.software.officeconvert.topdf.html;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.model.FontFeatures;
import stirling.software.officeconvert.topdf.OfficeToPdf;

/**
 * CSS {@code font-feature-settings} (and {@code font-kerning}) in HTML layout: the declaration is
 * parsed, carried through the Word package HTML is laid out as, and honoured when the runs are
 * measured and drawn, ligatures merge, kerning switches, small capitals shrink, and figure
 * variants substitute their glyphs.
 */
class HtmlFontFeaturesTest {

    @TempDir
    Path dir;

    private static String ligatureFamily;

    private static String kernFamily;

    private static String figureFamily;

    private static String figureTag;

    private record Pos(String unicode, float x, float width) {}

    private Path convert(String name, String html) throws IOException {
        Path in = Files.writeString(dir.resolve(name + ".html"), html, StandardCharsets.UTF_8);
        Path out = dir.resolve(name + ".pdf");
        OfficeToPdf.convert(in, out, OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        return out;
    }

    private static List<Pos> positions(Path pdf) throws IOException {
        List<Pos> out = new ArrayList<>();
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            PDFTextStripper stripper = new PDFTextStripper() {
                @Override
                protected void writeString(String text, List<TextPosition> positions) {
                    for (TextPosition p : positions) {
                        if (!p.getUnicode().isBlank()) {
                            out.add(new Pos(p.getUnicode(), p.getX(), p.getWidth()));
                        }
                    }
                }
            };
            stripper.setSortByPosition(true);
            stripper.getText(doc);
        }
        return out;
    }

    private static List<String> glyphs(List<Pos> positions) {
        List<String> out = new ArrayList<>();
        for (Pos p : positions) {
            out.add(p.unicode());
        }
        return out;
    }

    private static float span(List<Pos> positions) {
        if (positions.isEmpty()) {
            return 0;
        }
        Pos last = positions.get(positions.size() - 1);
        return last.x() + last.width() - positions.get(0).x();
    }

    private String page(String family, String style, String text) {
        return "<p style=\"font-family:'" + family + "';font-size:28px" + style + "\">" + text + "</p>";
    }

    private static final String[] CANDIDATES = {"Times New Roman", "Georgia", "Liberation Serif", "Tinos",
        "Noto Serif", "STIX Two Text", "Arial", "Caladea", "Carlito", "Liberation Sans", "Avenir Next",
        "DejaVu Serif"};

    // The first installed family that ligates fi/fl when asked, as in the DOCX ligature tests
    private String ligatureFamily() throws IOException {
        if (ligatureFamily != null) {
            return ligatureFamily;
        }
        for (String candidate : CANDIDATES) {
            List<Pos> found = positions(convert("probe-liga-" + candidate.replace(' ', '_'),
                    page(candidate, ";font-feature-settings:'liga' 1", "office")));
            if (glyphs(found).contains("fi")) {
                ligatureFamily = candidate;
                return candidate;
            }
        }
        return null;
    }

    private String family() throws IOException {
        String found = ligatureFamily();
        assertNotNull(found, "no installed font ligates fi when font-feature-settings asks");
        return found;
    }

    // The first installed family whose kern pairs measurably tighten when kerning is on
    private String kernFamily() throws IOException {
        if (kernFamily != null) {
            return kernFamily;
        }
        String text = "AVAVAVAV ToTo WaWa YeYe";
        for (String candidate : CANDIDATES) {
            float off = span(positions(convert("probe-kern0-" + candidate.replace(' ', '_'),
                    page(candidate, ";font-feature-settings:'kern' 0", text))));
            float on = span(positions(convert("probe-kern1-" + candidate.replace(' ', '_'),
                    page(candidate, ";font-feature-settings:'kern' 1", text))));
            if (off > on + 0.5f) {
                kernFamily = candidate;
                return candidate;
            }
        }
        return null;
    }

    // The first installed family whose figure variant (oldstyle or proportional) spans differently
    private String figureFamily() throws IOException {
        if (figureFamily != null) {
            return figureFamily;
        }
        String text = "0123456789";
        for (String candidate : CANDIDATES) {
            float plain = span(positions(convert("probe-fig-" + candidate.replace(' ', '_'),
                    page(candidate, "", text))));
            for (String tag : new String[] {"onum", "pnum"}) {
                float variant = span(positions(convert("probe-" + tag + "-" + candidate.replace(' ', '_'),
                        page(candidate, ";font-feature-settings:'" + tag + "' 1", text))));
                if (Math.abs(plain - variant) > 0.5f) {
                    figureFamily = candidate;
                    figureTag = tag;
                    return candidate;
                }
            }
        }
        return null;
    }

    @Test
    void featureSettingsParseCssValues() {
        FontFeatures f = FontFeatures.parse("'liga' 1, \"kern\" 0, 'ss01', \"onum\" on, 'pnum' off");
        assertEquals(1, f.value("liga"));
        assertEquals(0, f.value("kern"));
        assertEquals(1, f.value("ss01"));
        assertEquals(1, f.value("onum"));
        assertEquals(0, f.value("pnum"));
        assertEquals(FontFeatures.LIGA, f.ligatureMask());
        assertEquals("liga=1 kern=0 ss01=1 onum=1 pnum=0", f.stored());
        assertEquals(f, FontFeatures.fromStored(f.stored()));
        assertTrue(FontFeatures.parse("normal").isEmpty());
        assertTrue(FontFeatures.parse(null).isEmpty());
        assertTrue(FontFeatures.parse("'bogus tag!' 1").isEmpty());
        assertEquals(0, FontFeatures.parse("'liga' 0").ligatureMask());
        assertEquals(FontFeatures.LIGA | FontFeatures.CLIG,
                FontFeatures.parse("'liga' 1, 'clig' 1, 'dlig' 0").ligatureMask());
        assertEquals(List.of("onum"), FontFeatures.parse("'onum' 1, 'kern' 1, 'liga' 1").substitutionTags());
    }

    @Test
    void ligaOnDrawsSingleLigatureGlyphs() throws IOException {
        String family = family();
        List<Pos> found = positions(convert("liga1", page(family, ";font-feature-settings:'liga' 1",
                "office flavor waffle")));
        List<String> glyphs = glyphs(found);
        assertTrue(glyphs.contains("fi"), glyphs.toString());
        assertTrue(glyphs.contains("fl"), glyphs.toString());
        String text = String.join("", glyphs);
        assertTrue(text.contains("office") && text.contains("flavor"), text);
    }

    @Test
    void ligaOffAndDefaultKeepSeparateGlyphs() throws IOException {
        String family = family();
        List<String> off = glyphs(positions(convert("liga0",
                page(family, ";font-feature-settings:'liga' 0", "office"))));
        assertFalse(off.contains("fi"), off.toString());
        assertTrue(off.contains("f") && off.contains("i"), off.toString());
        List<String> plain = glyphs(positions(convert("ligadefault", page(family, "", "office"))));
        assertFalse(plain.contains("fi"), plain.toString());
    }

    @Test
    void kernToggleWidensKernPairs() throws IOException {
        String family = kernFamily();
        assertNotNull(family, "no installed font kerns the probe pairs");
        String text = "AVAVAVAV ToTo WaWa YeYe";
        float on = span(positions(convert("kern1", page(family, ";font-feature-settings:'kern' 1", text))));
        float off = span(positions(convert("kern0", page(family, ";font-feature-settings:'kern' 0", text))));
        assertTrue(off > on + 0.5f, "kern off spans " + off + ", kern on " + on);
        float kerningNone = span(positions(convert("fontkerningnone", page(family, ";font-kerning:none", text))));
        assertTrue(kerningNone > on + 0.5f, "font-kerning:none spans " + kerningNone + ", kern on " + on);
        String extracted = String.join("", glyphs(positions(convert("kerntext",
                page(family, ";font-feature-settings:'kern' 0", text)))));
        assertTrue(extracted.contains("AVAV"), extracted);
    }

    @Test
    void smcpDrawsSmallCapitalsAtTheSmallerSize() throws IOException {
        String family = family();
        List<Pos> small = positions(convert("smcp", page(family, ";font-feature-settings:'smcp' 1", "Smallcaps")));
        List<String> glyphs = glyphs(small);
        assertTrue(glyphs.stream().allMatch(g -> g.equals(g.toUpperCase(java.util.Locale.ROOT))), glyphs.toString());
        assertEquals("SMALLCAPS", String.join("", glyphs));
        float upper = span(positions(convert("smcpplain", page(family, "", "SMALLCAPS"))));
        assertTrue(span(small) < upper - 0.5f,
                "smcp spans " + span(small) + ", full-size capitals " + upper);
        List<String> off = glyphs(positions(convert("smcp0",
                page(family, ";font-feature-settings:'smcp' 0", "Smallcaps"))));
        assertEquals("Smallcaps", String.join("", off));
    }

    @Test
    void figureVariantsSubstituteGlyphs() throws IOException {
        String family = figureFamily();
        assertNotNull(family, "no installed font substitutes onum/pnum figures");
        String text = "0123456789";
        String setting = ";font-feature-settings:'" + figureTag + "'";
        float off = span(positions(convert("fig0", page(family, setting + " 0", text))));
        float on = span(positions(convert("fig1", page(family, setting + " 1", text))));
        assertTrue(Math.abs(off - on) > 0.5f,
                figureTag + " 0 spans " + off + ", " + figureTag + " 1 " + on + " in " + family);
        String extracted = String.join("", glyphs(positions(convert("figtext",
                page(family, setting + " 1", text)))));
        assertEquals(text, extracted);
    }

    @Test
    void featuresInheritAndYieldToANestedOverride() throws IOException {
        String family = family();
        String html = "<p style=\"font-family:'" + family + "';font-size:28px;font-feature-settings:'liga' 1\">office "
                + "<span style=\"font-feature-settings:'liga' 0\">office</span></p>";
        List<String> glyphs = glyphs(positions(convert("inherit", html)));
        assertEquals(1, glyphs.stream().filter("fi"::equals).count(), glyphs.toString());
        assertTrue(glyphs.contains("f") && glyphs.contains("i"), glyphs.toString());
    }

    @Test
    void synthTrio() throws IOException {
        Path input = resource("/synth/font-features/input.html");
        List<Pos> trio = positions(resource("/synth/font-features/output.pdf"));
        assertTrue(glyphs(trio).contains("fi"), "trio output.pdf should draw the fi ligature");
        List<String> glyphs = glyphs(positions(convert("trio", Files.readString(input, StandardCharsets.UTF_8))));
        assertTrue(glyphs.contains("fi"), glyphs.toString());
        assertTrue(glyphs.contains("fl"), glyphs.toString());
        assertTrue(String.join("", glyphs).contains("SMALLCAPS"), glyphs.toString());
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

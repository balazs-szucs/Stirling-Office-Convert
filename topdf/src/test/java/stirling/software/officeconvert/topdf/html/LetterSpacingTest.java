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
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.topdf.OfficeToPdf;

/**
 * CSS letter-spacing / word-spacing / text-align-last against the Chrome matrix
 * (see synth/letter-spacing/README.txt). One fixture page; glyph steps are measured
 * between W glyphs, so the assertions do not depend on the substituted font's advances.
 * 1px = 0.75pt in SOC layout; the 20px cases use a 15pt font.
 */
class LetterSpacingTest {

    @TempDir
    Path dir;

    record P(char c, float x, float right, float y, int page) {}

    private record Page(List<P> glyphs, String text) {}

    private static final Pattern MARKER = Pattern.compile("^([A-E][0-9]{2})");

    private Page lay() throws IOException {
        String html;
        try (InputStream in = getClass().getResourceAsStream("/synth/letter-spacing/input.html")) {
            if (in == null) {
                throw new AssertionError("fixture input.html missing");
            }
            html = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        Path inPath = Files.writeString(dir.resolve("letter-spacing.html"), html, StandardCharsets.UTF_8);
        Path out = dir.resolve("letter-spacing.pdf");
        OfficeToPdf.convert(inPath, out, OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        List<P> all = new ArrayList<>();
        String text;
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            PDFTextStripper stripper = new PDFTextStripper() {
                @Override
                protected void writeString(String s, List<TextPosition> ps) throws IOException {
                    for (TextPosition p : ps) {
                        String u = p.getUnicode();
                        if (!u.isBlank()) {
                            all.add(new P(u.charAt(0), p.getXDirAdj(), p.getXDirAdj() + p.getWidthDirAdj(),
                                    p.getYDirAdj(), getCurrentPageNo()));
                        }
                    }
                    super.writeString(s, ps);
                }
            };
            text = stripper.getText(doc);
        }
        return new Page(all, text);
    }

    /** Lines in reading order; glyphs sorted by x inside a line. */
    private static List<List<P>> lines(List<P> glyphs) {
        Map<Integer, List<P>> by = new java.util.TreeMap<>();
        for (P p : glyphs) {
            by.computeIfAbsent(p.page() * 100_000 + Math.round(p.y()), k -> new ArrayList<>()).add(p);
        }
        List<List<P>> out = new ArrayList<>();
        for (List<P> line : by.values()) {
            line.sort((a, b) -> Float.compare(a.x(), b.x()));
            out.add(line);
        }
        return out;
    }

    private static String textOf(List<P> line) {
        StringBuilder sb = new StringBuilder();
        for (P p : line) {
            sb.append(p.c());
        }
        return sb.toString();
    }

    private record Cases(Map<String, List<List<P>>> byMarker) {}

    private static Cases cases(List<List<P>> lines) {
        Map<String, List<List<P>>> map = new HashMap<>();
        String current = null;
        for (List<P> line : lines) {
            Matcher m = MARKER.matcher(textOf(line));
            if (m.find()) {
                current = m.group(1);
                map.computeIfAbsent(current, k -> new ArrayList<>()).add(line);
            } else if (current != null && !"E01".equals(current)) {
                map.get(current).add(line);
            }
        }
        return new Cases(map);
    }

    private static List<P> ws(List<P> line) {
        List<P> out = new ArrayList<>();
        for (P p : line) {
            if (p.c() == 'W') {
                out.add(p);
            }
        }
        return out;
    }

    /** Mean x-step between consecutive W glyphs of a single-line case. */
    private static float step(Cases cases, String marker) {
        List<P> w = ws(cases.byMarker().get(marker).get(0));
        return (w.getLast().x() - w.getFirst().x()) / (w.size() - 1);
    }

    private static float gap(List<P> w, int index) {
        return w.get(index + 1).x() - w.get(index).x();
    }

    private static float firstX(Cases cases, String marker) {
        return cases.byMarker().get(marker).get(0).get(0).x();
    }

    private static float right(List<P> line) {
        float r = 0;
        for (P p : line) {
            r = Math.max(r, p.right());
        }
        return r;
    }

    private static float left(List<P> line) {
        return line.get(0).x();
    }

    @Test
    void letterSpacingValuesMatchChrome() throws IOException {
        Cases cases = cases(lines(lay().glyphs()));
        float at20 = step(cases, "A01");
        float at10 = step(cases, "A23");
        float at40 = step(cases, "A21");
        // Reference cases are the plain spec values; deltas are per-character letter-spacing in pt.
        assertEquals(at20 + 1.5f, step(cases, "A02"), 0.6, "2px");
        assertEquals(at20 + 1.5f, step(cases, "A03"), 0.6, "0.1em of own 20px");
        assertEquals(at20 + 1.5f, step(cases, "A04"), 0.6, "10% of own 20px");
        assertEquals(at20 + 7.5f, step(cases, "A05"), 0.6, "50% of own 20px");
        assertEquals(at20 - 1.5f, step(cases, "A06"), 0.6, "-10%");
        assertEquals(at20 - 0.75f, step(cases, "A07"), 0.6, "-1px");
        assertEquals(at20 + 2.25f, step(cases, "A08"), 0.6, "calc(1px + 10%) = 3px");
        assertEquals(at20 + 30f, step(cases, "A09"), 0.6, "40px is not clamped to 20pt");
        assertEquals(at20 + 1.5f, step(cases, "A10"), 0.6, "min(3px, 10%) = 2px here");
        assertEquals(at20 + 2f, step(cases, "A11"), 0.6, "2pt");
        assertEquals(at20 + 3.75f, step(cases, "A12"), 0.6, "calc(25%) = 5px");
        // Parent is 40px with letter-spacing:4px (=3pt); the declarations below are invalid or
        // CSS-wide keywords, so the used value is the inherited 4px.
        assertEquals(at20 + 3f, step(cases, "A13"), 0.6, "unitless 2 dropped, inherits");
        assertEquals(at20 + 3f, step(cases, "A14"), 0.6, "banana dropped, inherits");
        assertEquals(at20 + 3f, step(cases, "A15"), 0.6, "inherit");
        assertEquals(at20 + 3f, step(cases, "A16"), 0.6, "unset inherits");
        assertEquals(at20, step(cases, "A17"), 0.6, "normal resets");
        assertEquals(at20, step(cases, "A18"), 0.6, "initial resets");
        // A percentage is inherited as a percentage: 10% of the child's own 10px font, not the
        // parent's 40px (Chrome inh_pct_parent: 1px per character).
        assertEquals(at10 + 0.75f, step(cases, "A19"), 0.6, "inherited 10% re-resolves");
        assertEquals(at40 + 3f, step(cases, "A20"), 0.6, "10% of own 40px in same style");
        assertEquals(at10 + 1.5f, step(cases, "A22"), 0.6, "0.2em of own 10px");
        assertEquals(at20 + 3f, step(cases, "A24"), 0.6, "20% of own 20px");
    }

    @Test
    void wordSpacingAndInlineSpanMatchChrome() throws IOException {
        Cases cases = cases(lines(lay().glyphs()));
        float refGap = gap(ws(cases.byMarker().get("B01").get(0)), 1);
        assertEquals(refGap + 2.25f, gap(ws(cases.byMarker().get("B02").get(0)), 1), 0.6, "word-spacing:3px");
        assertEquals(refGap + 7.5f, gap(ws(cases.byMarker().get("B03").get(0)), 1), 0.6, "word-spacing:50%");
        assertEquals(refGap - 0.75f, gap(ws(cases.byMarker().get("B04").get(0)), 1), 0.6, "word-spacing:-1px");
        float lsOnly = gap(ws(cases.byMarker().get("B06").get(0)), 0);
        assertEquals(lsOnly + 2.25f, gap(ws(cases.byMarker().get("B05").get(0)), 0), 0.6,
                "letter-spacing:2px plus word-spacing:3px on the space");
        assertEquals(refGap + 3.75f, gap(ws(cases.byMarker().get("B07").get(0)), 0), 0.6,
                "word-spacing:5px applies to NBSP");
        assertEquals(refGap + 3f, gap(ws(cases.byMarker().get("B08").get(0)), 1), 0.6,
                "invalid word-spacing inherits parent 4px");
        // Trailing letter-spacing counts in centered/right lines (Chrome center_ls/right_ls).
        assertEquals(-15f, firstX(cases, "C02") - firstX(cases, "C01"), 1.0, "center shifts by half of 4x10px");
        assertEquals(-30f, firstX(cases, "C04") - firstX(cases, "C03"), 1.0, "right shifts by 4x10px");
        // Inline span: the 10px spacing applies after each span character, including its last.
        List<P> w = ws(cases.byMarker().get("E01").get(0));
        assertEquals(7.5f, gap(w, 2) - gap(w, 0), 0.6, "span letter-spacing enters");
        assertEquals(-7.5f, gap(w, 4) - gap(w, 2), 0.6, "span letter-spacing leaves");
    }

    @Test
    void justificationAndTextAlignLastMatchChrome() throws IOException {
        Cases cases = cases(lines(lay().glyphs()));
        List<List<P>> d01 = cases.byMarker().get("D01");
        float leftEdge = left(d01.get(0));
        float rightEdge = leftEdge + 150f;
        assertTrue(d01.size() >= 2, "D01 wraps: " + d01.size());
        for (int i = 0; i < d01.size() - 1; i++) {
            assertEquals(rightEdge, right(d01.get(i)), 1.5, "justified line " + i + " flush right");
        }
        List<P> d01Last = d01.getLast();
        assertEquals(leftEdge, left(d01Last), 1.5, "auto last line at start");
        assertTrue(right(d01Last) < rightEdge - 5, "auto last line not justified");
        // D02 has letter-spacing 1px on every glyph (trailing 0.75pt not in the glyph width)
        // plus word-spacing, but justified lines still end flush right.
        List<List<P>> d02 = cases.byMarker().get("D02");
        for (int i = 0; i < d02.size() - 1; i++) {
            assertEquals(rightEdge - 0.75f, right(d02.get(i)), 1.5, "D02 justified line " + i);
        }
        assertEquals(leftEdge, left(d02.getLast()), 1.5, "D02 auto last line at start");
        // text-align-last overrides only the last line; the rest stays justified.
        assertCentered(cases.byMarker().get("D03").getLast(), leftEdge, rightEdge, "D03 last centered");
        assertEquals(rightEdge, right(cases.byMarker().get("D04").getLast()), 1.5, "D04 last right");
        assertEquals(rightEdge, right(cases.byMarker().get("D05").getLast()), 1.5, "D05 last justified");
        // A line before <br> is a last line for text-align-last purposes.
        List<List<P>> d06 = cases.byMarker().get("D06");
        assertEquals(2, d06.size(), "D06 lines");
        assertEquals(leftEdge, left(d06.get(0)), 1.5, "D06 <br> line at start");
        assertTrue(right(d06.get(0)) < rightEdge - 5, "D06 <br> line not justified");
        List<List<P>> d07 = cases.byMarker().get("D07");
        assertEquals(2, d07.size(), "D07 lines");
        assertCentered(d07.get(0), leftEdge, rightEdge, "D07 <br> line centered");
        assertCentered(d07.get(1), leftEdge, rightEdge, "D07 last line centered");
        // text-align-last also overrides non-justify alignment on the last line.
        List<List<P>> d08 = cases.byMarker().get("D08");
        assertEquals(leftEdge, left(d08.get(0)), 1.5, "D08 first line left");
        assertCentered(d08.getLast(), leftEdge, rightEdge, "D08 last centered");
    }

    private static void assertCentered(List<P> line, float leftEdge, float rightEdge, String what) {
        float leftGap = left(line) - leftEdge;
        float rightGap = rightEdge - right(line);
        assertEquals(leftGap, rightGap, 2.0, what + ": leftGap=" + leftGap + " rightGap=" + rightGap);
    }

    @Test
    void svgLetterSpacingMatchesChrome() throws IOException {
        // A standalone SVG is drawn as vector text (an inline <svg> in HTML is rasterized).
        // User units scale by 0.75 to points: font-size 20, letter-spacing 10px = 7.5pt per character.
        String svg;
        try (InputStream in = getClass().getResourceAsStream("/synth/letter-spacing/input.svg")) {
            if (in == null) {
                throw new AssertionError("fixture input.svg missing");
            }
            svg = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        Path inPath = Files.writeString(dir.resolve("letter-spacing.svg"), svg, StandardCharsets.UTF_8);
        Path out = dir.resolve("letter-spacing-svg.pdf");
        OfficeToPdf.convert(inPath, out, OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        List<P> all = new ArrayList<>();
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            PDFTextStripper stripper = new PDFTextStripper() {
                @Override
                protected void writeString(String s, List<TextPosition> ps) throws IOException {
                    for (TextPosition p : ps) {
                        String u = p.getUnicode();
                        if (!u.isBlank()) {
                            all.add(new P(u.charAt(0), p.getXDirAdj(), p.getXDirAdj() + p.getWidthDirAdj(),
                                    p.getYDirAdj(), getCurrentPageNo()));
                        }
                    }
                    super.writeString(s, ps);
                }
            };
            stripper.getText(doc);
        }
        List<List<P>> svgLines = lines(all);
        assertEquals(4, svgLines.size(),
                "svg lines: " + svgLines.stream().map(LetterSpacingTest::textOf).toList());
        List<P> middleLs = ws(svgLines.get(0));
        List<P> middlePlain = ws(svgLines.get(1));
        // text-anchor:middle includes the trailing letter-spacing of the last glyph.
        assertEquals(15f, middlePlain.getFirst().x() - middleLs.getFirst().x(), 1.0,
                "middle anchor shifts by half of 4x10 user units");
        float plainStep = (middlePlain.getLast().x() - middlePlain.getFirst().x()) / 3;
        List<P> pct = ws(svgLines.get(2));
        assertEquals(plainStep + 1.5f, (pct.getLast().x() - pct.getFirst().x()) / 3, 0.6, "SVG 10% of 20");
        // Invalid tspan letter-spacing inherits the text's 4; a unitless SVG length is user units.
        List<P> tspans = ws(svgLines.get(3));
        assertEquals(8, tspans.size(), "tspan W glyphs");
        float firstSteps = (tspans.get(3).x() - tspans.get(0).x()) / 3;
        float secondSteps = (tspans.get(7).x() - tspans.get(4).x()) / 3;
        assertEquals(1.5f, firstSteps - secondSteps, 0.6, "banana inherits 4, unitless is 2");
    }

    @Test
    void fixtureTextAndCarriedAlignLast() throws IOException {
        Page page = lay();
        String expected;
        try (InputStream in = getClass().getResourceAsStream("/synth/letter-spacing/output.txt")) {
            expected = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        String norm = page.text().replaceAll("[\\s\\u00A0]+", "");
        int at = 0;
        for (String line : expected.lines().map(String::strip).filter(s -> !s.isEmpty()).toList()) {
            int found = norm.indexOf(line, at);
            assertTrue(found >= 0, "missing " + line + " in extracted text");
            at = found + line.length();
        }
        // The HTML model carries text-align-last into the Word package the PDF is drawn from.
        Path inPath;
        try (InputStream in = getClass().getResourceAsStream("/synth/letter-spacing/input.html")) {
            inPath = Files.write(dir.resolve("letter-spacing.docx.html"), in.readAllBytes());
        }
        ByteArrayOutputStream docx = new ByteArrayOutputStream();
        HtmlDocument.write(inPath, docx);
        String xml = "";
        try (java.util.zip.ZipInputStream z = new java.util.zip.ZipInputStream(
                new java.io.ByteArrayInputStream(docx.toByteArray()))) {
            for (java.util.zip.ZipEntry e; (e = z.getNextEntry()) != null;) {
                if (e.getName().equals("word/document.xml")) {
                    xml = new String(z.readAllBytes(), StandardCharsets.UTF_8);
                }
            }
        }
        assertTrue(!xml.isEmpty(), "docx has word/document.xml");
        assertTrue(xml.contains("so:alignLast=\"center\""), "docx carries alignLast center");
        assertTrue(xml.contains("so:alignLast=\"right\""), "docx carries alignLast right");
        assertTrue(xml.contains("so:alignLast=\"justify\""), "docx carries alignLast justify");
    }
}

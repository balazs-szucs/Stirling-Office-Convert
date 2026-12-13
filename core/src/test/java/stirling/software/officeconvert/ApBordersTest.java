package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.ImageType;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import stirling.software.officeconvert.extract.GuardedRenderer;

/**
 * Dashed annotation borders must reach the SVG dashed, at the BS/Border width
 * (scaled when an appearance's BBox is scaled onto its rect). The synth trio
 * in {@code /synth/ap-borders} pins one border per route: BS /D, /Border dash
 * array, stored appearances (plain and 2x), a solid control, the BS defaults
 * (dashed style with no /D entry, zero hairline width), and the AP-less
 * Line/Polygon/PolyLine/FreeText types whose borders used to be dropped.
 */
class ApBordersTest {

    private static final int PAGE_H = 792;

    private record Stroke(String color, double width, String dash) {}

    private static byte[] trioPdf() throws Exception {
        try (InputStream in = ApBordersTest.class.getResourceAsStream("/synth/ap-borders/input.pdf")) {
            assertTrue(in != null, "synth fixture missing");
            return in.readAllBytes();
        }
    }

    private static String svgOf(PDDocument doc) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        PdfToSvg.writePage(doc, 0, out, PdfToSvg.Options.defaults());
        return out.toString(StandardCharsets.UTF_8);
    }

    private static Set<Stroke> strokes(String svg) throws Exception {
        DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
        f.setNamespaceAware(true);
        f.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        Document d = f.newDocumentBuilder().parse(new ByteArrayInputStream(svg.getBytes(StandardCharsets.UTF_8)));
        NodeList paths = d.getElementsByTagNameNS("http://www.w3.org/2000/svg", "path");
        Set<Stroke> out = new HashSet<>();
        for (int i = 0; i < paths.getLength(); i++) {
            Element p = (Element) paths.item(i);
            String color = p.getAttribute("stroke");
            if (!color.startsWith("#")) {
                continue;
            }
            String w = p.getAttribute("stroke-width");
            out.add(new Stroke(color, w.isEmpty() ? 1 : Double.parseDouble(w), p.getAttribute("stroke-dasharray")));
        }
        return out;
    }

    @Test
    void dashedBordersReachTheSvgWithTheirWidths() throws Exception {
        String svg;
        try (PDDocument doc = Loader.loadPDF(trioPdf())) {
            svg = svgOf(doc);
        }
        Set<Stroke> strokes = strokes(svg);
        List<Stroke> expected = List.of(
                new Stroke("#ff0000", 3, "6 3"), // Square, BS dashed
                new Stroke("#ff8000", 2, "6 3"), // Square, stored AP dash
                new Stroke("#0000ff", 2, "6 3"), // Square, /Border dash array
                new Stroke("#990099", 4, "12 6"), // Square, stored AP scaled 2x
                new Stroke("#000000", 3, ""), // Square, solid control
                new Stroke("#000000", 2, "4 2"), // Line, BS dashed (generated)
                new Stroke("#009900", 2, "4 2"), // Circle, BS dashed
                new Stroke("#008080", 2.5, "5 2"), // Polygon, BS dashed (generated)
                new Stroke("#0066cc", 2, "3"), // Square, BS /D style, /D default
                new Stroke("#ff00ff", 0.35, "6 3"), // Square, BS hairline width 0
                new Stroke("#ff0000", 1.5, "3 2"), // FreeText border (generated)
                new Stroke("#000000", 2, "5 2")); // PolyLine, BS dashed (generated)
        for (Stroke want : expected) {
            assertTrue(strokes.stream().anyMatch(s -> s.color().equals(want.color())
                    && Math.abs(s.width() - want.width()) < 1e-9 && s.dash().equals(want.dash())),
                    "missing stroke " + want + " in " + strokes);
        }
        assertTrue(svg.contains("BORDER NOTE"), "FreeText contents drawn: " + svg);
    }

    @Test
    void trioOutputSvgMatchesAFreshConversion() throws Exception {
        String expected;
        try (InputStream in = ApBordersTest.class.getResourceAsStream("/synth/ap-borders/output.svg")) {
            assertTrue(in != null, "synth fixture missing");
            expected = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        try (PDDocument doc = Loader.loadPDF(trioPdf())) {
            assertEquals(expected, svgOf(doc));
        }
    }

    @Test
    void renderedBordersAlternateInkAndGapExceptTheSolidControl() throws Exception {
        BufferedImage img;
        try (PDDocument doc = Loader.loadPDF(trioPdf())) {
            svgOf(doc); // generates the AP-less appearances (and seeds BS defaults) in memory
            img = new GuardedRenderer(doc, "a test").draw(0, 1.0f, ImageType.RGB);
        }
        // Square (50,680) BS [6 3] W3 red: top border band (pdf y 757..760).
        boolean[] red = band(img, rows(757, 760), 55, 245, rgb -> rgb[0] > 150 && rgb[1] < 80 && rgb[2] < 80);
        assertTrue(fraction(red) > 0.3 && fraction(red) < 0.9, "dashed, not solid: fraction=" + fraction(red));
        assertTrue(transitions(red) >= 6, "dash runs along the top border: " + transitions(red));
        assertTrue(maxRun(red, false) >= 2, "white gaps between dashes");
        int inkX = firstRunMiddle(red);
        int thickness = columnInk(img, inkX, rows(750, 768), rgb -> rgb[0] > 150 && rgb[1] < 80 && rgb[2] < 80);
        assertTrue(thickness >= 2 && thickness <= 5, "BS width 3 renders ~3px tall, got " + thickness);

        // Solid control Square (50,440) BS /S W3 black: top border fully inked.
        boolean[] solid = band(img, rows(517, 520), 55, 245, rgb -> rgb[0] < 80 && rgb[1] < 80 && rgb[2] < 80);
        assertTrue(fraction(solid) >= 0.95, "solid control must not dash: fraction=" + fraction(solid));

        // Stored AP Square (300,560) BBox 100x40 onto 200x80: effective [12 6], width 4.
        boolean[] scaled = band(img, rows(636, 640), 310, 490, rgb -> rgb[0] > 90 && rgb[1] < 80 && rgb[2] > 90);
        assertTrue(maxRun(scaled, true) >= 9, "2x-scaled dash run, got " + maxRun(scaled, true));
        assertTrue(maxRun(scaled, false) >= 3, "2x-scaled dash gap, got " + maxRun(scaled, false));
        assertTrue(fraction(scaled) > 0.35 && fraction(scaled) < 0.9, "scaled fraction=" + fraction(scaled));

        // AP-less generated shapes leave ink in their rects.
        assertTrue(inkInRect(img, 300, 440, 200, 80) > 15, "Line border ink");
        assertTrue(inkInRect(img, 300, 320, 200, 80) > 15, "Polygon border ink");
        assertTrue(inkInRect(img, 50, 80, 200, 80) > 15, "FreeText border and text ink");
        assertTrue(inkInRect(img, 300, 80, 200, 80) > 15, "PolyLine border ink");
    }

    private interface Ink {
        boolean test(int[] rgb);
    }

    private static int[] rows(int pdfLow, int pdfHigh) {
        // Inclusive PDF y range -> inclusive image row range (y grows downward).
        return new int[] {PAGE_H - pdfHigh, PAGE_H - pdfLow};
    }

    private static boolean[] band(BufferedImage img, int[] rows, int x0, int x1, Ink ink) {
        boolean[] out = new boolean[x1 - x0 + 1];
        for (int x = x0; x <= x1; x++) {
            for (int y = rows[0]; y <= rows[1]; y++) {
                int rgb = img.getRGB(x, y);
                if (ink.test(new int[] {(rgb >> 16) & 255, (rgb >> 8) & 255, rgb & 255})) {
                    out[x - x0] = true;
                    break;
                }
            }
        }
        return out;
    }

    private static double fraction(boolean[] v) {
        int n = 0;
        for (boolean b : v) {
            if (b) {
                n++;
            }
        }
        return v.length == 0 ? 0 : (double) n / v.length;
    }

    private static int transitions(boolean[] v) {
        int n = 0;
        for (int i = 1; i < v.length; i++) {
            if (v[i] != v[i - 1]) {
                n++;
            }
        }
        return n;
    }

    private static int maxRun(boolean[] v, boolean value) {
        int best = 0;
        int run = 0;
        for (boolean b : v) {
            run = b == value ? run + 1 : 0;
            best = Math.max(best, run);
        }
        return best;
    }

    private static int firstRunMiddle(boolean[] v) {
        int start = -1;
        for (int i = 0; i < v.length; i++) {
            if (v[i] && start < 0) {
                start = i;
            } else if (!v[i] && start >= 0) {
                return 55 + (start + i - 1) / 2;
            }
        }
        return 55;
    }

    private static int columnInk(BufferedImage img, int x, int[] rows, Ink ink) {
        int n = 0;
        for (int y = rows[0]; y <= rows[1]; y++) {
            int rgb = img.getRGB(x, y);
            if (ink.test(new int[] {(rgb >> 16) & 255, (rgb >> 8) & 255, rgb & 255})) {
                n++;
            }
        }
        return n;
    }

    private static int inkInRect(BufferedImage img, int pdfX, int pdfY, int w, int h) {
        int ink = 0;
        for (int y = PAGE_H - pdfY - h; y < PAGE_H - pdfY; y++) {
            for (int x = pdfX; x < pdfX + w; x++) {
                if ((img.getRGB(x, y) & 0xFFFFFF) != 0xFFFFFF) {
                    ink++;
                }
            }
        }
        return ink;
    }
}

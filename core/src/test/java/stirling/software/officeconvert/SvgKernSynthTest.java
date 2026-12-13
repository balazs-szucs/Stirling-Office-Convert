package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;

import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.font.PDTrueTypeFont;
import org.apache.pdfbox.pdmodel.font.encoding.WinAnsiEncoding;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

/**
 * Tracked text (TJ adjustments, Tc, Tw, Tz, Ts, Tm) must reach the SVG as
 * per-glyph absolute positions, not collapse to the font's natural advances.
 * The fixture is the hand-written page in {@code synth/svg-kern} (see its
 * README for the content stream and the expected positions); {@code
 * output.svg} beside it is the golden text layer.
 */
class SvgKernSynthTest {

    private record Glyph(int cp, double x, double y, double fontSize, boolean hidden) {}

    private record Segment(String text, boolean hidden) {}

    private static Document xml(byte[] svg) throws Exception {
        DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
        f.setNamespaceAware(true);
        f.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        return f.newDocumentBuilder().parse(new ByteArrayInputStream(svg));
    }

    private static List<Element> texts(Document d) {
        NodeList list = d.getElementsByTagNameNS("http://www.w3.org/2000/svg", "text");
        List<Element> out = new ArrayList<>();
        for (int i = 0; i < list.getLength(); i++) {
            out.add((Element) list.item(i));
        }
        return out;
    }

    private static void segments(Node node, boolean hidden, List<Segment> out) {
        NodeList kids = node.getChildNodes();
        for (int i = 0; i < kids.getLength(); i++) {
            Node kid = kids.item(i);
            if (kid.getNodeType() == Node.TEXT_NODE) {
                out.add(new Segment(kid.getNodeValue(), hidden));
            } else if (kid instanceof Element e) {
                boolean h = hidden || "0".equals(e.getAttribute("fill-opacity"));
                segments(e, h, out);
            }
        }
    }

    private static List<Double> numbers(String s) {
        List<Double> out = new ArrayList<>();
        if (s != null && !s.isBlank()) {
            for (String p : s.trim().split("\\s+")) {
                out.add(Double.parseDouble(p));
            }
        }
        return out;
    }

    /** Every text character in document order, at its absolute SVG position. */
    private static List<Glyph> glyphs(Document d) {
        List<Glyph> out = new ArrayList<>();
        for (Element text : texts(d)) {
            String transform = text.getAttribute("transform");
            assertTrue(transform.startsWith("matrix("), transform);
            List<Double> m = numbers(transform.substring(7, transform.length() - 1));
            assertEquals(6, m.size(), transform);
            double fontSize = Double.parseDouble(text.getAttribute("font-size"));
            List<Segment> segs = new ArrayList<>();
            segments(text, false, segs);
            StringBuilder flat = new StringBuilder();
            for (Segment s : segs) {
                flat.append(s.text());
            }
            int count = flat.codePointCount(0, flat.length());
            List<Double> xs = numbers(text.getAttribute("x"));
            List<Double> ys = numbers(text.getAttribute("y"));
            assertEquals(count, xs.size(), "one x per character in " + transform);
            assertTrue(ys.isEmpty() || ys.size() == count, "one y per character in " + transform);
            int index = 0;
            for (Segment s : segs) {
                for (int i = 0; i < s.text().length(); ) {
                    int cp = s.text().codePointAt(i);
                    i += Character.charCount(cp);
                    double lx = xs.get(index);
                    double ly = ys.isEmpty() ? 0 : ys.get(index);
                    double ax = m.get(0) * lx + m.get(2) * ly + m.get(4);
                    double ay = m.get(1) * lx + m.get(3) * ly + m.get(5);
                    out.add(new Glyph(cp, ax, ay, fontSize, s.hidden()));
                    index++;
                }
            }
        }
        return out;
    }

    private static List<Glyph> find(List<Glyph> glyphs, String text) {
        int[] want = text.codePoints().toArray();
        for (int i = 0; i + want.length <= glyphs.size(); i++) {
            boolean ok = true;
            for (int k = 0; k < want.length; k++) {
                ok &= glyphs.get(i + k).cp() == want[k];
            }
            if (ok) {
                return new ArrayList<>(glyphs.subList(i, i + want.length));
            }
        }
        fail("text not found in SVG: " + text);
        throw new AssertionError();
    }

    private static List<Glyph> findAtY(List<Glyph> glyphs, String text, double y) {
        List<Glyph> found = find(glyphs, text);
        // Repeated words share a spelling; walk every occurrence for the baseline.
        int[] want = text.codePoints().toArray();
        for (int i = 0; i + want.length <= glyphs.size(); i++) {
            boolean ok = true;
            for (int k = 0; k < want.length; k++) {
                ok &= glyphs.get(i + k).cp() == want[k];
            }
            if (ok && Math.abs(glyphs.get(i).y() - y) < 0.05) {
                return new ArrayList<>(glyphs.subList(i, i + want.length));
            }
        }
        fail("text " + text + " not found at y=" + y + " (first at y=" + found.get(0).y() + ")");
        throw new AssertionError();
    }

    private static void assertXsAtY(List<Glyph> glyphs, String text, double y, double... expected) {
        List<Glyph> found = findAtY(glyphs, text, y);
        assertEquals(expected.length, found.size(), text);
        for (int i = 0; i < expected.length; i++) {
            assertEquals(expected[i], found.get(i).x(), 0.05, text + " char " + i + " x");
            assertEquals(y, found.get(i).y(), 0.05, text + " char " + i + " y");
        }
    }

    private static byte[] convert(byte[] pdf) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (PDDocument doc = org.apache.pdfbox.Loader.loadPDF(pdf)) {
            PdfToSvg.writePage(doc, 0, out, PdfToSvg.Options.defaults());
        }
        return out.toByteArray();
    }

    private static List<String> textLayer(Document d) {
        List<String> out = new ArrayList<>();
        for (Element t : texts(d)) {
            out.add(t.getAttribute("transform") + "|" + t.getAttribute("font-size") + "|"
                    + t.getAttribute("x") + "|" + t.getAttribute("y") + "|" + t.getTextContent());
        }
        return out;
    }

    @Test
    void trackedTextKeepsItsPositions() throws Exception {
        byte[] pdf;
        byte[] golden;
        try (InputStream in = getClass().getResourceAsStream("/synth/svg-kern/input.pdf")) {
            assertNotNull(in, "synth input");
            pdf = in.readAllBytes();
        }
        try (InputStream in = getClass().getResourceAsStream("/synth/svg-kern/output.svg")) {
            assertNotNull(in, "synth golden output");
            golden = in.readAllBytes();
        }
        Document actual = xml(convert(pdf));
        assertEquals(textLayer(xml(golden)), textLayer(actual), "text layer matches the golden file");
        List<Glyph> g = glyphs(actual);

        // Helvetica advances at 12 pt: H 8.664, e 6.672, l 2.664, o 6.672,
        // A/B/V 8.004, C 8.664, space 3.336, W 11.328. Page is 720 pt tall,
        // so a PDF baseline y lands at SVG y = 720 - y. Slack in TJ is
        // -500/1000 em = 6 pt of extra space (or -3 pt for a +250 kernel).
        assertXsAtY(g, "Hello", 30, 100, 108.664, 115.336, 118, 120.664);
        assertXsAtY(g, "Hello", 60, 100, 114.664, 127.336, 136, 144.664);
        assertXsAtY(g, "AVA", 90, 100, 105.004, 110.008);
        assertXsAtY(g, "Hello", 120, 100, 114.664, 127.336, 136, 144.664);
        // Tz 200 doubles every advance, TJ included.
        assertXsAtY(g, "Hello", 150, 100, 117.328, 130.672, 136, 141.328);
        assertXsAtY(g, "Hello", 180, 100, 129.328, 154.672, 172, 189.328);
        // Tw 20 widens each space from 3.336 to 23.336 pt.
        assertXsAtY(g, "A B C", 210, 100, 108.004, 131.34, 139.344, 162.68);
        // Rise 5 lifts "llo" 5 pt (smaller SVG y); the -200 TJ gap widens H->e.
        List<Glyph> risen = findAtY(g, "llo", 235);
        assertEquals(117.736, risen.get(0).x(), 0.05);
        assertEquals(120.4, risen.get(1).x(), 0.05);
        assertEquals(123.064, risen.get(2).x(), 0.05);
        List<Glyph> helloRisen = findAtY(g, "Hello", 240);
        double[] risenXs = {100, 111.064, 117.736, 120.4, 123.064};
        double[] risenYs = {240, 240, 235, 235, 235};
        for (int i = 0; i < risenXs.length; i++) {
            assertEquals(risenXs[i], helloRisen.get(i).x(), 0.05, "risen Hello char " + i + " x");
            assertEquals(risenYs[i], helloRisen.get(i).y(), 0.05, "risen Hello char " + i + " y");
        }
        // Td 12 restarts at the line origin plus 12, not after "He".
        assertXsAtY(g, "Hello", 270, 100, 108.664, 112, 114.664, 117.328);
        // Multi-code-point glyphs (X -> "ffi", Y -> "fi"): the invisible text
        // spreads over the glyph's own 8.004 pt advance, TJ/Tc gaps included.
        assertXsAtY(g, "ffififfi", 300, 100, 102.668, 105.336, 108.004, 112.006, 116.008, 118.676, 121.344);
        assertXsAtY(g, "ffififfi", 330, 100, 102.668, 105.336, 114.004, 118.006, 128.008, 130.676, 133.344);
        assertXsAtY(g, "ffifi", 360, 100, 102.668, 105.336, 114.004, 118.006);
        // Mirrored Tm: positions run right to left from x=320.
        assertXsAtY(g, "Hello", 420, 320, 305.336, 292.664, 284, 275.336);
        // Sheared Tm leaves the baseline where it was.
        assertXsAtY(g, "Hello", 450, 100, 114.664, 127.336, 136, 144.664);
        // Tm carrying the 2x stretch (and the Tf=1 form) behave like Tz/TJ.
        assertXsAtY(g, "Hello", 480, 100, 129.328, 154.672, 172, 189.328);
        assertXsAtY(g, "Hello", 510, 100, 114.664, 127.336, 136, 144.664);
        assertXsAtY(g, "ffififfi", 540, 100, 102.668, 105.336, 108.004, 112.006, 116.008, 118.676, 121.344);
        // Form XObject with its own 2x cm around a 6 pt setting.
        assertXsAtY(g, "Hello", 550, 150, 164.664, 177.336, 186, 194.664);
        // ' moves to the next line (leading 14); W advances 11.328 pt.
        assertXsAtY(g, "Hello", 580, 100, 108.664, 115.336, 118, 120.664);
        assertXsAtY(g, "World", 594, 100, 111.328, 118, 121.996, 124.66);
        // " sets Tw=20 and Tc=5, then moves to the next line: the leading
        // of 14 from the ' line above carries over, so the baseline is at
        // PDF y=110-14 (SVG 624), and the space is 3.336+20+5 wide.
        assertXsAtY(g, "A B", 624, 100, 113.004, 141.34);
        // A leading -500 and a doubled gap around an empty TJ segment.
        assertXsAtY(g, "Hello", 640, 106, 126.664, 133.336, 136, 138.664);
        assertXsAtY(g, "End", 700, 100, 108.004, 114.676);

        // Rotated Tm (0 1 -1 0): the baseline runs up the page at x=60.
        List<Glyph> atX60 = null;
        int[] want = "Hello".codePoints().toArray();
        for (int i = 0; i + want.length <= g.size(); i++) {
            boolean ok = true;
            for (int k = 0; k < want.length; k++) {
                ok &= g.get(i + k).cp() == want[k];
            }
            if (ok && Math.abs(g.get(i).x() - 60) < 0.05) {
                atX60 = new ArrayList<>(g.subList(i, i + want.length));
            }
        }
        assertNotNull(atX60, "rotated Hello at x=60");
        double[] up = {390, 375.336, 362.664, 354, 345.336};
        for (int i = 0; i < up.length; i++) {
            assertEquals(up[i], atX60.get(i).y(), 0.05, "rotated char " + i + " y");
        }

        // Type 3: glyphs are 600 units wide (7.2 pt at 12 pt) with 6 pt TJ
        // gaps, so origins are 100, 113.2 and 126.4. The invisible text for
        // C ("ffi") spreads over its own 7.2 pt advance at the true 12 pt
        // size. (Regression: the FontMatrix was applied twice, giving a
        // 0.012 pt font whose three characters all landed at x=0.)
        List<Glyph> type3 = findAtY(g, "ffiAB", 670);
        double[] at = {100, 102.4, 104.8, 113.2, 126.4};
        for (int i = 0; i < at.length; i++) {
            assertEquals(at[i], type3.get(i).x(), 0.05, "type3 char " + i + " x");
            assertEquals(12, type3.get(i).fontSize(), 0.01, "type3 char " + i + " font size");
            assertTrue(type3.get(i).hidden(), "type3 text is the invisible layer");
        }
    }

    @Test
    void embeddedFontTrackingSurvivesAsPathsWithTrackedText() throws Exception {
        try (PDDocument document = new PDDocument()) {
            PDPage page = new PDPage(new PDRectangle(400, 300));
            document.addPage(page);
            PDTrueTypeFont font;
            try (InputStream in = PDDocument.class.getResourceAsStream(
                    "/org/apache/pdfbox/resources/ttf/LiberationSans-Regular.ttf")) {
                font = PDTrueTypeFont.load(document, in, WinAnsiEncoding.INSTANCE);
            }
            PDResources resources = new PDResources();
            resources.put(COSName.getPDFName("F1"), font);
            page.setResources(resources);
            PDStream stream = new PDStream(document);
            String content = "BT /F1 12 Tf 100 250 Td (Hello) Tj ET\n"
                    + "BT /F1 12 Tf 100 220 Td [(H)-500(e)-500(l)-500(l)-500(o)] TJ ET\n"
                    + "BT /F1 12 Tf 6 Tc 100 190 Td (Hello) Tj 0 Tc ET\n"
                    + "BT /F1 12 Tf 100 160 Td [(A)250(V)250(A)] TJ ET\n";
            try (OutputStream out = stream.createOutputStream()) {
                out.write(content.getBytes(StandardCharsets.US_ASCII));
            }
            page.setContents(stream);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            PdfToSvg.Result r = PdfToSvg.writePage(document, 0, out, PdfToSvg.Options.defaults());
            // No web-font source is configured, so the embedded glyphs are
            // drawn as paths at their tracked origins, with the text kept
            // as an invisible layer at the same per-glyph positions.
            assertEquals(0, r.textGlyphs());
            assertEquals(18, r.pathGlyphs());
            List<Glyph> g = glyphs(xml(out.toByteArray()));
            assertXsAtY(g, "Hello", 50, 100, 108.664, 115.336, 118, 120.664);
            assertXsAtY(g, "Hello", 80, 100, 114.664, 127.336, 136, 144.664);
            assertXsAtY(g, "Hello", 110, 100, 114.664, 127.336, 136, 144.664);
            assertXsAtY(g, "AVA", 140, 100, 105.004, 110.008);
        }
    }
}

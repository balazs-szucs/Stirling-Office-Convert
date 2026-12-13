package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotation;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

/**
 * Annotation border styles in the SVG render: /BS dash arrays (any /S, plus the legacy
 * /Border dash fallback), generated FreeText/Line/Polygon/PolyLine borders, /BE shadow,
 * and link highlight modes. The fixture ({@code synth/annot-borders}) is documented in
 * its README; {@code output.svg} is the golden conversion of {@code input.pdf}.
 *
 * <p>MuPDF (the probe oracle) dashes a border whenever an effective dash array is
 * present, draws no border at all for link annotations in a static render - highlight
 * mode included - and has no shadow border effect. SOC must match all three.
 */
class AnnotBordersSvgTest {

    private static byte[] resource(String name) throws IOException {
        try (InputStream in = AnnotBordersSvgTest.class.getResourceAsStream("/synth/annot-borders/" + name)) {
            assertNotNull(in, "missing synth fixture " + name);
            return in.readAllBytes();
        }
    }

    private static String convert(PDDocument doc) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        PdfToSvg.writePage(doc, 0, out, PdfToSvg.Options.defaults());
        return out.toString(StandardCharsets.UTF_8);
    }

    private static Document xml(String svg) throws Exception {
        DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
        f.setNamespaceAware(true);
        f.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        return f.newDocumentBuilder().parse(new ByteArrayInputStream(svg.getBytes(StandardCharsets.UTF_8)));
    }

    private static List<Element> all(Document d, String tag) {
        NodeList list = d.getElementsByTagNameNS("http://www.w3.org/2000/svg", tag);
        List<Element> out = new ArrayList<>();
        for (int i = 0; i < list.getLength(); i++) {
            out.add((Element) list.item(i));
        }
        return out;
    }

    /** The annots are drawn last; find the path whose geometry starts at the given SVG point. */
    private static Element pathAt(List<Element> paths, String dStart) {
        for (Element p : paths) {
            if (p.getAttribute("d").startsWith(dStart)) {
                return p;
            }
        }
        return fail("no path starting " + dStart + " in " + paths.stream().map(p -> p.getAttribute("d")).toList());
    }

    private static void assertDash(Element path, String dash, String what) {
        assertEquals(dash, path.getAttribute("stroke-dasharray"), what + " dasharray on " + path.getAttribute("d"));
    }

    @Test
    void generatedBorderDashesMatchMuPdf() throws Exception {
        String svg;
        PDDocument doc;
        try (InputStream in = new ByteArrayInputStream(resource("input.pdf"))) {
            doc = Loader.loadPDF(in.readAllBytes());
        }
        try (doc) {
            svg = convert(doc);

            // The /BS dictionary must be back exactly as written once generation is done:
            // cell 2 is beveled (/S /B with /D), cell 3 is solid (/S /S, dash only in /Border).
            List<PDAnnotation> annots = doc.getPage(0).getAnnotations();
            COSDictionary bevel = annots.get(2).getCOSObject().getCOSDictionary(COSName.BS);
            assertEquals("B", bevel.getNameAsString(COSName.S, "?"), "bevel /BS /S restored");
            assertEquals(2, ((COSArray) bevel.getDictionaryObject(COSName.D)).size(), "bevel /BS /D restored");
            COSDictionary solid = annots.get(3).getCOSObject().getCOSDictionary(COSName.BS);
            assertEquals("S", solid.getNameAsString(COSName.S, "?"), "solid /BS /S restored");
            assertNull(solid.getDictionaryObject(COSName.D), "solid /BS /D still absent");
        }
        List<Element> paths = all(xml(svg), "path");

        // SQ solid: plain 2pt red border.
        Element solidSq = pathAt(paths, "M21 79L159 79");
        assertEquals("2", solidSq.getAttribute("stroke-width"));
        assertEquals("", solidSq.getAttribute("stroke-dasharray"), "solid square has no dash");

        // SQ BSdash: /S /D with [10 5].
        assertDash(pathAt(paths, "M231.5 78.5L368.5 78.5"), "10 5", "BS dashed square");

        // SQ bevel+D: /S /B must still dash - MuPDF dashes any style with a dash array.
        Element bevel = pathAt(paths, "M442 78L578 78");
        assertEquals("4", bevel.getAttribute("stroke-width"));
        assertDash(bevel, "8 4", "beveled square with /D");

        // SQ solid+Bdash: /BS /S /S without /D falls back to the /Border dash array.
        assertDash(pathAt(paths, "M21.5 168.5L158.5 168.5"), "8 4", "solid BS with Border dash");

        // SQ BorderDash: legacy dash array alone (control, already worked).
        assertDash(pathAt(paths, "M231.5 168.5L368.5 168.5"), "8 4", "Border dash square");

        // SQ dash[0]: all-zero dash paints nothing - not a solid border.
        assertDash(pathAt(paths, "M441.5 168.5L578.5 168.5"), "0 1", "zero dash square");

        // FT BSdash: generated FreeText - blue (/DA) dashed border, red (/C) fill, text kept.
        Element freeText = pathAt(paths, "M21 259L159 259");
        assertEquals("#0000ff", freeText.getAttribute("stroke"), "FreeText border uses the /DA colour");
        assertEquals("#ff0000", freeText.getAttribute("fill"), "FreeText box fill is /C");
        assertDash(freeText, "8 4", "FreeText");
        assertTrue(svg.contains("Hello FT"), "FreeText contents kept: " + svg);

        // LN / PG / PL BSdash: generated line, polygon and polyline borders.
        Element line = pathAt(paths, "M230 260L230 260");
        assertEquals("#ff0000", line.getAttribute("stroke"));
        assertDash(line, "8 4", "Line");
        Element polygon = pathAt(paths, "M440 260L580 260L580 210L440 235");
        assertEquals("#009900", polygon.getAttribute("stroke"));
        assertDash(polygon, "8 4", "Polygon");
        Element polyline = pathAt(paths, "M20 350L90 300L160 350");
        assertEquals("#0000ff", polyline.getAttribute("stroke"));
        assertDash(polyline, "8 4", "PolyLine");

        // SQ BEshadow: MuPDF has no shadow border effect - plain border, no shadow copy.
        Element shadow = pathAt(paths, "M231.5 348.5L368.5 348.5");
        assertEquals("3", shadow.getAttribute("stroke-width"));
        assertEquals("", shadow.getAttribute("stroke-dasharray"), "shadow square is plain");
        assertEquals(1, paths.stream().filter(p -> p.getAttribute("d").startsWith("M231.5 348.5")).count(),
                "no offset shadow copy of the BE-shadow square");

        // SQ BEcloudy: cloudy border effect is drawn (control).
        Element cloudy = pathAt(paths, "M438.42 343.94");
        assertEquals("#ff0000", cloudy.getAttribute("stroke"), "cloudy square stroke");
    }

    @Test
    void linkHighlightModesDrawNoBorderButKeepTheirTargets() throws Exception {
        String svg;
        try (PDDocument doc = Loader.loadPDF(resource("input.pdf"))) {
            svg = convert(doc);
        }
        Document d = xml(svg);
        List<Element> paths = all(d, "path");
        // No >=2pt stroke may touch a link cell (rows at SVG y 390 and 480): MuPDF draws
        // no link border in a static render for /H /N, /I, /P, /O (or the invalid /T),
        // whatever /Border, /BS or /BE say. The grey cell hairlines are 0.5pt page content.
        for (Element p : paths) {
            String w = p.getAttribute("stroke-width");
            if (!w.isEmpty() && Double.parseDouble(w) >= 2) {
                String dd = p.getAttribute("d");
                assertFalse(dd.startsWith("M21.5 391") || dd.startsWith("M231.5 391") || dd.startsWith("M441.5 391")
                        || dd.startsWith("M21.5 481") || dd.startsWith("M231.5 481") || dd.startsWith("M441.5 481"),
                        "link border drawn in a highlight-mode cell: " + dd);
            }
        }
        // Every link keeps its invisible hit-rectangle and target.
        List<Element> anchors = all(d, "a");
        assertEquals(6, anchors.size(), "one anchor per link cell");
        List<String> rects = new ArrayList<>();
        for (Element a : anchors) {
            assertEquals("https://example.com/", a.getAttributeNS("http://www.w3.org/1999/xlink", "href"));
            Element r = (Element) a.getFirstChild();
            rects.add(r.getAttribute("x") + "," + r.getAttribute("y"));
        }
        assertEquals(List.of("20,390", "230,390", "440,390", "20,480", "230,480", "440,480"), rects);
    }

    @Test
    void goldenSvgMatchesAFreshConversion() throws Exception {
        String expected = new String(resource("output.svg"), StandardCharsets.UTF_8);
        String actual;
        try (PDDocument doc = Loader.loadPDF(resource("input.pdf"))) {
            actual = convert(doc);
        }
        if (!expected.equals(actual)) {
            int i = 0;
            int n = Math.min(expected.length(), actual.length());
            while (i < n && expected.charAt(i) == actual.charAt(i)) {
                i++;
            }
            fail("output.svg differs at index " + i + ": expected ..." + snippet(expected, i)
                    + "... actual ..." + snippet(actual, i) + "...");
        }
    }

    private static String snippet(String s, int i) {
        return s.substring(Math.max(0, i - 40), Math.min(s.length(), i + 40)).replace("\n", "\\n");
    }

    @Test
    void anAllZeroDashInPageContentPaintsNothing() throws Exception {
        String svg;
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(new PDRectangle(200, 100));
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.setStrokingColor(1f, 0f, 0f);
                cs.setLineWidth(3);
                cs.setLineDashPattern(new float[] {0}, 0);
                cs.addRect(10, 10, 100, 50);
                cs.stroke();
            }
            svg = convert(doc);
        }
        // Dropping the dash attribute would stroke the rectangle solid red.
        assertTrue(svg.contains("stroke-dasharray=\"0 1\""), svg);
        assertTrue(svg.contains("stroke-width=\"3\""), svg);
    }
}

package stirling.software.officeconvert.svg;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.graphics.form.PDFormXObject;
import org.apache.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState;
import org.apache.pdfbox.util.Matrix;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import stirling.software.officeconvert.PdfToSvg;

/** A form shown again and again is built once, in its own coordinates, and later showings reference it with
 * their transform; showings under a different inherited colour or alpha build their own copy. */
class SvgUseTemplateTest {

    private static PDFormXObject form(PDDocument doc, String content, boolean text) throws Exception {
        PDFormXObject form = new PDFormXObject(doc);
        form.setBBox(new PDRectangle(0, 0, 40, 30));
        if (text) {
            form.setResources(new PDResources());
            form.getResources().put(COSName.getPDFName("F1"),
                    new PDType1Font(Standard14Fonts.FontName.HELVETICA));
        }
        try (OutputStream o = form.getContentStream().createOutputStream()) {
            o.write(content.getBytes(StandardCharsets.US_ASCII));
        }
        return form;
    }

    private interface Showing {
        void show(PDPageContentStream cs, PDFormXObject form) throws Exception;
    }

    private static PDDocument doc(String content, boolean text, Showing... showings) throws Exception {
        PDDocument doc = new PDDocument();
        PDFormXObject form = form(doc, content, text);
        PDPage page = new PDPage(new PDRectangle(600, 800));
        doc.addPage(page);
        try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
            for (Showing showing : showings) {
                showing.show(cs, form);
            }
        }
        return doc;
    }

    private static Showing at(float tx, float ty) {
        return (cs, form) -> {
            cs.saveGraphicsState();
            cs.transform(new Matrix(1, 0, 0, 1, tx, ty));
            cs.drawForm(form);
            cs.restoreGraphicsState();
        };
    }

    private static Showing at(float tx, float ty, float r, float g, float b) {
        return (cs, form) -> {
            cs.saveGraphicsState();
            cs.setNonStrokingColor(r, g, b);
            cs.transform(new Matrix(1, 0, 0, 1, tx, ty));
            cs.drawForm(form);
            cs.restoreGraphicsState();
        };
    }

    private static String svg(PDDocument doc) throws Exception {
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

    private static List<Element> templates(Document d) {
        List<Element> out = new ArrayList<>();
        for (Element g : all(d, "g")) {
            if (g.getParentNode() != null && "defs".equals(g.getParentNode().getLocalName())
                    && g.getAttribute("id").startsWith("f")) {
                out.add(g);
            }
        }
        return out;
    }

    private static String href(Element use) {
        return use.getAttributeNS("http://www.w3.org/1999/xlink", "href");
    }

    @Test
    void aRepeatedFormIsBuiltOnceAndReferencedUnderEachTransform() throws Exception {
        String content = "1 0 0 rg 5 5 30 20 re f 0 0 1 RG 2 w 0 0 m 40 30 l S "
                + "BT /F1 10 Tf 2 24 Td (HI) Tj ET";
        List<Showing> showings = new ArrayList<>();
        for (int i = 0; i < 60; i++) {
            float tx = 10 + (i % 10) * 55;
            float ty = 700 - (i / 10) * 70;
            if (i % 5 == 4) {
                showings.add((cs, form) -> {
                    cs.saveGraphicsState();
                    cs.transform(new Matrix(0.5f, 0.25f, -0.25f, 0.5f, tx, ty));
                    cs.drawForm(form);
                    cs.restoreGraphicsState();
                });
            } else {
                showings.add(at(tx, ty));
            }
        }
        String svg;
        try (PDDocument real = doc(content, true, showings.toArray(Showing[]::new))) {
            svg = svg(real);
        }
        Document d = xml(svg);
        assertEquals(1, templates(d).size(), "one definition for sixty showings");
        assertEquals(59, all(d, "use").size(), "every showing after the first references it");
        assertEquals(4, all(d, "path").size(), "two paths inline plus the two in the definition");
        assertEquals(2, all(d, "text").size(), "the text likewise");
        Element seventh = all(d, "use").get(6);
        assertEquals("matrix(1 0 0 -1 395 100)", seventh.getAttribute("transform"),
                "showing 7 (translate 395,700 on a 600x800 page) keeps its own transform");
        assertEquals("#" + templates(d).get(0).getAttribute("id"), href(seventh));
    }

    @Test
    void theInheritedColourKeysTheDefinition() throws Exception {
        String content = "0 0 30 20 re f";
        float[][] colours = {{1, 0, 0}, {0, 0, 1}, {1, 0, 0}, {0, 0.7f, 0}, {0, 0, 1}, {1, 0, 0}};
        List<Showing> showings = new ArrayList<>();
        for (int i = 0; i < colours.length; i++) {
            float[] c = colours[i];
            showings.add(at(20 + i * 60, 700, c[0], c[1], c[2]));
        }
        String svg;
        try (PDDocument real = doc(content, false, showings.toArray(Showing[]::new))) {
            svg = svg(real);
        }
        Document d = xml(svg);
        List<Element> defs = templates(d);
        assertEquals(2, defs.size(), "one definition per repeated colour; green shows only once");
        List<Element> uses = all(d, "use");
        assertEquals(3, uses.size());
        String[] useFills = {"#ff0000", "#0000ff", "#ff0000"};
        for (int i = 0; i < uses.size(); i++) {
            String id = href(uses.get(i)).substring(1);
            Element def = defs.stream().filter(g -> g.getAttribute("id").equals(id)).findFirst().orElseThrow();
            Element path = (Element) def.getElementsByTagNameNS("http://www.w3.org/2000/svg", "path").item(0);
            assertEquals(useFills[i], path.getAttribute("fill"), "use " + i + " paints its showing's colour");
        }
    }

    @Test
    void theInheritedAlphaKeysTheDefinition() throws Exception {
        String content = "1 0 0 rg 0 0 30 20 re f";
        Showing plain = at(20, 700);
        Showing half = (cs, form) -> {
            PDExtendedGraphicsState gs = new PDExtendedGraphicsState();
            gs.setNonStrokingAlphaConstant(0.5f);
            cs.saveGraphicsState();
            cs.setGraphicsStateParameters(gs);
            cs.transform(new Matrix(1, 0, 0, 1, 120, 700));
            cs.drawForm(form);
            cs.restoreGraphicsState();
        };
        Showing halfAgain = (cs, form) -> {
            PDExtendedGraphicsState gs = new PDExtendedGraphicsState();
            gs.setNonStrokingAlphaConstant(0.5f);
            cs.saveGraphicsState();
            cs.setGraphicsStateParameters(gs);
            cs.transform(new Matrix(1, 0, 0, 1, 220, 700));
            cs.drawForm(form);
            cs.restoreGraphicsState();
        };
        String svg;
        try (PDDocument real = doc(content, false, plain, half, halfAgain)) {
            svg = svg(real);
        }
        Document d = xml(svg);
        List<Element> defs = templates(d);
        assertEquals(1, defs.size(), "only the repeated showing is templated");
        assertEquals(1, all(d, "use").size());
        Element path = (Element) defs.get(0).getElementsByTagNameNS("http://www.w3.org/2000/svg", "path").item(0);
        assertEquals("0.5", path.getAttribute("fill-opacity"), "the half-alpha showing keeps its alpha");
    }

    @Test
    void aFormInsideAFormIsBuiltOnceWithItsOuter() throws Exception {
        PDDocument doc = new PDDocument();
        PDPage page = new PDPage(new PDRectangle(600, 800));
        doc.addPage(page);
        PDFormXObject inner = form(doc, "0 0.7 0 rg 0 0 30 20 re f", false);
        PDFormXObject outer = new PDFormXObject(doc);
        outer.setBBox(new PDRectangle(0, 0, 46, 34));
        outer.setResources(new PDResources());
        outer.getResources().put(COSName.getPDFName("In"), inner);
        try (OutputStream o = outer.getContentStream().createOutputStream()) {
            o.write("0 0 1 RG 2 w 32 22 14 12 re S q 1 0 0 1 4 4 cm /In Do Q"
                    .getBytes(StandardCharsets.US_ASCII));
        }
        try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
            for (int i = 0; i < 4; i++) {
                cs.saveGraphicsState();
                cs.transform(new Matrix(1, 0, 0, 1, 20 + i * 100, 700));
                cs.drawForm(outer);
                cs.restoreGraphicsState();
            }
        }
        String svg;
        try (doc) {
            svg = svg(doc);
        }
        Document d = xml(svg);
        assertEquals(1, templates(d).size());
        assertEquals(3, all(d, "use").size(), "showings two to four reference the outer definition");
        assertEquals(4, all(d, "path").size(), "outer and inner strokes once inline and once in the definition");
    }

    @Test
    void aClippedShowingKeepsTheClipThatWasInEffect() throws Exception {
        String content = "1 0 0 rg 0 0 40 30 re f";
        List<Showing> showings = new ArrayList<>();
        showings.add((cs, form) -> {
            cs.saveGraphicsState();
            cs.addRect(100, 600, 200, 100);
            cs.clip();
            for (int i = 0; i < 3; i++) {
                cs.saveGraphicsState();
                cs.transform(new Matrix(1, 0, 0, 1, 120 + i * 60, 650));
                cs.drawForm(form);
                cs.restoreGraphicsState();
            }
            cs.restoreGraphicsState();
            cs.saveGraphicsState();
            cs.transform(new Matrix(1, 0, 0, 1, 400, 650));
            cs.drawForm(form);
            cs.restoreGraphicsState();
        });
        String svg;
        try (PDDocument real = doc(content, false, showings.toArray(Showing[]::new))) {
            svg = svg(real);
        }
        Document d = xml(svg);
        assertEquals(1, templates(d).size());
        List<Element> uses = all(d, "use");
        assertEquals(3, uses.size(), "the second and third clipped showings and the clear one");
        for (int i = 0; i < uses.size(); i++) {
            boolean clipped = false;
            for (org.w3c.dom.Node p = uses.get(i).getParentNode(); p instanceof Element el; p = p.getParentNode()) {
                if (el.hasAttribute("clip-path")) {
                    clipped = true;
                }
            }
            assertEquals(i < 2, clipped, "use " + i + " is inside the page clip exactly while it was in effect");
        }
    }

    @Test
    void aFormShownOnceAndAnEmptyFormStayExpanded() throws Exception {
        String svg;
        try (PDDocument real = doc("1 0 0 rg 0 0 30 20 re f", false, at(10, 700), at(100, 700))) {
            svg = svg(real);
        }
        Document d = xml(svg);
        assertEquals(1, templates(d).size(), "two showings are enough to template the second");
        assertEquals(1, all(d, "use").size());

        String empty;
        try (PDDocument real = doc("", false, at(10, 700), at(100, 700), at(200, 700))) {
            empty = svg(real);
        }
        assertFalse(empty.contains("<use"), "an empty form has nothing to reference");
        assertFalse(empty.contains("<g id=\"f"), empty);
    }

    @Test
    void theRecordedSynthFixtureConvertsByteForByte() throws Exception {
        byte[] pdf = getClass().getResourceAsStream("/synth/svg-use/input.pdf").readAllBytes();
        String expected = new String(getClass().getResourceAsStream("/synth/svg-use/output.svg").readAllBytes(),
                StandardCharsets.UTF_8);
        String actual;
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            actual = svg(doc);
        }
        assertEquals(expected, actual);
        assertTrue(expected.contains("<g id=\"f"), "the fixture exercises templating");
        assertTrue(expected.contains("<use"), expected.substring(0, 400));
    }
}

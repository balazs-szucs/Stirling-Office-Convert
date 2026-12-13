package stirling.software.officeconvert.svg;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;

import org.apache.fontbox.ttf.CmapLookup;
import org.apache.fontbox.ttf.TTFParser;
import org.apache.fontbox.ttf.TrueTypeFont;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.io.RandomAccessReadBuffer;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import stirling.software.officeconvert.PdfToSvg;

class CjkSvgTest {

    private static byte[] resource(String name) throws IOException {
        try (InputStream in = CjkSvgTest.class.getResourceAsStream(name)) {
            assertNotNull(in, name);
            return in.readAllBytes();
        }
    }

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

    private static String[] numbers(Element e, String attr) {
        return e.getAttribute(attr).split(" ");
    }

    @Test
    void synthCjkPdfKeepsReferenceOriginsAndCjkFallbackFamilies() throws Exception {
        byte[] pdf = resource("/synth/cjk-svg/input.pdf");
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        PdfToSvg.Result r;
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            r = PdfToSvg.writePage(doc, 0, out, PdfToSvg.Options.defaults());
        }
        assertEquals(40, r.textGlyphs());
        assertEquals(0, r.pathGlyphs());
        assertArrayEquals(resource("/synth/cjk-svg/output.svg"), out.toByteArray());

        List<Element> texts = texts(xml(out.toByteArray()));
        assertEquals(4, texts.size());

        Element first = texts.get(0);
        assertEquals("中文测试文本こんにちは世界안녕하세요A中B文，C。𠀀z", first.getTextContent());
        String[] xs = numbers(first, "x");
        String[] ys = numbers(first, "y");
        assertEquals(27, xs.length, "one x entry per code point, supplementary ideograph included");
        assertEquals(27, ys.length);
        assertEquals("0", xs[0]);
        assertEquals("100", xs[5]);
        assertEquals("0", xs[6]);
        assertEquals("120", xs[12]);
        assertEquals("80", xs[17]);
        assertEquals("0", xs[18]);
        assertEquals("10", xs[19]);
        assertEquals("34", xs[20]);
        assertEquals("44", xs[21]);
        assertEquals("64", xs[22]);
        assertEquals("84", xs[23]);
        assertEquals("94", xs[24]);
        assertEquals("114", xs[25]);
        assertEquals("134", xs[26]);
        assertEquals("30", ys[6]);
        assertEquals("60", ys[13]);
        assertEquals("90", ys[18]);
        String family = first.getAttribute("font-family");
        assertTrue(family.startsWith("'STSong',"), family);
        assertTrue(family.indexOf("'Yu Mincho'") < family.indexOf("'Batang'")
                && family.indexOf("'Batang'") < family.indexOf("'SimSun'"), family);
        assertTrue(family.endsWith(",serif"), family);

        Element spaced = texts.get(1);
        assertEquals("中文AB𠀀", spaced.getTextContent());
        assertEquals("0 21 42 55 68", spaced.getAttribute("x"));
        assertEquals("16", spaced.getAttribute("font-size"));
        assertTrue(spaced.getAttribute("font-family").contains("'SimSun'"), spaced.getAttribute("font-family"));
        assertFalse(spaced.getAttribute("font-family").contains("Yu Mincho"), spaced.getAttribute("font-family"));

        assertEquals("matrix(0 1 -1 0 300 40)", texts.get(2).getAttribute("transform"));
        assertEquals("0 25 50 75", texts.get(2).getAttribute("x"));
        assertEquals("matrix(0 -1 1 0 350 180)", texts.get(3).getAttribute("transform"));
        assertEquals("0 25 50 75", texts.get(3).getAttribute("x"));
    }

    private static byte[] liberation() throws IOException {
        try (InputStream in = PDDocument.class.getResourceAsStream(
                "/org/apache/pdfbox/resources/ttf/LiberationSans-Regular.ttf")) {
            assertNotNull(in);
            return in.readAllBytes();
        }
    }

    @Test
    void glyphsMissingFromTheEmbeddedFontStayOutlinesAndOutOfTheSubset() throws Exception {
        byte[] liberation = liberation();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        PdfToSvg.Result r;
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(new PDRectangle(300, 100));
            doc.addPage(page);
            PDType0Font font = PDType0Font.load(doc, new ByteArrayInputStream(liberation), true);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.beginText();
                cs.setFont(font, 18);
                cs.newLineAtOffset(10, 50);
                cs.showText("ABCD");
                cs.endText();
            }
            doc.save(new ByteArrayOutputStream());
            PDType0Font shown = (PDType0Font) page.getResources()
                    .getFont(page.getResources().getFontNames().iterator().next());
            COSStream map = (COSStream) shown.getCOSObject().getDictionaryObject(COSName.TO_UNICODE);
            String cmap;
            try (InputStream in = map.createInputStream()) {
                cmap = new String(in.readAllBytes(), StandardCharsets.ISO_8859_1);
            }
            java.util.regex.Matcher range = java.util.regex.Pattern.compile(
                    "1\\s+beginbfrange\\s*<([0-9A-Fa-f]{4})>\\s*<([0-9A-Fa-f]{4})>\\s*<([0-9A-Fa-f]{4})>\\s*endbfrange")
                    .matcher(cmap);
            assertTrue(range.find(), cmap);
            int start = Integer.parseInt(range.group(1), 16);
            int base = Integer.parseInt(range.group(3), 16);
            assertEquals(3, Integer.parseInt(range.group(2), 16) - start, cmap);
            assertEquals('A', base, cmap);
            String han = range.replaceFirst(String.format("4 beginbfchar%n")
                    + String.format("<%04X> <%04X>%n", start, base)
                    + String.format("<%04X> <%04X>%n", start + 1, base + 1)
                    + String.format("<%04X> <4E2D>%n", start + 2)
                    + String.format("<%04X> <6587>%n", start + 3)
                    + "endbfchar");
            try (var os = map.createOutputStream()) {
                os.write(han.getBytes(StandardCharsets.ISO_8859_1));
            }
            r = PdfToSvg.writePage(doc, 0, out, PdfToSvg.Options.defaults().fonts(f -> liberation));
        }
        String svg = out.toString(StandardCharsets.UTF_8);
        assertEquals(2, r.textGlyphs(), svg);
        assertEquals(2, r.pathGlyphs(), svg);
        assertTrue(svg.contains("@font-face{font-family:'f1';src:url(data:font/ttf;base64,"), svg);
        assertTrue(svg.contains(">AB</text>"), svg);
        assertTrue(svg.contains("fill-opacity=\"0\""), svg);
        assertTrue(svg.contains("中文"), svg);
        assertTrue(svg.contains("'Microsoft YaHei'"), svg);

        String b64 = svg.substring(svg.indexOf("base64,") + 7, svg.indexOf(") format"));
        byte[] subset = Base64.getDecoder().decode(b64);
        try (TrueTypeFont ttf = new TTFParser(true).parse(new RandomAccessReadBuffer(subset))) {
            CmapLookup cmap = ttf.getUnicodeCmapLookup(false);
            assertNotNull(cmap);
            assertTrue(cmap.getGlyphId('A') > 0);
            assertTrue(cmap.getGlyphId('B') > 0);
            assertEquals(0, cmap.getGlyphId(0x4E2D));
            assertEquals(0, cmap.getGlyphId(0x6587));
        }
    }
}

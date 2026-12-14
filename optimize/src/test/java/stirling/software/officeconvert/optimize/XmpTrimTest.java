package stirling.software.officeconvert.optimize;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import javax.xml.parsers.DocumentBuilderFactory;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSObject;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;

/**
 * Fat XMP packets (pretty-printed, padded, duplicated and orphaned) must shrink to their compact
 * form without losing any property: whitespace between elements and inside tags is serialisation
 * only, while text content is copied byte for byte.
 */
class XmpTrimTest {

    @TempDir
    Path dir;

    private static final String TITLE = "  A  fat   title  with   spaces kept  ";

    private static final String PRETTY_XMP = "<?xpacket begin=\"\ufeff\" id=\"W5M0MpCehiHzreSzNTczkc9d\"?>\n"
            + "<x:xmpmeta xmlns:x=\"adobe:ns:meta/\">\n"
            + " <rdf:RDF xmlns:rdf=\"http://www.w3.org/1999/02/22-rdf-syntax-ns#\">\n"
            + "  <rdf:Description rdf:about=\"\"\n"
            + "    xmlns:dc=\"http://purl.org/dc/elements/1.1/\"\n"
            + "    xmlns:pdf=\"http://ns.adobe.com/pdf/1.3/\"\n"
            + "    xmlns:xmp=\"http://ns.adobe.com/xap/1.0/\">\n"
            + "   <dc:title>\n"
            + "    <rdf:Alt>\n"
            + "     <rdf:li xml:lang=\"x-default\">" + TITLE + "</rdf:li>\n"
            + "    </rdf:Alt>\n"
            + "   </dc:title>\n"
            + "   <dc:description>\n"
            + "    <rdf:Alt>\n"
            + "     <rdf:li xml:lang=\"x-default\">Description text\nwith a newline kept.</rdf:li>\n"
            + "    </rdf:Alt>\n"
            + "   </dc:description>\n"
            + "   <pdf:Producer>FatXmpProducer  1.0</pdf:Producer>\n"
            + "   <xmp:CreatorTool>FatXmpTool</xmp:CreatorTool>\n"
            + "  </rdf:Description>\n"
            + " </rdf:RDF>\n"
            + "</x:xmpmeta>\n" + " ".repeat(2000) + "\n<?xpacket end=\"w\"?>\n";

    private static final String ORPHAN_XMP = PRETTY_XMP.replace("FatXmpProducer", "OrphanProducer");

    private static final String VARIANT_XMP = PRETTY_XMP.replaceAll(">\\s+<", "><")
            .replace("xmlns:dc=", "  xmlns:dc=").replace("</x:xmpmeta>", "</x:xmpmeta>\n\n");

    static byte[] synthInput() {
        RawPdf pdf = new RawPdf();
        pdf.add("<</Type/Catalog/Pages 2 0 R/Metadata 5 0 R>>");
        pdf.add("<</Type/Pages/Kids[3 0 R 4 0 R]/Count 2>>");
        pdf.add("<</Type/Page/Parent 2 0 R/MediaBox[0 0 612 792]/Metadata 6 0 R>>");
        pdf.add("<</Type/Page/Parent 2 0 R/MediaBox[0 0 612 792]/Metadata 7 0 R>>");
        pdf.add(RawPdf.stream("/Type/Metadata/Subtype/XML", PRETTY_XMP.getBytes(StandardCharsets.UTF_8)));
        pdf.add(RawPdf.stream("/Type/Metadata/Subtype/XML", PRETTY_XMP.getBytes(StandardCharsets.UTF_8)));
        pdf.add(RawPdf.stream("/Type/Metadata/Subtype/XML", VARIANT_XMP.getBytes(StandardCharsets.UTF_8)));
        pdf.add(RawPdf.stream("/Type/Metadata/Subtype/XML", ORPHAN_XMP.getBytes(StandardCharsets.UTF_8)));
        return pdf.bytes();
    }

    @Test
    void committedSynthInputIsTheOneThisBuilderMakes() throws Exception {
        assertArrayEquals(synthInput(), resource("input.pdf"));
    }

    @Test
    void committedSynthOutputIsSmallerAndKeepsEveryProperty() throws Exception {
        byte[] input = resource("input.pdf");
        byte[] output = resource("output.pdf");
        assertTrue(output.length < input.length / 2,
                "output.pdf (" + output.length + ") should be under half of input.pdf (" + input.length + ")");
        try (PDDocument in = Loader.loadPDF(input); PDDocument out = Loader.loadPDF(output)) {
            assertEquals(canonical(decoded(catalogMetadata(in))), canonical(decoded(catalogMetadata(out))),
                    "catalog XMP");
            assertEquals(canonical(decoded(pageMetadata(in, 0))), canonical(decoded(pageMetadata(out, 0))),
                    "page 1 XMP");
            assertEquals(canonical(decoded(pageMetadata(in, 1))), canonical(decoded(pageMetadata(out, 1))),
                    "page 2 XMP");
            assertEquals(2, metadataStreams(out).size(), "catalog plus one shared page stream");
            assertTrue(metadataStreams(in).stream()
                    .map(XmpTrimTest::decodedText).anyMatch(t -> t.contains("OrphanProducer")),
                    "the input really carries the orphan");
            assertTrue(metadataStreams(out).stream()
                    .map(XmpTrimTest::decodedText).noneMatch(t -> t.contains("OrphanProducer")),
                    "the orphan is gone from the output");
            assertTrue(decodedText(pageMetadata(out, 0)).contains(TITLE), "title text is byte-identical");
        }
    }

    @Test
    void optimizingTheSynthInputCompactsMergesAndPrunes() throws Exception {
        Path in = dir.resolve("in.pdf");
        Files.write(in, resource("input.pdf"));
        Path out = dir.resolve("out.pdf");
        PdfOptimizer.Result result = PdfOptimizer.optimize(in, out, PdfOptimizer.Options.defaults());

        assertTrue(result.rewritten());
        assertTrue(result.outputBytes() < result.inputBytes() / 2, () -> "result: " + result);
        try (PDDocument before = Loader.loadPDF(Files.readAllBytes(in));
                PDDocument after = Loader.loadPDF(Files.readAllBytes(out))) {
            assertNull(catalogMetadata(after).getDictionaryObject(COSName.FILTER),
                    "the catalog stream stays unfiltered");
            assertEquals(COSName.FLATE_DECODE, pageMetadata(after, 0).getDictionaryObject(COSName.FILTER));
            assertEquals(pageMetadata(after, 0).getKey(), pageMetadata(after, 1).getKey(),
                    "whitespace variants of one packet share a single stream");
            assertEquals(2, metadataStreams(after).size());
            assertEquals(canonical(decoded(catalogMetadata(before))), canonical(decoded(catalogMetadata(after))));
            assertEquals(canonical(decoded(pageMetadata(before, 0))), canonical(decoded(pageMetadata(after, 0))));
            String page = decodedText(pageMetadata(after, 0));
            assertFalse(page.contains(">\n<"), "no serialisation whitespace is left between elements");
            assertTrue(page.contains(TITLE));
            assertTrue(metadataStreams(after).stream().map(XmpTrimTest::decodedText)
                    .noneMatch(t -> t.contains("OrphanProducer")));
        }
    }

    @Test
    void pdfaWhitespaceVariantsMergeIntoOneUnfilteredStream() throws Exception {
        String pdfa = PRETTY_XMP.replace("xmlns:xmp=\"http://ns.adobe.com/xap/1.0/\">",
                "xmlns:xmp=\"http://ns.adobe.com/xap/1.0/\" xmlns:pdfaid=\"http://www.aiim.org/pdfa/ns/id/\">")
                .replace("</rdf:Description>", "<pdfaid:part>2</pdfaid:part>"
                        + "<pdfaid:conformance>B</pdfaid:conformance></rdf:Description>");
        String variant = pdfa.replaceAll(">\\s+<", "><");
        RawPdf pdf = new RawPdf();
        pdf.add("<</Type/Catalog/Pages 2 0 R/Metadata 4 0 R>>");
        pdf.add("<</Type/Pages/Kids[3 0 R]/Count 1>>");
        pdf.add("<</Type/Page/Parent 2 0 R/MediaBox[0 0 612 792]/Metadata 5 0 R>>");
        pdf.add(RawPdf.stream("/Type/Metadata/Subtype/XML", pdfa.getBytes(StandardCharsets.UTF_8)));
        pdf.add(RawPdf.stream("/Type/Metadata/Subtype/XML", variant.getBytes(StandardCharsets.UTF_8)));
        Path in = dir.resolve("pdfa.pdf");
        Files.write(in, pdf.bytes());
        Path out = dir.resolve("pdfa-out.pdf");
        PdfOptimizer.optimize(in, out, PdfOptimizer.Options.defaults().alwaysRewrite(true));

        try (PDDocument doc = Loader.loadPDF(Files.readAllBytes(out))) {
            assertEquals(1, metadataStreams(doc).size(), "one shared metadata stream");
            assertEquals(catalogMetadata(doc).getKey(), pageMetadata(doc, 0).getKey());
            assertNull(catalogMetadata(doc).getDictionaryObject(COSName.FILTER));
            assertEquals(canonical(bytes(pdfa)), canonical(decoded(catalogMetadata(doc))));
            assertTrue(decodedText(catalogMetadata(doc)).contains("<pdfaid:part>2</pdfaid:part>"));
        }
    }

    @Test
    void compactionKeepsTextValuesCommentsAndCdataByteForByte() {
        String input = "<a  b = \" keep  these \"\n c='also  kept' > lead  text\nnext <b>inner"
                + "  text</b> tail </a ><!-- a <tag>  kept --><![CDATA[  keep  <this>  ]]>";
        String expected = "<a b = \" keep  these \" c='also  kept'> lead  text\nnext <b>inner"
                + "  text</b> tail </a><!-- a <tag>  kept --><![CDATA[  keep  <this>  ]]>";
        assertEquals(expected, text(Xmp.compact(bytes(input))));
    }

    @Test
    void compactionCollapsesTagWhitespaceAndDropsEmptyElementSpace() {
        assertEquals("<br/><img src = \"x\"/>",
                text(Xmp.compact(bytes("<br  />  <img\n src = \"x\"\n/>"))));
        assertEquals("<a><b>x</b></a>", text(Xmp.compact(bytes("<a>\n  <b>x</b>\n</a>"))));
    }

    @Test
    void compactionKeepsWhitespaceOnlyTextInsideLeafElements() {
        // Whitespace between element tags is serialisation only and still drops...
        assertEquals("<a><b>x</b><c>y</c></a>",
                text(Xmp.compact(bytes("<a>\n  <b>x</b>   <c>y</c>\n</a>"))));
        // ...but whitespace-only text that is the sole content of a leaf element may be the
        // value itself, so it is kept byte for byte.
        assertEquals("<a><b>   </b><c> </c></a>",
                text(Xmp.compact(bytes("<a>\n <b>   </b> <c> </c>\n</a>"))));
        assertEquals("<a>  </a>", text(Xmp.compact(bytes("<a>  </a>"))));
    }

    @Test
    void compactionHonoursXmlSpacePreserve() {
        String input = "<a xml:space=\"preserve\"> <b> </b> </a>";
        assertSameBytes(input);
        String inherited = "<a xml:space=\"preserve\"><b>  </b></a>";
        assertSameBytes(inherited);
    }

    @Test
    void compactionLeavesUnsafePacketsAlone() {
        byte[] utf16 = "<x:xmpmeta/>".getBytes(StandardCharsets.UTF_16);
        assertSame(utf16, Xmp.compact(utf16));
        assertSameBytes("<?xml version=\"1.0\"?><!DOCTYPE x [ <!ENTITY e \"v\"> ]><x/>");
        assertSameBytes("<x:xmpmeta><rdf:RDF");
        assertSameBytes("<x><!-- never closed");
        String tight = "<x:xmpmeta xmlns:x=\"adobe:ns:meta/\"><rdf:RDF/></x:xmpmeta>";
        assertSameBytes(tight);
    }

    private static void assertSameBytes(String packet) {
        byte[] bytes = bytes(packet);
        assertSame(bytes, Xmp.compact(bytes), packet);
    }

    private static byte[] resource(String name) throws Exception {
        try (InputStream in = XmpTrimTest.class.getResourceAsStream("/synth/xmp-trim/" + name)) {
            assertTrue(in != null, "missing test resource " + name);
            return in.readAllBytes();
        }
    }

    private static COSStream catalogMetadata(PDDocument doc) {
        return (COSStream) doc.getDocumentCatalog().getCOSObject().getDictionaryObject(COSName.METADATA);
    }

    private static COSStream pageMetadata(PDDocument doc, int page) {
        return (COSStream) doc.getPage(page).getCOSObject().getDictionaryObject(COSName.METADATA);
    }

    private static List<COSStream> metadataStreams(PDDocument doc) {
        List<COSStream> found = new ArrayList<>();
        for (COSObject ref : doc.getDocument().getXrefTable().keySet().stream()
                .map(k -> doc.getDocument().getObjectFromPool(k)).toList()) {
            if (ref.getObject() instanceof COSStream s && COSName.METADATA.equals(s.getCOSName(COSName.TYPE))) {
                found.add(s);
            }
        }
        return found;
    }

    private static byte[] decoded(COSStream stream) throws Exception {
        try (InputStream in = stream.createInputStream()) {
            return in.readAllBytes();
        }
    }

    private static String decodedText(COSStream stream) {
        try {
            return new String(decoded(stream), StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    private static byte[] bytes(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    private static String text(byte[] bytes) {
        return new String(bytes, StandardCharsets.UTF_8);
    }

    private static String canonical(byte[] xmp) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        factory.setXIncludeAware(false);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        org.w3c.dom.Document doc = factory.newDocumentBuilder().parse(new ByteArrayInputStream(xmp));
        StringBuilder out = new StringBuilder();
        canonical(doc, out);
        return out.toString();
    }

    private static void canonicalChildren(Node parent, StringBuilder out) {
        for (int i = 0; i < parent.getChildNodes().getLength(); i++) {
            canonical(parent.getChildNodes().item(i), out);
        }
    }

    private static void canonical(Node node, StringBuilder out) {
        switch (node.getNodeType()) {
            case Node.DOCUMENT_NODE -> canonicalChildren(node, out);
            case Node.ELEMENT_NODE -> {
                out.append('<').append(node.getNodeName());
                Map<String, String> attributes = new TreeMap<>();
                NamedNodeMap map = node.getAttributes();
                for (int i = 0; i < map.getLength(); i++) {
                    Node attribute = map.item(i);
                    attributes.put(attribute.getNodeName(), attribute.getNodeValue());
                }
                attributes.forEach((name, value) -> out.append(' ').append(name).append("=\"")
                        .append(value).append('"'));
                out.append('>');
                canonicalChildren(node, out);
                out.append("</").append(node.getNodeName()).append('>');
            }
            case Node.TEXT_NODE -> {
                if (!node.getNodeValue().isBlank()) {
                    out.append('[').append(node.getNodeValue()).append(']');
                }
            }
            case Node.CDATA_SECTION_NODE -> out.append('[').append(node.getNodeValue()).append(']');
            case Node.PROCESSING_INSTRUCTION_NODE -> out.append("<?").append(node.getNodeName()).append(' ')
                    .append(node.getNodeValue().replaceAll("\\s+", " ").trim()).append("?>");
            case Node.COMMENT_NODE -> out.append("<!--").append(node.getNodeValue()).append("-->");
            default -> {
            }
        }
    }
}

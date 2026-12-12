package stirling.software.officeconvert.pdfa;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSString;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFontFactory;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Repository-deposit shapes found by sweeping the veraPDF corpus fail files through the converter:
 * a trailer {@code /ID} of two empty strings, an extension-schema entry with no
 * {@code pdfaSchema:namespaceURI}, and a text string ending in an incomplete two-byte code.
 * They used to slip through (empty ID preserved, veraPDF 6.1.3-1; incomplete code read as the
 * .notdef glyph, 6.2.11.4.1-2/6.2.11.5-1/6.2.11.8-1) or crash the conversion (null namespace
 * tested against an immutable set).
 */
class RepositoryDepositTest {

    @TempDir
    Path dir;

    @Test
    void emptyTrailerIdStringsAreReplaced() throws Exception {
        RawPdf r = RawPdf.page(RawPdf.helvetica(),
                "/Artifact BMC BT /F1 14 Tf 72 780 Td (Deposit copy) Tj ET EMC");
        r.trailerExtra = "/ID[<><>]";
        Path in = Hostile.write(dir, "empty-id", r);
        for (PdfALevel level : new PdfALevel[] {PdfALevel.A1B, PdfALevel.A2B}) {
            Path out = dir.resolve("empty-id-" + level + ".pdf");
            PdfToPdfA.convert(in, out, PdfToPdfA.Options.defaults().level(level));
            VeraPdf.assertCompliant(out, level);
            try (PDDocument d = Loader.loadPDF(out.toFile())) {
                COSArray id = d.getDocument().getDocumentID();
                assertEquals(2, id.size());
                assertTrue(((COSString) id.getObject(0)).getBytes().length > 0);
                assertTrue(((COSString) id.getObject(1)).getBytes().length > 0);
            }
        }
    }

    @Test
    void extensionSchemaWithoutNamespaceUriDoesNotCrashConversion() throws Exception {
        String xmp = "<?xpacket begin='\uFEFF' id='W5M0MpCehiHzreSzNTczkc9d'?>"
                + "<x:xmpmeta xmlns:x='adobe:ns:meta/'><rdf:RDF xmlns:rdf='http://www.w3.org/1999/02/22-rdf-syntax-ns#'>"
                + "<rdf:Description rdf:about='' xmlns:pdfaExtension='http://www.aiim.org/pdfa/ns/extension/'"
                + " xmlns:pdfaSchema='http://www.aiim.org/pdfa/ns/schema#'"
                + " xmlns:pdfaProperty='http://www.aiim.org/pdfa/ns/property#'>"
                + "<pdfaExtension:schemas><rdf:Bag><rdf:li rdf:parseType='Resource'>"
                + "<pdfaSchema:prefix>ex</pdfaSchema:prefix>"
                + "<pdfaSchema:schema>Broken extension schema</pdfaSchema:schema>"
                + "<pdfaSchema:property><rdf:Seq><rdf:li rdf:parseType='Resource'>"
                + "<pdfaProperty:name>property1</pdfaProperty:name>"
                + "<pdfaProperty:valueType>Text</pdfaProperty:valueType>"
                + "<pdfaProperty:category>internal</pdfaProperty:category>"
                + "<pdfaProperty:description>Undescribed</pdfaProperty:description>"
                + "</rdf:li></rdf:Seq></pdfaSchema:property>"
                + "</rdf:li></rdf:Bag></pdfaExtension:schemas></rdf:Description>"
                + "<rdf:Description rdf:about='' xmlns:ex='urn:example:thesis#'>"
                + "<ex:property1>value</ex:property1></rdf:Description>"
                + "</rdf:RDF></x:xmpmeta><?xpacket end='w'?>";
        RawPdf r = RawPdf.page("", "0 0 1 rg 10 10 50 50 re f");
        r.add(RawPdf.stream("/Type/Metadata/Subtype/XML", xmp));
        r.set(1, "<</Type/Catalog/Pages 2 0 R/Metadata 5 0 R>>");
        Path in = Hostile.write(dir, "broken-extension-schema", r);
        Path out = dir.resolve("broken-extension-schema-out.pdf");
        PdfToPdfA.Result result = PdfToPdfA.convert(in, out, PdfToPdfA.Options.defaults());
        VeraPdf.assertCompliant(out, PdfALevel.A2B);
        try (PDDocument d = Loader.loadPDF(out.toFile())) {
            String converted = new String(d.getDocumentCatalog().getMetadata().toByteArray(),
                    StandardCharsets.UTF_8);
            assertTrue(converted.contains("<pdfaid:part>2</pdfaid:part>"), converted);
            assertTrue(result.unverified().isEmpty(), result.unverified().toString());
        }
    }

    @Test
    void trailingIncompleteCodeInTwoByteFontIsRemoved() throws Exception {
        Path in = dir.resolve("incomplete-code.pdf");
        try (PDDocument d = new PDDocument()) {
            PDPage page = Samples.page(d);
            COSDictionary type0 = new COSDictionary();
            type0.setItem(COSName.TYPE, COSName.FONT);
            type0.setItem(COSName.SUBTYPE, COSName.TYPE0);
            type0.setName(COSName.BASE_FONT, "ArialMT");
            type0.setItem(COSName.ENCODING, COSName.IDENTITY_H);
            COSDictionary cid = new COSDictionary();
            cid.setItem(COSName.TYPE, COSName.FONT);
            cid.setItem(COSName.SUBTYPE, COSName.CID_FONT_TYPE2);
            cid.setName(COSName.BASE_FONT, "ArialMT");
            COSDictionary info = new COSDictionary();
            info.setString(COSName.REGISTRY, "Adobe");
            info.setString(COSName.ORDERING, "Identity");
            info.setInt(COSName.SUPPLEMENT, 0);
            cid.setItem(COSName.CIDSYSTEMINFO, info);
            COSDictionary fd = new COSDictionary();
            fd.setItem(COSName.TYPE, COSName.FONT_DESC);
            fd.setName(COSName.FONT_NAME, "ArialMT");
            fd.setInt(COSName.FLAGS, 32);
            fd.setItem(COSName.FONT_BBOX, new PDRectangle(-665, -325, 2665, 1365).getCOSArray());
            fd.setInt(COSName.ITALIC_ANGLE, 0);
            fd.setInt(COSName.ASCENT, 905);
            fd.setInt(COSName.DESCENT, -212);
            fd.setInt(COSName.CAP_HEIGHT, 716);
            fd.setInt(COSName.STEM_V, 80);
            cid.setItem(COSName.FONT_DESC, fd);
            cid.setInt(COSName.DW, 556);
            COSArray desc = new COSArray();
            desc.add(cid);
            type0.setItem(COSName.DESCENDANT_FONTS, desc);
            String cmap = "/CIDInit /ProcSet findresource begin 12 dict begin begincmap /CMapName /U def "
                    + "1 begincodespacerange <0000> <FFFF> endcodespacerange 2 beginbfchar\n"
                    + "<0064> <0041>\n<0065> <0042>\n"
                    + "endbfchar endcmap CMapName currentdict /CMap defineresource pop end end";
            PDStream tu = new PDStream(d);
            try (var o = tu.createOutputStream()) {
                o.write(cmap.getBytes(StandardCharsets.UTF_8));
            }
            type0.setItem(COSName.TO_UNICODE, tu);
            PDResources resources = new PDResources();
            resources.put(COSName.getPDFName("F1"), PDFontFactory.createFont(type0));
            page.setResources(resources);
            Samples.raw(page, d, "BT /F1 14 Tf 50 780 Td <00640065> Tj (#) Tj ET");
            d.save(in.toFile());
        }
        Path out = dir.resolve("incomplete-code-out.pdf");
        PdfToPdfA.Result result = PdfToPdfA.convert(in, out, PdfToPdfA.Options.defaults());
        VeraPdf.assertCompliant(out, PdfALevel.A2B);
        assertTrue(result.warnings().stream().anyMatch(w -> w.contains("incomplete")),
                result.warnings().toString());
        assertTrue(result.unverified().isEmpty(), result.unverified().toString());
        try (PDDocument d = Loader.loadPDF(out.toFile())) {
            String text = new org.apache.pdfbox.text.PDFTextStripper().getText(d);
            assertTrue(text.contains("AB"), text);
        }
    }
}

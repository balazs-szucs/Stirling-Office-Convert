package stirling.software.officeconvert.pdfa;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class XmpPacketRepairTest {

    @TempDir
    Path dir;

    @Test
    void damagedCatalogPacketFramingIsSalvaged() throws Exception {
        String base = packet("SalvageMe");
        String[][] variants = {
            {"truncated-after-description",
                base.substring(0, base.indexOf("</rdf:Description>") + "</rdf:Description>".length()),
                "SalvageMe", "Copyright ACME"},
            {"truncated-mid-title", base.substring(0, base.indexOf("SalvageMe") + 4), "Salv", null},
            {"garbage-after-end", base + "JUNKJUNK", "SalvageMe", "Copyright ACME"},
            {"nul-padding-after-end", base + "\u0000".repeat(100), "SalvageMe", "Copyright ACME"},
            {"two-packets", packet("FirstPacket") + packet("SecondPacket"), "FirstPacket", "Copyright ACME"},
            {"leading-garbage", "GARBAGE" + base, "SalvageMe", "Copyright ACME"},
            {"broken-begin-pi", base.replace("id='W5M0MpCehiHzreSzNTczkc9d'?>", "id='W5M0MpCehiHzreSzNTczkc9d'>"),
                "SalvageMe", "Copyright ACME"},
            {"broken-end-pi", base.replace("<?xpacket end='w'?>", "<?xpacket end='w'>"), "SalvageMe",
                "Copyright ACME"},
        };
        for (String[] variant : variants) {
            RawPdf pdf = RawPdf.page("", "");
            pdf.add(RawPdf.stream("/Type/Metadata/Subtype/XML", variant[1]));
            pdf.set(1, "<</Type/Catalog/Pages 2 0 R/Metadata 5 0 R>>");
            Path out = dir.resolve(variant[0] + ".pdf");
            PdfToPdfA.convert(Hostile.write(dir, variant[0], pdf), out,
                    PdfToPdfA.Options.defaults().level(PdfALevel.A2B));
            VeraPdf.assertCompliant(out, PdfALevel.A2B);
            try (PDDocument doc = Loader.loadPDF(out.toFile())) {
                String xmp = new String(doc.getDocumentCatalog().getMetadata().toByteArray(),
                        StandardCharsets.UTF_8);
                assertTrue(xmp.contains(variant[2]), variant[0] + ": " + xmp);
                if (variant[3] != null) {
                    assertTrue(xmp.contains(variant[3]), variant[0] + ": " + xmp);
                }
                if (variant[0].equals("two-packets")) {
                    assertFalse(xmp.contains("SecondPacket"), xmp);
                }
            }
        }
    }

    @Test
    void damagedPagePacketFramingIsRepairedInsteadOfDropped() throws Exception {
        String base = pagePacket("PageKeep");
        String utf16 = new String(
                ("<?xpacket begin='\uFEFF' id='W5M0MpCehiHzreSzNTczkc9d'?>"
                        + "<x:xmpmeta xmlns:x='adobe:ns:meta/'><rdf:RDF xmlns:rdf='" + XmpCarryOver.RDF + "'>"
                        + "<rdf:Description rdf:about='' xmlns:dc='http://purl.org/dc/elements/1.1/'>"
                        + "<dc:title><rdf:Alt><rdf:li xml:lang='x-default'>PageKeep</rdf:li></rdf:Alt></dc:title>"
                        + "</rdf:Description></rdf:RDF></x:xmpmeta><?xpacket end='w'?>")
                        .getBytes(StandardCharsets.UTF_16BE),
                StandardCharsets.ISO_8859_1);
        String[][] variants = {
            {"page-truncated",
                base.substring(0, base.indexOf("</rdf:Description>") + "</rdf:Description>".length()),
                "PageKeep"},
            {"page-nul-padding", base + "\u0000".repeat(50), "PageKeep"},
            {"page-garbage-after-end", base + "JUNK", "PageKeep"},
            {"page-two-packets", pagePacket("PageFirst") + pagePacket("PageSecond"), "PageFirst"},
            {"page-utf16", "\u00FE\u00FF" + utf16, "PageKeep"},
        };
        for (String[] variant : variants) {
            RawPdf pdf = RawPdf.page(RawPdf.helvetica(), "BT /F1 12 Tf 50 700 Td (Metadata) Tj ET");
            pdf.add(RawPdf.stream("/Type/Metadata/Subtype/XML", variant[1]));
            pdf.set(3, "<</Type/Page/Parent 2 0 R/MediaBox[0 0 595 842]/Resources<<" + RawPdf.helvetica()
                    + ">>/Contents 4 0 R/Metadata 5 0 R>>");
            Path out = dir.resolve(variant[0] + ".pdf");
            PdfToPdfA.convert(Hostile.write(dir, variant[0], pdf), out,
                    PdfToPdfA.Options.defaults().level(PdfALevel.A2B));
            VeraPdf.assertCompliant(out, PdfALevel.A2B);
            try (PDDocument doc = Loader.loadPDF(out.toFile())) {
                COSStream meta = (COSStream) doc.getPage(0).getCOSObject().getDictionaryObject(COSName.METADATA);
                assertNotNull(meta, variant[0]);
                String xmp;
                try (var in = meta.createInputStream()) {
                    xmp = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                }
                assertTrue(xmp.contains(variant[2]), variant[0] + ": " + xmp);
                if (variant[0].equals("page-two-packets")) {
                    assertFalse(xmp.contains("PageSecond"), xmp);
                }
            }
        }
    }

    @Test
    void arrayCatalogMetadataIsReadAndDoctypePacketsStayRejected() throws Exception {
        RawPdf array = RawPdf.page("", "");
        array.add(RawPdf.stream("/Type/Metadata/Subtype/XML", packet("ArrayTitle")));
        array.add(RawPdf.stream("/Type/Metadata/Subtype/XML", packet("SecondArray")));
        array.set(1, "<</Type/Catalog/Pages 2 0 R/Metadata[5 0 R 6 0 R]>>");
        Path arrayOut = dir.resolve("array.pdf");
        PdfToPdfA.convert(Hostile.write(dir, "array", array), arrayOut,
                PdfToPdfA.Options.defaults().level(PdfALevel.A2B));
        VeraPdf.assertCompliant(arrayOut, PdfALevel.A2B);
        try (PDDocument doc = Loader.loadPDF(arrayOut.toFile())) {
            String xmp = new String(doc.getDocumentCatalog().getMetadata().toByteArray(), StandardCharsets.UTF_8);
            assertTrue(xmp.contains("ArrayTitle"), xmp);
        }

        RawPdf pageArray = RawPdf.page(RawPdf.helvetica(), "BT /F1 12 Tf 50 700 Td (Metadata) Tj ET");
        pageArray.add(RawPdf.stream("/Type/Metadata/Subtype/XML", pagePacket("PageKeep")));
        pageArray.set(3, "<</Type/Page/Parent 2 0 R/MediaBox[0 0 595 842]/Resources<<" + RawPdf.helvetica()
                + ">>/Contents 4 0 R/Metadata[5 0 R]>>");
        Path pageArrayOut = dir.resolve("page-array.pdf");
        PdfToPdfA.convert(Hostile.write(dir, "page-array", pageArray), pageArrayOut,
                PdfToPdfA.Options.defaults().level(PdfALevel.A2B));
        VeraPdf.assertCompliant(pageArrayOut, PdfALevel.A2B);
        try (PDDocument doc = Loader.loadPDF(pageArrayOut.toFile())) {
            Object entry = doc.getPage(0).getCOSObject().getDictionaryObject(COSName.METADATA);
            assertTrue(entry instanceof COSStream, String.valueOf(entry));
            String xmp;
            try (var in = ((COSStream) entry).createInputStream()) {
                xmp = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            }
            assertTrue(xmp.contains("PageKeep"), xmp);
        }

        RawPdf doctype = RawPdf.page("", "");
        doctype.add(RawPdf.stream("/Type/Metadata/Subtype/XML",
                "<?xml version='1.0'?><!DOCTYPE x [<!ENTITY e 'BOOM'>]>" + packet("DoctypeTitle")));
        doctype.set(1, "<</Type/Catalog/Pages 2 0 R/Metadata 5 0 R>>");
        Path doctypeOut = dir.resolve("doctype.pdf");
        PdfToPdfA.convert(Hostile.write(dir, "doctype", doctype), doctypeOut,
                PdfToPdfA.Options.defaults().level(PdfALevel.A2B));
        VeraPdf.assertCompliant(doctypeOut, PdfALevel.A2B);
        try (PDDocument doc = Loader.loadPDF(doctypeOut.toFile())) {
            String xmp = new String(doc.getDocumentCatalog().getMetadata().toByteArray(), StandardCharsets.UTF_8);
            assertFalse(xmp.contains("DoctypeTitle"), xmp);
        }
    }

    private static String packet(String title) {
        return "<?xpacket begin='\uFEFF' id='W5M0MpCehiHzreSzNTczkc9d'?>"
                + "<x:xmpmeta xmlns:x='adobe:ns:meta/'><rdf:RDF xmlns:rdf='" + XmpCarryOver.RDF + "'>"
                + "<rdf:Description rdf:about='' xmlns:dc='http://purl.org/dc/elements/1.1/'>"
                + "<dc:title><rdf:Alt><rdf:li xml:lang='x-default'>" + title + "</rdf:li></rdf:Alt></dc:title>"
                + "<dc:rights><rdf:Alt><rdf:li xml:lang='x-default'>Copyright ACME</rdf:li></rdf:Alt></dc:rights>"
                + "</rdf:Description>"
                + "<rdf:Description rdf:about='' xmlns:xmp='http://ns.adobe.com/xap/1.0/'"
                + " xmlns:xmpMM='http://ns.adobe.com/xap/1.0/mm/'>"
                + "<xmp:Label>blue</xmp:Label><xmpMM:DocumentID>uuid:fd35-1</xmpMM:DocumentID>"
                + "</rdf:Description></rdf:RDF></x:xmpmeta><?xpacket end='w'?>";
    }

    private static String pagePacket(String title) {
        return "<?xpacket begin='\uFEFF' id='W5M0MpCehiHzreSzNTczkc9d'?>"
                + "<x:xmpmeta xmlns:x='adobe:ns:meta/'><rdf:RDF xmlns:rdf='" + XmpCarryOver.RDF + "'>"
                + "<rdf:Description rdf:about='' xmlns:dc='http://purl.org/dc/elements/1.1/'>"
                + "<dc:title><rdf:Alt><rdf:li xml:lang='x-default'>" + title + "</rdf:li></rdf:Alt></dc:title>"
                + "</rdf:Description></rdf:RDF></x:xmpmeta><?xpacket end='w'?>";
    }
}

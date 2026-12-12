package stirling.software.officeconvert.pdfa;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Field-level survival across the PDF/A rewrite: duplicates, author lists, broken packets and,
 * at PDF/A-4, custom Info entries that would otherwise vanish with the Info dictionary. */
class MetadataFidelityTest {

    @TempDir
    Path dir;

    @Test
    void duplicatedTitleDescriptionKeepsFirstTypedOccurrenceAndItsLanguages() throws Exception {
        String xmp = packet("<dc:title><rdf:Alt><rdf:li xml:lang='x-default'>XMP Title</rdf:li>"
                + "<rdf:li xml:lang='fr'>Titre FR</rdf:li></rdf:Alt></dc:title>")
                .replace("</rdf:RDF>", "<rdf:Description rdf:about='' xmlns:dc='" + XmpProperties.DC + "'>"
                        + "<dc:title><rdf:Alt><rdf:li xml:lang='x-default'>Duplicate Loses</rdf:li></rdf:Alt></dc:title>"
                        + "</rdf:Description></rdf:RDF>");
        Path in = Hostile.write(dir, "dup", pdf(xmp, "<</Title(Info Title)>>"));
        Path out = dir.resolve("dup.pdf");
        PdfToPdfA.convert(in, out, PdfToPdfA.Options.defaults().level(PdfALevel.A2B));
        VeraPdf.assertCompliant(out, PdfALevel.A2B);
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            assertEquals("Info Title", doc.getDocumentInformation().getTitle());
            String converted = xmpOf(doc);
            assertTrue(converted.contains("Titre FR"), converted);
            assertFalse(converted.contains("Duplicate Loses"), converted);
            var xml = XmpCarryOver.parse(converted.getBytes(StandardCharsets.UTF_8));
            assertEquals(1, xml.getElementsByTagNameNS(XmpProperties.DC, "title").getLength());
        }
        // Without Info, the first description fills the Info title instead of dropping it.
        Path in2 = Hostile.write(dir, "dup2", pdf(xmp, null));
        Path out2 = dir.resolve("dup2.pdf");
        PdfToPdfA.convert(in2, out2, PdfToPdfA.Options.defaults().level(PdfALevel.A2B));
        VeraPdf.assertCompliant(out2, PdfALevel.A2B);
        try (PDDocument doc = Loader.loadPDF(out2.toFile())) {
            assertEquals("XMP Title", doc.getDocumentInformation().getTitle());
        }
    }

    @Test
    void infoAuthorAndXmpCreatorsBecomeSeparateSeqEntries() throws Exception {
        String xmp = packet("<dc:creator><rdf:Seq><rdf:li>XMP One</rdf:li><rdf:li>Bob</rdf:li></rdf:Seq></dc:creator>");
        Path in = Hostile.write(dir, "authors", pdf(xmp, "<</Author(Info Author; Second)>>"));
        Path out = dir.resolve("authors.pdf");
        PdfToPdfA.convert(in, out, PdfToPdfA.Options.defaults().level(PdfALevel.A2B));
        VeraPdf.assertCompliant(out, PdfALevel.A2B);
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            assertEquals("Info Author; Second; Bob", doc.getDocumentInformation().getAuthor());
            String converted = xmpOf(doc);
            assertFalse(converted.contains("XMP One"), converted);
            var xml = XmpCarryOver.parse(converted.getBytes(StandardCharsets.UTF_8));
            var creators = xml.getElementsByTagNameNS(XmpProperties.DC, "creator");
            assertEquals(1, creators.getLength());
            var items = XmpCarryOver.children(XmpCarryOver.children(creators.item(0)).getFirst());
            assertEquals(3, items.size());
            assertEquals("Info Author", items.get(0).getTextContent());
            assertEquals("Second", items.get(1).getTextContent());
            assertEquals("Bob", items.get(2).getTextContent());
        }
    }

    @Test
    void pdfa1CollapsesCreatorsIntoTheSingleInfoAuthorEntry() throws Exception {
        // ISO 19005-1, 6.7.3: at PDF/A-1 dc:creator must hold exactly one entry equal to the
        // Info Author (the "; "-joined string), unlike parts 2+ keeping one Seq entry each.
        String xmp = packet("<dc:creator><rdf:Seq><rdf:li>XMP One</rdf:li><rdf:li>Bob</rdf:li></rdf:Seq></dc:creator>");
        Path in = Hostile.write(dir, "authors1", pdf(xmp, "<</Author(Info Author; Second)>>"));
        Path out = dir.resolve("authors1.pdf");
        PdfToPdfA.convert(in, out, PdfToPdfA.Options.defaults().level(PdfALevel.A1B));
        VeraPdf.assertCompliant(out, PdfALevel.A1B);
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            assertEquals("Info Author; Second; Bob", doc.getDocumentInformation().getAuthor());
            String converted = xmpOf(doc);
            var xml = XmpCarryOver.parse(converted.getBytes(StandardCharsets.UTF_8));
            var creators = xml.getElementsByTagNameNS(XmpProperties.DC, "creator");
            assertEquals(1, creators.getLength());
            var items = XmpCarryOver.children(XmpCarryOver.children(creators.item(0)).getFirst());
            assertEquals(1, items.size());
            assertEquals("Info Author; Second; Bob", items.get(0).getTextContent());
        }
    }

    @Test
    void forbiddenXmlCharacterDoesNotDiscardTheWholePacket() throws Exception {
        String xmp = packet("<photoshop:City>Bad\u0001City</photoshop:City>")
                .replace("</rdf:RDF>", "<rdf:Description rdf:about='' xmlns:xmpMM='" + XmpProperties.MM + "'>"
                        + "<xmpMM:DocumentID>uuid:doc-1</xmpMM:DocumentID></rdf:Description></rdf:RDF>");
        Path in = Hostile.write(dir, "broken", pdf(xmp, "<</Title(Info Title)>>"));
        Path out = dir.resolve("broken.pdf");
        PdfToPdfA.convert(in, out, PdfToPdfA.Options.defaults().level(PdfALevel.A2B));
        VeraPdf.assertCompliant(out, PdfALevel.A2B);
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            String converted = xmpOf(doc);
            assertTrue(converted.contains("uuid:doc-1"), converted);
            assertTrue(converted.contains("City"), converted);
            assertFalse(converted.codePoints().anyMatch(cp -> cp < 0x20 && cp != 0x9 && cp != 0xA && cp != 0xD),
                    converted);
        }
    }

    @Test
    void pdfa4CarriesCustomInfoStringsIntoXmp() throws Exception {
        String info = "<</Title(T4)/CustomKey1(custom value)/ProjectCode(PRJ-9)/Count 42>>";
        Path in = Hostile.write(dir, "custom4", pdf(packet(""), info));
        Path out = dir.resolve("custom4.pdf");
        PdfToPdfA.convert(in, out, PdfToPdfA.Options.defaults().level(PdfALevel.A4));
        VeraPdf.assertCompliant(out, PdfALevel.A4);
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            String converted = xmpOf(doc);
            assertTrue(converted.contains("docinfo:CustomKey1"), converted);
            assertTrue(converted.contains("custom value"), converted);
            assertTrue(converted.contains("docinfo:ProjectCode"), converted);
            assertFalse(converted.contains("docinfo:Count"), converted);
        }
    }

    @Test
    void coreFieldsAndDatesSurviveAndFractionalSecondsTruncate() throws Exception {
        String xmp = packet("<xmp:CreateDate>2019-06-15T10:20:30.123456+02:00</xmp:CreateDate>");
        String info = "<</Title(T)/Author(A)/Subject(S)/Keywords(K)/Creator(C)/Producer(P)"
                + "/CreationDate(D:20190615102030+02'00')/ModDate(D:20200102030405Z)>>";
        Path in = Hostile.write(dir, "core", pdf(xmp, info));
        Path out = dir.resolve("core.pdf");
        PdfToPdfA.convert(in, out, PdfToPdfA.Options.defaults().level(PdfALevel.A2B));
        VeraPdf.assertCompliant(out, PdfALevel.A2B);
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            var documentInfo = doc.getDocumentInformation();
            assertEquals("T", documentInfo.getTitle());
            assertEquals("A", documentInfo.getAuthor());
            assertEquals("S", documentInfo.getSubject());
            assertEquals("K", documentInfo.getKeywords());
            assertEquals("C", documentInfo.getCreator());
            assertEquals("P", documentInfo.getProducer());
            assertEquals(2019, documentInfo.getCreationDate().get(java.util.Calendar.YEAR));
            String converted = xmpOf(doc);
            // PDF dates have no fractional seconds, so the XMP fraction cannot round-trip.
            assertTrue(converted.contains("<xmp:CreateDate>2019-06-15T10:20:30+02:00</xmp:CreateDate>"), converted);
        }
    }


    private static RawPdf pdf(String xmpBody, String info) {
        RawPdf pdf = RawPdf.page("", "");
        pdf.add(RawPdf.stream("/Type/Metadata/Subtype/XML", xmpBody));
        pdf.set(1, "<</Type/Catalog/Pages 2 0 R/Metadata 5 0 R>>");
        if (info != null) {
            pdf.add(info);
            pdf.trailerExtra += "/Info 6 0 R";
        }
        return pdf;
    }

    private static String packet(String properties) {
        return "<rdf:RDF xmlns:rdf='" + XmpCarryOver.RDF + "'><rdf:Description rdf:about=''"
                + " xmlns:dc='" + XmpProperties.DC + "' xmlns:xmp='" + XmpProperties.XMP + "' xmlns:pdf='"
                + XmpProperties.PDF + "' xmlns:photoshop='" + XmpProperties.PHOTOSHOP + "' xmlns:xmpMM='"
                + XmpProperties.MM + "'>" + properties + "</rdf:Description></rdf:RDF>";
    }

    private static String xmpOf(PDDocument doc) throws Exception {
        return new String(doc.getDocumentCatalog().getMetadata().toByteArray(), StandardCharsets.UTF_8);
    }
}

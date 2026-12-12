package stirling.software.officeconvert.pdfa;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class XmpOnlyMetadataTest {

    @TempDir
    Path dir;

    @Test
    void typedXmpValuesFillInfoAndKeepLanguageAlternativesAndHistory() throws Exception {
        RawPdf pdf = sample(false);
        Path input = Hostile.write(dir, "xmp-only", pdf);
        for (PdfALevel level : new PdfALevel[] {PdfALevel.A1B, PdfALevel.A2B}) {
            Path output = dir.resolve(level + ".pdf");
            PdfToPdfA.convert(input, output, PdfToPdfA.Options.defaults().level(level));
            VeraPdf.assertCompliant(output, level);
            try (PDDocument doc = Loader.loadPDF(output.toFile())) {
                var info = doc.getDocumentInformation();
                assertEquals("Title", info.getTitle());
                assertEquals("Alice; Bob", info.getAuthor());
                assertEquals("Description", info.getSubject());
                assertEquals("Camera", info.getCreator());
                assertEquals("False", info.getTrapped());
                assertEquals(2020, info.getCreationDate().get(java.util.Calendar.YEAR));
                String xmp = new String(doc.getDocumentCatalog().getMetadata().toByteArray(), StandardCharsets.UTF_8);
                for (String value : new String[] {"Titre", "Bob", "blue", "London", "saved", "2020-01-02"}) {
                    assertTrue(xmp.contains(value), xmp);
                }
                var xml = XmpCarryOver.parse(xmp.getBytes(StandardCharsets.UTF_8));
                assertEquals(1, xml.getElementsByTagNameNS(XmpProperties.DC, "title").getLength());
                assertEquals(1, xml.getElementsByTagNameNS("http://www.aiim.org/pdfa/ns/id/", "part").getLength());
            }
        }
    }

    @Test
    void infoValuesTakePrecedenceWhileOtherLanguagesAndCreatorsRemain() throws Exception {
        RawPdf pdf = sample(false);
        pdf.add("<</Title(Info title)/Author(Info author)>>");
        pdf.trailerExtra += "/Info 6 0 R";
        Path output = dir.resolve("info.pdf");
        PdfToPdfA.convert(Hostile.write(dir, "info", pdf), output, PdfToPdfA.Options.defaults());
        VeraPdf.assertCompliant(output, PdfALevel.A2B);
        try (PDDocument doc = Loader.loadPDF(output.toFile())) {
            String xmp = new String(doc.getDocumentCatalog().getMetadata().toByteArray(), StandardCharsets.UTF_8);
            assertTrue(xmp.contains("Info title") && xmp.contains("Info author") && xmp.contains("Titre")
                    && xmp.contains("Bob"), xmp);
            assertFalse(xmp.contains(">Alice<"), xmp);
        }
    }

    @Test
    void historyEventsKeepTheirPredefinedFieldsAndLoseTheOthers() throws Exception {
        RawPdf pdf = sample(false);
        for (int i = 0; i < pdf.objects.size(); i++) {
            pdf.objects.set(i, pdf.objects.get(i).replace("<stEvt:when>",
                    "<stEvt:changed>/</stEvt:changed><stEvt:when>"));
        }
        Path input = Hostile.write(dir, "history", pdf);
        for (PdfALevel level : new PdfALevel[] {PdfALevel.A1B, PdfALevel.A2B}) {
            Path output = dir.resolve("history-" + level + ".pdf");
            PdfToPdfA.convert(input, output, PdfToPdfA.Options.defaults().level(level));
            VeraPdf.assertCompliant(output, level);
            try (PDDocument doc = Loader.loadPDF(output.toFile())) {
                String xmp = new String(doc.getDocumentCatalog().getMetadata().toByteArray(), StandardCharsets.UTF_8);
                assertTrue(xmp.contains("History") && xmp.contains("saved"), xmp);
                assertFalse(xmp.contains("stEvt:changed"), xmp);
                assertTrue(xmp.contains("changed: /"), "the changed parts survive in the parameters: " + xmp);
            }
        }
    }

    @Test
    void incorrectlyTypedPredefinedPropertiesAreDropped() throws Exception {
        Path output = dir.resolve("invalid.pdf");
        PdfToPdfA.convert(Hostile.write(dir, "invalid", sample(true)), output, PdfToPdfA.Options.defaults());
        VeraPdf.assertCompliant(output, PdfALevel.A2B);
        try (PDDocument doc = Loader.loadPDF(output.toFile())) {
            assertNull(doc.getDocumentInformation().getTitle());
            assertNull(doc.getDocumentInformation().getAuthor());
            assertNull(doc.getDocumentInformation().getCreationDate());
            String xmp = new String(doc.getDocumentCatalog().getMetadata().toByteArray(), StandardCharsets.UTF_8);
            assertFalse(xmp.contains("History") || xmp.contains("Rating"), xmp);
        }
    }

    @Test
    void xmpDatesFollowTheXmpProfileNotJustIso8601() {
        // XMP dates end the zone at hh:mm; a zone with seconds is ISO-8601 but not XMP, and readers reject it.
        for (String value : new String[] {"2020", "2020-01", "2020-01-02", "2020-01-02T03:04", "2020-01-02T03:04:05Z",
                "2020-01-02T03:04:05.25", "2020-01-02T03:04:05+01:00", "2020-01-02T03:04:05-05:30"}) {
            assertTrue(XmpExtensions.scalar(value, "Date"), value);
        }
        for (String value : new String[] {"2020-01-02T03:04:05+01:00:18", "2020-01-02T03:04:05+24:00",
                "2020-02-30", "2020-13-01", "2020-01-02T24:00:00Z", "2020-W01-1", "not a date", ""}) {
            assertFalse(XmpExtensions.scalar(value, "Date"), value);
        }
    }

    @Test
    void datesWithZoneSecondsInXmpDoNotReachTheOutput() throws Exception {
        String xmp = "<rdf:RDF xmlns:rdf='" + XmpCarryOver.RDF + "'><rdf:Description"
                + " xmlns:dc='" + XmpProperties.DC + "' xmlns:xmp='" + XmpProperties.XMP + "' xmlns:photoshop='"
                + XmpProperties.PHOTOSHOP + "'>"
                + "<dc:title><rdf:Alt><rdf:li xml:lang='x-default'>Zones</rdf:li></rdf:Alt></dc:title>"
                + "<xmp:CreateDate>2019-05-06T07:08:09+02:00:30</xmp:CreateDate>"
                + "<photoshop:DateCreated>2020-01-02T03:04:05+01:00:18</photoshop:DateCreated>"
                + "</rdf:Description></rdf:RDF>";
        RawPdf pdf = RawPdf.page("", "");
        pdf.add(RawPdf.stream("/Type/Metadata/Subtype/XML", xmp));
        pdf.set(1, "<</Type/Catalog/Pages 2 0 R/Metadata 5 0 R>>");
        Path output = dir.resolve("zones.pdf");
        PdfToPdfA.convert(Hostile.write(dir, "zones", pdf), output, PdfToPdfA.Options.defaults());
        try (PDDocument doc = Loader.loadPDF(output.toFile())) {
            assertNull(doc.getDocumentInformation().getCreationDate());
            String out = new String(doc.getDocumentCatalog().getMetadata().toByteArray(), StandardCharsets.UTF_8);
            assertFalse(out.contains("+01:00:18"), out);
            assertFalse(out.contains("+02:00:30"), out);
            assertFalse(out.contains("DateCreated"), out);
        }
    }

    private static RawPdf sample(boolean invalid) {
        String properties = "<dc:title><rdf:Alt><rdf:li xml:lang='x-default'>Title</rdf:li>"
                + "<rdf:li xml:lang='fr'>Titre</rdf:li></rdf:Alt></dc:title>"
                + "<dc:creator><rdf:Seq><rdf:li>Alice</rdf:li><rdf:li>Bob</rdf:li></rdf:Seq></dc:creator>"
                + "<dc:description><rdf:Alt><rdf:li xml:lang='x-default'>Description</rdf:li></rdf:Alt></dc:description>"
                + "<xmp:CreatorTool>Camera</xmp:CreatorTool><xmp:CreateDate>2020-01-02T03:04:05Z</xmp:CreateDate>"
                + "<xmp:Label>blue</xmp:Label><xmp:Rating>4</xmp:Rating><photoshop:City>London</photoshop:City>"
                + "<pdf:Trapped>False</pdf:Trapped><xmpMM:History><rdf:Seq><rdf:li rdf:parseType='Resource'>"
                + "<stEvt:action>saved</stEvt:action><stEvt:when>2020-01-02T03:04:05Z</stEvt:when>"
                + "</rdf:li></rdf:Seq></xmpMM:History>";
        if (invalid) {
            properties = properties.replace("xml:lang='x-default'", "").replace("<rdf:Seq><rdf:li>Alice</rdf:li>"
                    + "<rdf:li>Bob</rdf:li></rdf:Seq>", "Alice")
                    .replace("2020-01-02T03:04:05Z", "not a date").replace("<xmp:Rating>4", "<xmp:Rating>banana");
        }
        String xmp = "<rdf:RDF xmlns:rdf='" + XmpCarryOver.RDF + "'><rdf:Description"
                + " xmlns:dc='" + XmpProperties.DC + "' xmlns:xmp='" + XmpProperties.XMP + "' xmlns:pdf='"
                + XmpProperties.PDF + "' xmlns:photoshop='" + XmpProperties.PHOTOSHOP + "' xmlns:xmpMM='"
                + XmpProperties.MM + "' xmlns:stEvt='http://ns.adobe.com/xap/1.0/sType/ResourceEvent#'>"
                + properties + "</rdf:Description></rdf:RDF>";
        RawPdf pdf = RawPdf.page("", "");
        pdf.add(RawPdf.stream("/Type/Metadata/Subtype/XML", xmp));
        pdf.set(1, "<</Type/Catalog/Pages 2 0 R/Metadata 5 0 R>>");
        return pdf;
    }
}

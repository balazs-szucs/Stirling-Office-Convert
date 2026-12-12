package stirling.software.officeconvert.pdfa;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Language identifiers survive a rewrite only when they are language identifiers: a catalog
 * {@code /Lang} padded with whitespace or holding prose, and {@code dc:language} entries that
 * are not language tags (underscores, punctuation), must not be carried into PDF/A output.
 */
class MetadataLanguageTest {

    @TempDir
    Path dir;

    @Test
    void catalogLanguageIsTrimmedAndInvalidValuesAreRemoved() throws Exception {
        Path spaced = convert("spaced", "/Lang( en-GB )", "en-GB");
        Path invalid = convert("invalid", "/Lang(not a language!)", "en-GB");
        Path named = convert("named", "/Lang/en-GB", "en-GB");
        try (PDDocument doc = Loader.loadPDF(spaced.toFile())) {
            assertEquals("en-GB", doc.getDocumentCatalog().getLanguage());
        }
        try (PDDocument doc = Loader.loadPDF(invalid.toFile())) {
            assertNull(doc.getDocumentCatalog().getLanguage());
        }
        try (PDDocument doc = Loader.loadPDF(named.toFile())) {
            assertNull(doc.getDocumentCatalog().getLanguage());
        }
    }

    @Test
    void invalidDcLanguageEntriesAreDroppedAndValidOnesKept() throws Exception {
        for (PdfALevel level : new PdfALevel[] {PdfALevel.A1B, PdfALevel.A2B}) {
            Path out = dir.resolve("dc-" + level + ".pdf");
            PdfToPdfA.convert(Hostile.write(dir, "dc" + level, pdf("/Lang(en)",
                    bag("en_US", "english!", "fr", " de "))), out,
                    PdfToPdfA.Options.defaults().level(level));
            VeraPdf.assertCompliant(out, level);
            try (PDDocument doc = Loader.loadPDF(out.toFile())) {
                assertEquals(List.of("fr", "de"), dcLanguages(doc));
            }
        }
    }

    @Test
    void dcLanguageWithNoValidEntriesIsDroppedEntirely() throws Exception {
        Path out = convert("none-valid", "/Lang(en)", "en_US");
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            assertTrue(dcLanguages(doc).isEmpty());
            String xmp = new String(doc.getDocumentCatalog().getMetadata().toByteArray(),
                    StandardCharsets.UTF_8);
            assertFalse(xmp.contains("dc:language"), xmp);
            assertEquals("en", doc.getDocumentCatalog().getLanguage());
        }
    }

    private Path convert(String name, String catalogLang, String... dcEntries) throws Exception {
        Path out = dir.resolve(name + ".pdf");
        PdfToPdfA.convert(Hostile.write(dir, name, pdf(catalogLang, bag(dcEntries))), out,
                PdfToPdfA.Options.defaults().level(PdfALevel.A2B));
        VeraPdf.assertCompliant(out, PdfALevel.A2B);
        return out;
    }

    private static List<String> dcLanguages(PDDocument doc) throws Exception {
        String xmp = new String(doc.getDocumentCatalog().getMetadata().toByteArray(),
                StandardCharsets.UTF_8);
        var xml = XmpCarryOver.parse(xmp.getBytes(StandardCharsets.UTF_8));
        var languages = xml.getElementsByTagNameNS(XmpProperties.DC, "language");
        if (languages.getLength() == 0) {
            return List.of();
        }
        List<String> values = new ArrayList<>();
        for (var child : XmpCarryOver.children((org.w3c.dom.Element) languages.item(0))) {
            for (var entry : XmpCarryOver.children((org.w3c.dom.Element) child)) {
                values.add(entry.getTextContent());
            }
        }
        return values;
    }

    private static String bag(String... entries) {
        StringBuilder b = new StringBuilder("<dc:language><rdf:Bag>");
        for (String entry : entries) {
            b.append("<rdf:li>").append(entry).append("</rdf:li>");
        }
        return b.append("</rdf:Bag></dc:language>").toString();
    }

    private static RawPdf pdf(String catalogExtra, String... dcLanguage) {
        String properties = "<dc:title><rdf:Alt><rdf:li xml:lang='x-default'>Title</rdf:li>"
                + "</rdf:Alt></dc:title>" + String.join("", dcLanguage);
        String xmp = "<rdf:RDF xmlns:rdf='" + XmpCarryOver.RDF + "'><rdf:Description rdf:about=''"
                + " xmlns:dc='" + XmpProperties.DC + "'>" + properties + "</rdf:Description></rdf:RDF>";
        RawPdf pdf = RawPdf.page("", "0 0 1 rg 10 10 100 100 re f");
        pdf.add(RawPdf.stream("/Type/Metadata/Subtype/XML", xmp));
        pdf.set(1, "<</Type/Catalog/Pages 2 0 R/Metadata 5 0 R" + catalogExtra + ">>");
        return pdf;
    }
}

package stirling.software.officeconvert.pdfa;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.common.PDMetadata;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ObjectMetadataBoundsTest {

    @TempDir
    Path dir;

    private static byte[] deepXmp(int repeats) {
        StringBuilder deep = new StringBuilder();
        deep.append("<x:deep>").append("<x:p>t</x:p>".repeat(repeats)).append("</x:deep>");
        String xmp = "<?xpacket begin='\uFEFF' id='W5M0MpCehiHzreSzNTczkc9d'?>"
                + "<x:xmpmeta xmlns:x='adobe:ns:meta/'><rdf:RDF xmlns:rdf='" + XmpCarryOver.RDF + "'>"
                + "<rdf:Description rdf:about='' xmlns:dc='http://purl.org/dc/elements/1.1/'>"
                + "<dc:title><rdf:Alt><rdf:li xml:lang='x-default'>Page title</rdf:li></rdf:Alt></dc:title>"
                + deep + "</rdf:Description></rdf:RDF></x:xmpmeta><?xpacket end='w'?>";
        return xmp.getBytes(StandardCharsets.UTF_8);
    }

    @Test
    void pageMetadataOverTheNodeBoundIsRemovedOnPdfa1() throws Exception {
        for (PdfALevel level : List.of(PdfALevel.A1A, PdfALevel.A1B)) {
            Path input = Samples.write(dir, "s21_tagged");
            Path withDeep = dir.resolve("deep-" + level + ".pdf");
            try (PDDocument doc = Loader.loadPDF(Files.readAllBytes(input))) {
                PDMetadata metadata = new PDMetadata(doc);
                metadata.importXMPMetadata(deepXmp(150_000));
                doc.getPage(0).setMetadata(metadata);
                doc.save(withDeep.toFile());
            }
            Path output = dir.resolve("out-" + level + ".pdf");
            PdfToPdfA.convert(withDeep, output, PdfToPdfA.Options.defaults().level(level));
            try (PDDocument doc = Loader.loadPDF(output.toFile())) {
                assertNull(doc.getPage(0).getMetadata(), level + ": metadata over the node bound is kept");
            }
        }
    }

    @Test
    void ordinaryPageMetadataIsKeptOnPdfa1() throws Exception {
        Path input = Samples.write(dir, "s21_tagged");
        Path withXmp = dir.resolve("shallow.pdf");
        try (PDDocument doc = Loader.loadPDF(Files.readAllBytes(input))) {
            PDMetadata metadata = new PDMetadata(doc);
            metadata.importXMPMetadata(deepXmp(3));
            doc.getPage(0).setMetadata(metadata);
            doc.save(withXmp.toFile());
        }
        Path output = dir.resolve("shallow-out.pdf");
        PdfToPdfA.convert(withXmp, output, PdfToPdfA.Options.defaults().level(PdfALevel.A1B));
        try (PDDocument doc = Loader.loadPDF(output.toFile())) {
            assertNotNull(doc.getPage(0).getMetadata());
        }
    }
}

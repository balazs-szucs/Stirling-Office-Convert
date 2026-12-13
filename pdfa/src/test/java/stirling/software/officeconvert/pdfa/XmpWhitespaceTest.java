package stirling.software.officeconvert.pdfa;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Fat-whitespace XMP (pretty-printing padding between elements, around typed
 * values, and the trailing packet padding producers emit) through every PDF/A
 * level. Before the fix the catalog packet kept padded Integer/Boolean/Date
 * values verbatim and veraPDF failed them at 1b/2b/3b (6.7.9-3 / 6.6.2.3.1-2,
 * isValueTypeCorrect), while the same padded values in page metadata were
 * dropped outright at 2b/3b and the trailing packet padding survived there
 * unless an unrelated property removal happened to re-serialise the packet.
 * The synth trio in {@code synth/xmp-whitespace} is {@code input.pdf} with
 * fat catalog and page packets and its PDF/A-2b conversion, {@code pdfa.pdf}.
 */
class XmpWhitespaceTest {

    private static final String PAD = "\n" + " ".repeat(120) + "\n\t ";

    private static final String TRAIL = "\n" + " ".repeat(2000) + "\n";

    @TempDir
    Path dir;

    @Test
    void fatWhitespaceXmpIsVeraSafeAndCompactAtEveryLevel() throws Exception {
        Path input = Hostile.write(dir, "fat-xmp", synthInput());
        for (PdfALevel level : new PdfALevel[] {PdfALevel.A1B, PdfALevel.A2B, PdfALevel.A3B, PdfALevel.A4}) {
            Path output = dir.resolve("fat-xmp-" + level + ".pdf");
            PdfToPdfA.convert(input, output, PdfToPdfA.Options.defaults().level(level));
            VeraPdf.assertCompliant(output, level);
            try (PDDocument doc = Loader.loadPDF(output.toFile())) {
                String catalog = new String(doc.getDocumentCatalog().getMetadata().toByteArray(),
                        StandardCharsets.UTF_8);
                // Typed values are stripped of their formatting whitespace, text survives.
                for (String tight : new String[] {">4</xmp:Rating>", ">5</photoshop:Urgency>",
                        ">True</xmpRights:Marked>", "uuid:12345678-1234-1234-1234-1234567890ab</xmpMM:DocumentID>",
                        ">2020-01-02T03:04:05Z</stEvt:when>", "Fat Title", "Titre", "Alice Fat", "blue", "London",
                        "Owner One", "saved"}) {
                    assertTrue(catalog.contains(tight), level + " missing " + tight + " in " + catalog);
                }
                assertFalse(catalog.contains(" ".repeat(50)), level + " kept fat padding: " + catalog);
                assertTrue(longestWhitespace(catalog) <= 1, level + " longest run in " + catalog);

                var page = doc.getPage(0).getMetadata();
                assertNotNull(page, level + " lost page metadata");
                String pageXmp = new String(page.toByteArray(), StandardCharsets.UTF_8);
                assertTrue(pageXmp.contains("Page Fat Title") && pageXmp.contains("Rating"),
                        level + " page values lost: " + pageXmp);
                String tail = pageXmp.substring(pageXmp.indexOf("</x:xmpmeta>"));
                assertTrue(tail.length() < 80 && tail.contains("<?xpacket end="),
                        level + " trailing packet padding kept: " + tail.length());
                assertFalse(pageXmp.contains(" ".repeat(500)), level + " page padding kept");
                if (level.part() == 2 || level.part() == 3) {
                    // Normalised on re-serialisation: the padded Rating survives, tight.
                    assertTrue(pageXmp.contains(">3</xmp:Rating>"), level + " page rating: " + pageXmp);
                    assertFalse(pageXmp.contains(" ".repeat(50)), level + " kept fat padding: " + pageXmp);
                }
            }
        }
    }

    @Test
    void packetPaddingCompactionMirrorsTheOptimizePass() {
        String head = "<?xpacket begin=\"\" id=\"W5M0MpCehiHzreSzNTczkc9d\"?><x:xmpmeta xmlns:x=\"adobe:ns:meta/\"/>";
        String padded = head + "\n" + " ".repeat(2000) + "\n<?xpacket end=\"w\"?>";
        assertEquals(head + "\n<?xpacket end=\"w\"?>", ObjectMetadata.withoutPacketPadding(padded));
        String tight = head + "\n<?xpacket end=\"w\"?>";
        assertEquals(tight, ObjectMetadata.withoutPacketPadding(tight));
        String shortRun = head + " ".repeat(15) + "<?xpacket end=\"w\"?>";
        assertEquals(shortRun, ObjectMetadata.withoutPacketPadding(shortRun));
        String noEnd = head + " ".repeat(2000);
        assertEquals(noEnd, ObjectMetadata.withoutPacketPadding(noEnd));
    }

    @Test
    void synthTrioInputConvertsToCompliantPdfa() throws Exception {
        byte[] resource;
        try (var in = getClass().getResourceAsStream("/synth/xmp-whitespace/input.pdf")) {
            assertNotNull(in, "missing test resource synth/xmp-whitespace/input.pdf");
            resource = in.readAllBytes();
        }
        assertArrayEquals(synthInput().bytes(), resource,
                "synth input drifted from its builder; regenerate with FD547_REGEN=1");
        Path input = dir.resolve("trio-input.pdf");
        Files.write(input, resource);
        Path output = dir.resolve("trio-pdfa.pdf");
        PdfToPdfA.convert(input, output, PdfToPdfA.Options.defaults().level(PdfALevel.A2B));
        VeraPdf.assertCompliant(output, PdfALevel.A2B);
        try (PDDocument doc = Loader.loadPDF(output.toFile())) {
            String catalog = new String(doc.getDocumentCatalog().getMetadata().toByteArray(),
                    StandardCharsets.UTF_8);
            assertTrue(catalog.contains(">4</xmp:Rating>"), catalog);
            assertFalse(catalog.contains(" ".repeat(50)), catalog);
            String pageXmp = new String(doc.getPage(0).getMetadata().toByteArray(), StandardCharsets.UTF_8);
            assertTrue(pageXmp.contains(">3</xmp:Rating>"), pageXmp);
        }
    }

    @Test
    void regenerateTrio() throws Exception {
        assumeTrue("1".equals(System.getenv("FD547_REGEN")), "set FD547_REGEN=1 to regenerate the synth trio");
        Path trio = Path.of("src/test/resources/synth/xmp-whitespace");
        Files.createDirectories(trio);
        Files.write(trio.resolve("input.pdf"), synthInput().bytes());
        PdfToPdfA.convert(trio.resolve("input.pdf"), trio.resolve("pdfa.pdf"),
                PdfToPdfA.Options.defaults().level(PdfALevel.A2B));
    }

    private static RawPdf synthInput() {
        RawPdf pdf = RawPdf.page("", "");
        pdf.add(RawPdf.stream("/Type/Metadata/Subtype/XML", catalogXmp())); // 5: catalog packet
        pdf.set(1, "<</Type/Catalog/Pages 2 0 R/Metadata 5 0 R>>");
        pdf.add(RawPdf.stream("/Type/Metadata/Subtype/XML", pageXmp())); // 6: page packet
        pdf.set(3,
                "<</Type/Page/Parent 2 0 R/MediaBox[0 0 595 842]/Resources<<>>/Contents 4 0 R/Metadata 6 0 R>>");
        return pdf;
    }

    private static String catalogXmp() {
        return "<?xpacket begin='' id='W5M0MpCehiHzreSzNTczkc9d'?>"
                + "<x:xmpmeta xmlns:x='adobe:ns:meta/'><rdf:RDF xmlns:rdf='" + XmpCarryOver.RDF + "'>"
                + "<rdf:Description rdf:about='' xmlns:dc='" + XmpProperties.DC + "' xmlns:xmp='" + XmpProperties.XMP
                + "' xmlns:pdf='" + XmpProperties.PDF + "' xmlns:photoshop='" + XmpProperties.PHOTOSHOP
                + "' xmlns:xmpMM='" + XmpProperties.MM + "' xmlns:xmpRights='http://ns.adobe.com/xap/1.0/rights/'"
                + " xmlns:stEvt='http://ns.adobe.com/xap/1.0/sType/ResourceEvent#'>"
                + "<dc:title>" + PAD + "<rdf:Alt>" + PAD
                + "<rdf:li xml:lang='x-default'>" + PAD + "Fat Title" + PAD + "</rdf:li>" + PAD
                + "<rdf:li xml:lang='fr'>" + PAD + "Titre" + PAD + "</rdf:li>" + PAD + "</rdf:Alt>" + PAD
                + "</dc:title>"
                + "<dc:creator>" + PAD + "<rdf:Seq>" + PAD + "<rdf:li>" + PAD + "Alice Fat" + PAD + "</rdf:li>"
                + PAD + "<rdf:li>Bob</rdf:li>" + PAD + "</rdf:Seq>" + PAD + "</dc:creator>"
                + "<xmp:Label>" + PAD + "blue" + PAD + "</xmp:Label>"
                + "<xmp:Rating>" + PAD + "4" + PAD + "</xmp:Rating>"
                + "<photoshop:City>" + PAD + "London" + PAD + "</photoshop:City>"
                + "<photoshop:Urgency>" + PAD + "5" + PAD + "</photoshop:Urgency>"
                + "<xmpRights:Marked>" + PAD + "True" + PAD + "</xmpRights:Marked>"
                + "<xmpRights:Owner>" + PAD + "<rdf:Bag>" + PAD + "<rdf:li>" + PAD + "Owner One" + PAD
                + "</rdf:li>" + PAD + "</rdf:Bag>" + PAD + "</xmpRights:Owner>"
                + "<xmpMM:DocumentID>" + PAD + "uuid:12345678-1234-1234-1234-1234567890ab" + PAD
                + "</xmpMM:DocumentID>"
                + "<xmpMM:History>" + PAD + "<rdf:Seq>" + PAD + "<rdf:li rdf:parseType='Resource'>" + PAD
                + "<stEvt:action>" + PAD + "saved" + PAD + "</stEvt:action>" + PAD
                + "<stEvt:when>" + PAD + "2020-01-02T03:04:05Z" + PAD + "</stEvt:when>" + PAD
                + "</rdf:li>" + PAD + "</rdf:Seq>" + PAD + "</xmpMM:History>"
                + "</rdf:Description></rdf:RDF></x:xmpmeta>" + TRAIL + "<?xpacket end='w'?>";
    }

    private static String pageXmp() {
        return "<?xpacket begin='' id='W5M0MpCehiHzreSzNTczkc9d'?>"
                + "<x:xmpmeta xmlns:x='adobe:ns:meta/'><rdf:RDF xmlns:rdf='" + XmpCarryOver.RDF + "'>"
                + "<rdf:Description rdf:about='' xmlns:dc='" + XmpProperties.DC + "' xmlns:xmp='"
                + XmpProperties.XMP + "'>"
                + "<dc:title>" + PAD + "<rdf:Alt>" + PAD
                + "<rdf:li xml:lang='x-default'>" + PAD + "Page Fat Title" + PAD + "</rdf:li>" + PAD
                + "</rdf:Alt>" + PAD + "</dc:title>"
                + "<xmp:Rating>" + PAD + "3" + PAD + "</xmp:Rating>"
                + "</rdf:Description></rdf:RDF></x:xmpmeta>" + TRAIL + "<?xpacket end='w'?>";
    }

    private static int longestWhitespace(String s) {
        int best = 0;
        int current = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == ' ' || c == '\n' || c == '\r' || c == '\t') {
                best = Math.max(best, ++current);
            } else {
                current = 0;
            }
        }
        return best;
    }
}

package stirling.software.officeconvert.pdfa;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Pattern;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.common.PDMetadata;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The PDF/UA-2 claim lane: {@code --ua 2} stamps the {@code pdfuaid} identification on a PDF/A-4 copy of an
 * already tagged PDF, and nothing else. It refuses every other PDF/A level and untagged input; without the
 * request, PDF/A-4 still preserves an incoming identification and the lower parts still strip it. Stamping is
 * not a PDF/UA-2 compliance check (see synth/ua2-claim/README.txt for the gaps that remain). */
class Ua2ClaimTest {

    private static final String PDFUA_NS = "http://www.aiim.org/pdfua/ns/id/";

    @TempDir
    Path dir;

    @Test
    void levelsParseFromCommonSpellings() {
        assertEquals(PdfUALevel.UA2, PdfUALevel.parse("2"));
        assertEquals(PdfUALevel.UA2, PdfUALevel.parse("ua2"));
        assertEquals(PdfUALevel.UA2, PdfUALevel.parse("PDF/UA-2"));
        assertEquals(PdfUALevel.UA2, PdfUALevel.parse("pdfua-2"));
        assertEquals(2, PdfUALevel.UA2.part());
        assertEquals(2024, PdfUALevel.UA2.rev());
        assertEquals("PDF/UA-2", PdfUALevel.UA2.label());
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> PdfUALevel.parse("1"));
        assertTrue(e.getMessage().contains("use 2"), e.getMessage());
        assertThrows(IllegalArgumentException.class, () -> PdfUALevel.parse("ua"));
        assertThrows(IllegalArgumentException.class, () -> PdfUALevel.parse(""));
    }

    @Test
    void optionsPairUa2WithPdfA4Only() {
        PdfToPdfA.Options ua = PdfToPdfA.Options.defaults().level(PdfALevel.A4).ua(PdfUALevel.UA2);
        assertEquals(PdfUALevel.UA2, ua.ua());
        assertEquals(PdfALevel.A4, ua.level());
        // keeping the claim while chaining builders, and clearing it again
        assertEquals(PdfUALevel.UA2, ua.password("secret").timeout(ua.timeout()).ua());
        assertNull(ua.ua(null).ua());
        assertTrue(ua.toString().contains("ua=UA2"), ua.toString());
        assertTrue(PdfToPdfA.Options.defaults().toString().contains("ua=null"));
        for (PdfALevel level : PdfALevel.values()) {
            if (level == PdfALevel.A4) {
                continue;
            }
            IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                    () -> PdfToPdfA.Options.defaults().level(level).ua(PdfUALevel.UA2));
            assertTrue(e.getMessage().contains("--pdfa 4"), e.getMessage());
            assertThrows(IllegalArgumentException.class, () -> ua.level(level));
        }
        // the default level is A2B, so a bare .ua(...) is refused too
        assertThrows(IllegalArgumentException.class, () -> PdfToPdfA.Options.defaults().ua(PdfUALevel.UA2));
    }

    @Test
    void pdfA4StampsTheClaimOnceOnATaggedFile() throws Exception {
        Path tagged = Samples.write(dir, "s21_tagged");
        Path out = dir.resolve("claimed.pdf");
        PdfToPdfA.Result r = PdfToPdfA.convert(tagged, out,
                PdfToPdfA.Options.defaults().level(PdfALevel.A4).ua(PdfUALevel.UA2));
        assertEquals(PdfUALevel.UA2, r.ua());
        assertEquals(PdfALevel.A4, r.achievedLevel());
        assertTrue(r.unverified().stream().anyMatch(w -> w.contains("pdfuaid:part=2")), r.unverified().toString());
        assertTrue(r.warnings().stream().anyMatch(w -> w.contains("not checked")), r.warnings().toString());
        byte[] bytes = Files.readAllBytes(out);
        assertEquals("%PDF-2.0", new String(bytes, 0, 8, StandardCharsets.ISO_8859_1));
        String xmp = xmp(out);
        assertClaimExactlyOnce(xmp);
        assertTrue(xmp.contains("<pdfaid:part>4</pdfaid:part>"), xmp);
        assertTrue(xmp.contains("<pdfaid:rev>2020</pdfaid:rev>"), xmp);
        assertFalse(xmp.contains("pdfaid:conformance"), xmp);
    }

    @Test
    void levelsWithoutTheRequestNeverGainAClaim() throws Exception {
        Path tagged = Samples.write(dir, "s21_tagged");
        for (PdfALevel level : new PdfALevel[] {PdfALevel.A1B, PdfALevel.A2B, PdfALevel.A3B, PdfALevel.A4}) {
            Path out = dir.resolve("plain-" + level + ".pdf");
            PdfToPdfA.Result r = PdfToPdfA.convert(tagged, out, PdfToPdfA.Options.defaults().level(level));
            assertNull(r.ua(), level.toString());
            assertFalse(xmp(out).contains("pdfuaid"), level.label());
        }
    }

    @Test
    void lowerLevelsStripAnIncomingClaimAndPartFourPreservesIt() throws Exception {
        Path incoming = withIncomingUa("element", 2, "2024");
        for (PdfALevel level : new PdfALevel[] {PdfALevel.A1B, PdfALevel.A2B, PdfALevel.A3B}) {
            Path out = dir.resolve("stripped-" + level + ".pdf");
            PdfToPdfA.convert(incoming, out, PdfToPdfA.Options.defaults().level(level));
            assertFalse(xmp(out).contains("pdfuaid"), level.label());
        }
        Path kept = dir.resolve("preserved-A4.pdf");
        PdfToPdfA.Result r = PdfToPdfA.convert(incoming, kept, PdfToPdfA.Options.defaults().level(PdfALevel.A4));
        assertNull(r.ua());
        assertClaimExactlyOnce(xmp(kept));
    }

    @Test
    void theRequestReplacesAnIncomingClaimInsteadOfDuplicatingIt() throws Exception {
        for (String form : new String[] {"element", "attribute"}) {
            Path incoming = withIncomingUa(form, 1, "2012");
            Path out = dir.resolve("replaced-" + form + ".pdf");
            PdfToPdfA.convert(incoming, out,
                    PdfToPdfA.Options.defaults().level(PdfALevel.A4).ua(PdfUALevel.UA2));
            String xmp = xmp(out);
            assertClaimExactlyOnce(xmp);
            assertFalse(xmp.contains("<pdfuaid:part>1</pdfuaid:part>"), form + ": " + xmp);
            assertFalse(xmp.contains("2012"), form + ": " + xmp);
            assertFalse(xmp.contains("pdfuaid:part='1'") || xmp.contains("pdfuaid:part=\"1\""), form + ": " + xmp);
        }
    }

    @Test
    void theClaimIsRefusedWithoutTaggingAndNothingIsWritten() throws Exception {
        Path untagged = Samples.write(dir, "s01_std14_unembedded");
        Path out = dir.resolve("untagged-claim.pdf");
        IOException e = assertThrows(IOException.class, () -> PdfToPdfA.convert(untagged, out,
                PdfToPdfA.Options.defaults().level(PdfALevel.A4).ua(PdfUALevel.UA2)));
        assertTrue(e.getMessage().contains("tagged"), e.getMessage());
        assertTrue(e.getMessage().contains("no pdfuaid was stamped"), e.getMessage());
        assertFalse(Files.exists(out));

        Path hollow = dir.resolve("hollow.pdf");
        try (PDDocument d = new PDDocument()) {
            d.addPage(new org.apache.pdfbox.pdmodel.PDPage());
            COSDictionary root = new COSDictionary();
            root.setItem(COSName.TYPE, COSName.STRUCT_TREE_ROOT);
            d.getDocumentCatalog().getCOSObject().setItem(COSName.STRUCT_TREE_ROOT, root);
            d.save(hollow.toFile());
        }
        IOException hollowError = assertThrows(IOException.class, () -> PdfToPdfA.convert(hollow,
                dir.resolve("hollow-claim.pdf"),
                PdfToPdfA.Options.defaults().level(PdfALevel.A4).ua(PdfUALevel.UA2)));
        assertTrue(hollowError.getMessage().contains("no marked content"), hollowError.getMessage());
        assertFalse(Files.exists(dir.resolve("hollow-claim.pdf")));

        // without the claim the same untagged file converts to PDF/A-4 as before
        PdfToPdfA.convert(untagged, dir.resolve("untagged-a4.pdf"), PdfToPdfA.Options.defaults().level(PdfALevel.A4));
        assertTrue(Files.exists(dir.resolve("untagged-a4.pdf")));
    }

    @Test
    void synthTrioCarriesTheClaimAndStaysPdfA4Compliant() throws Exception {
        Path input = resource("/synth/ua2-claim/input.pdf");
        assertFalse(xmp(input).contains("pdfuaid"));
        try (PDDocument d = Loader.loadPDF(input.toFile())) {
            assertNotNull(d.getDocumentCatalog().getStructureTreeRoot());
        }
        Path fresh = dir.resolve("trio-fresh.pdf");
        PdfToPdfA.Result r = PdfToPdfA.convert(input, fresh,
                PdfToPdfA.Options.defaults().level(PdfALevel.A4).ua(PdfUALevel.UA2));
        assertEquals(PdfUALevel.UA2, r.ua());
        assertClaimExactlyOnce(xmp(fresh));
        VeraPdf.assertCompliant(fresh, PdfALevel.A4);

        Path committed = resource("/synth/ua2-claim/pdfa.pdf");
        assertEquals("%PDF-2.0",
                new String(Files.readAllBytes(committed), 0, 8, StandardCharsets.ISO_8859_1));
        assertClaimExactlyOnce(xmp(committed));
        VeraPdf.assertCompliant(committed, PdfALevel.A4);
        assertNotNull(getClass().getResourceAsStream("/synth/ua2-claim/README.txt"));
    }

    private Path withIncomingUa(String form, int part, String rev) throws Exception {
        Path tagged = Samples.write(dir, "s21_tagged");
        Path in = dir.resolve("incoming-" + form + "-" + part + ".pdf");
        String description = "attribute".equals(form)
                ? "<rdf:Description rdf:about='' xmlns:pdfuaid='" + PDFUA_NS + "' pdfuaid:part='" + part
                        + "' pdfuaid:rev='" + rev + "'/>"
                : "<rdf:Description rdf:about='' xmlns:pdfuaid='" + PDFUA_NS + "'><pdfuaid:part>" + part
                        + "</pdfuaid:part><pdfuaid:rev>" + rev + "</pdfuaid:rev></rdf:Description>";
        String xmp = "<?xpacket begin='﻿' id='W5M0MpCehiHzreSzNTczkc9d'?>"
                + "<x:xmpmeta xmlns:x='adobe:ns:meta/'><rdf:RDF xmlns:rdf='http://www.w3.org/1999/02/22-rdf-syntax-ns#'>"
                + description + "</rdf:RDF></x:xmpmeta><?xpacket end='w'?>";
        try (PDDocument d = Loader.loadPDF(tagged.toFile())) {
            PDMetadata metadata = new PDMetadata(d);
            metadata.importXMPMetadata(xmp.getBytes(StandardCharsets.UTF_8));
            d.getDocumentCatalog().setMetadata(metadata);
            d.save(in.toFile());
        }
        return in;
    }

    private static void assertClaimExactlyOnce(String xmp) {
        assertEquals(1, count(xmp, "<pdfuaid:part>2</pdfuaid:part>"), xmp);
        assertEquals(1, count(xmp, "<pdfuaid:rev>2024</pdfuaid:rev>"), xmp);
        assertEquals(1, count(xmp, "xmlns:pdfuaid=\"" + PDFUA_NS + "\""), xmp);
    }

    private static String xmp(Path pdf) throws Exception {
        try (PDDocument d = Loader.loadPDF(pdf.toFile())) {
            var metadata = d.getDocumentCatalog().getMetadata();
            return metadata == null ? "" : new String(metadata.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private static int count(String text, String needle) {
        return (int) Pattern.compile(Pattern.quote(needle)).matcher(text).results().count();
    }

    private Path resource(String name) throws Exception {
        try (InputStream in = getClass().getResourceAsStream(name)) {
            assertNotNull(in, name);
            Path copy = dir.resolve(Path.of(name).getFileName().toString());
            Files.copy(in, copy);
            return copy;
        }
    }
}

package stirling.software.officeconvert.pdfa;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.stream.Stream;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSInteger;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Branch API surface: typed refusal, stream overload atomicity, check mode (C1 seam), G4 recall gate, G2 widths. */
class HonestClaimApiTest {

    @TempDir
    Path dir;

    private Path tfOnlyFontInput(String name) throws Exception {
        Path in = dir.resolve(name);
        try (PDDocument d = new PDDocument()) {
            FontSamples.page(d, "BT /A 12 Tf 72 700 Td (Shown) Tj ET BT /B 12 Tf 72 680 Td [(Selected)] Tj ET", FontSamples.trueType(d),
                    new PDType1Font(Standard14Fonts.FontName.HELVETICA));
            d.save(in.toFile());
        }
        return in;
    }

    // In the stacked tree the Tf-selected font above is embedded (G5), so the typed-refusal tests use an
    // incomplete Separation colour space instead: unrepaired by the converter, refused by the audit.
    private Path incompleteSeparationInput(String name) throws Exception {
        Path in = dir.resolve(name);
        try (PDDocument d = new PDDocument()) {
            FontSamples.page(d, "/BadCS cs 0.5 scn 72 600 100 50 re f BT /A 12 Tf 72 700 Td (Shown) Tj ET",
                    FontSamples.trueType(d));
            COSArray cs = new COSArray();
            cs.add(COSName.getPDFName("Separation"));
            cs.add(COSName.getPDFName("Spot"));
            COSDictionary colourSpaces = new COSDictionary();
            colourSpaces.setItem(COSName.getPDFName("BadCS"), cs);
            d.getPage(0).getResources().getCOSObject().setItem(COSName.COLORSPACE, colourSpaces);
            d.save(in.toFile());
        }
        return in;
    }

    @Test
    void refusalIsTypedAndNamesTheFailure() throws Exception {
        Path in = incompleteSeparationInput("typed.pdf");
        Path out = dir.resolve("typed-2b.pdf");
        PdfToPdfA.ClaimRefused e = assertThrows(PdfToPdfA.ClaimRefused.class,
                () -> PdfToPdfA.convert(in, out, PdfToPdfA.Options.defaults().level(PdfALevel.A2B)));
        assertEquals("NOT_PDFA", e.code());
        assertEquals(PdfALevel.A2B, e.level());
        assertTrue(e.failures().stream().anyMatch(f -> f.contains("Separation")), e.failures().toString());
        assertFalse(Files.exists(out));
    }

    @Test
    void theStreamOverloadWritesNothingWhenTheClaimIsRefused() throws Exception {
        Path in = incompleteSeparationInput("stream.pdf");
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (PDDocument d = Loader.loadPDF(in.toFile())) {
            assertThrows(PdfToPdfA.ClaimRefused.class,
                    () -> PdfToPdfA.convert(d, out, PdfToPdfA.Options.defaults().level(PdfALevel.A2B)));
        }
        assertEquals(0, out.size());
    }

    @Test
    void checkWritesNothingAndDistinguishesClaimedFromUnclaimed() throws Exception {
        Path in = tfOnlyFontInput("check-in.pdf");
        PdfToPdfA.Check before = PdfToPdfA.check(in, PdfALevel.A2B);
        assertFalse(before.compliant());
        assertTrue(before.findings().stream().anyMatch(f -> f.contains("not embedded")), before.findings().toString());
        assertEquals(before.findings().size(), before.findingsCount());

        Path plain = dir.resolve("check-plain.pdf");
        try (PDDocument d = new PDDocument()) {
            FontSamples.page(d, "BT /A 12 Tf 72 700 Td (Shown) Tj ET", FontSamples.trueType(d));
            d.save(plain.toFile());
        }
        Path claimed = dir.resolve("check-plain-2b.pdf");
        PdfToPdfA.convert(plain, claimed, PdfToPdfA.Options.defaults().level(PdfALevel.A2B));
        PdfToPdfA.Check after = PdfToPdfA.check(claimed, PdfALevel.A2B);
        assertTrue(after.compliant(), after.findings().toString());
        assertEquals(1, after.pages());

        try (Stream<Path> listing = Files.list(dir)) {
            assertEquals(3, listing.count(), "check mode must write nothing");
        }
    }

    @Test
    void recallGateFlagsTokensLostByADestructiveRepair() {
        assertEquals(Set.of("Hello", "honest", "world"), HonestClaim.tokens("Hello honest world Hello"));
        assertTrue(HonestClaim.recallFindings("Hello honest world Hello", "Hello honest world").isEmpty());
        var lost = HonestClaim.recallFindings("Hello honest world Hello", "Helo honest");
        assertEquals(1, lost.size());
        assertTrue(lost.get(0).contains("lost"), lost.toString());
        // Re-segmentation is not loss: fragments merge when forbidden mapping values are dropped (PdfA4Adversarial).
        assertTrue(HonestClaim.recallFindings("B D E", "ABCDE").isEmpty());
        assertTrue(HonestClaim.recallFindings("", "").isEmpty());
        assertTrue(HonestClaim.recallFindings(null, null).isEmpty());
    }

    /** Compatibility decompositions count as kept text; genuine loss still fails. */
    @Test
    void recallGateTreatsCompatibilityDecompositionsAsKeptText() {
        assertTrue(HonestClaim.recallFindings("Rindﬂ Schweineﬁ caﬀè Oﬁcina ﬁ ﬂ", "Rindfl Schweinefi caffè Oficina fi fl").isEmpty());
        assertTrue(HonestClaim.recallFindings("تﺎﮑﻧ درﻮﻣ", "تاکن دروم").isEmpty());
        // Genuine loss of the decomposed letters is still flagged.
        var lost = HonestClaim.recallFindings("Rindﬂ", "Rind");
        assertEquals(1, lost.size());
        assertTrue(lost.get(0).contains("lost"), lost.toString());
        assertFalse(HonestClaim.recallFindings("caﬀè", "").isEmpty());
    }

    @Test
    void gatedTokensExcludeHiddenLayersAndFontlessShows() throws Exception {
        Path in = Hostile.write(dir, "gated-hidden", Hostile.hiddenLayer());
        try (PDDocument d = Loader.loadPDF(in.toFile())) {
            var tokens = HonestClaim.gatedTokens(d);
            assertTrue(tokens.contains("Visible"), tokens.toString());
            assertFalse(tokens.contains("HIDDEN"), tokens.toString());
            assertFalse(tokens.contains("WORDS"), tokens.toString());
        }
    }

    @Test
    void auditDetectsLyingGlyphWidths() throws Exception {
        Path in = dir.resolve("lying-widths.pdf");
        try (PDDocument d = new PDDocument()) {
            PDFont font = FontSamples.trueType(d);
            COSArray widths = (COSArray) font.getCOSObject().getDictionaryObject(COSName.WIDTHS);
            for (int i = 0; i < widths.size(); i++) {
                widths.set(i, COSInteger.get(1));
            }
            FontSamples.page(d, "BT /A 12 Tf 72 700 Td (Shown) Tj ET", font);
            d.save(in.toFile());
        }
        try (PDDocument d = Loader.loadPDF(in.toFile())) {
            var findings = HonestClaim.audit(d, PdfALevel.A2B);
            assertTrue(findings.stream().anyMatch(f -> f.contains("disagree with its embedded font program")),
                    findings.toString());
        }
    }

    @Test
    void aHostileCandidateOutputIsContainedAndRefused() throws Exception {
        // Deeply nested hostile candidate must be refused, never crash or pass.
        RawPdf raw = RawPdf.page("", "0 0 1 rg 10 10 100 100 re f");
        int depth = 50_000;
        raw.set(1, "<</Type/Catalog/Pages 2 0 R/PieceInfo<</App<</Private " + "[".repeat(depth)
                + "]".repeat(depth) + ">>>>>>");
        Path hostile = Hostile.write(dir, "hostile-candidate", raw);

        PdfToPdfA.ClaimRefused refused = assertThrows(PdfToPdfA.ClaimRefused.class,
                () -> PdfToPdfA.auditOutput(hostile, PdfALevel.A2B, "Hello"), "hostile output must be refused");
        assertFalse(refused.failures().isEmpty());

        Path garbage = dir.resolve("garbage.pdf");
        Files.writeString(garbage, "not a pdf at all");
        PdfToPdfA.ClaimRefused garbageRefused = assertThrows(PdfToPdfA.ClaimRefused.class,
                () -> PdfToPdfA.auditOutput(garbage, PdfALevel.A2B, "Hello"));
        assertTrue(garbageRefused.failures().stream().anyMatch(f -> f.contains("cannot be re-read")),
                garbageRefused.failures().toString());

        // check must contain the hostile file too.
        try {
            PdfToPdfA.Check check = PdfToPdfA.check(hostile, PdfALevel.A2B);
            assertFalse(check.compliant(), "a hostile file must never audit clean");
        } catch (IOException e) {
            assertTrue(e.getMessage() != null && !e.getMessage().isBlank(), e.toString());
        }
    }
}

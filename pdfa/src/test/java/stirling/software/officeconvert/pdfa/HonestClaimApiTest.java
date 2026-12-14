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
        assertFalse(before.noIssuesFound());
        assertTrue(before.issuesFound());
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
        assertTrue(after.noIssuesFound(), after.findings().toString());
        assertFalse(after.issuesFound());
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
        assertTrue(HonestClaim.recallFindings("B D E", "ABCDE").isEmpty());
        assertTrue(HonestClaim.recallFindings("", "").isEmpty());
        assertTrue(HonestClaim.recallFindings(null, null).isEmpty());
        // A ligature glyph and its expanded spelling are the same token after conversion.
        assertEquals(Set.of("file", "flow"), HonestClaim.tokens("\ufb01le \ufb02ow"));
        assertTrue(HonestClaim.recallFindings("\ufb01le \ufb02ow", "file flow").isEmpty());
        assertTrue(HonestClaim.recallFindings("file flow", "\ufb01le \ufb02ow").isEmpty());
        assertFalse(HonestClaim.recallFindings("\ufb01le", "tile").isEmpty());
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
    void gatedTokensExcludePatternTextExtractorsCannotSee() throws Exception {
        RawPdf raw = RawPdf.page("/Pattern<</P1 5 0 R>>", "/Pattern cs /P1 scn 0 0 200 200 re f");
        raw.add(RawPdf.stream("/Type/Pattern/PatternType 1/PaintType 1/TilingType 1/BBox[0 0 100 100]"
                + "/XStep 100/YStep 100/Resources<</Font<</F1<</Type/Font/Subtype/Type1/BaseFont/Helvetica"
                + "/Encoding/WinAnsiEncoding>>>>>>", "BT /F1 12 Tf 10 50 Td (Pat) Tj ET"));
        Path in = dir.resolve("pattern-text.pdf");
        Files.write(in, raw.bytes());
        try (PDDocument d = Loader.loadPDF(in.toFile())) {
            var tokens = HonestClaim.gatedTokens(d);
            assertFalse(tokens.contains("Pat"), tokens.toString());
        }
        Path out = dir.resolve("pattern-text-2b.pdf");
        PdfToPdfA.convert(in, out, PdfToPdfA.Options.defaults().level(PdfALevel.A2B));
        assertTrue(Files.exists(out));
        VeraPdf.assertCompliant(out, PdfALevel.A2B);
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
    void auditReadsCodesFromAnArrayOperandToTj() throws Exception {
        // Some producers emit [(text)] Tj: those codes are shown glyphs for the width audit too.
        Path in = dir.resolve("lying-widths-array-tj.pdf");
        try (PDDocument d = new PDDocument()) {
            PDFont font = FontSamples.trueType(d);
            COSArray widths = (COSArray) font.getCOSObject().getDictionaryObject(COSName.WIDTHS);
            for (int i = 0; i < widths.size(); i++) {
                widths.set(i, COSInteger.get(1));
            }
            FontSamples.page(d, "BT /A 12 Tf 72 700 Td [(Shown)] Tj ET", font);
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
        // A candidate file with a deeply nested structure: parsing/auditing it can overflow the stack
        // (an Error, not an exception). The audit must contain that and refuse, never crash or pass it.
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

        // check() on the same hostile file: contained as an IOException or as issues-found, never an Error
        // escaping and never a clean verdict.
        try {
            PdfToPdfA.Check check = PdfToPdfA.check(hostile, PdfALevel.A2B);
            assertFalse(check.noIssuesFound(), "a hostile file must never audit clean");
            assertTrue(check.issuesFound());
        } catch (IOException e) {
            assertTrue(e.getMessage() != null && !e.getMessage().isBlank(), e.toString());
        }
    }
}

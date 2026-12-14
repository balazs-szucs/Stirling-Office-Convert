package stirling.software.officeconvert.pdfa;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class HonestClaimRefusalTest {

    @TempDir
    Path dir;

    private Path tfOnlyFontInput() throws Exception {
        Path in = dir.resolve("tf-only.pdf");
        try (PDDocument d = new PDDocument()) {
            FontSamples.page(d, "BT /A 12 Tf 72 700 Td (Shown) Tj ET BT /B 12 Tf 72 680 Td [(Selected)] Tj ET", FontSamples.trueType(d),
                    new PDType1Font(Standard14Fonts.FontName.HELVETICA));
            d.save(in.toFile());
        }
        return in;
    }

    private Path incompleteSeparationInput() throws Exception {
        Path in = dir.resolve("sep-incomplete.pdf");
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
    void aTfSelectedFontWithAnArrayShowIsEmbeddedAndClaimed() throws Exception {
        // FontUsage now reads codes from an array operand to Tj, so the converter embeds this font itself
        // and the claim is genuine (veraPDF-clean), where the audit previously had to refuse it.
        Path in = tfOnlyFontInput();
        Path out = dir.resolve("tf-only-2b.pdf");
        PdfToPdfA.convert(in, out, PdfToPdfA.Options.defaults().level(PdfALevel.A2B));
        assertTrue(Files.exists(out));
        VeraPdf.assertCompliant(out, PdfALevel.A2B);
        assertTrue(Converted.text(out).contains("Shown"));
    }

    @Test
    void theSynthFixtureIsEmbeddedAndClaimed() throws Exception {
        Path in = dir.resolve("fixture-input.pdf");
        try (var resource = getClass().getResourceAsStream("/synth/honest-claim/input.pdf")) {
            Files.copy(resource, in);
        }
        Path out = dir.resolve("fixture-input-2b.pdf");
        PdfToPdfA.convert(in, out, PdfToPdfA.Options.defaults().level(PdfALevel.A2B));
        assertTrue(Files.exists(out));
        VeraPdf.assertCompliant(out, PdfALevel.A2B);
    }

    @Test
    void anIncompleteSeparationColourSpaceRefusesTheClaim() throws Exception {
        Path in = incompleteSeparationInput();
        Path out = dir.resolve("sep-incomplete-2b.pdf");
        IOException e = assertThrows(IOException.class,
                () -> PdfToPdfA.convert(in, out, PdfToPdfA.Options.defaults().level(PdfALevel.A2B)), in.toString());
        assertTrue(e.getMessage().contains("Separation"), e.getMessage());
        assertFalse(Files.exists(out), "a refused claim must leave no output file");
    }

    @Test
    void theUnembeddedFontFixtureStillRefusesTheAudit() throws Exception {
        // The original synth fixture as a candidate output: its fonts are not embedded, so the audit
        // refuses it even though converting it (which embeds them) is now claimed above.
        Path fixture = dir.resolve("fixture-candidate.pdf");
        try (var resource = getClass().getResourceAsStream("/synth/honest-claim/input.pdf")) {
            Files.copy(resource, fixture);
        }
        PdfToPdfA.ClaimRefused e = assertThrows(PdfToPdfA.ClaimRefused.class,
                () -> PdfToPdfA.auditOutput(fixture, PdfALevel.A2B, null));
        assertTrue(e.failures().stream().anyMatch(f -> f.contains("not embedded")), e.failures().toString());
        PdfToPdfA.Check check = PdfToPdfA.check(fixture, PdfALevel.A2B);
        assertTrue(check.issuesFound());
        assertTrue(check.findings().stream().anyMatch(f -> f.contains("not embedded")), check.findings().toString());
    }

    @Test
    void anActualTextSpanDoesNotRefuseAValidClaim() throws Exception {
        // The gated extractor reads the glyphs under an /ActualText span; the stock stripper reads the
        // replacement text. Comparing those two extractors refused this file even though the converted
        // output passes the structural audit (and veraPDF) unchanged. One extractor on both sides must not.
        Path in = dir.resolve("actual-text.pdf");
        try (PDDocument d = new PDDocument()) {
            FontSamples.page(d, "/Span << /ActualText (ActualWord) >> BDC BT /A 12 Tf 72 700 Td (ShownGlyphs) Tj ET EMC",
                    FontSamples.trueType(d));
            d.save(in.toFile());
        }
        try (PDDocument d = Loader.loadPDF(in.toFile())) {
            assertTrue(HonestClaim.gatedText(d).contains("ShownGlyphs"));
            assertFalse(HonestClaim.gatedText(d).contains("ActualWord"));
            assertTrue(new PDFTextStripper().getText(d).contains("ActualWord"));
        }
        Path out = dir.resolve("actual-text-2b.pdf");
        PdfToPdfA.convert(in, out, PdfToPdfA.Options.defaults().level(PdfALevel.A2B));
        assertTrue(Files.exists(out), "a valid conversion must not be refused");
        VeraPdf.assertCompliant(out, PdfALevel.A2B);
        try (PDDocument d = Loader.loadPDF(out.toFile())) {
            assertTrue(HonestClaim.gatedText(d).contains("ShownGlyphs"));
            assertTrue(HonestClaim.audit(d, PdfALevel.A2B).isEmpty());
        }
    }

    private Path iccBasedInput(String name, byte[] profile) throws Exception {
        Path in = dir.resolve(name);
        try (PDDocument d = new PDDocument()) {
            FontSamples.page(d, "/C1 cs 1 sc 72 600 100 50 re f BT /A 12 Tf 72 700 Td (Shown) Tj ET",
                    FontSamples.trueType(d));
            COSStream stream = d.getDocument().createCOSStream();
            try (OutputStream out = stream.createOutputStream(COSName.FLATE_DECODE)) {
                out.write(profile);
            }
            COSArray space = new COSArray();
            space.add(COSName.ICCBASED);
            space.add(stream);
            COSDictionary colourSpaces = new COSDictionary();
            colourSpaces.setItem(COSName.getPDFName("C1"), space);
            d.getPage(0).getResources().getCOSObject().setItem(COSName.COLORSPACE, colourSpaces);
            d.save(in.toFile());
        }
        return in;
    }

    @Test
    void anIccProfileWithAnUnknownColourSpaceRefusesTheClaim() throws Exception {
        // An sRGB profile patched to declare '2CLR' with no /N: the converter kept it silently and
        // stamped PDF/A-2b, but veraPDF fails 6.2.4.2-1 (the profile does not conform to the ICC
        // spec for its declared colour space). The self-audit must refuse the claim instead.
        byte[] patched = IccProfiles.srgb();
        System.arraycopy("2CLR".getBytes(StandardCharsets.US_ASCII), 0, patched, 16, 4);
        Path in = iccBasedInput("icc-2clr.pdf", patched);
        Path out = dir.resolve("icc-2clr-2b.pdf");
        IOException e = assertThrows(IOException.class,
                () -> PdfToPdfA.convert(in, out, PdfToPdfA.Options.defaults().level(PdfALevel.A2B)));
        assertTrue(e.getMessage().contains("2CLR"), e.getMessage());
        assertFalse(Files.exists(out), "a refused claim must leave no output file");
    }

    @Test
    void aValidIccProfileWithoutNIsStillClaimed() throws Exception {
        Path in = iccBasedInput("icc-srgb.pdf", IccProfiles.srgb());
        Path out = dir.resolve("icc-srgb-2b.pdf");
        PdfToPdfA.convert(in, out, PdfToPdfA.Options.defaults().level(PdfALevel.A2B));
        assertTrue(Files.exists(out));
        VeraPdf.assertCompliant(out, PdfALevel.A2B);
    }

    @Test
    void theSameInputWithoutTheTfOnlyFontIsClaimed() throws Exception {
        Path in = dir.resolve("shown-only.pdf");
        try (PDDocument d = new PDDocument()) {
            FontSamples.page(d, "BT /A 12 Tf 72 700 Td (Shown) Tj ET", FontSamples.trueType(d));
            d.save(in.toFile());
        }
        Path out = dir.resolve("shown-only-2b.pdf");
        PdfToPdfA.convert(in, out, PdfToPdfA.Options.defaults().level(PdfALevel.A2B));
        assertTrue(Files.exists(out));
        VeraPdf.assertCompliant(out, PdfALevel.A2B);
        assertTrue(Converted.text(out).contains("Shown"));
    }
}

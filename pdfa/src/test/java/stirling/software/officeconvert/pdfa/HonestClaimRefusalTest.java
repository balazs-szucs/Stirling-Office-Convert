package stirling.software.officeconvert.pdfa;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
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
    void aTfSelectedFontWithAnUnreadableShowIsEmbeddedAndClaimed() throws Exception {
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

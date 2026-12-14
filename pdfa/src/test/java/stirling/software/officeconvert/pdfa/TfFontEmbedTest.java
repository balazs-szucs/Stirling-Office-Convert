package stirling.software.officeconvert.pdfa;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class TfFontEmbedTest {

    @TempDir
    Path dir;

    /**
     * A font selected by Tf but never used to show a glyph must still be embedded: veraPDF
     * clause 6.2.11.4.1-1 keys on the Tf selection, not on shown glyphs (kurah2h repro/050:
     * {@code /F0 36 Tf [] Tj} showed no glyphs, yet veraPDF flagged the unembedded font).
     * F0 is that shape; F2 is selected by Tf and immediately deselected by ET, also unused.
     */
    @Test
    void tfSelectedButUnusedFontIsEmbedded() throws Exception {
        RawPdf pdf = RawPdf.page(
                "/Font<</F0<</Type/Font/Subtype/Type1/BaseFont/Times-Italic>>"
                        + "/F1<</Type/Font/Subtype/Type1/BaseFont/Helvetica/Encoding/WinAnsiEncoding>>"
                        + "/F2<</Type/Font/Subtype/Type1/BaseFont/Helvetica-Oblique/Encoding/WinAnsiEncoding>>>>",
                "BT /F1 12 Tf 50 700 Td (Shown) Tj ET BT /F0 36 Tf [] Tj ET BT /F2 24 Tf ET");
        Path in = dir.resolve("tf-unused.pdf");
        Files.write(in, pdf.bytes());
        Path out = dir.resolve("tf-unused-out.pdf");
        PdfToPdfA.convert(in, out, PdfToPdfA.Options.defaults().level(PdfALevel.A2B));
        try (PDDocument d = Loader.loadPDF(out.toFile())) {
            for (String name : new String[] {"F0", "F2"}) {
                PDFont unused = d.getPage(0).getResources().getFont(COSName.getPDFName(name));
                assertNotNull(unused, name + " missing from output resources");
                COSDictionary fd = unused.getFontDescriptor() == null ? null
                        : unused.getFontDescriptor().getCOSObject();
                assertTrue(fd != null && (fd.getDictionaryObject(COSName.FONT_FILE) != null
                                || fd.getDictionaryObject(COSName.FONT_FILE2) != null
                                || fd.getDictionaryObject(COSName.FONT_FILE3) != null),
                        "Tf-selected but unused font " + name + " (" + unused.getName() + ") is not embedded");
                assertTrue(unused.isEmbedded(), name + " reports not embedded");
            }
        }
        VeraPdf.assertCompliant(out, PdfALevel.A2B);
    }
}

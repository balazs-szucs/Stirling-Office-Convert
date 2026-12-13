package stirling.software.officeconvert.pdfa;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;

import org.apache.pdfbox.contentstream.operator.Operator;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSInteger;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SalvagedInlineImageTest {

    @TempDir
    Path dir;

    @Test
    void writingDropsAnInlineImageWithoutData() throws Exception {
        Operator bi = Operator.getOperator("BI");
        COSDictionary params = new COSDictionary();
        params.setItem(COSName.WIDTH, COSInteger.get(2));
        params.setItem(COSName.HEIGHT, COSInteger.get(1));
        params.setItem(COSName.BITS_PER_COMPONENT, COSInteger.get(8));
        params.setItem(COSName.getPDFName("CS"), COSName.getPDFName("DeviceGray"));
        bi.setImageParameters(params);
        // No image data: PDFBox leaves this null when it cannot read an inline image.
        COSStream stream = new COSStream();
        ContentTokens.write(stream, List.of(Operator.getOperator("q"), bi, Operator.getOperator("Q")));
        byte[] written;
        try (InputStream in = stream.createInputStream()) {
            written = in.readAllBytes();
        }
        String content = new String(written, StandardCharsets.ISO_8859_1);
        assertFalse(content.contains("BI"), content);
        assertFalse(content.contains("EI"), content);
    }

    @Test
    void indirectReferencesInAnInlineImageDictionaryDoNotBreakPdfA() throws Exception {
        String content = "q BT /F1 12 Tf 72 720 Td (BeforeImage) Tj ET "
                + "BI /Width 2 /Height 1 /BPC 8 /CS /DeviceGray "
                + "/ACME_Private << /SomeDict << /Type /FooBar /Self 4 0 R >> >> "
                + "/Filter [/ASCIIHexDecode] /Length 4 ID 00FF> EI "
                + "BT /F1 12 Tf 72 700 Td (AfterImage) Tj ET Q";
        Path in = Hostile.write(dir, "indirect-inline", RawPdf.page(RawPdf.helvetica(), content));
        for (PdfALevel level : new PdfALevel[] {PdfALevel.A2B, PdfALevel.A4}) {
            Path out = dir.resolve("indirect-inline-" + level + ".pdf");
            PdfToPdfA.convert(in, out, PdfToPdfA.Options.defaults().level(level));
            assertTrue(Converted.text(out).contains("BeforeImage"), Converted.text(out));
            VeraPdf.assertCompliant(out, level);
        }
    }
}

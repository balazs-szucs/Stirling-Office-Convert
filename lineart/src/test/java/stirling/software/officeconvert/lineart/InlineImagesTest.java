package stirling.software.officeconvert.lineart;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.junit.jupiter.api.Test;

class InlineImagesTest {

    @Test
    void anInlineImageThatCannotBeLocatedIsReportedAndLeftAsItWas() throws IOException {
        byte[] content = content("EI%c\n");
        try (PDDocument doc = doc(content)) {
            LineArt.Result result = LineArt.convert(doc, LineArt.Options.defaults());
            assertTrue(result.warnings().stream().anyMatch(w -> w.contains("inline image")),
                    result.warnings().toString());
            assertEquals(0, result.converted());
            assertEquals(new String(content, StandardCharsets.ISO_8859_1),
                    new String(doc.getPage(0).getContents().readAllBytes(), StandardCharsets.ISO_8859_1));
        }
    }

    @Test
    void aPlainInlineImageStillConvertsWithoutThatWarning() throws IOException {
        byte[] content = content("EI Q ");
        try (PDDocument doc = doc(content)) {
            LineArt.Result result = LineArt.convert(doc, LineArt.Options.defaults());
            assertEquals(1, result.converted(), result.toString());
            assertTrue(result.warnings().stream().noneMatch(w -> w.contains("inline image")),
                    result.warnings().toString());
        }
    }

    private static byte[] content(String after) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(("q 200 0 0 200 100 300 cm BI /W 2 /H 2 /BPC 8 /CS /G ID ")
                .getBytes(StandardCharsets.ISO_8859_1));
        out.write(new byte[] {0x20, 0x60, (byte) 0xA0, (byte) 0xE0});
        out.writeBytes(("\n" + after + "0 0 100 100 re f").getBytes(StandardCharsets.ISO_8859_1));
        return out.toByteArray();
    }

    private static PDDocument doc(byte[] content) throws IOException {
        PDDocument doc = new PDDocument();
        PDPage page = new PDPage(PDRectangle.LETTER);
        page.setResources(new PDResources());
        PDStream stream = new PDStream(doc);
        COSStream cos = stream.getCOSObject();
        try (OutputStream os = cos.createOutputStream()) {
            os.write(content);
        }
        page.setContents(stream);
        doc.addPage(page);
        return doc;
    }

    @Test
    void locatePairsPlainAndRejectsDelimiterEndedImages() throws IOException {
        assertTrue(InlineImages.locate(content("EI Q ")) != null);
        org.junit.jupiter.api.Assertions.assertNull(InlineImages.locate(content("EI%c\n")));
    }
}

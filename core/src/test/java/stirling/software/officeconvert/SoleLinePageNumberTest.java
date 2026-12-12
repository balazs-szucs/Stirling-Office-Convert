package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;

import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SoleLinePageNumberTest {

    private static final PDType1Font FONT = new PDType1Font(Standard14Fonts.FontName.HELVETICA);

    @TempDir Path dir;

    private Path sharedFontShape(int pages, boolean withBody) throws IOException {
        Path pdf = dir.resolve("shared.pdf");
        try (PDDocument doc = new PDDocument()) {
            PDImageXObject image = LosslessFactory.createFromImage(doc, new BufferedImage(50, 50, BufferedImage.TYPE_BYTE_GRAY));
            PDResources shared = new PDResources();
            shared.put(COSName.getPDFName("F1"), FONT);
            shared.put(COSName.getPDFName("Im1"), image);
            for (int n = 1; n <= pages; n++) {
                PDPage page = new PDPage(PDRectangle.LETTER);
                page.setResources(shared);
                doc.addPage(page);
                try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                    text(cs, 72, 720, "page " + n);
                    cs.drawImage(image, 72, 72, 468, 468);
                    if (withBody) {
                        text(cs, 72, 600, "Body line on page " + n);
                    }
                }
            }
            doc.save(pdf.toFile());
        }
        return pdf;
    }

    private static void text(PDPageContentStream cs, float x, float y, String s) throws IOException {
        cs.beginText();
        cs.setFont(FONT, 24);
        cs.newLineAtOffset(x, y);
        cs.showText(s);
        cs.endText();
    }

    @Test
    void solePageNumberLinesStayInTheBodyOnEveryPage() throws Exception {
        String text = OfficeConvert.text(sharedFontShape(4, false));
        for (int n = 1; n <= 4; n++) {
            assertTrue(text.contains("page " + n), text);
        }
    }

    @Test
    void aSolePageNumberLineStaysInTheBodyOnAOnePageDocument() throws Exception {
        String text = OfficeConvert.text(sharedFontShape(1, false));
        assertTrue(text.contains("page 1"), text);
    }

    @Test
    void sharedResourcesFixtureKeepsItsSoleLines() throws Exception {
        Path pdf = dir.resolve("fixture.pdf");
        try (InputStream in = getClass().getResourceAsStream("/synth/shared-font-xobject/input.pdf")) {
            Files.copy(in, pdf);
        }
        String text = OfficeConvert.text(pdf);
        for (int n = 1; n <= 4; n++) {
            assertTrue(text.contains("page " + n), text);
        }
    }

    @Test
    void bodyTextAfterARepeatedPageNumberLineIsStillRead() throws Exception {
        String text = OfficeConvert.text(sharedFontShape(4, true));
        assertTrue(text.contains("Body line on page 3"), text);
    }
}

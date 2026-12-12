package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.junit.jupiter.api.Test;

class ScanOcrTextTest {

    @Test
    void invisibleScanTextSurvivesOverInkedScan() throws IOException {
        String text = text(inkedScan());
        assertTrue(text.contains("Recognised scan words"), text);
        assertTrue(text.contains("second line of the scan"), text);
    }

    @Test
    void invisibleScanTextSurvivesOverBlankScan() throws IOException {
        String text = text(blankScan());
        assertTrue(text.contains("Recognised scan words"), text);
    }

    private static String text(PDDocument document) throws IOException {
        try (document) {
            return PdfToText.text(document, PdfToDocx.Options.defaults());
        }
    }

    private static PDDocument inkedScan() throws IOException {
        BufferedImage scan = new BufferedImage(400, 520, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = scan.createGraphics();
        g.setColor(new Color(128, 128, 128));
        g.fillRect(0, 0, 400, 520);
        g.dispose();
        return document(scan);
    }

    private static PDDocument blankScan() throws IOException {
        BufferedImage scan = new BufferedImage(400, 520, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = scan.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, 400, 520);
        g.dispose();
        return document(scan);
    }

    private static PDDocument document(BufferedImage scan) throws IOException {
        PDDocument document = new PDDocument();
        PDPage page = new PDPage(PDRectangle.LETTER);
        PDResources resources = new PDResources();
        resources.put(COSName.getPDFName("F1"), new PDType1Font(Standard14Fonts.FontName.HELVETICA));
        PDImageXObject image = LosslessFactory.createFromImage(document, scan);
        resources.put(COSName.getPDFName("Im1"), image);
        page.setResources(resources);
        document.addPage(page);
        String content = "q 612 0 0 792 0 0 cm /Im1 Do Q"
                + " 3 Tr BT /F1 12 Tf 72 700 Td (Recognised scan words here) Tj ET"
                + " BT /F1 12 Tf 72 680 Td (second line of the scan) Tj ET"
                + " BT /F1 12 Tf 72 660 Td (third line follows after that) Tj ET";
        page.setContents(stream(document, content));
        return document;
    }

    private static PDStream stream(PDDocument document, String content) throws IOException {
        PDStream stream = new PDStream(document);
        try (OutputStream out = stream.createOutputStream()) {
            out.write(content.getBytes(StandardCharsets.US_ASCII));
        }
        return stream;
    }
}

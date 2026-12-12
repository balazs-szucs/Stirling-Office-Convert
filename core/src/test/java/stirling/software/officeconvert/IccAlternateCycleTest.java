package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSObject;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class IccAlternateCycleTest {

    @TempDir Path dir;

    // An ICCBased colour space whose /Alternate is itself: resolving it recurses until the stack gives out (pdf.js
    @Test
    void selfAlternateIccColourSpaceDoesNotOverflow() throws Exception {
        Path pdf = dir.resolve("icc-cycle.pdf");
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.A4);
            doc.addPage(page);

            PDStream icc = new PDStream(doc);
            COSObject iccRef = new COSObject(icc.getCOSObject());
            COSArray alternate = new COSArray();
            alternate.add(COSName.getPDFName("ICCBased"));
            alternate.add(iccRef);
            COSDictionary iccDict = icc.getCOSObject();
            iccDict.setInt(COSName.getPDFName("N"), 3);
            iccDict.setItem(COSName.ALTERNATE, alternate);
            try (OutputStream out = icc.createOutputStream()) {
                out.write(new byte[16]);
            }

            COSArray colourSpace = new COSArray();
            colourSpace.add(COSName.getPDFName("ICCBased"));
            colourSpace.add(iccRef);
            PDResources resources = new PDResources();
            resources.put(COSName.getPDFName("F1"), new PDType1Font(Standard14Fonts.FontName.HELVETICA));
            COSDictionary spaces = new COSDictionary();
            spaces.setItem(COSName.getPDFName("CS1"), colourSpace);
            resources.getCOSObject().setItem(COSName.COLORSPACE, spaces);
            page.setResources(resources);

            PDStream content = new PDStream(doc);
            try (OutputStream out = content.createOutputStream()) {
                out.write("/CS1 cs BT /F1 12 Tf 1 0 0 1 72 720 Tm (Hello) Tj ET"
                        .getBytes(StandardCharsets.US_ASCII));
            }
            page.setContents(content);
            doc.save(pdf.toFile());
        }
        Path txt = dir.resolve("icc-cycle.txt");
        PdfToText.convert(pdf, txt, PdfToDocx.Options.defaults());
        String text = Files.readString(txt, StandardCharsets.UTF_8);
        assertTrue(text.contains("Hello"), text);
    }
}

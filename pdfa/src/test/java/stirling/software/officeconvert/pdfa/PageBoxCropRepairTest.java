package stirling.software.officeconvert.pdfa;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSInteger;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PageBoxCropRepairTest {

    @TempDir
    Path dir;

    @Test
    void nonNumericCropBoxDoesNotSurvive() throws Exception {
        Path in = dir.resolve("nonnumeric.pdf");
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.LETTER);
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.beginText();
                cs.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                cs.newLineAtOffset(72, 700);
                cs.showText("BOXtext");
                cs.endText();
            }
            COSArray crop = new COSArray();
            crop.add(COSInteger.ZERO);
            crop.add(COSInteger.ZERO);
            crop.add(COSName.getPDFName("bogus"));
            crop.add(COSInteger.get(792));
            page.getCOSObject().setItem(COSName.CROP_BOX, crop);
            doc.save(in.toFile());
        }
        Path out = dir.resolve("nonnumeric-pdfa.pdf");
        PdfToPdfA.convert(in, out);
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            assertTrue(doc.getPage(0).getCropBox().getWidth() > 0, "effective crop must have area");
            assertTrue(doc.getPage(0).getCropBox().getHeight() > 0, "effective crop must have area");
        }
    }
}

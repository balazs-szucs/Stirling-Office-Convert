package stirling.software.officeconvert.optimize;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.nio.file.Files;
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

class PageBoxRewriteTest {

    @TempDir
    Path dir;

    private Path input(String name, PDPageMutator mutate) throws Exception {
        Path in = dir.resolve(name + ".pdf");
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
            mutate.apply(page);
            doc.save(in.toFile());
        }
        return in;
    }

    private interface PDPageMutator {
        void apply(PDPage page);
    }

    private Path optimize(Path in) throws Exception {
        Path out = dir.resolve(in.getFileName().toString().replace(".pdf", "-optimized.pdf"));
        PdfOptimizer.optimize(in, out);
        return out;
    }

    @Test
    void shortCropBoxIsDropped() throws Exception {
        Path in = input("short", page -> {
            COSArray crop = new COSArray();
            crop.add(COSInteger.ZERO);
            crop.add(COSInteger.ZERO);
            crop.add(COSInteger.get(612));
            page.getCOSObject().setItem(COSName.CROP_BOX, crop);
        });
        try (PDDocument doc = Loader.loadPDF(optimize(in).toFile())) {
            assertNull(doc.getPage(0).getCOSObject().getDictionaryObject(COSName.CROP_BOX));
            assertEquals(612f, doc.getPage(0).getCropBox().getWidth(), 0.01);
        }
    }

    @Test
    void nonNumericCropBoxIsDropped() throws Exception {
        Path in = input("nonnumeric", page -> {
            COSArray crop = new COSArray();
            crop.add(COSInteger.ZERO);
            crop.add(COSInteger.ZERO);
            crop.add(COSName.getPDFName("bogus"));
            crop.add(COSInteger.get(792));
            page.getCOSObject().setItem(COSName.CROP_BOX, crop);
        });
        try (PDDocument doc = Loader.loadPDF(optimize(in).toFile())) {
            assertNull(doc.getPage(0).getCOSObject().getDictionaryObject(COSName.CROP_BOX));
        }
    }

    @Test
    void zeroAreaCropBoxIsDropped() throws Exception {
        Path in = input("zero", page -> page.setCropBox(new PDRectangle(100, 100, 0, 200)));
        try (PDDocument doc = Loader.loadPDF(optimize(in).toFile())) {
            assertNull(doc.getPage(0).getCOSObject().getDictionaryObject(COSName.CROP_BOX));
            assertEquals(792f, doc.getPage(0).getCropBox().getHeight(), 0.01);
        }
    }

    @Test
    void validCropBoxSurvivesVerbatim() throws Exception {
        Path in = input("valid", page -> page.setCropBox(new PDRectangle(72, 72, 468, 648)));
        Path out = optimize(in);
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            PDRectangle crop = doc.getPage(0).getCropBox();
            assertEquals(72f, crop.getLowerLeftX(), 0.01);
            assertEquals(468f, crop.getWidth(), 0.01);
            assertEquals(648f, crop.getHeight(), 0.01);
        }
        assertTrue2(Files.size(out) > 0);
    }

    private static void assertTrue2(boolean v) {
        if (!v) {
            throw new AssertionError("empty output");
        }
    }
}

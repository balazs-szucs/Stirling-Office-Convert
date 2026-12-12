package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSFloat;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.junit.jupiter.api.Test;

/** Reading a small page range of a many-page document must not seed (mutate) the resources of pages outside that range */
class LazyRangeSeedingTest {

    private static final float[] DAYLIGHT = {0.9505f, 1f, 1.0888f};

    @Test
    void onlyReadPagesAreSeeded() throws IOException {
        COSDictionary first = calRgb();
        COSDictionary last = calRgb();
        try (PDDocument document = document(first, last)) {
            PageReader reader = new PageReader(document);
            List<Integer> seen = new ArrayList<>();
            reader.read(0, 0, false, page -> seen.add(page.index()));
            assertEquals(List.of(0), seen);
            // Page 1 was read: its CalRGB space was adapted to D50 (unit white).
            assertUnitWhite(first);
            // Page 2 was not read: untouched.
            assertEquals(new COSFloat(DAYLIGHT[0]),
                    ((COSArray) last.getDictionaryObject(COSName.getPDFName("WhitePoint"))).getObject(0));
            // Reading it now seeds it.
            reader.read(1, 1, false, page -> seen.add(page.index()));
            assertUnitWhite(last);
        }
    }

    @Test
    void rangeReadVisitsOnlyRangePagesInOrder() throws IOException {
        try (PDDocument document = document(calRgb(), calRgb(), calRgb())) {
            PageReader reader = new PageReader(document);
            List<Integer> seen = new ArrayList<>();
            reader.read(1, 2, false, page -> seen.add(page.index()));
            assertEquals(List.of(1, 2), seen);
        }
    }

    private static void assertUnitWhite(COSDictionary dict) {
        COSArray white = (COSArray) dict.getDictionaryObject(COSName.getPDFName("WhitePoint"));
        assertEquals(new COSFloat(1f), white.getObject(0));
        assertEquals(new COSFloat(1f), white.getObject(1));
        assertEquals(new COSFloat(1f), white.getObject(2));
    }

    private static COSDictionary calRgb() {
        COSDictionary dict = new COSDictionary();
        COSArray white = new COSArray();
        for (float v : DAYLIGHT) {
            white.add(new COSFloat(v));
        }
        dict.setItem(COSName.getPDFName("WhitePoint"), white);
        COSArray gamma = new COSArray();
        for (int i = 0; i < 3; i++) {
            gamma.add(new COSFloat(1f));
        }
        dict.setItem(COSName.getPDFName("Gamma"), gamma);
        COSArray matrix = new COSArray();
        for (float v : new float[] {0.4124f, 0.2126f, 0.0193f, 0.3576f, 0.715f, 0.1192f, 0.1805f, 0.0722f, 0.9505f}) {
            matrix.add(new COSFloat(v));
        }
        dict.setItem(COSName.MATRIX, matrix);
        return dict;
    }

    private static PDDocument document(COSDictionary... spaces) {
        PDDocument document = new PDDocument();
        for (COSDictionary dict : spaces) {
            PDPage page = new PDPage(PDRectangle.LETTER);
            document.addPage(page);
            COSArray space = new COSArray();
            space.add(COSName.getPDFName("CalRGB"));
            space.add(dict);
            COSDictionary colorSpaces = new COSDictionary();
            colorSpaces.setItem(COSName.getPDFName("CS0"), space);
            PDResources resources = new PDResources();
            resources.getCOSObject().setItem(COSName.COLORSPACE, colorSpaces);
            page.setResources(resources);
        }
        return document;
    }
}

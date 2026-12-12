package stirling.software.officeconvert.optimize;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class NamedColourSpaceTest {

    @TempDir
    Path dir;

    private static final PdfOptimizer.Options REWRITE = PdfOptimizer.Options.defaults().alwaysRewrite(true);

    private static COSDictionary colourSpaces(Path pdf) throws Exception {
        try (PDDocument d = Loader.loadPDF(pdf.toFile())) {
            return d.getPage(0).getResources().getCOSObject().getCOSDictionary(COSName.COLORSPACE);
        }
    }

    @Test
    void aColourSpaceNamedOnlyByAShadingStays() throws Exception {
        RawPdf r = RawPdf.page("/ColorSpace<</CS1[/CalRGB<</WhitePoint[0.9505 1 1]/Gamma[2.2 2.2 2.2]>>]/CS9/DeviceGray>>"
                + "/Shading<</Sh1<</ShadingType 2/ColorSpace/CS1/Coords[0 0 100 100]/Function 5 0 R>>>>",
                "/Sh1 sh");
        r.add("<</FunctionType 2/Domain[0 1]/C0[1 0 0]/C1[0 0 1]/N 1>>");
        Path in = r.write(dir, "shadingcs");
        Path out = dir.resolve("shadingcs-out.pdf");
        PdfOptimizer.optimize(in, out, REWRITE);
        COSDictionary spaces = colourSpaces(out);
        assertNotNull(spaces);
        assertTrue(spaces.containsKey(COSName.getPDFName("CS1")), "the shading's colour space is kept: " + spaces.keySet());
        assertFalse(spaces.containsKey(COSName.getPDFName("CS9")), "a truly unused colour space still goes");
        Pages.assertSameRendering(in, out);
    }

    @Test
    void aColourSpaceNamedOnlyByAnImageStays() throws Exception {
        RawPdf r = RawPdf.page("/ColorSpace<</CS1/DeviceRGB/CS9/DeviceGray>>/XObject<</Im 5 0 R>>",
                "q 20 0 0 20 50 50 cm /Im Do Q");
        r.add(RawPdf.stream("/Type/XObject/Subtype/Image/Width 2/Height 2/ColorSpace/CS1/BitsPerComponent 8",
                "\u00ff\u0000\u0000\u0000\u00ff\u0000\u0000\u0000\u00ff\u00ff\u00ff\u00ff"));
        Path in = r.write(dir, "imagecs");
        Path out = dir.resolve("imagecs-out.pdf");
        PdfOptimizer.optimize(in, out, REWRITE);
        COSDictionary spaces = colourSpaces(out);
        assertNotNull(spaces);
        assertTrue(spaces.containsKey(COSName.getPDFName("CS1")), "the image's colour space is kept: " + spaces.keySet());
        assertFalse(spaces.containsKey(COSName.getPDFName("CS9")));
        Pages.assertSameRendering(in, out);
    }

    @Test
    void aColourSpaceNamedOnlyAsAnIndexedBaseStays() throws Exception {
        RawPdf r = RawPdf.page("/ColorSpace<</CS1[/Indexed/CSBase 1<00010203>]/CSBase/DeviceRGB/CS9/DeviceGray>>"
                + "/XObject<</Im 5 0 R>>", "q 20 0 0 20 50 50 cm /Im Do Q");
        r.add(RawPdf.stream("/Type/XObject/Subtype/Image/Width 2/Height 2/ColorSpace/CS1/BitsPerComponent 8",
                "\u0000\u0001\u0002\u0003"));
        Path in = r.write(dir, "indexedcs");
        Path out = dir.resolve("indexedcs-out.pdf");
        PdfOptimizer.optimize(in, out, REWRITE);
        COSDictionary spaces = colourSpaces(out);
        assertNotNull(spaces);
        assertTrue(spaces.containsKey(COSName.getPDFName("CSBase")), "the Indexed base is kept: " + spaces.keySet());
        assertTrue(spaces.containsKey(COSName.getPDFName("CS1")));
        assertFalse(spaces.containsKey(COSName.getPDFName("CS9")));
        Pages.assertSameRendering(in, out);
    }
}

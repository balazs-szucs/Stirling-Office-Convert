package stirling.software.officeconvert.optimize;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

class CyclingColourSpaceOptimizeTest {

    @TempDir
    Path dir;

    private static final PdfOptimizer.Options AT_150_DPI = PdfOptimizer.Options.defaults()
            .images(new PdfOptimizer.Images(150, 0.7f));

    @Test
    @Timeout(value = 60, unit = TimeUnit.SECONDS)
    void anImageWithASelfBasedIndexedSpaceOptimizes() throws Exception {
        Path out = optimize(cyclicPdf("indexed-cycle", "[/Indexed 6 0 R 0 <000000>]"));
        assertImageSurvives(out);
    }

    @Test
    @Timeout(value = 60, unit = TimeUnit.SECONDS)
    void anImageWithASelfAlternateSeparationSpaceOptimizes() throws Exception {
        Path out = optimize(cyclicPdf("separation-cycle",
                "[/Separation /Orange 6 0 R <</FunctionType 2/Domain[0 1]/C0[0 0 0 0]/C1[0 0 0 1]/N 1>>]"));
        assertImageSurvives(out);
    }

    @Test
    @Timeout(value = 60, unit = TimeUnit.SECONDS)
    void anImageWithASelfAlternateDeviceNSpaceOptimizes() throws Exception {
        Path out = optimize(cyclicPdf("devicen-cycle",
                "[/DeviceN [/Cyan /Magenta] 6 0 R <</FunctionType 2/Domain[0 1 0 1]"
                        + "/C0[0 0 0 0]/C1[0 0 0 1]/N 1>>]"));
        assertImageSurvives(out);
    }

    private void assertImageSurvives(Path out) throws Exception {
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            PDPage page = doc.getPage(0);
            assertNotNull(page);
            PDResources resources = page.getResources();
            PDImageXObject image = (PDImageXObject) resources.getXObject(
                    resources.getXObjectNames().iterator().next());
            assertEquals(8, image.getCOSObject().getInt(COSName.WIDTH));
        }
    }

    private Path optimize(Path in) throws Exception {
        Path out = dir.resolve("out-" + in.getFileName());
        PdfOptimizer.optimize(in, out, AT_150_DPI);
        return out;
    }

    private Path cyclicPdf(String name, String colourSpace) throws Exception {
        RawPdf pdf = RawPdf.page("/XObject<</Im1 5 0 R>>", "q 144 0 0 144 28 28 cm /Im1 Do Q");
        byte[] samples = new byte[64];
        pdf.add(RawPdf.stream("/Type/XObject/Subtype/Image/Width 8/Height 8/BitsPerComponent 8"
                + "/ColorSpace 6 0 R", samples));
        pdf.add(colourSpace);
        return pdf.write(dir, name);
    }
}

package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.util.Map;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.graphics.PDXObject;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;

import stirling.software.officeconvert.PdfToDocx;
import stirling.software.officeconvert.PdfToText;

/**
 * Synth trio (core/src/test/resources/synth/image-caps): input.pdf
 * carries header-only hostile images per format plus a text marker and one
 * legitimate small image; output.pdf is the same page with only the
 * legitimate image. Hostile images must be refused before allocation while
 * the text still converts.
 */
class ImageCapsSynthTest {

    private static byte[] resource(String name) throws IOException {
        String path = "/synth/image-caps/" + name;
        try (InputStream in = ImageCapsSynthTest.class.getResourceAsStream(path)) {
            assertNotNull(in, path);
            return in.readAllBytes();
        }
    }

    private static Map<String, PDImageXObject> images(PDDocument doc) throws IOException {
        PDPage page = doc.getPage(0);
        PDResources resources = page.getResources();
        java.util.Map<String, PDImageXObject> out = new java.util.TreeMap<>();
        for (org.apache.pdfbox.cos.COSName name : resources.getXObjectNames()) {
            PDXObject x = resources.getXObject(name);
            if (x instanceof PDImageXObject image) {
                out.put(name.getName(), image);
            }
        }
        return out;
    }

    @Test
    void hostileImagesAreRefusedBeforeAllocationAndTheTextSurvives() throws Exception {
        byte[] input = resource("input.pdf");
        try (PDDocument doc = Loader.loadPDF(input)) {
            assertTrue(new PDFTextStripper().getText(doc).contains("FD503 IMAGE CAPS"));
            Map<String, PDImageXObject> images = images(doc);
            for (String hostile : new String[] {"ImJpeg", "ImJpx", "ImJbig2", "ImCcitt", "ImPred", "ImFlate"}) {
                PDImageXObject image = images.get(hostile);
                assertNotNull(image, hostile);
                assertFalse(ImageBudget.affordable(image),
                        hostile + " coded=" + ImageBudget.codedBytes(image));
            }
            assertTrue(ImageBudget.affordable(images.get("ImGood")));
            String text = PdfToText.text(doc, PdfToDocx.Options.defaults());
            assertTrue(text.contains("FD503 IMAGE CAPS"), text);
        }
    }

    @Test
    void theExpectedOutputCarriesOnlyTheLegitimateImage() throws Exception {
        try (PDDocument doc = Loader.loadPDF(resource("output.pdf"))) {
            assertTrue(new PDFTextStripper().getText(doc).contains("FD503 IMAGE CAPS"));
            Map<String, PDImageXObject> images = images(doc);
            assertTrue(images.containsKey("ImGood"), images.keySet().toString());
            for (Map.Entry<String, PDImageXObject> e : images.entrySet()) {
                assertTrue(ImageBudget.affordable(e.getValue()), e.getKey());
            }
        }
        assertNotNull(resource("README.txt"));
    }
}

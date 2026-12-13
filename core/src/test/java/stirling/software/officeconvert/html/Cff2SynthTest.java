package stirling.software.officeconvert.html;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Set;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;

/**
 * The synth CFF2 trio: a Type0/CIDFontType0 page whose FontFile3 /OpenType
 * program carries a CFF2 outline table. Extraction reads the text, the page renders,
 * and the web-font path returns the embedded program whole (PDFBox cannot subset a
 * CFF2 program and would otherwise hand back its own substitute font).
 */
class Cff2SynthTest {

    private static byte[] resource(String name) throws Exception {
        try (InputStream in = Cff2SynthTest.class.getResourceAsStream("/synth/cff2/" + name)) {
            assertNotNull(in, "trio resource missing: " + name);
            return in.readAllBytes();
        }
    }

    private static byte[] rawProgram(PDDocument d) throws Exception {
        COSDictionary fonts = (COSDictionary) d.getPage(0).getResources().getCOSObject()
                .getDictionaryObject(COSName.FONT);
        COSDictionary fontDict = (COSDictionary) fonts.getDictionaryObject(COSName.getPDFName("F1"));
        COSArray descendants = (COSArray) fontDict.getDictionaryObject(COSName.DESCENDANT_FONTS);
        COSDictionary cid = (COSDictionary) descendants.getObject(0);
        COSDictionary fd = (COSDictionary) cid.getDictionaryObject(COSName.FONT_DESC);
        COSStream stream = (COSStream) fd.getDictionaryObject(COSName.FONT_FILE3);
        assertNotNull(stream, "raw FontFile3 missing");
        assertEquals("OpenType", stream.getNameAsString(COSName.SUBTYPE));
        assertEquals("CIDFontType0", cid.getNameAsString(COSName.SUBTYPE));
        try (InputStream in = stream.createInputStream()) {
            return in.readAllBytes();
        }
    }

    @Test
    void theTrioInputExtractsRendersAndYieldsItsProgramWhole() throws Exception {
        byte[] input = resource("input.pdf");
        byte[] program;
        try (PDDocument d = Loader.loadPDF(input)) {
            // Read the raw program before any font object is created: creating one
            // makes PDFBox rename FontFile3 to FontFile2 in its in-memory model.
            program = rawProgram(d);
            assertEquals("Hello CFF2", new PDFTextStripper().getText(d).strip());
            BufferedImage img = new PDFRenderer(d).renderImage(0, 1.0f);
            int dark = 0;
            for (int y = 0; y < img.getHeight(); y++) {
                for (int x = 0; x < img.getWidth(); x++) {
                    if ((img.getRGB(x, y) & 0xFFFFFF) != 0xFFFFFF) {
                        dark++;
                    }
                }
            }
            assertTrue(dark > 100, "rendered page must draw the text, dark pixels=" + dark);

            assertEquals("OTTO", new String(program, 0, 4, StandardCharsets.ISO_8859_1));
            assertTrue(PdfWebFonts.hasCff2Table(program));

            // Called on the loaded font object, after PDFBox has renamed FontFile3 to
            // FontFile2 in memory and failed to draw CFF2 from it.
            PDFont font = d.getPage(0).getResources().getFont(COSName.getPDFName("F1"));
            byte[] web = PdfWebFonts.webFont(font, Set.of(0x48, 0x65, 0x6C, 0x6F, 0x20, 0x43, 0x46, 0x32));
            assertNotNull(web, "a CFF2 program is still an embedded web font");
            assertArrayEquals(program, web, "the web font is the embedded program, not a substitute subset");
        }
    }

    @Test
    void theTrioOutputIsTheOptimizerKeepingTheProgramWhole() throws Exception {
        byte[] inputProgram;
        try (PDDocument d = Loader.loadPDF(resource("input.pdf"))) {
            inputProgram = rawProgram(d);
        }
        try (PDDocument d = Loader.loadPDF(resource("output.pdf"))) {
            byte[] outputProgram = rawProgram(d);
            assertEquals("Hello CFF2", new PDFTextStripper().getText(d).strip());
            assertArrayEquals(inputProgram, outputProgram,
                    "optimizer output keeps the CFF2 program byte for byte");
            assertFalse(PdfWebFonts.hasCff2Table(null));
        }
    }
}

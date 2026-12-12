package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;

import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.rendering.ImageType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import stirling.software.officeconvert.OfficeConvert;

/** A JBIG2Decode image whose DecodeParms /JBIG2Globals points at the image stream itself. */
class Jbig2GlobalsCycleTest {

    // A minimal JBIG2 file-header segment stream (as in the synthesized fixture).
    private static final String JBIG2_BYTES =
            "974a42320d0a1a0a0100000001000000003000010000001300000080000000600000000000000000010000000000012600010000003e00000080000000600000000000000000000003fffdff02fefefeab5e45b44cd954041e0f931e83ff7fff7fff7fff106b99658488a55599fb2bdf8b1fffac00000002310001000000000000000333000100000000";

    private static PDImageXObject cyclicImage(PDDocument doc) throws IOException {
        COSStream image = doc.getDocument().createCOSStream();
        image.setItem(COSName.TYPE, COSName.XOBJECT);
        image.setItem(COSName.SUBTYPE, COSName.IMAGE);
        image.setInt(COSName.WIDTH, 128);
        image.setInt(COSName.HEIGHT, 96);
        image.setInt(COSName.BITS_PER_COMPONENT, 1);
        image.setItem(COSName.COLORSPACE, COSName.DEVICEGRAY);
        image.setItem(COSName.FILTER, COSName.JBIG2_DECODE);
        COSDictionary parms = new COSDictionary();
        parms.setItem(COSName.JBIG2_GLOBALS, image);
        image.setItem(COSName.DECODE_PARMS, parms);
        try (OutputStream out = image.createRawOutputStream()) {
            out.write(HexFormat.of().parseHex(JBIG2_BYTES));
        }
        return new PDImageXObject(new PDStream(image), null);
    }

    private static PDDocument document() throws IOException {
        PDDocument doc = new PDDocument();
        PDImageXObject image = cyclicImage(doc);
        PDPage page = new PDPage(PDRectangle.LETTER);
        page.setResources(new PDResources());
        PDStream content = new PDStream(doc);
        try (OutputStream out = content.createOutputStream()) {
            out.write("q 128 0 0 96 72 600 cm /Im Do Q".getBytes(StandardCharsets.ISO_8859_1));
        }
        page.setContents(content);
        page.getResources().put(COSName.getPDFName("Im"), image);
        doc.addPage(page);
        return doc;
    }

    @Test
    @Timeout(60)
    void aJbig2ImageWhoseGlobalsAreItselfIsNotDecoded() throws IOException {
        try (PDDocument doc = new PDDocument()) {
            PDImageXObject image = cyclicImage(doc);
            assertEquals(0, ImageBudget.step(image));
            assertNull(ImageBudget.fitted(image));
            assertTrue(!ImageBudget.affordable(image));
        }
    }

    @Test
    @Timeout(60)
    void aPageWithACyclicJbig2ImageStillDraws() throws IOException {
        try (PDDocument doc = document()) {
            BufferedImage drawn = new GuardedRenderer(doc, "a test").draw(0, 0.25f, ImageType.RGB);
            assertNotNull(drawn);
        }
    }

    @Test
    @Timeout(60)
    void aJbig2ImageInAGlobalsPairCycleIsNotDecoded() throws IOException {
        try (PDDocument doc = new PDDocument()) {
            PDImageXObject image = cyclicImage(doc);
            COSStream other = doc.getDocument().createCOSStream();
            other.setItem(COSName.FILTER, COSName.JBIG2_DECODE);
            COSDictionary otherParms = new COSDictionary();
            otherParms.setItem(COSName.JBIG2_GLOBALS, image.getCOSObject());
            other.setItem(COSName.DECODE_PARMS, otherParms);
            try (OutputStream out = other.createRawOutputStream()) {
                out.write(HexFormat.of().parseHex(JBIG2_BYTES));
            }
            COSDictionary parms = new COSDictionary();
            parms.setItem(COSName.JBIG2_GLOBALS, other);
            image.getCOSObject().setItem(COSName.DECODE_PARMS, parms);
            assertEquals(0, ImageBudget.step(image));
        }
    }

    @Test
    @Timeout(60)
    void aJbig2ImageWithSeparateGlobalsIsStillDecoded() throws IOException {
        try (PDDocument doc = new PDDocument()) {
            PDImageXObject image = cyclicImage(doc);
            COSStream globals = doc.getDocument().createCOSStream();
            try (OutputStream out = globals.createRawOutputStream()) {
                out.write(HexFormat.of().parseHex(JBIG2_BYTES));
            }
            COSDictionary parms = new COSDictionary();
            parms.setItem(COSName.JBIG2_GLOBALS, globals);
            image.getCOSObject().setItem(COSName.DECODE_PARMS, parms);
            assertEquals(1, ImageBudget.step(image));
        }
    }

    @Test
    @Timeout(120)
    void aPageWithACyclicJbig2ImageStillConverts() throws IOException {
        try (PDDocument doc = document()) {
            ByteArrayOutputStream txt = new ByteArrayOutputStream();
            OfficeConvert.convert(doc, txt, OfficeConvert.Format.TXT, OfficeConvert.Settings.defaults());
            assertNotNull(txt);
        }
        try (PDDocument doc = document()) {
            ByteArrayOutputStream docx = new ByteArrayOutputStream();
            OfficeConvert.convert(doc, docx, OfficeConvert.Format.DOCX, OfficeConvert.Settings.defaults());
            assertTrue(docx.size() > 0);
        }
    }
}

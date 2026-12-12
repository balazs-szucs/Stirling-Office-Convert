package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.awt.image.BufferedImage;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSFloat;
import org.apache.pdfbox.cos.COSInteger;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.rendering.ImageType;
import org.junit.jupiter.api.Test;

class Type3TextRenderingTest {

    private static final int CENTRE_X = 122;
    private static final int CENTRE_Y = 792 - 350;

    @Test
    void uncolouredGlyphTakesTheTextColour() throws Exception {
        assertEquals(0x0000FF, centre(type3("1000 0 0 0 1000 1000 d1 0 0 1000 1000 re f", "0 Tr")), "d1 Tr0");
    }

    @Test
    void colouredGlyphKeepsItsOwnColour() throws Exception {
        assertEquals(0xFF0000, centre(type3("1000 0 d0 1 0 0 rg 0 0 1000 1000 re f", "0 Tr")), "d0 Tr0");
    }

    @Test
    void renderingMode2DoesNotRestrokeTheGlyph() throws Exception {
        assertEquals(0x0000FF, centre(type3("1000 0 0 0 1000 1000 d1 0 0 1000 1000 re f", "2 Tr")), "d1 Tr2");
    }

    @Test
    void renderingMode3DoesNotRender() throws Exception {
        assertEquals(0xFFFFFF, centre(type3("1000 0 0 0 1000 1000 d1 0 0 1000 1000 re f", "3 Tr")), "d1 Tr3");
    }

    @Test
    void renderingMode7DoesNotRender() throws Exception {
        assertEquals(0xFFFFFF, centre(type3("1000 0 0 0 1000 1000 d1 0 0 1000 1000 re f", "7 Tr")), "d1 Tr7");
    }

    private static int centre(PDDocument doc) throws Exception {
        try (doc) {
            BufferedImage image = new GuardedRenderer(doc, "a test").draw(0, 1f, ImageType.RGB);
            return image.getRGB(CENTRE_X, CENTRE_Y) & 0xFFFFFF;
        }
    }

    private static PDDocument type3(String procText, String tr) throws Exception {
        PDDocument doc = new PDDocument();
        COSStream proc = doc.getDocument().createCOSStream();
        write(proc, procText);
        COSDictionary font = new COSDictionary();
        font.setItem(COSName.TYPE, COSName.FONT);
        font.setItem(COSName.SUBTYPE, COSName.TYPE3);
        font.setItem(COSName.FONT_BBOX, numbers(0, 0, 1000, 1000));
        font.setItem(COSName.FONT_MATRIX, numbers(0.001f, 0, 0, 0.001f, 0, 0));
        COSDictionary procs = new COSDictionary();
        procs.setItem(COSName.A, proc);
        font.setItem(COSName.CHAR_PROCS, procs);
        COSDictionary encoding = new COSDictionary();
        COSArray differences = new COSArray();
        differences.add(COSInteger.get(97));
        differences.add(COSName.A);
        encoding.setItem(COSName.DIFFERENCES, differences);
        font.setItem(COSName.ENCODING, encoding);
        font.setInt(COSName.FIRST_CHAR, 97);
        font.setInt(COSName.LAST_CHAR, 97);
        font.setItem(COSName.WIDTHS, numbers(1000));
        COSDictionary fonts = new COSDictionary();
        fonts.setItem(COSName.getPDFName("T"), font);
        COSDictionary own = new COSDictionary();
        own.setItem(COSName.FONT, fonts);
        font.setItem(COSName.RESOURCES, own);
        PDPage page = new PDPage(PDRectangle.LETTER);
        page.setResources(new PDResources());
        PDStream stream = new PDStream(doc);
        write(stream.getCOSObject(),
                "0 0 1 rg BT /T 100 Tf " + tr + " 1 0 0 1 72 300 Tm (a) Tj ET");
        page.setContents(stream);
        doc.addPage(page);
        page.getResources().getCOSObject().setItem(COSName.FONT, fonts);
        return doc;
    }

    private static COSArray numbers(float... values) {
        COSArray a = new COSArray();
        for (float v : values) {
            a.add(new COSFloat(v));
        }
        return a;
    }

    private static void write(COSStream stream, String text) throws Exception {
        try (OutputStream out = stream.createOutputStream()) {
            out.write(text.getBytes(StandardCharsets.ISO_8859_1));
        }
    }
}

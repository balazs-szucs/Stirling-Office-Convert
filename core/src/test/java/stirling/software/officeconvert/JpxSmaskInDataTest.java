package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Base64;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import javax.imageio.ImageIO;

import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.extract.ImageBudget;

/**
 * A JPXDecode picture marks its alpha through {@code /SMaskInData} instead of a separate
 * {@code /SMask} stream. Extraction must carry that alpha (the colour bands are straight, not
 * premultiplied); a separate {@code /SMask} still wins over the in-data channel, and a
 * codestream without the extra band keeps the plain decoder path.
 */
class JpxSmaskInDataTest {

    // 4x2 RGBA, lossless: row0 red@255 green@128 blue@0 white@255, row1 magenta/yellow/cyan/black.
    private static final String RAW_RGBA = "/0//UQAyAAAAAAAEAAAAAgAAAAAAAAAAAAAABAAAAAIAAAAAAAAAAAAEBwEBBwEBBwEBBwEB/1IADAAAAAEAAQQEAAH/XAAHQEBI"
            + "SFD/ZAAlAAFDcmVhdGVkIGJ5IE9wZW5KUEVHIHZlcnNpb24gMi41LjT/kAAKAAAAAABZAAH/k9+AEAL1x9QECj/PtAwFjV/fgBAD"
            + "A8/ADn4AMfgBAAuIfwQAV8/ACj7QOfmBgAVfCmXfC/Zbz8AKfgBx+AEABi8Cx9QLz8/ADAsYH//Z";

    // The same picture as a JP2 file, its alpha named by the cdef box.
    private static final String JP2_RGBA = "AAAADGpQICANCocKAAAAFGZ0eXBqcDIgAAAAAGpwMiAAAABPanAyaAAAABZpaGRyAAAAAgAAAAQABAcHAAAAAAAPY29scgEA"
            + "AAAAABAAAAAiY2RlZgAEAAAAAAABAAEAAAACAAIAAAADAAMAAQAAAAAA12pwMmP/T/9RADIAAAAAAAQAAAACAAAAAAAAAAAA"
            + "AAAEAAAAAgAAAAAAAAAAAAQHAQEHAQEHAQEHAQH/UgAMAAAAAQABBAQAAf9cAAdAQEhIUP9kACUAAUNyZWF0ZWQgYnkgT3Bl"
            + "bkpQRUcgdmVyc2lvbiAyLjUuNP+QAAoAAAAAAFkAAf+T34AQAvXH1AQKP8+0DAWNX9+AEAMDz8AOfgAx+AEAC4h/BABXz8AK"
            + "PtA5+YGABV8KZd8L9lvPwAp+AHH4AQAGLwLH1AvPz8AMCxgf/9k=";

    // 4x2 RGB with no alpha band at all.
    private static final String RAW_RGB = "/0//UQAvAAAAAAAEAAAAAgAAAAAAAAAAAAAABAAAAAIAAAAAAAAAAAADBwEBBwEBBwEB/1IADAAAAAEAAQQEAAH/XAAHQEBISFD/"
            + "ZAAlAAFDcmVhdGVkIGJ5IE9wZW5KUEVHIHZlcnNpb24gMi41LjT/kAAKAAAAAABOAAH/k9+AEAL1x9QECj/PtAwFjV/PwA5+ADH4"
            + "AQALiH8EAFfPwAo+0Dn5gYAFXwpl3wv2W8/ACn4AcfgBAAYvAsfUC8//2Q==";

    @TempDir Path dir;

    @Test
    void inDataAlphaIsCarriedWhenTheDictionaryNamesTheColourSpace() throws Exception {
        try (PDDocument doc = new PDDocument()) {
            PDImageXObject image = jpx(doc, RAW_RGBA, true);
            BufferedImage bi = ImageBudget.fitted(image).getImage();
            assertAlpha(bi);
        }
    }

    @Test
    void inDataAlphaIsCarriedFromAJp2File() throws Exception {
        try (PDDocument doc = new PDDocument()) {
            PDImageXObject image = jpx(doc, JP2_RGBA, true);
            BufferedImage bi = ImageBudget.fitted(image).getImage();
            assertAlpha(bi);
        }
    }

    @Test
    void aSeparateSmaskStillWinsOverTheInDataChannel() throws Exception {
        try (PDDocument doc = new PDDocument()) {
            PDImageXObject image = jpx(doc, RAW_RGBA, true);
            COSStream mask = doc.getDocument().createCOSStream();
            mask.setItem(COSName.TYPE, COSName.XOBJECT);
            mask.setItem(COSName.SUBTYPE, COSName.IMAGE);
            mask.setInt(COSName.WIDTH, 4);
            mask.setInt(COSName.HEIGHT, 2);
            mask.setInt(COSName.BITS_PER_COMPONENT, 8);
            mask.setItem(COSName.COLORSPACE, COSName.DEVICEGRAY);
            mask.setItem(COSName.FILTER, COSName.FLATE_DECODE);
            try (OutputStream out = mask.createOutputStream(COSName.FLATE_DECODE)) {
                out.write(new byte[8]);
            }
            image.getCOSObject().setItem(COSName.SMASK, mask);
            BufferedImage bi = ImageBudget.fitted(image).getImage();
            assertEquals(0, bi.getRGB(0, 0) >>> 24, 2, "the separate mask makes the picture transparent");
            assertEquals(0, bi.getRGB(3, 1) >>> 24, 2);
        }
    }

    @Test
    void anInDataClaimWithoutAnAlphaBandStaysOpaque() throws Exception {
        try (PDDocument doc = new PDDocument()) {
            PDImageXObject image = jpx(doc, RAW_RGB, true);
            assertSame(image, ImageBudget.fitted(image), "no wrapper without an alpha band to carry");
            assertEquals(255, image.getImage().getRGB(1, 0) >>> 24, 2);
        }
    }

    @Test
    void aWordPictureCarriesTheInDataAlpha() throws Exception {
        Path pdf = dir.resolve("indata.pdf");
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(new PDRectangle(200, 200));
            doc.addPage(page);
            PDImageXObject image = jpx(doc, RAW_RGBA, true);
            PDResources resources = new PDResources();
            resources.put(COSName.getPDFName("Im"), image);
            page.setResources(resources);
            COSStream content = doc.getDocument().createCOSStream();
            try (OutputStream out = content.createOutputStream()) {
                out.write("q 120 0 0 120 40 40 cm /Im Do Q".getBytes(StandardCharsets.US_ASCII));
            }
            page.getCOSObject().setItem(COSName.CONTENTS, content);
            doc.save(pdf.toFile());
        }
        Path docx = dir.resolve("indata.docx");
        PdfToDocx.convert(pdf, docx, PdfToDocx.Options.defaults());
        BufferedImage media = null;
        try (ZipFile zip = new ZipFile(docx.toFile())) {
            for (ZipEntry entry : zip.stream().toList()) {
                if (entry.getName().startsWith("word/media/")) {
                    media = ImageIO.read(zip.getInputStream(entry));
                }
            }
        }
        assertTrue(media != null, "the picture is embedded");
        assertAlpha(media);
    }

    private static void assertAlpha(BufferedImage bi) {
        assertEquals(255, bi.getRGB(0, 0) >>> 24, 2, "red is opaque");
        assertEquals(128, bi.getRGB(1, 0) >>> 24, 2, "green keeps its half alpha");
        assertEquals(0, bi.getRGB(2, 0) >>> 24, 2, "blue is fully transparent, not opaque black");
        assertEquals(255, bi.getRGB(3, 0) >>> 24, 2, "white is opaque");
        assertEquals(128, bi.getRGB(1, 1) >>> 24, 2, "yellow keeps its half alpha");
        assertEquals(255, bi.getRGB(1, 0) >> 8 & 0xFF, 3, "green is straight, not premultiplied");
        assertEquals(255, bi.getRGB(0, 0) >> 16 & 0xFF, 3, "red band intact");
    }

    private static PDImageXObject jpx(PDDocument doc, String codestream, boolean colourSpace)
            throws IOException {
        COSStream stream = doc.getDocument().createCOSStream();
        try (OutputStream out = stream.createRawOutputStream()) {
            out.write(Base64.getDecoder().decode(codestream));
        }
        stream.setItem(COSName.TYPE, COSName.XOBJECT);
        stream.setItem(COSName.SUBTYPE, COSName.IMAGE);
        stream.setItem(COSName.FILTER, COSName.JPX_DECODE);
        stream.setInt(COSName.WIDTH, 4);
        stream.setInt(COSName.HEIGHT, 2);
        stream.setInt(COSName.BITS_PER_COMPONENT, 8);
        if (colourSpace) {
            stream.setItem(COSName.COLORSPACE, COSName.DEVICERGB);
        }
        stream.setInt(COSName.SMASK_IN_DATA, 1);
        return new PDImageXObject(new PDStream(stream), new PDResources());
    }
}

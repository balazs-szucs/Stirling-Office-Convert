package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import javax.imageio.ImageIO;

import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSFloat;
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

class MaskDecodeTest {

    @TempDir Path dir;

    @Test
    void aGraySubrangeDecodeKeepsItsInterval() throws Exception {
        try (PDDocument doc = doc()) {
            PDImageXObject image = stream(doc, 3, 1, 8, COSName.DEVICEGRAY, new float[] {0.25f, 0.75f},
                    new byte[] {0, (byte) 128, (byte) 255}, 1);
            BufferedImage bi = ImageBudget.fitted(image).getImage();
            assertEquals(64, bi.getRGB(0, 0) & 0xFF, 1);
            assertEquals(128, bi.getRGB(1, 0) & 0xFF, 1);
            assertEquals(191, bi.getRGB(2, 0) & 0xFF, 1);
        }
    }

    @Test
    void anRgbComponentSubrangeDecodeKeepsItsInterval() throws Exception {
        try (PDDocument doc = doc()) {
            PDImageXObject image = stream(doc, 1, 1, 8, COSName.DEVICERGB,
                    new float[] {0.5f, 1, 0, 1, 0, 0.5f}, new byte[] {0, (byte) 128, (byte) 255}, 1);
            int rgb = ImageBudget.fitted(image).getImage().getRGB(0, 0);
            assertEquals(128, rgb >> 16 & 0xFF, 1);
            assertEquals(128, rgb >> 8 & 0xFF, 1);
            assertEquals(128, rgb & 0xFF, 1);
        }
    }

    @Test
    void anInvertedFullRangeDecodeIsUnchanged() throws Exception {
        try (PDDocument doc = doc()) {
            PDImageXObject image = stream(doc, 2, 1, 8, COSName.DEVICEGRAY, new float[] {1, 0},
                    new byte[] {0, (byte) 255}, 1);
            BufferedImage bi = ImageBudget.fitted(image).getImage();
            assertEquals(255, bi.getRGB(0, 0) & 0xFF, 1);
            assertEquals(0, bi.getRGB(1, 0) & 0xFF, 1);
        }
    }

    @Test
    void aSoftMaskSubrangeDecodeIsItsAlphaRange() throws Exception {
        try (PDDocument doc = doc()) {
            PDImageXObject base = stream(doc, 2, 1, 8, COSName.DEVICERGB, null,
                    new byte[] {(byte) 255, 0, 0, (byte) 255, 0, 0}, 1);
            PDImageXObject mask = stream(doc, 2, 1, 8, COSName.DEVICEGRAY, new float[] {0.25f, 0.75f},
                    new byte[] {0, (byte) 255}, 1);
            base.getCOSObject().setItem(COSName.SMASK, mask.getCOSObject());
            BufferedImage bi = ImageBudget.fitted(base).getImage();
            assertEquals(64, bi.getRGB(0, 0) >>> 24, 2);
            assertEquals(191, bi.getRGB(1, 0) >>> 24, 2);
            assertEquals(255, bi.getRGB(0, 0) >> 16 & 0xFF, 1);
        }
    }

    @Test
    void aSubsampledStencilKeepsThePaintAlpha() throws Exception {
        int side = 10_000;
        try (PDDocument doc = doc()) {
            byte[] row = new byte[side / 8];
            java.util.Arrays.fill(row, (byte) 0xFF);
            PDImageXObject stencil = stream(doc, side, side, 1, null, new float[] {1, 0}, row, side);
            BufferedImage bi = ImageBudget.fitted(stencil).getStencilImage(new Color(0, 0, 255, 128));
            assertEquals(128, bi.getRGB(bi.getWidth() / 2, bi.getHeight() / 2) >>> 24);
        }
    }

    @Test
    void aCompactWordPictureAveragesAShrunkOneBitScan() throws Exception {
        Path pdf = dir.resolve("scan.pdf");
        try (PDDocument doc = doc()) {
            PDPage page = doc.getPage(0);
            page.setMediaBox(new PDRectangle(300, 300));
            int w = 1200;
            int h = 120;
            byte[] row = new byte[w / 8];
            for (int col : new int[] {600, 610}) {
                row[col >> 3] |= (byte) (0x80 >> (col & 7));
            }
            PDImageXObject image = stream(doc, w, h, 1, COSName.DEVICEGRAY, new float[] {1, 0}, row, h);
            PDResources resources = new PDResources();
            resources.put(COSName.getPDFName("Im"), image);
            page.setResources(resources);
            COSStream content = doc.getDocument().createCOSStream();
            try (OutputStream out = content.createOutputStream()) {
                out.write("q 120 0 0 12 20 200 cm /Im Do Q".getBytes(StandardCharsets.US_ASCII));
            }
            page.getCOSObject().setItem(COSName.CONTENTS, content);
            doc.save(pdf.toFile());
        }
        Path docx = dir.resolve("scan.docx");
        PdfToDocx.convert(pdf, docx, PdfToDocx.Options.defaults());
        BufferedImage media = null;
        try (ZipFile zip = new ZipFile(docx.toFile())) {
            for (ZipEntry entry : zip.stream().toList()) {
                if (entry.getName().startsWith("word/media/")) {
                    BufferedImage img = ImageIO.read(zip.getInputStream(entry));
                    if (img.getWidth() == 400) {
                        media = img;
                    }
                }
            }
        }
        assertTrue(media != null, "the shrunk picture is embedded at 400px");
        assertEquals(40, media.getHeight());
        int left = darkest(media, 198, 202);
        int right = darkest(media, 202, 206);
        assertTrue(left < 200, "first stroke averaged in, darkest=" + left);
        assertTrue(right < 200, "second stroke averaged in, darkest=" + right);
    }

    private static int darkest(BufferedImage img, int from, int to) {
        int min = 255;
        for (int y = 0; y < img.getHeight(); y++) {
            for (int x = from; x < to; x++) {
                min = Math.min(min, img.getRGB(x, y) & 0xFF);
            }
        }
        return min;
    }

    private static PDDocument doc() {
        PDDocument doc = new PDDocument();
        doc.addPage(new PDPage(new PDRectangle(100, 100)));
        return doc;
    }

    private static PDImageXObject stream(PDDocument doc, int w, int h, int bpc, COSName space, float[] decode,
            byte[] samples, int rows) throws IOException {
        COSStream stream = doc.getDocument().createCOSStream();
        stream.setItem(COSName.TYPE, COSName.XOBJECT);
        stream.setItem(COSName.SUBTYPE, COSName.IMAGE);
        stream.setInt(COSName.WIDTH, w);
        stream.setInt(COSName.HEIGHT, h);
        stream.setInt(COSName.BITS_PER_COMPONENT, bpc);
        if (space != null) {
            stream.setItem(COSName.COLORSPACE, space);
        } else {
            stream.setBoolean(COSName.IMAGE_MASK, true);
        }
        if (decode != null) {
            COSArray array = new COSArray();
            for (float v : decode) {
                array.add(new COSFloat(v));
            }
            stream.setItem(COSName.DECODE, array);
        }
        try (OutputStream out = stream.createOutputStream(COSName.FLATE_DECODE)) {
            for (int r = 0; r < rows; r++) {
                out.write(samples);
            }
        }
        return new PDImageXObject(new PDStream(stream), null);
    }
}

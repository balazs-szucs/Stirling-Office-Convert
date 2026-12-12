package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipFile;
import javax.imageio.ImageIO;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class OfficeConvertResultTest {

    @TempDir Path dir;

    @Test
    void aCleanConversionReportsItsPagesAndNothingLeftOut() throws IOException {
        Path pdf = dir.resolve("clean.pdf");
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage();
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.beginText();
                cs.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                cs.newLineAtOffset(72, 700);
                cs.showText("Quarterly figures");
                cs.endText();
            }
            doc.save(pdf.toFile());
        }
        assertEquals(new OfficeConvert.Result(1, List.of(), false),
                OfficeConvert.convertWithResult(pdf, dir.resolve("clean.docx")));
    }

    @Test
    void aPictureThatCannotBeDecodedMakesTheResultPartial() throws IOException {
        Path pdf = dir.resolve("broken-picture.pdf");
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage();
            doc.addPage(page);
            COSStream s = doc.getDocument().createCOSStream();
            s.setItem(COSName.SUBTYPE, COSName.IMAGE);
            s.setInt(COSName.WIDTH, 10);
            s.setInt(COSName.HEIGHT, 10);
            s.setInt(COSName.BITS_PER_COMPONENT, 8);
            s.setItem(COSName.COLORSPACE, COSName.DEVICEGRAY);
            s.setItem(COSName.FILTER, COSName.DCT_DECODE);
            s.setItem(COSName.DECODE, COSArray.ofCOSIntegers(List.of(1, 0)));
            try (OutputStream raw = s.createRawOutputStream()) {
                raw.write(new byte[] {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xC0, 0, 11, 8, 0, 10, 0, 10, 1, 1, 0x11,
                    0, (byte) 0xFF, (byte) 0xD9});
            }
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.drawImage(new PDImageXObject(new PDStream(s), null), 72, 400, 200, 200);
            }
            doc.save(pdf.toFile());
        }
        OfficeConvert.Result broken = OfficeConvert.convertWithResult(pdf, dir.resolve("broken.docx"));
        assertTrue(broken.partial());
        assertEquals(1, broken.pages());
        assertTrue(broken.warnings().stream().anyMatch(w -> w.startsWith("Image left out")), broken::toString);
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            OfficeConvert.Result streamed = OfficeConvert.convertWithResult(doc, new ByteArrayOutputStream(),
                    OfficeConvert.Format.ODT, OfficeConvert.Settings.defaults());
            assertTrue(streamed.partial(), streamed::toString);
        }
    }

    @Test
    void aTextPageWithAPngLabelledAsJpegConvertsCleanly() throws IOException {
        Path pdf = dir.resolve("page-with-mislabelled-png.pdf");
        Path docx = dir.resolve("page-with-mislabelled-png.docx");
        byte[] png = pngBytes(120, 80, 0x336699);
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage();
            doc.addPage(page);
            COSStream s = doc.getDocument().createCOSStream();
            s.setItem(COSName.SUBTYPE, COSName.IMAGE);
            s.setInt(COSName.WIDTH, 120);
            s.setInt(COSName.HEIGHT, 80);
            s.setInt(COSName.BITS_PER_COMPONENT, 8);
            s.setItem(COSName.COLORSPACE, COSName.DEVICERGB);
            s.setItem(COSName.FILTER, COSName.DCT_DECODE);
            try (OutputStream raw = s.createRawOutputStream()) {
                raw.write(png);
            }
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.beginText();
                cs.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                cs.newLineAtOffset(72, 700);
                cs.showText("Quarterly figures");
                cs.endText();
                cs.drawImage(new PDImageXObject(new PDStream(s), null), 72, 400, 200, 200);
            }
            doc.save(pdf.toFile());
        }
        OfficeConvert.Result result = OfficeConvert.convertWithResult(pdf, docx);
        assertFalse(result.partial(), result::toString);
        assertEquals(1, result.pages());
        assertTrue(result.warnings().stream().noneMatch(w -> w.startsWith("Image left out")), result::toString);
        List<String> media = new ArrayList<>();
        String documentXml;
        try (ZipFile zip = new ZipFile(docx.toFile())) {
            zip.stream().map(e -> e.getName()).filter(n -> n.startsWith("word/media/")).forEach(media::add);
            documentXml = new String(zip.getInputStream(zip.getEntry("word/document.xml")).readAllBytes(),
                    StandardCharsets.UTF_8);
        }
        assertEquals(1, media.size(), media::toString);
        assertTrue(documentXml.contains("Quarterly figures"), documentXml);
    }

    private static byte[] pngBytes(int width, int height, int rgb) throws IOException {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                image.setRGB(x, y, rgb);
            }
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        assertTrue(ImageIO.write(image, "png", out));
        return out.toByteArray();
    }
}

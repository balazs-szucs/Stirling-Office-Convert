package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.extract.PageData;
import stirling.software.officeconvert.extract.PageReader;

class PageBoxSemanticsTest {

    @TempDir
    Path dir;

    private static PDPage page(PDDocument doc, PDRectangle media, String text, float x, float y) throws Exception {
        PDPage page = new PDPage(media);
        doc.addPage(page);
        try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
            cs.beginText();
            cs.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
            cs.newLineAtOffset(x, y);
            cs.showText(text);
            cs.endText();
        }
        return page;
    }

    private static List<PageData> read(PDDocument doc) throws Exception {
        List<PageData> pages = new ArrayList<>();
        new PageReader(doc).read(0, doc.getNumberOfPages() - 1, true, pages::add);
        return pages;
    }

    private static String fixedHtml(PDDocument doc) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        PdfToHtml.convertFixed(doc, out, stirling.software.officeconvert.html.FixedHtml.Options.defaults());
        return out.toString(StandardCharsets.UTF_8);
    }

    private static String docxPageSize(PDDocument doc) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        PdfToDocx.convert(doc, out, PdfToDocx.Options.defaults());
        try (ZipInputStream zin = new ZipInputStream(new ByteArrayInputStream(out.toByteArray()))) {
            ZipEntry entry;
            while ((entry = zin.getNextEntry()) != null) {
                if (entry.getName().endsWith("document.xml")) {
                    String xml = new String(zin.readAllBytes(), StandardCharsets.UTF_8);
                    java.util.regex.Matcher m = java.util.regex.Pattern.compile("<w:pgSz[^>]*>").matcher(xml);
                    StringBuilder sizes = new StringBuilder();
                    while (m.find()) {
                        sizes.append(m.group()).append(' ');
                    }
                    return sizes.toString();
                }
            }
        }
        return "";
    }

    @Test
    void userUnitScalesPageTextAndHtmlToPoints() throws Exception {
        try (PDDocument doc = new PDDocument()) {
            PDPage page = page(doc, new PDRectangle(0, 0, 306, 396), "UUtext", 36, 350);
            page.getCOSObject().setFloat(COSName.getPDFName("UserUnit"), 2f);

            PageData data = read(doc).get(0);
            assertEquals(612f, data.width(), 0.01);
            assertEquals(792f, data.height(), 0.01);
            assertEquals(24f, data.glyphs().get(0).size, 0.01);
            assertEquals(72f, data.glyphs().get(0).x, 0.01);
            assertTrue(PdfToText.text(doc, PdfToDocx.Options.defaults()).contains("UUtext"));

            String html = fixedHtml(doc);
            assertTrue(html.contains("size:612pt 792pt"), html.substring(0, Math.min(4000, html.length())));
            assertTrue(html.contains("<text x=\"72\""), html);
            assertImageWidth(html, 1200, 1400);
            assertTrue(docxPageSize(doc).contains("w:w=\"12240\" w:h=\"15840\""), docxPageSize(doc));
        }
        try (PDDocument doc = new PDDocument()) {
            PDPage page = page(doc, new PDRectangle(0, 0, 1224, 1584), "HALFtext", 72, 700);
            page.getCOSObject().setFloat(COSName.getPDFName("UserUnit"), 0.5f);
            PageData data = read(doc).get(0);
            assertEquals(612f, data.width(), 0.01);
            assertEquals(792f, data.height(), 0.01);
            assertTrue(fixedHtml(doc).contains("size:612pt 792pt"));
        }
    }

    private static void assertImageWidth(String html, int min, int max) throws Exception {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("data:image/\\w+;base64,([A-Za-z0-9+/=]+)")
                .matcher(html);
        if (!m.find()) {
            return;
        }
        byte[] bytes = java.util.Base64.getDecoder().decode(m.group(1));
        try (ImageInputStream in = ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
            ImageReader reader = ImageIO.getImageReaders(in).next();
            reader.setInput(in);
            int width = reader.getWidth(0);
            reader.dispose();
            assertTrue(width >= min && width <= max, "rendered width " + width);
        }
    }

    @Test
    void damagedAndZeroAreaCropsFallBackToTheMediaBox() throws Exception {
        try (PDDocument doc = new PDDocument()) {
            PDPage page = page(doc, new PDRectangle(612, 792), "INplain", 72, 700);
            COSArray shortCrop = new COSArray();
            shortCrop.add(org.apache.pdfbox.cos.COSInteger.ZERO);
            shortCrop.add(org.apache.pdfbox.cos.COSInteger.ZERO);
            shortCrop.add(org.apache.pdfbox.cos.COSInteger.get(612));
            page.getCOSObject().setItem(COSName.CROP_BOX, shortCrop);

            assertTrue(PdfToText.text(doc, PdfToDocx.Options.defaults()).contains("INplain"));
            PageData data = read(doc).get(0);
            assertEquals(612f, data.width(), 0.01);
            assertEquals(792f, data.height(), 0.01);
            assertTrue(fixedHtml(doc).contains("size:612pt 792pt"));
            assertTrue(docxPageSize(doc).contains("w:w=\"12240\" w:h=\"15840\""), docxPageSize(doc));
        }
        try (PDDocument doc = new PDDocument()) {
            PDPage page = page(doc, new PDRectangle(612, 792), "ZEROtext", 72, 700);
            page.setCropBox(new PDRectangle(100, 100, 0, 200));
            assertTrue(PdfToText.text(doc, PdfToDocx.Options.defaults()).contains("ZEROtext"));
            assertEquals(612f, read(doc).get(0).width(), 0.01);
        }
        try (PDDocument doc = new PDDocument()) {
            page(doc, new PDRectangle(0, 0, 612, 0), "FLATtext", 72, 10);
            assertTrue(PdfToText.text(doc, PdfToDocx.Options.defaults()).contains("FLATtext"));
            PageData data = read(doc).get(0);
            assertEquals(612f, data.width(), 0.01);
            assertEquals(792f, data.height(), 0.01);
        }
    }

    @Test
    void cropBeyondMediaAndNegativeOriginsKeepTheirPlacement() throws Exception {
        try (PDDocument doc = new PDDocument()) {
            PDPage page = page(doc, new PDRectangle(-306, -396, 612, 792), "NEGtext", -190, -290);
            page.setCropBox(new PDRectangle(-200, -300, 400, 600));
            PageData data = read(doc).get(0);
            assertEquals(400f, data.width(), 0.01);
            assertEquals(600f, data.height(), 0.01);
            assertEquals(10f, data.glyphs().get(0).x, 0.01);
            assertEquals(590f, data.glyphs().get(0).baseline, 0.01);
            assertTrue(fixedHtml(doc).contains("size:400pt 600pt"));
        }
        try (PDDocument doc = new PDDocument()) {
            PDPage page = page(doc, new PDRectangle(612, 792), "INplain", 72, 700);
            page.setCropBox(new PDRectangle(-50, -50, 750, 950));
            assertEquals(612f, read(doc).get(0).width(), 0.01);
            assertEquals(792f, read(doc).get(0).height(), 0.01);
        }
    }

    @Test
    void inheritedCropBoxFromThePagesNodeApplies() throws Exception {
        Path pdf = dir.resolve("inherited.pdf");
        try (PDDocument doc = new PDDocument()) {
            PDPage page = page(doc, new PDRectangle(612, 792), "INcrop", 90, 90);
            COSDictionary parent = (COSDictionary) page.getCOSObject().getDictionaryObject(COSName.PARENT);
            COSArray crop = new COSArray();
            for (int v : new int[] {72, 72, 540, 720}) {
                crop.add(org.apache.pdfbox.cos.COSInteger.get(v));
            }
            parent.setItem(COSName.CROP_BOX, crop);
            page.getCOSObject().removeItem(COSName.CROP_BOX);
            doc.save(pdf.toFile());
        }
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            PageData data = read(doc).get(0);
            assertEquals(468f, data.width(), 0.01);
            assertEquals(648f, data.height(), 0.01);
            assertTrue(PdfToText.text(doc, PdfToDocx.Options.defaults()).contains("INcrop"));
            assertTrue(fixedHtml(doc).contains("size:468pt 648pt"));
        }
        assertTrue(Files.size(pdf) > 0);
    }
}

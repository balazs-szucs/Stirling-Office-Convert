package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSInteger;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.documentinterchange.markedcontent.PDPropertyList;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * A picture's alternative text in a PDF lives in one of three carriers (WCAG PDF1, PDF/UA):
 * the /Alt entry of a Figure marked-content property list, an /ActualText property list
 * around the image, or the /Alt entry of the Figure structure element an MCID refers to.
 * Converting to EPUB must carry whichever source text is present into the img alt attribute
 * (the EPUB writer already emits Picture.description); a picture with none keeps alt="".
 */
class PdfImageAltTest {

    private static final PDType1Font REGULAR = new PDType1Font(Standard14Fonts.FontName.TIMES_ROMAN);
    private static final PDType1Font BOLD = new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD);

    private static final String MARKED_ALT = "Bar chart of quarterly growth";
    private static final String ACTUAL_ALT = "Wordmark set as a picture";
    private static final String STRUCT_ALT = "Diagram of the water cycle";
    private static final String[] HEADINGS = {"Marked Page", "Actual Page", "Struct Page"};

    @TempDir
    Path dir;

    private static PDImageXObject picture(PDDocument doc) throws IOException {
        BufferedImage img = new BufferedImage(120, 80, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(Color.ORANGE);
        g.fillRect(0, 0, 120, 80);
        g.setColor(Color.BLUE);
        g.fillOval(20, 10, 60, 60);
        g.dispose();
        return LosslessFactory.createFromImage(doc, img);
    }

    private static void text(PDPageContentStream cs, PDType1Font font, float size, float x, float y, String s)
            throws IOException {
        cs.beginText();
        cs.setFont(font, size);
        cs.newLineAtOffset(x, y);
        cs.showText(s);
        cs.endText();
    }

    private static void page(PDDocument doc, PDImageXObject img, String heading, int carrier) throws IOException {
        PDPage page = new PDPage(PDRectangle.LETTER);
        doc.addPage(page);
        try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
            text(cs, BOLD, 24, 72, 700, heading);
            float y = 660;
            for (int line = 0; line < 12; line++, y -= 16) {
                text(cs, REGULAR, 12, 72, y, heading + " body line " + (line + 1) + " explains the steps in order.");
            }
            switch (carrier) {
                case 0 -> {
                    COSDictionary props = new COSDictionary();
                    props.setString(COSName.ALT, MARKED_ALT);
                    cs.beginMarkedContent(COSName.getPDFName("Figure"), PDPropertyList.create(props));
                    cs.drawImage(img, 72, 300, 160, 110);
                    cs.endMarkedContent();
                }
                case 1 -> {
                    COSDictionary props = new COSDictionary();
                    props.setString(COSName.ACTUAL_TEXT, ACTUAL_ALT);
                    cs.beginMarkedContent(COSName.getPDFName("Span"), PDPropertyList.create(props));
                    cs.drawImage(img, 72, 300, 160, 110);
                    cs.endMarkedContent();
                }
                default -> {
                    cs.beginMarkedContent(COSName.getPDFName("Figure"), 0);
                    cs.drawImage(img, 72, 300, 160, 110);
                    cs.endMarkedContent();
                    structAlt(doc, page);
                }
            }
        }
    }

    // A Figure structure element carrying /Alt, reached from the page content by MCID 0.
    private static void structAlt(PDDocument doc, PDPage page) {
        COSDictionary root = new COSDictionary();
        root.setItem(COSName.TYPE, COSName.getPDFName("StructTreeRoot"));
        COSDictionary figure = new COSDictionary();
        figure.setItem(COSName.TYPE, COSName.getPDFName("StructElem"));
        figure.setItem(COSName.S, COSName.getPDFName("Figure"));
        figure.setItem(COSName.P, root);
        figure.setItem(COSName.PG, page.getCOSObject());
        figure.setItem(COSName.K, COSInteger.get(0));
        figure.setString(COSName.getPDFName("Alt"), STRUCT_ALT);
        root.setItem(COSName.K, figure);
        COSArray parents = new COSArray();
        parents.add(figure);
        COSDictionary parentTree = new COSDictionary();
        COSArray nums = new COSArray();
        nums.add(COSInteger.get(0));
        nums.add(parents);
        parentTree.setItem(COSName.NUMS, nums);
        root.setItem(COSName.PARENT_TREE, parentTree);
        root.setInt(COSName.getPDFName("ParentTreeNextKey"), 1);
        doc.getDocumentCatalog().getCOSObject().setItem(COSName.STRUCT_TREE_ROOT, root);
        page.getCOSObject().setInt(COSName.STRUCT_PARENTS, 0);
    }

    private static String epubText(Path epub) throws IOException {
        StringBuilder all = new StringBuilder();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(Files.readAllBytes(epub)))) {
            for (ZipEntry e; (e = zip.getNextEntry()) != null; ) {
                if (e.getName().endsWith(".xhtml")) {
                    all.append(new String(zip.readAllBytes(), StandardCharsets.UTF_8)).append('\n');
                }
            }
        }
        return all.toString();
    }

    @Test
    void pictureAltSurvivesIntoTheEpub() throws IOException {
        Path pdf = dir.resolve("alt.pdf");
        try (PDDocument doc = new PDDocument()) {
            var img = picture(doc);
            for (int c = 0; c < 3; c++) {
                page(doc, img, HEADINGS[c], c);
            }
            doc.getDocumentInformation().setTitle("Alt Manual");
            doc.save(pdf.toFile());
        }
        Path epub = dir.resolve("alt.epub");
        OfficeConvert.convert(pdf, epub);
        String xhtml = epubText(epub);
        assertTrue(xhtml.contains("alt=\"" + MARKED_ALT.replace("&", "&amp;") + "\""),
                "marked-content /Alt must reach the EPUB img: " + xhtml);
        assertTrue(xhtml.contains("alt=\"" + ACTUAL_ALT + "\""),
                "/ActualText around the image must reach the EPUB img: " + xhtml);
        assertTrue(xhtml.contains("alt=\"" + STRUCT_ALT + "\""),
                "structure Figure /Alt (by MCID) must reach the EPUB img: " + xhtml);
    }

    @Test
    void pictureWithoutAltKeepsAnEmptyAlt() throws IOException {
        Path pdf = dir.resolve("plain.pdf");
        try (PDDocument doc = new PDDocument()) {
            var img = picture(doc);
            PDPage page = new PDPage(PDRectangle.LETTER);
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                text(cs, BOLD, 24, 72, 700, "Plain Page");
                float y = 660;
                for (int line = 0; line < 12; line++, y -= 16) {
                    text(cs, REGULAR, 12, 72, y, "Plain body line " + (line + 1) + " explains the steps in order.");
                }
                cs.drawImage(img, 72, 300, 160, 110);
            }
            doc.getDocumentInformation().setTitle("Plain Manual");
            doc.save(pdf.toFile());
        }
        Path epub = dir.resolve("plain.epub");
        OfficeConvert.convert(pdf, epub);
        String xhtml = epubText(epub);
        assertTrue(xhtml.contains("<img "), xhtml);
        assertTrue(xhtml.contains("alt=\"\""), "a picture with no alt source keeps alt=\"\": " + xhtml);
    }
}

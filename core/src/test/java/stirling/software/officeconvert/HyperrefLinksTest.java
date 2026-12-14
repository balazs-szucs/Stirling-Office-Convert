package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.zip.ZipFile;

import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSString;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.interactive.action.PDActionGoTo;
import org.apache.pdfbox.pdmodel.interactive.action.PDActionURI;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.destination.PDNamedDestination;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.html.FixedHtml;

/**
 * Hyperref-shaped links: a GoTo action naming a destination in the catalog name
 * tree, and a URI action whose string holds a raw PDFDocEncoding byte.
 */
class HyperrefLinksTest {

    @TempDir
    Path dir;

    @Test
    void namedGoToAndPdfDocEncodingUriSurviveConversion() throws Exception {
        Path pdf = dir.resolve("hyperref.pdf");
        PDType1Font font = new PDType1Font(Standard14Fonts.FontName.COURIER);
        PDType1Font bold = new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD);
        try (PDDocument doc = new PDDocument()) {
            PDPage first = new PDPage(PDRectangle.LETTER);
            PDPage second = new PDPage(PDRectangle.LETTER);
            doc.addPage(first);
            doc.addPage(second);
            try (PDPageContentStream cs = new PDPageContentStream(doc, first)) {
                text(cs, font, 11, 72, 640, "See SectionTwo and CafePdfDoc now.");
            }
            try (PDPageContentStream cs = new PDPageContentStream(doc, second)) {
                text(cs, bold, 16, 72, 720, "2 Second Section");
                text(cs, font, 11, 72, 690, "Body text.");
            }
            PDAnnotationLink named = new PDAnnotationLink();
            named.setRectangle(new PDRectangle(98, 636, 70, 14));
            PDActionGoTo goTo = new PDActionGoTo();
            goTo.setDestination(new PDNamedDestination("section.2"));
            named.setAction(goTo);
            first.getAnnotations().add(named);

            PDAnnotationLink web = new PDAnnotationLink();
            web.setRectangle(new PDRectangle(250, 636, 80, 14));
            PDActionURI uri = new PDActionURI();
            byte[] prefix = "https://example.org/caf".getBytes(StandardCharsets.US_ASCII);
            byte[] raw = Arrays.copyOf(prefix, prefix.length + 1);
            raw[prefix.length] = (byte) 0xE9;
            uri.getCOSObject().setItem(COSName.URI, new COSString(raw));
            web.setAction(uri);
            first.getAnnotations().add(web);

            COSArray dest = new COSArray();
            dest.add(second.getCOSObject());
            dest.add(COSName.getPDFName("Fit"));
            COSArray names = new COSArray();
            names.add(new COSString("section.2"));
            names.add(dest);
            COSDictionary tree = new COSDictionary();
            tree.setItem(COSName.NAMES, names);
            COSDictionary namesDict = new COSDictionary();
            namesDict.setItem(COSName.DESTS, tree);
            doc.getDocumentCatalog().getCOSObject().setItem(COSName.NAMES, namesDict);
            doc.save(pdf.toFile());
        }

        Path md = dir.resolve("hyperref.md");
        OfficeConvert.convert(pdf, md);
        String markdown = java.nio.file.Files.readString(md, StandardCharsets.UTF_8);
        assertTrue(markdown.contains("](#_Pg2)"), markdown);
        assertTrue(markdown.contains("<a id=\"_Pg2\"></a>"), markdown);
        assertTrue(markdown.contains("https://example.org/caf%C3%A9"), markdown);
        assertFalse(markdown.contains("\uFFFD"), markdown);

        Path fixed = dir.resolve("hyperref-fixed.html");
        PdfToHtml.convertFixed(pdf, fixed, FixedHtml.Options.defaults());
        String fixedHtml = java.nio.file.Files.readString(fixed, StandardCharsets.UTF_8);
        assertTrue(fixedHtml.contains("href=\"#page-2\""), fixedHtml);
        assertTrue(fixedHtml.contains("https://example.org/caf%C3%A9"), fixedHtml);
        assertFalse(fixedHtml.contains("\uFFFD"), fixedHtml);

        Path docx = dir.resolve("hyperref.docx");
        OfficeConvert.convert(pdf, docx);
        try (ZipFile zip = new ZipFile(docx.toFile())) {
            String rels = new String(zip.getInputStream(zip.getEntry("word/_rels/document.xml.rels")).readAllBytes(),
                    StandardCharsets.UTF_8);
            String body = new String(zip.getInputStream(zip.getEntry("word/document.xml")).readAllBytes(),
                    StandardCharsets.UTF_8);
            assertTrue(rels.contains("https://example.org/caf%C3%A9"), rels);
            assertTrue(body.contains("w:anchor=\"_Pg2\""), body);
        }
    }

    private static void text(PDPageContentStream cs, PDType1Font font, float size, float x, float y, String s)
            throws Exception {
        cs.beginText();
        cs.setFont(font, size);
        cs.newLineAtOffset(x, y);
        cs.showText(s);
        cs.endText();
    }
}

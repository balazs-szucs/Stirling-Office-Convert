package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ActualTextTest {

    @TempDir Path dir;

    @Test
    void structureTreeActualTextForPictureWords() throws Exception {
        String content =
                """
                /P <</MCID 0>> BDC q 200 0 0 12 72 700 cm /Im1 Do Q EMC
                /P <</MCID 1>> BDC q 160 0 0 12 72 660 cm /Im1 Do Q EMC
                """;
        Path pdf = dir.resolve("pictured.pdf");
        try (PDDocument doc = picturePdf(content)) {
            COSDictionary root = new COSDictionary();
            root.setItem(COSName.TYPE, COSName.STRUCT_TREE_ROOT);
            COSArray elems = new COSArray();
            elems.add(elem(doc, "First actual words", 0));
            elems.add(elem(doc, "Second line here", 1));
            root.setItem(COSName.K, elems);
            doc.getDocumentCatalog().getCOSObject().setItem(COSName.STRUCT_TREE_ROOT, root);
            doc.save(pdf.toFile());
        }
        String text = textOf(pdf);
        int first = text.indexOf("First actual words");
        int second = text.indexOf("Second line here");
        assertTrue(first >= 0, text);
        assertTrue(second > first, text);
    }

    @Test
    void inlineActualTextForPictureSpan() throws Exception {
        String content =
                "/Span <</ActualText (Inline replacement)>> BDC q 180 0 0 12 72 700 cm /Im1 Do Q EMC\n";
        Path pdf = dir.resolve("inline.pdf");
        try (PDDocument doc = picturePdf(content)) {
            doc.save(pdf.toFile());
        }
        assertTrue(textOf(pdf).contains("Inline replacement"), textOf(pdf));
    }

    @Test
    void structureTreeActualTextReplacesInvisibleGlyphs() throws Exception {
        String content =
                """
                BT /F1 12 Tf 1 0 0 1 72 50 Tm (Pg1) Tj ET
                /Span <</MCID 0>> BDC BT /F1 12 Tf 3 Tr 1 0 0 1 72 700 Tm (Garblee wrongg textt) Tj ET EMC
                """;
        Path pdf = dir.resolve("invisible-actual.pdf");
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.A4);
            doc.addPage(page);
            PDResources resources = new PDResources();
            resources.put(COSName.getPDFName("F1"), new PDType1Font(Standard14Fonts.FontName.HELVETICA));
            page.setResources(resources);
            PDStream stream = new PDStream(doc);
            try (java.io.OutputStream out = stream.createOutputStream()) {
                out.write(content.getBytes(StandardCharsets.US_ASCII));
            }
            page.setContents(stream);
            COSDictionary root = new COSDictionary();
            root.setItem(COSName.TYPE, COSName.STRUCT_TREE_ROOT);
            COSArray elems = new COSArray();
            elems.add(elem(doc, "Correct replacement sentence here.", 0));
            root.setItem(COSName.K, elems);
            doc.getDocumentCatalog().getCOSObject().setItem(COSName.STRUCT_TREE_ROOT, root);
            doc.save(pdf.toFile());
        }
        String text = textOf(pdf);
        assertTrue(text.contains("Correct replacement sentence here."), text);
        assertFalse(text.contains("Garblee"), text);
    }

    private String textOf(Path pdf) throws Exception {
        Path txt = pdf.resolveSibling(pdf.getFileName() + ".txt");
        PdfToText.convert(pdf, txt, PdfToDocx.Options.defaults());
        return Files.readString(txt, StandardCharsets.UTF_8);
    }

    private COSDictionary elem(PDDocument doc, String actual, int mcid) {
        COSDictionary elem = new COSDictionary();
        elem.setItem(COSName.TYPE, COSName.getPDFName("StructElem"));
        elem.setItem(COSName.S, COSName.getPDFName("Span"));
        elem.setItem(COSName.PG, doc.getPage(0).getCOSObject());
        elem.setString(COSName.ACTUAL_TEXT, actual);
        elem.setInt(COSName.K, mcid);
        return elem;
    }

    private PDDocument picturePdf(String content) throws Exception {
        PDDocument doc = new PDDocument();
        PDPage page = new PDPage(PDRectangle.A4);
        doc.addPage(page);
        BufferedImage ink = new BufferedImage(4, 2, BufferedImage.TYPE_BYTE_GRAY);
        PDResources resources = new PDResources();
        resources.put(COSName.getPDFName("Im1"), LosslessFactory.createFromImage(doc, ink));
        page.setResources(resources);
        PDStream stream = new PDStream(doc);
        try (java.io.OutputStream out = stream.createOutputStream()) {
            out.write(content.getBytes(StandardCharsets.US_ASCII));
        }
        page.setContents(stream);
        return doc;
    }
}

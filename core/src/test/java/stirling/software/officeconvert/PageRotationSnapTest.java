package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipFile;

import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.interactive.action.PDActionURI;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink;
import org.apache.pdfbox.util.Matrix;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.extract.PageData;
import stirling.software.officeconvert.extract.PageReader;
import stirling.software.officeconvert.html.FixedHtml;

class PageRotationSnapTest {

    @TempDir
    Path dir;

    @Test
    void nonQuarterRotationsSnapToTheNearestQuarterTurn() {
        assertEquals(0, PageReader.snappedRotation(0));
        assertEquals(0, PageReader.snappedRotation(44));
        assertEquals(90, PageReader.snappedRotation(45));
        assertEquals(90, PageReader.snappedRotation(90));
        assertEquals(90, PageReader.snappedRotation(134));
        assertEquals(180, PageReader.snappedRotation(135));
        assertEquals(180, PageReader.snappedRotation(180));
        assertEquals(270, PageReader.snappedRotation(225));
        assertEquals(270, PageReader.snappedRotation(270));
        assertEquals(0, PageReader.snappedRotation(315));
        assertEquals(0, PageReader.snappedRotation(360));
        assertEquals(0, PageReader.snappedRotation(-45));
        assertEquals(270, PageReader.snappedRotation(-46));
        assertEquals(270, PageReader.snappedRotation(-90));
    }

    @Test
    void theSnappedScopeRestoresTheOriginalEntry() throws Exception {
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.LETTER);
            page.setRotation(45);
            doc.addPage(page);
            PageReader.RotationScope scope = PageReader.snappedRotationScope(page);
            try {
                assertEquals(90, page.getRotation());
            } finally {
                scope.close();
            }
            assertEquals(45, page.getCOSObject().getInt(COSName.ROTATE));
        }
    }

    @Test
    void aTextlessPageFallsBackToTheSnappedRotation() throws Exception {
        assertEquals(90, directionOf(45, false));
        assertEquals(180, directionOf(135, false));
        assertEquals(90, directionOf(45, true));
    }

    private static int directionOf(int rotation, boolean inherited) throws Exception {
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.LETTER);
            doc.addPage(page);
            if (inherited) {
                doc.getPages().getCOSObject().setInt(COSName.ROTATE, rotation);
            } else {
                page.setRotation(rotation);
            }
            List<PageData> pages = new ArrayList<>();
            new PageReader(doc).read(0, 0, false, pages::add);
            assertEquals(1, pages.size());
            PageData data = pages.getFirst();
            if (data.direction() == 90 || data.direction() == 270) {
                assertEquals(792f, data.width());
                assertEquals(612f, data.height());
            }
            return data.direction();
        }
    }

    @Test
    void a45DegreePageRendersExtractsAndLinksAs90Degrees() throws Exception {
        Path pdf = dir.resolve("rot45.pdf");
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.LETTER);
            page.setRotation(45);
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.beginText();
                cs.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 20);
                cs.setTextMatrix(Matrix.getTranslateInstance(72, 700));
                cs.showText("HeadText");
                cs.endText();
            }
            PDAnnotationLink link = new PDAnnotationLink();
            link.setRectangle(new PDRectangle(100, 500, 200, 40));
            PDActionURI action = new PDActionURI();
            action.setURI("https://example.com/fd67");
            link.setAction(action);
            COSArray annots = new COSArray();
            annots.add(link.getCOSObject());
            page.getCOSObject().setItem(COSName.ANNOTS, annots);
            doc.save(pdf.toFile());
        }

        ByteArrayOutputStream svg = new ByteArrayOutputStream();
        try (PDDocument doc = org.apache.pdfbox.Loader.loadPDF(pdf.toFile())) {
            PdfToSvg.writePage(doc, 0, svg, PdfToSvg.Options.defaults());
        }
        String svgText = svg.toString(StandardCharsets.UTF_8);
        assertTrue(svgText.contains("viewBox=\"0 0 792 612\""), svgText.substring(0, 400));
        assertTrue(svgText.contains("HeadText"), "svg keeps the text");

        Path html = dir.resolve("rot45.html");
        PdfToHtml.convertFixed(pdf, html, FixedHtml.Options.defaults());
        String fixed = Files.readString(html, StandardCharsets.UTF_8);
        assertTrue(fixed.contains("size:792pt 612pt") || fixed.contains("width:792pt;height:612pt"), fixed);
        assertTrue(fixed.contains("<text x=\"700\" y=\"72\""), fixed);
        assertTrue(fixed.contains("rotate(90 700 72)"), fixed);
        assertTrue(fixed.contains("left:500pt;top:100pt;width:40pt;height:200pt"), fixed);
        // The snapped rotation is transient: the saved value is untouched on disk and in memory.
        try (PDDocument doc = org.apache.pdfbox.Loader.loadPDF(pdf.toFile())) {
            assertEquals(0, doc.getPage(0).getRotation());
        }
    }

    @Test
    void a45DegreePageConvertsToDocxAndPptxAtTheSnappedSize() throws Exception {
        Path pdf = dir.resolve("rot45-office.pdf");
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.LETTER);
            page.setRotation(45);
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.beginText();
                cs.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 20);
                cs.setTextMatrix(Matrix.getTranslateInstance(72, 700));
                cs.showText("HeadText");
                cs.endText();
            }
            doc.save(pdf.toFile());
        }

        Path docx = dir.resolve("rot45.docx");
        PdfToDocx.convert(pdf, docx, PdfToDocx.Options.defaults());
        String document = part(docx, "word/document.xml");
        assertTrue(document.contains("HeadText"), "docx keeps the text");
        // DOCX normalizes the turned page to a portrait section; the text still flows.
        assertTrue(document.contains("w:w=\"12240\""), "docx section is 612pt wide");
        assertTrue(document.contains("w:h=\"15840\""), "docx section is 792pt tall");

        Path pptx = dir.resolve("rot45.pptx");
        PdfToPptx.convert(pdf, pptx, PdfToPptx.Options.defaults());
        String presentation = part(pptx, "ppt/presentation.xml");
        // Slides normalize the turned page to a portrait slide; the text still flows.
        assertTrue(presentation.contains("<p:sldSz cx=\"7772400\" cy=\"10058400\"/>"),
                "slide size is the snapped portrait size");
        assertTrue(part(pptx, "ppt/slides/slide1.xml").contains("HeadText"), "pptx keeps the text");
    }

    private static String part(Path zip, String name) throws Exception {
        try (ZipFile file = new ZipFile(zip.toFile());
                InputStream in = file.getInputStream(file.getEntry(name))) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}

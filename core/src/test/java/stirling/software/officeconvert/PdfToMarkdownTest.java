package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.apache.pdfbox.pdmodel.interactive.action.PDActionGoTo;
import org.apache.pdfbox.pdmodel.interactive.action.PDActionURI;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSString;
import org.apache.pdfbox.pdmodel.documentinterchange.markedcontent.PDPropertyList;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageFitDestination;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDDocumentOutline;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.markdown.MarkdownWriter;

class PdfToMarkdownTest {

    private static final PDType1Font REGULAR = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
    private static final PDType1Font BOLD = new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD);

    @TempDir static Path dir;
    static Path pdf;
    static String markdown;

    @BeforeAll
    static void makePdf() throws IOException {
        pdf = dir.resolve("report.pdf");
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.LETTER);
            doc.addPage(page);
            BufferedImage img = new BufferedImage(90, 60, BufferedImage.TYPE_INT_RGB);
            Graphics2D g = img.createGraphics();
            g.setColor(Color.GREEN);
            g.fillRect(0, 0, 90, 60);
            g.dispose();
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                text(cs, BOLD, 22, 72, 700, "Quarterly Report");
                text(cs, REGULAR, 11, 72, 664, "Revenue grew 5*3 in [every] region_wide & margins held <steady>.");
                text(cs, REGULAR, 11, 72, 640, "See the dashboard for details.");
                text(cs, REGULAR, 11, 72, 610, "•");
                text(cs, REGULAR, 11, 90, 610, "First action item");
                text(cs, REGULAR, 11, 72, 594, "•");
                text(cs, REGULAR, 11, 90, 594, "Second action item");
                String[][] cells = {{"Region", "Sales"}, {"North", "1,200"}, {"South|East", "950"}};
                float[] cols = {72, 222, 372};
                float top = 560;
                for (int r = 0; r < cells.length; r++) {
                    for (int c = 0; c < 2; c++) {
                        text(cs, r == 0 ? BOLD : REGULAR, 11, cols[c] + 5, top - 20 * r - 14, cells[r][c]);
                    }
                }
                cs.setLineWidth(0.75f);
                for (int r = 0; r <= cells.length; r++) {
                    cs.moveTo(cols[0], top - 20 * r);
                    cs.lineTo(cols[2], top - 20 * r);
                }
                for (float x : cols) {
                    cs.moveTo(x, top);
                    cs.lineTo(x, top - 20 * cells.length);
                }
                cs.stroke();
                cs.drawImage(LosslessFactory.createFromImage(doc, img), 72, 380, 135, 90);
            }
            PDAnnotationLink link = new PDAnnotationLink();
            link.setRectangle(new PDRectangle(72, 636, 160, 14));
            PDActionURI uri = new PDActionURI();
            uri.setURI("https://example.com/dash");
            link.setAction(uri);
            page.getAnnotations().add(link);
            doc.save(pdf.toFile());
        }
        Path md = dir.resolve("report.md");
        OfficeConvert.convert(pdf, md);
        markdown = Files.readString(md, StandardCharsets.UTF_8);
    }

    private static void text(PDPageContentStream cs, PDType1Font font, float size, float x, float y, String s)
            throws IOException {
        cs.beginText();
        cs.setFont(font, size);
        cs.newLineAtOffset(x, y);
        cs.showText(s);
        cs.endText();
    }

    @Test
    void titleIsAHeading() {
        assertTrue(markdown.startsWith("# Quarterly Report\n"), markdown);
    }

    @Test
    void markdownCharactersInTextAreEscaped() {
        assertTrue(markdown.contains("Revenue grew 5\\*3 in \\[every\\] region\\_wide &amp; margins held &lt;steady>."),
                markdown);
    }

    @Test
    void linksKeepTheirTarget() {
        assertTrue(markdown.contains("](https://example.com/dash)"), markdown);
    }

    @Test
    void bulletsBecomeListItems() {
        assertTrue(markdown.contains("- First action item\n- Second action item"), markdown);
    }

    @Test
    void ruledTableBecomesAPipeTable() {
        assertTrue(markdown.contains("| --- | --- |"), markdown);
        assertTrue(markdown.contains("| North | 1,200 |"), markdown);
        assertTrue(markdown.contains("| South\\|East | 950 |"), markdown);
    }

    @Test
    void singleFileCarriesPicturesInline() {
        assertTrue(markdown.contains("![](data:image/png;base64,"), markdown);
    }

    @Test
    void tableWithoutAHeaderKeepsItsFirstRowAsData() throws IOException {
        Path tablePdf = dir.resolve("headerless-table.pdf");
        String[][] cells = {{"North", "1,200"}, {"South", "950"}, {"East", "300"}, {"West", "475"}};
        float[] cols = {72, 222, 372};
        float top = 640;
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.LETTER);
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                text(cs, BOLD, 18, 72, 700, "Data Table Without Header");
                for (int r = 0; r < cells.length; r++) {
                    for (int c = 0; c < 2; c++) {
                        text(cs, REGULAR, 11, cols[c] + 5, top - 20 * r - 14, cells[r][c]);
                    }
                }
                cs.setLineWidth(0.75f);
                for (int r = 0; r <= cells.length; r++) {
                    cs.moveTo(cols[0], top - 20 * r);
                    cs.lineTo(cols[2], top - 20 * r);
                }
                for (float x : cols) {
                    cs.moveTo(x, top);
                    cs.lineTo(x, top - 20 * cells.length);
                }
                cs.stroke();
            }
            doc.save(tablePdf.toFile());
        }
        Path md = dir.resolve("headerless-table.md");
        OfficeConvert.convert(tablePdf, md);
        String out = Files.readString(md, StandardCharsets.UTF_8);
        assertTrue(out.contains("|   |   |\n| --- | --- |\n| North | 1,200 |"), out);
        assertTrue(out.contains("| West | 475 |"), out);
    }

    @Test
    void internalPageLinksKeepTheirFragment() throws Exception {
        Path linkPdf = dir.resolve("internal-links.pdf");
        try (PDDocument doc = new PDDocument()) {
            PDPage first = new PDPage(PDRectangle.LETTER);
            PDPage second = new PDPage(PDRectangle.LETTER);
            doc.addPage(first);
            doc.addPage(second);
            try (PDPageContentStream cs = new PDPageContentStream(doc, first)) {
                text(cs, BOLD, 18, 72, 720, "Link Shapes");
                text(cs, REGULAR, 11, 72, 700, "See the external dashboard now.");
                text(cs, REGULAR, 11, 72, 676, "Jump to appendix page now.");
            }
            try (PDPageContentStream cs = new PDPageContentStream(doc, second)) {
                text(cs, BOLD, 18, 72, 720, "Appendix Target");
                text(cs, REGULAR, 11, 72, 700, "Appendix body text follows here.");
            }
            PDAnnotationLink external = new PDAnnotationLink();
            external.setRectangle(new PDRectangle(72, 697, 260, 14));
            PDActionURI uri = new PDActionURI();
            uri.setURI("https://example.com/dash");
            external.setAction(uri);
            first.getAnnotations().add(external);
            PDAnnotationLink jump = new PDAnnotationLink();
            jump.setRectangle(new PDRectangle(72, 673, 220, 14));
            PDPageFitDestination dest = new PDPageFitDestination();
            dest.setPage(second);
            PDActionGoTo goTo = new PDActionGoTo();
            goTo.setDestination(dest);
            jump.setAction(goTo);
            first.getAnnotations().add(jump);
            doc.save(linkPdf.toFile());
        }
        Path md = dir.resolve("internal-links.md");
        OfficeConvert.convert(linkPdf, md);
        String out = Files.readString(md, StandardCharsets.UTF_8);
        assertTrue(out.contains("](https://example.com/dash)"), out);
        assertTrue(out.contains("[Jump to appendix page now.](#_Pg2)"), out);
        assertTrue(out.contains("# Appendix Target"), out);
    }

    @Test
    void letterRomanAndParenListsBecomeDecimalOrderedLists() throws IOException {
        Path listPdf = dir.resolve("ordered-labels.pdf");
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.LETTER);
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                text(cs, BOLD, 18, 72, 720, "Ordered Label Shapes");
                String[][] groups = {
                    {"a.", "Alpha first item"}, {"b.", "Alpha second item"},
                    {"i.", "Roman first item"}, {"ii.", "Roman second item"},
                    {"(1)", "Paren first item"}, {"(2)", "Paren second item"},
                };
                float y = 690;
                for (int i = 0; i < groups.length; i++) {
                    if (i == 2 || i == 4) {
                        y -= 12;
                    }
                    text(cs, REGULAR, 11, 72, y, groups[i][0]);
                    text(cs, REGULAR, 11, 90, y, groups[i][1]);
                    y -= 16;
                }
            }
            doc.save(listPdf.toFile());
        }
        Path md = dir.resolve("ordered-labels.md");
        OfficeConvert.convert(listPdf, md);
        String out = Files.readString(md, StandardCharsets.UTF_8);
        assertTrue(out.contains("1. Alpha first item\n2. Alpha second item"), out);
        assertTrue(out.contains("1. Roman first item\n2. Roman second item"), out);
        assertTrue(out.contains("1. Paren first item\n2. Paren second item"), out);
        assertTrue(out.contains("2. Alpha second item\n\n1. Roman first item"), out);
        assertTrue(out.contains("2. Roman second item\n\n1. Paren first item"), out);
        assertFalse(out.contains("- a."), out);
        assertFalse(out.contains("- i."), out);
        assertFalse(out.contains("- (1)"), out);
    }

    @Test
    void outlineHeadingsSurviveAtBodySize() throws IOException {
        Path outlinePdf = dir.resolve("outline-headings.pdf");
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.LETTER);
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                text(cs, BOLD, 18, 72, 720, "Outline Document");
                text(cs, REGULAR, 11, 72, 690, "Outline Chapter");
                text(cs, REGULAR, 11, 72, 670, "Chapter body text stays a paragraph.");
                text(cs, REGULAR, 11, 72, 640, "Outline Section");
                text(cs, REGULAR, 11, 72, 620, "Section body text stays a paragraph.");
            }
            PDPageFitDestination dest = new PDPageFitDestination();
            dest.setPage(page);
            PDDocumentOutline outline = new PDDocumentOutline();
            doc.getDocumentCatalog().setDocumentOutline(outline);
            PDOutlineItem chapter = new PDOutlineItem();
            chapter.setTitle("Outline Chapter");
            chapter.setDestination(dest);
            outline.addLast(chapter);
            PDOutlineItem section = new PDOutlineItem();
            section.setTitle("Outline Section");
            section.setDestination(dest);
            chapter.addLast(section);
            doc.save(outlinePdf.toFile());
        }
        Path md = dir.resolve("outline-headings.md");
        OfficeConvert.convert(outlinePdf, md);
        String out = Files.readString(md, StandardCharsets.UTF_8);
        assertTrue(out.contains("# Outline Chapter\n"), out);
        assertTrue(out.contains("## Outline Section\n"), out);
        assertTrue(out.contains("Chapter body text stays a paragraph."), out);
    }

    @Test
    void aPasswordProtectedPdfConvertsFromItsPathWithOutlineHeadings() throws IOException {
        Path lockedPdf = dir.resolve("locked-outline.pdf");
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.LETTER);
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                text(cs, REGULAR, 11, 72, 690, "Outline Chapter");
                text(cs, REGULAR, 11, 72, 670, "Chapter body text stays a paragraph.");
            }
            PDPageFitDestination dest = new PDPageFitDestination();
            dest.setPage(page);
            PDDocumentOutline outline = new PDDocumentOutline();
            doc.getDocumentCatalog().setDocumentOutline(outline);
            PDOutlineItem chapter = new PDOutlineItem();
            chapter.setTitle("Outline Chapter");
            chapter.setDestination(dest);
            outline.addLast(chapter);
            doc.protect(new org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy(
                    "owner", "user", new org.apache.pdfbox.pdmodel.encryption.AccessPermission()));
            doc.save(lockedPdf.toFile());
        }
        Path md = dir.resolve("locked-outline.md");
        PdfToMarkdown.convert(lockedPdf, md, new PdfToDocx.Options(0, 0, true, 150f, "user"));
        String out = Files.readString(md, StandardCharsets.UTF_8);
        assertTrue(out.contains("# Outline Chapter\n"), out);
        assertTrue(out.contains("Chapter body text stays a paragraph."), out);
    }

    @Test
    void imageAltFromMarkedContentSurvives() throws IOException {
        Path altPdf = dir.resolve("image-alt.pdf");
        BufferedImage img = new BufferedImage(90, 60, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(Color.RED);
        g.fillRect(0, 0, 90, 60);
        g.dispose();
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.LETTER);
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                text(cs, REGULAR, 11, 72, 700, "Chart below shows growth.");
                COSDictionary props = new COSDictionary();
                props.setItem(COSName.ALT, new COSString("A red square chart"));
                cs.beginMarkedContent(COSName.getPDFName("Figure"), PDPropertyList.create(props));
                cs.drawImage(LosslessFactory.createFromImage(doc, img), 72, 560, 135, 90);
                cs.endMarkedContent();
            }
            doc.save(altPdf.toFile());
        }
        Path md = dir.resolve("image-alt.md");
        OfficeConvert.convert(altPdf, md);
        String out = Files.readString(md, StandardCharsets.UTF_8);
        assertTrue(out.contains("![A red square chart](data:image/png;base64,"), out);
    }

    @Test
    void footnoteBecomesGfmDefinitionAtTheEnd() throws IOException {
        Path notePdf = dir.resolve("footnote.pdf");
        String body = "Body statement with note";
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.LETTER);
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                text(cs, REGULAR, 11, 72, 700, body);
                float supX = 72 + REGULAR.getStringWidth(body) / 1000f * 11;
                text(cs, REGULAR, 8, supX, 705, "1");
                text(cs, REGULAR, 11, 72, 678, "Following body sentence continues here.");
                cs.setLineWidth(0.75f);
                cs.moveTo(72, 160);
                cs.lineTo(160, 160);
                cs.stroke();
                text(cs, REGULAR, 9, 72, 146, "1");
                text(cs, REGULAR, 9, 84, 146, "The footnote text explains.");
            }
            doc.save(notePdf.toFile());
        }
        Path md = dir.resolve("footnote.md");
        OfficeConvert.convert(notePdf, md);
        String out = Files.readString(md, StandardCharsets.UTF_8);
        assertTrue(out.contains("Body statement with note[^1]"), out);
        assertTrue(out.trim().endsWith("[^1]: The footnote text explains."), out);
    }

    @Test
    void packageKeepsPicturesAsFiles() throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            PdfToMarkdown.convertPackage(doc, out, PdfToDocx.Options.defaults());
        }
        Map<String, byte[]> parts = new LinkedHashMap<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(out.toByteArray()))) {
            for (ZipEntry e; (e = zip.getNextEntry()) != null; ) {
                parts.put(e.getName(), zip.readAllBytes());
            }
        }
        String md = new String(parts.get(MarkdownWriter.PACKAGE_DOCUMENT), StandardCharsets.UTF_8);
        assertTrue(md.contains("![](images/picture1.png)"), md);
        assertTrue(parts.containsKey("images/picture1.png"), parts.keySet().toString());
        assertFalse(md.contains("data:image"), md);
        assertEquals(2, parts.size(), parts.keySet().toString());
    }
}

package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.zip.ZipFile;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.PageMode;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageXYZDestination;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDDocumentOutline;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class EpubOutlineTest {

    @TempDir
    Path dir;

    private static final PDType1Font REGULAR = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
    private static final PDType1Font BOLD = new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD);

    private Path pdf(boolean outline) throws IOException {
        Path pdf = dir.resolve(outline ? "outlined.pdf" : "plain.pdf");
        try (PDDocument doc = new PDDocument()) {
            PDPage first = page(doc, BOLD, 20, "Big One Heading");
            PDPage second = page(doc, REGULAR, 11, "small plain line on page two here");
            PDPage third = page(doc, BOLD, 18, "Big Three Heading");
            if (outline) {
                PDDocumentOutline root = new PDDocumentOutline();
                PDOutlineItem alpha = item("OUTLINE-ALPHA", second);
                alpha.addLast(item("OUTLINE-DETAIL", third));
                root.addLast(alpha);
                root.addLast(item("OUTLINE-GAMMA", third));
                doc.getDocumentCatalog().setDocumentOutline(root);
                doc.getDocumentCatalog().setPageMode(PageMode.USE_OUTLINES);
            }
            doc.save(pdf.toFile());
        }
        return pdf;
    }

    private static PDOutlineItem item(String title, PDPage page) {
        PDOutlineItem item = new PDOutlineItem();
        item.setTitle(title);
        PDPageXYZDestination dest = new PDPageXYZDestination();
        dest.setPage(page);
        dest.setLeft(0);
        dest.setTop(792);
        dest.setZoom(0);
        item.setDestination(dest);
        return item;
    }

    private static PDPage page(PDDocument doc, PDType1Font font, float size, String line) throws IOException {
        PDPage page = new PDPage(PDRectangle.LETTER);
        doc.addPage(page);
        try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
            cs.beginText();
            cs.setFont(font, size);
            cs.newLineAtOffset(72, 720);
            cs.showText(line);
            cs.endText();
            cs.beginText();
            cs.setFont(REGULAR, 11);
            cs.newLineAtOffset(72, 690);
            cs.showText("Body text follows on this page with enough ordinary words to fill a paragraph.");
            cs.endText();
        }
        return page;
    }

    private static String part(Path epub, String name) throws IOException {
        try (ZipFile zip = new ZipFile(epub.toFile())) {
            var entry = zip.getEntry(name);
            return entry == null ? "" : new String(zip.getInputStream(entry).readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private Path epub(Path pdf, String name) throws IOException {
        Path epub = dir.resolve(name);
        PdfToEpub.convert(pdf, epub, PdfToDocx.Options.defaults());
        return epub;
    }

    @Test
    void thePdfOutlineBecomesTheEpubContents() throws IOException {
        Path epub = epub(pdf(true), "outlined.epub");
        String nav = part(epub, "OEBPS/nav.xhtml");
        assertTrue(nav.contains("OUTLINE-ALPHA"), nav);
        assertTrue(nav.contains("OUTLINE-DETAIL"), nav);
        assertTrue(nav.contains("OUTLINE-GAMMA"), nav);
        assertTrue(nav.contains("#_Pg2"), "Alpha points at page two's bookmark: " + nav);
        assertTrue(nav.contains("#_Pg3"), "Detail points at page three's bookmark: " + nav);
        assertTrue(nav.indexOf("OUTLINE-ALPHA") < nav.indexOf("OUTLINE-DETAIL"), nav);
        assertTrue(nav.indexOf("OUTLINE-DETAIL") < nav.indexOf("OUTLINE-GAMMA"), nav);
        assertFalse(nav.contains(">Big One Heading</a>"), "guessed headings no longer head the contents: " + nav);
        String ncx = part(epub, "OEBPS/toc.ncx");
        assertTrue(ncx.contains("OUTLINE-DETAIL"), ncx);
        assertTrue(ncx.contains("dtb:depth\" content=\"2\""), "the child item nests: " + ncx);
    }

    @Test
    void withoutAnOutlineTheContentsStillComeFromHeadings() throws IOException {
        Path epub = epub(pdf(false), "plain.epub");
        String nav = part(epub, "OEBPS/nav.xhtml");
        assertTrue(nav.contains("Big One Heading"), nav);
        assertTrue(nav.contains("Big Three Heading"), nav);
    }
}

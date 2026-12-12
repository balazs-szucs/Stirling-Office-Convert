package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipFile;

import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.interactive.action.PDActionGoTo;
import org.apache.pdfbox.pdmodel.interactive.action.PDActionURI;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDBorderStyleDictionary;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.destination.PDNamedDestination;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageXYZDestination;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class NamedDestinationLinksTest {

    private static final PDType1Font REGULAR = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
    private static final PDType1Font BOLD = new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD);

    @TempDir static Path dir;
    static Path pdf;

    @BeforeAll
    static void makePdf() throws IOException {
        pdf = dir.resolve("named.pdf");
        try (PDDocument doc = new PDDocument()) {
            PDPage first = new PDPage(PDRectangle.LETTER);
            PDPage second = new PDPage(PDRectangle.LETTER);
            PDPage third = new PDPage(PDRectangle.LETTER);
            doc.addPage(first);
            doc.addPage(second);
            doc.addPage(third);
            text(doc, first, BOLD, 24, 720, "Alpha Big Heading");
            text(doc, first, REGULAR, 12, 690, "URILINKTEXT");
            text(doc, first, REGULAR, 12, 665, "NAMEDLINKTEXT");
            text(doc, first, REGULAR, 12, 640, "Body paragraph alpha plain text here for testing purposes today now.");
            text(doc, second, REGULAR, 12, 720, "Second page body text with enough words to look like a paragraph");
            text(doc, second, REGULAR, 12, 690, "EXPLICITLINKTEXT");
            text(doc, third, BOLD, 18, 720, "Gamma Medium Heading");
            text(doc, third, REGULAR, 12, 690, "Third page body text follows here in ordinary type today now.");

            PDPageXYZDestination namedDest = new PDPageXYZDestination();
            namedDest.setPage(second);
            namedDest.setLeft(0);
            namedDest.setTop(792);
            namedDest.setZoom(0);
            COSDictionary dests = new COSDictionary();
            dests.setItem(COSName.getPDFName("named-chapter-alpha"), namedDest.getCOSObject());
            doc.getDocumentCatalog().getCOSObject().setItem(COSName.DESTS, dests);

            PDAnnotationLink uri = new PDAnnotationLink();
            uri.setRectangle(new PDRectangle(70, 686, 90, 16));
            PDActionURI action = new PDActionURI();
            action.setURI("https://example.com/spec-alpha?x=1");
            uri.setAction(action);
            uri.setBorderStyle(new PDBorderStyleDictionary());
            first.getAnnotations().add(uri);

            PDAnnotationLink named = new PDAnnotationLink();
            named.setRectangle(new PDRectangle(70, 661, 110, 16));
            PDActionGoTo goTo = new PDActionGoTo();
            goTo.setDestination(new PDNamedDestination("named-chapter-alpha"));
            named.setAction(goTo);
            named.setBorderStyle(new PDBorderStyleDictionary());
            first.getAnnotations().add(named);

            PDAnnotationLink explicit = new PDAnnotationLink();
            explicit.setRectangle(new PDRectangle(70, 686, 130, 16));
            PDActionGoTo goExplicit = new PDActionGoTo();
            PDPageXYZDestination toThird = new PDPageXYZDestination();
            toThird.setPage(third);
            toThird.setLeft(0);
            toThird.setTop(792);
            toThird.setZoom(0);
            goExplicit.setDestination(toThird);
            explicit.setAction(goExplicit);
            explicit.setBorderStyle(new PDBorderStyleDictionary());
            second.getAnnotations().add(explicit);

            doc.save(pdf.toFile());
        }
    }

    private static void text(PDDocument doc, PDPage page, PDType1Font font, float size, float y, String s)
            throws IOException {
        try (PDPageContentStream cs = new PDPageContentStream(doc, page, PDPageContentStream.AppendMode.APPEND, true)) {
            cs.beginText();
            cs.setFont(font, size);
            cs.newLineAtOffset(72, y);
            cs.showText(s);
            cs.endText();
        }
    }

    private static String part(Path file, String name) throws IOException {
        try (ZipFile zip = new ZipFile(file.toFile())) {
            var entry = zip.getEntry(name);
            return entry == null ? "" : new String(zip.getInputStream(entry).readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static Path convert(String outName) throws IOException {
        Path out = dir.resolve(outName);
        OfficeConvert.convert(pdf, out);
        return out;
    }

    @Test
    void docxNamedLinkPointsAtItsBookmarkAndOthersKeepTheirForm() throws IOException {
        Path docx = convert("named.docx");
        String document = part(docx, "word/document.xml");
        assertTrue(document.contains("w:anchor=\"d_named_chapter_alpha\""),
                "the named link keeps its destination name: " + document);
        assertTrue(document.contains("w:name=\"d_named_chapter_alpha\""),
                "the target page carries the bookmark: " + document);
        assertTrue(document.contains("w:anchor=\"_Pg3\""), "the explicit page link is unchanged: " + document);
        String rels = part(docx, "word/_rels/document.xml.rels");
        assertTrue(rels.contains("https://example.com/spec-alpha?x=1"), rels);
    }

    @Test
    void odtAndHtmlCarryTheNamedBookmarkAndLink() throws IOException {
        String content = part(convert("named.odt"), "content.xml");
        assertTrue(content.contains("text:name=\"d_named_chapter_alpha\""), content);
        assertTrue(content.contains("#d_named_chapter_alpha"), content);
        String html = Files.readString(convert("named.html"));
        assertTrue(html.contains("id=\"d_named_chapter_alpha\""), html);
        assertTrue(html.contains("href=\"#d_named_chapter_alpha\""), html);
    }
}

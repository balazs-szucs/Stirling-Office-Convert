package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.junit.jupiter.api.Test;

import stirling.software.officeconvert.PdfToDocx;
import stirling.software.officeconvert.PdfToText;

class StrippedFontTextTest {

    @Test
    void textInAFontWithStrippedOutlinesIsReadFromItsTextMap() throws IOException {
        String text = textOfFixture();
        assertTrue(text.contains("D3 ECO / D3-5 ECO"), text);
        assertTrue(text.contains("Body text in a normal font"), text);
    }

    @Test
    void fixtureTrioOutputMatches() throws IOException {
        String expected;
        try (InputStream in = getClass().getResourceAsStream("/synth/stripped-font-text/output.txt")) {
            expected = new String(in.readAllBytes(), StandardCharsets.UTF_8).strip();
        }
        assertEquals(expected, textOfFixture().strip());
    }

    @Test
    void aBlankGlyphInANormalFontStillReadsAsASpace() throws IOException {
        // Liberation Sans glyph 3 is the (blank) space glyph; map code 3 to "a" and show it.
        // The blank-outline rule must survive for fonts that do have outlines.
        String joined;
        try (PDDocument document = blankGlyphDocument()) {
            joined = glyphText(document);
        }
        assertEquals(" ", joined);
    }

    private static String textOfFixture() throws IOException {
        try (InputStream in = StrippedFontTextTest.class.getResourceAsStream("/synth/stripped-font-text/input.pdf");
                PDDocument document = Loader.loadPDF(in.readAllBytes())) {
            return PdfToText.text(document, PdfToDocx.Options.defaults());
        }
    }

    private static String glyphText(PDDocument document) throws IOException {
        List<PageData> pages = new ArrayList<>();
        new PageReader(document).read(0, 0, false, pages::add);
        StringBuilder sb = new StringBuilder();
        for (Glyph g : pages.getFirst().glyphs()) {
            sb.append(g.text);
        }
        return sb.toString();
    }

    private static PDDocument blankGlyphDocument() throws IOException {
        PDDocument document = new PDDocument();
        PDPage page = new PDPage(PDRectangle.LETTER);
        document.addPage(page);
        PDType0Font font;
        try (InputStream in = PDDocument.class.getResourceAsStream(
                "/org/apache/pdfbox/resources/ttf/LiberationSans-Regular.ttf")) {
            font = PDType0Font.load(document, in, false);
        }
        String map = "/CIDInit /ProcSet findresource begin 12 dict begin begincmap /CMapType 2 def "
                + "/CMapName /P def 1 begincodespacerange <0000> <FFFF> endcodespacerange "
                + "1 beginbfchar <0003> <0061> endbfchar endcmap CMapName currentdict /CMap defineresource pop end end";
        COSStream stream = document.getDocument().createCOSStream();
        try (OutputStream out = stream.createOutputStream()) {
            out.write(map.getBytes(StandardCharsets.US_ASCII));
        }
        font.getCOSObject().setItem(COSName.TO_UNICODE, stream);
        PDResources resources = new PDResources();
        resources.put(COSName.getPDFName("F1"), new PDType0Font(font.getCOSObject()));
        page.setResources(resources);
        PDStream content = new PDStream(document);
        try (OutputStream out = content.createOutputStream()) {
            out.write("BT /F1 30 Tf 72 600 Td <0003> Tj ET".getBytes(StandardCharsets.US_ASCII));
        }
        page.setContents(content);
        return document;
    }
}

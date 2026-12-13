package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.graphics.form.PDFormXObject;
import org.junit.jupiter.api.Test;

import stirling.software.officeconvert.PdfToDocx;
import stirling.software.officeconvert.PdfToEpub;
import stirling.software.officeconvert.PdfToText;

/**
 * {@code /ActualText} marked-content expansion in the TXT, DOCX and EPUB outputs.
 * MuPDF 1.28.5 and Poppler agree on every case asserted here: the replacement text
 * stands for the whole marked sequence, including glyphs on other baselines, and an
 * empty replacement deletes the glyphs it covers. Where the two oracles disagree
 * with each other (nested ActualText, marked-content points, spans with no glyphs)
 * the behaviour is pinned as-is and noted on the test.
 */
class ActualTextExpansionTest {

    private record Outputs(String txt, String docx, String epub) {}

    @Test
    void replacementDifferingFromGlyphsReachesEveryOutput() throws IOException {
        Outputs out = outputs("/Span <</ActualText (Replacement)>> BDC "
                + "BT /F1 18 Tf 72 640 Td (GarbledXX) Tj ET EMC");
        assertContains(out, "Replacement");
        assertNotContains(out, "GarbledXX");
    }

    @Test
    void nestedActualTextOuterReplacementCoversWholeSequence() throws IOException {
        // The oracles disagree here (MuPDF emits outer and inner, Poppler inner only);
        // the outer replacement is authored for the whole sequence, so it stands.
        Outputs out = outputs("/Span <</ActualText (AA BB CC)>> BDC "
                + "BT /F1 18 Tf 72 640 Td (aa ) Tj ET "
                + "/Span <</ActualText (INNER)>> BDC BT /F1 18 Tf 180 640 Td (xx) Tj ET EMC "
                + "BT /F1 18 Tf 220 640 Td ( cc) Tj ET EMC");
        assertContains(out, "AA BB CC");
        assertNotContains(out, "INNER");
        assertNotContains(out, "xx");
    }

    @Test
    void innerActualTextInsidePlainMarkedContentApplies() throws IOException {
        Outputs out = outputs("/P BMC BT /F1 18 Tf 72 640 Td (oo) Tj ET "
                + "/Span <</ActualText (INNER)>> BDC BT /F1 18 Tf 120 640 Td (xx) Tj ET EMC "
                + "BT /F1 18 Tf 180 640 Td (cc) Tj ET EMC");
        assertContains(out, "INNER");
        assertNotContains(out, "xx");
    }

    @Test
    void emptyActualTextDeletesItsGlyphs() throws IOException {
        Outputs literal = outputs("/Span <</ActualText ()>> BDC "
                + "BT /F1 18 Tf 72 640 Td (GhostWord) Tj ET EMC");
        assertNotContains(literal, "GhostWord");

        Outputs hex = outputs("/Span <</ActualText <FEFF>>> BDC "
                + "BT /F1 18 Tf 72 640 Td (GhostWord) Tj ET EMC");
        assertNotContains(hex, "GhostWord");
    }

    @Test
    void whitespaceOnlyActualTextBecomesASpace() throws IOException {
        String txt = outputs("BT /F1 18 Tf 72 640 Td (Hello) Tj "
                + "/Span <</ActualText ( )>> BDC (X) Tj EMC (World) Tj ET").txt();
        assertEquals("Before\n\nHello World\n\nEnd\n", txt);
    }

    @Test
    void spanSplitAcrossLinesIsReplacedAsOne() throws IOException {
        Outputs out = outputs("/Span <</ActualText (OneLineReplacement)>> BDC "
                + "BT /F1 18 Tf 72 640 Td (FirstLine) Tj ET "
                + "BT /F1 18 Tf 72 600 Td (SecondLine) Tj ET EMC");
        assertContains(out, "OneLineReplacement");
        assertNotContains(out, "FirstLine");
        assertNotContains(out, "SecondLine");
    }

    @Test
    void hyphenatedWordSplitAcrossLinesTakesItsReplacementWithoutReordering() throws IOException {
        Outputs out = outputs("BT /F1 18 Tf 72 640 Td (An ) Tj "
                + "/Span <</ActualText (example)>> BDC (exam-) Tj ET "
                + "BT /F1 18 Tf 72 600 Td (ple) Tj ET EMC");
        assertContains(out, "An example");
        assertNotContains(out, "exam-");
    }

    @Test
    void baselineShiftedGlyphsInTheSpanAreReplaced() throws IOException {
        Outputs out = outputs("/Span <</ActualText (H2O)>> BDC "
                + "BT /F1 18 Tf 72 640 Td (letter) Tj ET "
                + "BT /F1 12 Tf 150 610 Td (digit) Tj ET EMC");
        assertContains(out, "H2O");
        assertNotContains(out, "letter");
        assertNotContains(out, "digit");
    }

    @Test
    void mixedVisibleAndInvisibleGlyphsTakeTheReplacement() throws IOException {
        Outputs out = outputs("/Span <</ActualText (Replacement)>> BDC "
                + "BT /F1 18 Tf 72 640 Td (Vis) Tj ET "
                + "BT /F1 18 Tf 3 Tr 120 640 Td (hid) Tj 0 Tr ET EMC "
                + "BT /F1 18 Tf 72 560 Td (After) Tj ET");
        assertContains(out, "Replacement");
        assertContains(out, "After");
        assertNotContains(out, "Vis");
    }

    @Test
    void mixedDirectionGlyphsInTheSpanAreReplaced() throws IOException {
        Outputs out = outputs("/Span <</ActualText (Replacement)>> BDC "
                + "BT /F1 18 Tf 72 640 Td (Vis) Tj ET "
                + "BT /F1 18 Tf 0 1 -1 0 300 500 Td (rot) Tj ET EMC");
        assertContains(out, "Replacement");
        assertNotContains(out, "rot");
    }

    @Test
    void namedPropertyListActualTextApplies() throws IOException {
        try (PDDocument document = document()) {
            COSDictionary properties = new COSDictionary();
            COSDictionary named = new COSDictionary();
            named.setString(COSName.getPDFName("ActualText"), "NamedReplacement");
            properties.setItem(COSName.getPDFName("P1"), named);
            document.getPage(0).getResources().getCOSObject().setItem(COSName.PROPERTIES, properties);
            setContent(document, "/Span /P1 BDC BT /F1 18 Tf 72 640 Td (GarbledXX) Tj ET EMC");
            Outputs out = convert(document);
            assertContains(out, "NamedReplacement");
            assertNotContains(out, "GarbledXX");
        }
    }

    @Test
    void hexUtf16ActualTextApplies() throws IOException {
        Outputs out = outputs("/Span <</ActualText <FEFF00480069002000540068006500720065>>> BDC "
                + "BT /F1 18 Tf 72 640 Td (ZZZZ) Tj ET EMC");
        assertContains(out, "Hi There");
        assertNotContains(out, "ZZZZ");
    }

    @Test
    void actualTextInsideAFormXObjectApplies() throws IOException {
        try (PDDocument document = document()) {
            PDFormXObject form = new PDFormXObject(document);
            form.setBBox(new PDRectangle(612, 792));
            form.setResources(document.getPage(0).getResources());
            try (OutputStream out = form.getContentStream().createOutputStream()) {
                out.write(("/Span <</ActualText (Replacement)>> BDC "
                        + "BT /F1 18 Tf 72 640 Td (GarbledXX) Tj ET EMC").getBytes(StandardCharsets.US_ASCII));
            }
            document.getPage(0).getResources().put(COSName.getPDFName("Fm1"), form);
            setContent(document, "/Fm1 Do");
            Outputs out = convert(document);
            assertContains(out, "Replacement");
            assertNotContains(out, "GarbledXX");
        }
    }

    @Test
    void spanWithoutGlyphsStaysEmptyAsInMuPDFAndPoppler() throws IOException {
        // Both oracles drop a replacement whose sequence shows no glyphs; pinned, not fixed.
        Outputs out = outputs("/Span <</ActualText (Inserted)>> BDC EMC "
                + "BT /F1 18 Tf 72 640 Td (After) Tj ET");
        assertContains(out, "After");
        assertNotContains(out, "Inserted");
    }

    @Test
    void markedContentPointActualTextStaysIgnoredAsInMuPDFAndPoppler() throws IOException {
        // A DP point's ActualText is ignored by both oracles; pinned, not fixed.
        String txt = outputs("BT /F1 18 Tf 72 640 Td (Hello) Tj "
                + "/Span <</ActualText ( )>> DP (World) Tj ET").txt();
        assertEquals("Before\n\nHelloWorld\n\nEnd\n", txt);
    }

    private static void assertContains(Outputs out, String text) {
        assertTrue(out.txt().contains(text), "TXT lacks " + text + ": " + out.txt());
        assertTrue(out.docx().contains(text), "DOCX lacks " + text + ": " + out.docx());
        assertTrue(out.epub().contains(text), "EPUB lacks " + text + ": " + out.epub());
    }

    private static void assertNotContains(Outputs out, String text) {
        assertFalse(out.txt().contains(text), "TXT still has " + text + ": " + out.txt());
        assertFalse(out.docx().contains(text), "DOCX still has " + text + ": " + out.docx());
        assertFalse(out.epub().contains(text), "EPUB still has " + text + ": " + out.epub());
    }

    private static Outputs outputs(String content) throws IOException {
        try (PDDocument document = document()) {
            setContent(document, "BT /F1 18 Tf 72 720 Td (Before) Tj ET " + content
                    + " BT /F1 18 Tf 72 100 Td (End) Tj ET");
            return convert(document);
        }
    }

    private static Outputs convert(PDDocument document) throws IOException {
        ByteArrayOutputStream txt = new ByteArrayOutputStream();
        PdfToText.convert(document, txt, PdfToDocx.Options.defaults());
        ByteArrayOutputStream docx = new ByteArrayOutputStream();
        PdfToDocx.convert(document, docx, PdfToDocx.Options.defaults());
        ByteArrayOutputStream epub = new ByteArrayOutputStream();
        PdfToEpub.convert(document, epub, PdfToDocx.Options.defaults());
        return new Outputs(txt.toString(StandardCharsets.UTF_8), words(docx.toByteArray(), "word/document.xml"),
                words(epub.toByteArray(), ".xhtml"));
    }

    private static String words(byte[] zip, String entrySuffix) throws IOException {
        StringBuilder all = new StringBuilder();
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(zip))) {
            for (ZipEntry e; (e = in.getNextEntry()) != null; ) {
                if (e.getName().equals(entrySuffix) || e.getName().endsWith(entrySuffix)) {
                    all.append(new String(in.readAllBytes(), StandardCharsets.UTF_8)
                            .replaceAll("<[^>]+>", " ").replaceAll("\\s+", " ")).append('\n');
                }
            }
        }
        return all.toString();
    }

    private static PDDocument document() {
        PDDocument document = new PDDocument();
        PDPage page = new PDPage(PDRectangle.LETTER);
        document.addPage(page);
        PDResources resources = new PDResources();
        resources.put(COSName.getPDFName("F1"), new PDType1Font(Standard14Fonts.FontName.HELVETICA));
        page.setResources(resources);
        return document;
    }

    private static void setContent(PDDocument document, String content) throws IOException {
        PDStream stream = new PDStream(document);
        try (OutputStream out = stream.createOutputStream()) {
            out.write(content.getBytes(StandardCharsets.US_ASCII));
        }
        document.getPage(0).setContents(stream);
    }
}

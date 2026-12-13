package stirling.software.officeconvert.topdf.docx;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.graphics.PDXObject;
import org.apache.pdfbox.pdmodel.graphics.form.PDFormXObject;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DocxHeaderVariantsTest {

    private static final String DEFAULTS = "<w:docDefaults><w:rPrDefault><w:rPr><w:rFonts w:ascii=\"Liberation Sans\""
            + " w:hAnsi=\"Liberation Sans\"/><w:sz w:val=\"20\"/></w:rPr></w:rPrDefault><w:pPrDefault><w:pPr>"
            + "<w:spacing w:after=\"0\" w:line=\"240\" w:lineRule=\"auto\"/></w:pPr></w:pPrDefault></w:docDefaults>";

    private static final String SETTINGS = "application/vnd.openxmlformats-officedocument.wordprocessingml.settings+xml";

    @TempDir
    Path dir;

    private static String sect(String refs) {
        return "<w:sectPr>" + refs + "<w:pgSz w:w=\"12240\" w:h=\"15840\"/><w:pgMar w:top=\"1440\""
                + " w:right=\"1440\" w:bottom=\"1440\" w:left=\"1440\" w:header=\"720\" w:footer=\"720\""
                + " w:gutter=\"0\"/></w:sectPr>";
    }

    private static String sectPara(String refs) {
        return "<w:p><w:pPr>" + sect(refs) + "</w:pPr></w:p>";
    }

    private static String pageBreak() {
        return "<w:p><w:r><w:br w:type=\"page\"/></w:r></w:p>";
    }

    private static DocxDoc evenAndOdd(DocxDoc doc) {
        return doc.part("settings.xml", "settings", SETTINGS,
                "<w:settings " + DocxDoc.NS + "><w:evenAndOddHeaders/></w:settings>");
    }

    private static void has(String text, String token) {
        assertTrue(text.contains(token), "expected <" + token + "> in: " + text.replace("\n", " | "));
    }

    private static void lacks(String text, String token) {
        assertFalse(text.contains(token), "did not expect <" + token + "> in: " + text.replace("\n", " | "));
    }

    // In the first section a title page with no first page header is blank, not the odd header
    @Test
    void titlePageWithoutAFirstHeaderStaysBlank() throws IOException {
        DocxDoc doc = new DocxDoc().styles(DEFAULTS)
                .header("header1.xml", DocxDoc.p("AHDRDEF"))
                .body(DocxDoc.p("BODYA1") + pageBreak() + DocxDoc.p("BODYA2"))
                .section(sect("<w:titlePg/><w:headerReference w:type=\"default\" r:id=\"rIdheader1xml\"/>"));
        DocxDoc.Rendered r = DocxDoc.render(dir, "titleblank", doc.bytes());
        assertEquals(2, r.pages());
        lacks(r.text(1), "AHDRDEF");
        has(r.text(1), "BODYA1");
        has(r.text(2), "AHDRDEF");
    }

    // With odd and even headers on, an even page with no even header is blank in the first section
    @Test
    void evenPageWithoutAnEvenHeaderStaysBlank() throws IOException {
        DocxDoc doc = evenAndOdd(new DocxDoc().styles(DEFAULTS))
                .header("header1.xml", DocxDoc.p("BHDRDEF"))
                .body(DocxDoc.p("BODYB1") + pageBreak() + DocxDoc.p("BODYB2") + pageBreak() + DocxDoc.p("BODYB3"))
                .section(sect("<w:headerReference w:type=\"default\" r:id=\"rIdheader1xml\"/>"));
        DocxDoc.Rendered r = DocxDoc.render(dir, "evenblank", doc.bytes());
        assertEquals(3, r.pages());
        has(r.text(1), "BHDRDEF");
        lacks(r.text(2), "BHDRDEF");
        has(r.text(2), "BODYB2");
        has(r.text(3), "BHDRDEF");
    }

    // The first page header wins over the even one, and is blank when none is defined
    @Test
    void titlePageBlankDoesNotFallBackToEvenOrDefault() throws IOException {
        DocxDoc doc = evenAndOdd(new DocxDoc().styles(DEFAULTS))
                .header("header1.xml", DocxDoc.p("CHDRDEF"))
                .header("header2.xml", DocxDoc.p("CHDREV"))
                .body(DocxDoc.p("BODYC1") + pageBreak() + DocxDoc.p("BODYC2") + pageBreak() + DocxDoc.p("BODYC3"))
                .section(sect("<w:titlePg/><w:headerReference w:type=\"default\" r:id=\"rIdheader1xml\"/>"
                        + "<w:headerReference w:type=\"even\" r:id=\"rIdheader2xml\"/>"));
        DocxDoc.Rendered r = DocxDoc.render(dir, "titleeven", doc.bytes());
        assertEquals(3, r.pages());
        lacks(r.text(1), "CHDRDEF");
        lacks(r.text(1), "CHDREV");
        has(r.text(2), "CHDREV");
        lacks(r.text(2), "CHDRDEF");
        has(r.text(3), "CHDRDEF");
    }

    // A section with titlePg and no first header inherits the previous section's first page header.
    // A section without titlePg has its odd header there, even if it defines a (dormant) first one.
    @Test
    void linkedFirstHeaderCollapsesThroughTheOddHeaderOfANonTitleSection() throws IOException {
        String body = DocxDoc.p("BODYD1") + pageBreak() + DocxDoc.p("BODYD2")
                + sectPara("<w:titlePg/><w:headerReference w:type=\"default\" r:id=\"rIdheader1xml\"/>"
                        + "<w:headerReference w:type=\"first\" r:id=\"rIdheader2xml\"/>")
                + DocxDoc.p("BODYD3")
                + sectPara("<w:headerReference w:type=\"default\" r:id=\"rIdheader3xml\"/>"
                        + "<w:headerReference w:type=\"first\" r:id=\"rIdheader4xml\"/>")
                + DocxDoc.p("BODYD4") + pageBreak() + DocxDoc.p("BODYD5");
        DocxDoc doc = new DocxDoc().styles(DEFAULTS)
                .header("header1.xml", DocxDoc.p("DHD1DEF"))
                .header("header2.xml", DocxDoc.p("DHD1FIRST"))
                .header("header3.xml", DocxDoc.p("DHD2DEF"))
                .header("header4.xml", DocxDoc.p("DHD2DORMANT"))
                .body(body)
                .section(sect("<w:titlePg/>"));
        DocxDoc.Rendered r = DocxDoc.render(dir, "linkedfirst", doc.bytes());
        assertEquals(5, r.pages());
        has(r.text(1), "DHD1FIRST");
        has(r.text(2), "DHD1DEF");
        has(r.text(3), "DHD2DEF");
        lacks(r.text(3), "DHD2DORMANT");
        has(r.text(4), "DHD2DEF");
        lacks(r.text(4), "DHD2DORMANT");
        lacks(r.text(4), "DHD1FIRST");
        has(r.text(5), "DHD2DEF");
    }

    // The synth trio: four sections, first/even/default headers and footers, a header with a table,
    // a PAGE field and a picture. Expected tokens are the LibreOffice oracle page texts in output.pdf.
    @Test
    void headerVariantsTrioRendersTheExpectedHeaderOnEveryPage() throws IOException {
        String[][] expected = {
            {"S1FIRSTHDR", "S1FIRSTFTR", "BODY-S1P1"},
            {"S1EVENHDR", "S1EVENFTR", "BODY-S1P2"},
            {"S1DEFHDR", "S1DEFFTR", "BODY-S1P3"},
            {"S2FIRSTHDR", "S2FIRSTFTR", "BODY-S2P1"},
            {"S2DEFHDRTXT", "HDRTABLECELL", "S2HPAGE 5", "S2DEFFTR", "BODY-S2P2"},
            {"S1EVENHDR", "S1EVENFTR", "BODY-S2P3"},
            {"S3DEFHDR", "S3DEFFTR", "BODY-S3P1"},
            {"S1EVENHDR", "S1EVENFTR", "BODY-S3P2"},
            {"S3DEFHDR", "S3DEFFTR", "BODY-S4P1"},
            {"S1EVENHDR", "S1EVENFTR", "BODY-S4P2"},
            {"S3DEFHDR", "S3DEFFTR", "BODY-S4P3"},
        };
        byte[] input = resource("/synth/header-variants/input.docx");
        DocxDoc.Rendered r = DocxDoc.render(dir, "headervariants", input);
        assertEquals(expected.length, r.pages());
        for (int i = 0; i < expected.length; i++) {
            String text = r.text(i + 1);
            for (String token : expected[i]) {
                has(text, token);
            }
        }
        lacks(r.text(9), "S2FIRSTHDR");
        lacks(r.text(9), "S2FIRSTFTR");
        lacks(r.text(6), "S2DEFHDRTXT");
        lacks(r.text(5), "S1EVENHDR");
        assertTrue(images(r, 5) >= 1, "the picture in the second section's header is drawn on its odd pages");
        assertEquals(0, images(r, 1));

        List<String> oracle = pageTexts(resource("/synth/header-variants/output.pdf"));
        assertEquals(expected.length, oracle.size());
        for (int i = 0; i < expected.length; i++) {
            for (String token : expected[i]) {
                has(oracle.get(i), token);
            }
        }
    }

    private static byte[] resource(String path) throws IOException {
        try (InputStream in = DocxHeaderVariantsTest.class.getResourceAsStream(path)) {
            assertNotNull(in, path);
            return in.readAllBytes();
        }
    }

    private static List<String> pageTexts(byte[] pdf) throws IOException {
        List<String> out = new ArrayList<>();
        try (PDDocument d = Loader.loadPDF(pdf)) {
            PDFTextStripper stripper = new PDFTextStripper();
            for (int i = 1; i <= d.getNumberOfPages(); i++) {
                stripper.setStartPage(i);
                stripper.setEndPage(i);
                out.add(stripper.getText(d));
            }
        }
        return out;
    }

    private static int images(DocxDoc.Rendered r, int page) throws IOException {
        try (PDDocument d = r.open()) {
            PDPage p = d.getPage(page - 1);
            return countImages(p.getResources(), 0);
        }
    }

    private static int countImages(PDResources resources, int depth) throws IOException {
        if (resources == null || depth > 4) {
            return 0;
        }
        int n = 0;
        for (COSName name : resources.getXObjectNames()) {
            PDXObject x = resources.getXObject(name);
            if (x instanceof PDImageXObject) {
                n++;
            } else if (x instanceof PDFormXObject form) {
                n += countImages(form.getResources(), depth + 1);
            }
        }
        return n;
    }
}

package stirling.software.officeconvert.topdf.odf;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Map;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.topdf.OfficeToPdf;

class OdtMasterNextTest {

    @TempDir
    Path dir;

    private static final String LAYOUTS = "<style:page-layout style:name=\"pmP\"><style:page-layout-properties"
            + " fo:page-width=\"8.5in\" fo:page-height=\"11in\" fo:margin-top=\"0.7in\" fo:margin-bottom=\"0.7in\""
            + " fo:margin-left=\"0.7in\" fo:margin-right=\"0.7in\"/></style:page-layout>"
            + "<style:page-layout style:name=\"pmL\"><style:page-layout-properties fo:page-width=\"11in\""
            + " fo:page-height=\"8.5in\" style:print-orientation=\"landscape\" fo:margin-top=\"0.7in\""
            + " fo:margin-bottom=\"0.7in\" fo:margin-left=\"0.7in\" fo:margin-right=\"0.7in\"/></style:page-layout>";

    private static final String AUTO = "<style:style style:name=\"PFirst\" style:family=\"paragraph\""
            + " style:master-page-name=\"First\"/><style:style style:name=\"PBreak\" style:family=\"paragraph\">"
            + "<style:paragraph-properties fo:break-before=\"page\"/></style:style>";

    private static final String BODY = "<text:p text:style-name=\"PFirst\">PAGE1FIRST</text:p>"
            + "<text:p text:style-name=\"PBreak\">PAGE2NEXT</text:p>";

    private Path doc(boolean withNext) throws IOException {
        String masters = "<style:master-page style:name=\"First\""
                + (withNext ? " style:next-style-name=\"Default\"" : "") + " style:page-layout-name=\"pmP\">"
                + "<style:header><text:p>FIRSTHDR</text:p></style:header></style:master-page>"
                + "<style:master-page style:name=\"Default\" style:next-style-name=\"Default\""
                + " style:page-layout-name=\"pmL\"><style:header><text:p>DEFHDR</text:p></style:header>"
                + "</style:master-page>";
        String styles = OdfFixtures.styles("", LAYOUTS, masters);
        return OdfFixtures.write(dir, withNext ? "next.odt" : "nonext.odt",
                OdfFixtures.odf(OdfFixtures.TEXT,
                        OdfFixtures.content(AUTO, OdfFixtures.text(BODY)), styles));
    }

    private String pageText(Path pdf, int page) throws IOException {
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            PDFTextStripper stripper = new PDFTextStripper();
            stripper.setStartPage(page);
            stripper.setEndPage(page);
            return stripper.getText(doc);
        }
    }

    @Test
    void aPageBreakFollowsTheMasterPagesNextStyle() throws IOException {
        Path p = doc(true);
        Map<String, String> parts = OdfFixtures.rewrite(p);
        String xml = parts.get("word/document.xml");
        assertEquals(2, xml.split("<w:sectPr>").length - 1, xml);
        assertTrue(xml.contains("w:orient=\"landscape\""), xml);
        assertTrue(parts.values().stream().anyMatch(v -> v.contains("DEFHDR")), parts.keySet().toString());
        assertTrue(parts.values().stream().anyMatch(v -> v.contains("FIRSTHDR")), parts.keySet().toString());
        Path pdf = dir.resolve("out.pdf");
        assertEquals(2, OfficeToPdf.convert(p, pdf).pages());
        String first = pageText(pdf, 1);
        String second = pageText(pdf, 2);
        assertTrue(first.contains("FIRSTHDR") && first.contains("PAGE1FIRST"), first);
        assertTrue(second.contains("DEFHDR") && second.contains("PAGE2NEXT"), second);
        assertTrue(!second.contains("FIRSTHDR"), second);
    }

    @Test
    void aPageBreakWithoutANextStyleStaysOnTheSameMaster() throws IOException {
        Path p = doc(false);
        String xml = OdfFixtures.rewrite(p).get("word/document.xml");
        assertEquals(1, xml.split("<w:sectPr>").length - 1, xml);
        Path pdf = dir.resolve("out.pdf");
        assertEquals(2, OfficeToPdf.convert(p, pdf).pages());
        String second = pageText(pdf, 2);
        assertTrue(second.contains("FIRSTHDR") && second.contains("PAGE2NEXT"), second);
    }
}

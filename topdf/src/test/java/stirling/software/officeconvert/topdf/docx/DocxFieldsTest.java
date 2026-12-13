package stirling.software.officeconvert.topdf.docx;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.topdf.OfficeToPdf;

// PAGE, NUMPAGES and SECTIONPAGES are computed at emit time: the cached result in the
// DOCX (stale, or absent when the field has no separate or no result run) never shows.
class DocxFieldsTest {

    @TempDir
    Path dir;

    private static String t(String s) {
        return "<w:r><w:t xml:space=\"preserve\">" + s + "</w:t></w:r>";
    }

    private static String p(String runs) {
        return "<w:p>" + runs + "</w:p>";
    }

    private static String fld(String instr) {
        return fld(instr, "full");
    }

    private static String fld(String instr, String mode) {
        String begin = "<w:r><w:fldChar w:fldCharType=\"begin\"/></w:r><w:r><w:instrText xml:space=\"preserve\"> "
                + instr + " </w:instrText></w:r>";
        String end = "<w:r><w:fldChar w:fldCharType=\"end\"/></w:r>";
        return switch (mode) {
            case "nosep" -> begin + end;
            case "noresult" -> begin + "<w:r><w:fldChar w:fldCharType=\"separate\"/></w:r>" + end;
            case "simple" -> "<w:fldSimple w:instr=\" " + instr + " \"><w:r><w:t>99</w:t></w:r></w:fldSimple>";
            default -> begin + "<w:r><w:fldChar w:fldCharType=\"separate\"/></w:r><w:r><w:t>99</w:t></w:r>" + end;
        };
    }

    private static String splitRoman() {
        return "<w:r><w:fldChar w:fldCharType=\"begin\"/></w:r>"
                + "<w:r><w:instrText xml:space=\"preserve\"> PAGE </w:instrText></w:r>"
                + "<w:r><w:instrText xml:space=\"preserve\">\\* roman </w:instrText></w:r>"
                + "<w:r><w:fldChar w:fldCharType=\"separate\"/></w:r><w:r><w:t>99</w:t></w:r>"
                + "<w:r><w:fldChar w:fldCharType=\"end\"/></w:r>";
    }

    private static String nestedInLink() {
        return "<w:r><w:fldChar w:fldCharType=\"begin\"/></w:r>"
                + "<w:r><w:instrText xml:space=\"preserve\"> HYPERLINK \"https://example.com\" </w:instrText></w:r>"
                + "<w:r><w:fldChar w:fldCharType=\"separate\"/></w:r>" + fld("PAGE")
                + "<w:r><w:fldChar w:fldCharType=\"end\"/></w:r>";
    }

    private static String sect(String refs, String type, String fmt, Integer start) {
        StringBuilder b = new StringBuilder("<w:sectPr>").append(refs);
        if (type != null) {
            b.append("<w:type w:val=\"").append(type).append("\"/>");
        }
        b.append("<w:pgSz w:w=\"12240\" w:h=\"15840\"/><w:pgMar w:top=\"1440\" w:right=\"1440\" w:bottom=\"1440\""
                + " w:left=\"1440\" w:header=\"720\" w:footer=\"720\" w:gutter=\"0\"/>");
        if (fmt != null || start != null) {
            b.append("<w:pgNumType");
            if (fmt != null) {
                b.append(" w:fmt=\"").append(fmt).append("\"");
            }
            if (start != null) {
                b.append(" w:start=\"").append(start).append("\"");
            }
            b.append("/>");
        }
        return b.append("</w:sectPr>").toString();
    }

    private static String hf(String label, String pageInstr) {
        return p(t(label + " PAGE= ") + fld(pageInstr) + t(" NUMPAGES= ") + fld("NUMPAGES") + t(" SECTIONPAGES= ")
                + fld("SECTIONPAGES"));
    }

    private String flat(DocxDoc.Rendered r, int page) throws IOException {
        return r.text(page).replaceAll("\\s+", "");
    }

    private void assertPage(DocxDoc.Rendered r, int page, String... fragments) throws IOException {
        String text = flat(r, page);
        for (String f : fragments) {
            assertTrue(text.contains(f), "page " + page + " lacks " + f + ": " + text);
        }
    }

    private static final String BR = "<w:p><w:r><w:br w:type=\"page\"/></w:r></w:p>";

    @Test
    void pageFieldsAreComputedPerSectionFormatAndSwitch() throws IOException {
        String refs1 = "<w:headerReference w:type=\"default\" r:id=\"rIdh1xml\"/>"
                + "<w:footerReference w:type=\"default\" r:id=\"rIdf1xml\"/>";
        String refs2 = "<w:headerReference w:type=\"default\" r:id=\"rIdh2xml\"/>"
                + "<w:footerReference w:type=\"default\" r:id=\"rIdf2xml\"/>";
        String sect1 = sect(refs1, null, "lowerRoman", 3);
        String sect2 = sect(refs2, null, "upperRoman", 7);
        String table = "<w:tbl><w:tblPr/><w:tblGrid><w:gridCol w:w=\"4000\"/></w:tblGrid><w:tr><w:tc>"
                + p(t("CELLPAGE= ") + fld("PAGE")) + "</w:tc></w:tr></w:tbl><w:p/>";
        String page1 = p(t("A1 PAGE= ") + fld("PAGE") + t(" NUMPAGES= ") + fld("NUMPAGES") + t(" SECTIONPAGES= ")
                + fld("SECTIONPAGES"))
                + p(t("NOSEP= ") + fld("PAGE", "nosep") + t(" NORES= ") + fld("PAGE", "noresult") + t(" SIMPLE= ")
                        + fld("PAGE \\* ROMAN", "simple"))
                + p(t("SPLIT= ") + splitRoman())
                + p(t("ROMANCAP= ") + fld("PAGE \\* Roman") + t(" arabic= ") + fld("PAGE \\* arabic")
                        + t(" hash00= ") + fld("PAGE \\# 00") + t(" hashroman= ") + fld("PAGE \\# roman"))
                + p(t("NUMROMAN= ") + fld("NUMPAGES \\* ROMAN") + t(" SECLOWER= ") + fld("SECTIONPAGES \\* alphabetic"))
                + p(t("NESTED= ") + nestedInLink()) + table;
        String page2 = "<w:p><w:pPr>" + sect1 + "</w:pPr>" + t("A2 PAGE= ") + fld("PAGE")
                + t(" SECTIONPAGES= ") + fld("SECTIONPAGES") + t(" ROMANCAP= ") + fld("PAGE \\* Roman") + "</w:p>";
        String page3 = p(t("A3 PAGE= ") + fld("PAGE") + t(" NUMPAGES= ") + fld("NUMPAGES") + t(" SECTIONPAGES= ")
                + fld("SECTIONPAGES") + t(" hash00= ") + fld("PAGE \\# 00") + t(" hashroman= ")
                + fld("PAGE \\# roman") + t(" ROMANCAP= ") + fld("PAGE \\* Roman"));
        String page4 = p(t("A4 PAGE= ") + fld("PAGE") + t(" SECARABIC= ") + fld("SECTIONPAGES \\* Arabic"));
        String page5 = p(t("A5 PAGE= ") + fld("PAGE") + t(" NUMROMAN= ") + fld("NUMPAGES \\* ROMAN"));
        DocxDoc.Rendered r = DocxDoc.render(dir, "fields-a",
                new DocxDoc().header("h1.xml", hf("HEAD1", "PAGE")).footer("f1.xml", hf("FOOT1", "PAGE"))
                        .header("h2.xml", hf("HEAD2", "PAGE \\* Arabic"))
                        .footer("f2.xml", hf("FOOT2", "PAGE")).body(page1 + BR + page2 + page3 + BR + page4 + BR
                                + page5)
                        .section(sect2).bytes());
        assertEquals(5, r.pages());
        assertPage(r, 1, "A1PAGE=iiiNUMPAGES=5SECTIONPAGES=2", "NOSEP=iii", "NORES=iii", "SIMPLE=III",
                "SPLIT=iii", "ROMANCAP=iii", "arabic=3", "hash00=03", "hashroman=iii", "NUMROMAN=V",
                "SECLOWER=b", "NESTED=iii", "CELLPAGE=iii", "HEAD1PAGE=iiiNUMPAGES=5SECTIONPAGES=2",
                "FOOT1PAGE=iiiNUMPAGES=5SECTIONPAGES=2");
        assertPage(r, 2, "A2PAGE=ivSECTIONPAGES=2", "ROMANCAP=iv", "HEAD1PAGE=ivNUMPAGES=5SECTIONPAGES=2");
        assertPage(r, 3, "A3PAGE=VIINUMPAGES=5SECTIONPAGES=3", "hash00=07", "hashroman=vii", "ROMANCAP=vii",
                "HEAD2PAGE=7NUMPAGES=5SECTIONPAGES=3", "FOOT2PAGE=VIINUMPAGES=5SECTIONPAGES=3");
        assertPage(r, 4, "A4PAGE=VIIISECARABIC=3", "HEAD2PAGE=8NUMPAGES=5SECTIONPAGES=3");
        assertPage(r, 5, "A5PAGE=IXNUMROMAN=V", "FOOT2PAGE=IXNUMPAGES=5SECTIONPAGES=3");
        String all = flat(r, 1) + flat(r, 2) + flat(r, 3) + flat(r, 4) + flat(r, 5);
        assertTrue(!all.contains("99"), "stale cached result leaked: " + all);
    }

    @Test
    void aContinuousSectionSharesItsFirstPageWithThePreviousSection() throws IOException {
        String refs = "<w:footerReference w:type=\"default\" r:id=\"rIdfbxml\"/>";
        String first = sect(refs, null, null, null);
        // The break type rides on the sectPr of the section it starts
        String last = sect(refs, "continuous", null, null);
        String footer = hf("FOOTB", "PAGE");
        String body = p(t("B1 SECTIONPAGES= ") + fld("SECTIONPAGES") + t(" NUMPAGES= ") + fld("NUMPAGES"))
                + "<w:p><w:pPr>" + first + "</w:pPr>" + t("B1END") + "</w:p>"
                + p(t("B2 SECTIONPAGES= ") + fld("SECTIONPAGES") + t(" NUMPAGES= ") + fld("NUMPAGES")
                        + t(" PAGE= ") + fld("PAGE"))
                + BR + p(t("B2P2 SECTIONPAGES= ") + fld("SECTIONPAGES") + t(" PAGE= ") + fld("PAGE"));
        DocxDoc.Rendered r = DocxDoc.render(dir, "fields-b",
                new DocxDoc().footer("fb.xml", footer).body(body).section(last).bytes());
        assertEquals(2, r.pages());
        assertPage(r, 1, "B1SECTIONPAGES=1NUMPAGES=2", "B2SECTIONPAGES=2NUMPAGES=2PAGE=1",
                "FOOTBPAGE=1NUMPAGES=2SECTIONPAGES=1");
        assertPage(r, 2, "B2P2SECTIONPAGES=2PAGE=2", "FOOTBPAGE=2NUMPAGES=2SECTIONPAGES=2");
    }

    @Test
    void theSynthTrioInputRendersComputedFields() throws IOException {
        InputStream in = getClass().getResourceAsStream("/synth/docx-fields/input.docx");
        assertNotNull(in, "synth input missing");
        Path source = dir.resolve("trio.docx");
        try (in) {
            Files.copy(in, source);
        }
        Path out = dir.resolve("trio.pdf");
        OfficeToPdf.convert(source, out, OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        DocxDoc.Rendered r = new DocxDoc.Rendered(out, null);
        assertEquals(5, r.pages());
        assertPage(r, 1, "S1P1AGE=iiiNUM=5SEC=2", "simpleROMAN=III", "arabiclower=3", "hash0=3",
                "nestedHyperPage=iii", "CELLPAGE=iii");
        assertPage(r, 2, "S1P2PAGE=ivSEC=2", "starRomanCap=iv");
        assertPage(r, 3, "S2P1PAGE=VIINUM=5SEC=3");
        assertPage(r, 5, "S2P3PAGE=IXNUMroman=V");
    }
}

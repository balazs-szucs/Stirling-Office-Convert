package stirling.software.officeconvert.topdf.docx;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotation;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.destination.PDNamedDestination;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageDestination;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageXYZDestination;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DocxBookmarksTest {

    @TempDir
    Path dir;

    private static String bmS(int id, String name) {
        return "<w:bookmarkStart w:id=\"" + id + "\" w:name=\"" + name + "\"/>";
    }

    private static String bmE(int id) {
        return "<w:bookmarkEnd w:id=\"" + id + "\"/>";
    }

    private static String p(String inner) {
        return "<w:p>" + inner + "</w:p>";
    }

    private static String t(String s) {
        return "<w:r><w:t xml:space=\"preserve\">" + s + "</w:t></w:r>";
    }

    private static String link(String anchor, String label) {
        return "<w:hyperlink w:anchor=\"" + anchor + "\">" + t(label) + "</w:hyperlink>";
    }

    private static String pageBreak() {
        return p("<w:r><w:br w:type=\"page\"/></w:r>");
    }

    private static Map<String, Integer> namedPages(PDDocument doc) throws IOException {
        assertNotNull(doc.getDocumentCatalog().getNames(), "no name dictionary in the catalog");
        var tree = doc.getDocumentCatalog().getNames().getDests();
        assertNotNull(tree, "no named destinations in the catalog");
        Map<String, PDPageDestination> dests = tree.getNames();
        assertNotNull(dests, "empty named destination tree");
        Map<String, Integer> pages = new TreeMap<>();
        dests.forEach((name, dest) -> pages.put(name, dest.retrievePageNumber() + 1));
        return pages;
    }

    private static PDPageXYZDestination namedDest(PDDocument doc, String name) throws IOException {
        PDPageDestination dest = doc.getDocumentCatalog().findNamedDestinationPage(new PDNamedDestination(name));
        assertNotNull(dest, "no named destination " + name);
        return assertInstanceOf(PDPageXYZDestination.class, dest);
    }

    private static List<Integer> linkPages(PDDocument doc, int page) throws IOException {
        List<Integer> pages = new ArrayList<>();
        for (PDAnnotation a : doc.getPage(page).getAnnotations()) {
            if (a instanceof PDAnnotationLink link) {
                var dest = assertInstanceOf(PDPageXYZDestination.class, link.getDestination(),
                        "link without an explicit destination on page " + (page + 1));
                pages.add(dest.retrievePageNumber() + 1);
            }
        }
        return pages;
    }

    private DocxDoc.Rendered render(String name, String body) throws IOException {
        return DocxDoc.render(dir, name, new DocxDoc().body(body).bytes());
    }

    @Test
    void synthBookmarksAndLinksResolveToCorrectPages() throws Exception {
        Map<String, Integer> dests = Map.of("_TocTarget", 2, "RangeMark", 2, "FldMark", 2, "BlockMark", 3,
                "CellBlockMark", 3, "_HiddenMark", 4, "CaseMark", 4);
        List<Integer> links = List.of(2, 2, 2, 3, 3, 4, 4);
        DocxDoc.Rendered rendered = DocxDoc.render(dir, "synth", resource("/synth/bookmarks/input.docx"));
        try (PDDocument doc = rendered.open()) {
            assertEquals(4, doc.getNumberOfPages());
            assertEquals(dests, namedPages(doc));
            assertEquals(links, linkPages(doc, 0), "the link to the missing bookmark leaves no annotation");
            assertEquals(1, namedDest(doc, "_TocTarget").retrievePageNumber());
        }
        try (PDDocument doc = Loader.loadPDF(resource("/synth/bookmarks/output.pdf"))) {
            assertEquals(dests, namedPages(doc), "the stored output.pdf has the same destinations");
            assertEquals(links, linkPages(doc, 0), "the stored output.pdf has the same links");
        }
    }

    @Test
    void rangeAndTocBookmarksPointAtTheirFirstLine() throws IOException {
        String body = p(link("_Toc9", "GoToc")) + p(link("RangeMark", "GoRange")) + pageBreak()
                + p(bmS(1, "_Toc9") + t("Heading target") + bmE(1))
                + p(bmS(2, "RangeMark") + t("Range start"))
                + p(t("Range middle") + bmE(2));
        DocxDoc.Rendered r = render("range", body);
        try (PDDocument doc = r.open()) {
            assertEquals(Map.of("_Toc9", 2, "RangeMark", 2), namedPages(doc));
            assertEquals(List.of(2, 2), linkPages(doc, 0));
        }
        DocxDoc.Word start = r.word("Range");
        assertEquals(792 - start.y(), namedDestTop(r, "RangeMark"), 14);
    }

    private int namedDestTop(DocxDoc.Rendered r, String name) throws IOException {
        try (PDDocument doc = r.open()) {
            return namedDest(doc, name).getTop();
        }
    }

    @Test
    void blockLevelBookmarksPointAtTheBlockAfterThem() throws IOException {
        String cellTable = "<w:tbl><w:tblGrid><w:gridCol w:w=\"4000\"/></w:tblGrid><w:tr><w:tc>"
                + bmS(5, "CellBlockMark") + p(t("Cell target")) + bmE(5) + p(t("Cell second"))
                + "</w:tc></w:tr></w:tbl>";
        String plainTable = "<w:tbl><w:tblGrid><w:gridCol w:w=\"4000\"/></w:tblGrid><w:tr><w:tc>"
                + p(bmS(7, "InsideTable") + t("Table target") + bmE(7)) + "</w:tc></w:tr></w:tbl>";
        String body = p(link("BlockMark", "GoBlock")) + p(link("CellBlockMark", "GoCell"))
                + p(link("BeforeTableMark", "GoTable")) + pageBreak()
                + bmS(1, "BlockMark") + p(t("Block target")) + bmE(1)
                + cellTable
                + bmS(6, "BeforeTableMark") + plainTable + bmE(6);
        DocxDoc.Rendered r = render("blocklevel", body);
        try (PDDocument doc = r.open()) {
            assertEquals(Map.of("BlockMark", 2, "CellBlockMark", 2, "BeforeTableMark", 2, "InsideTable", 2),
                    namedPages(doc));
            assertEquals(List.of(2, 2, 2), linkPages(doc, 0));
        }
    }

    @Test
    void bookmarkAfterAPageBreakPointsAtTheTopOfTheNextPage() throws IOException {
        String body = p(link("AfterBreak", "GoAfterBreak")) + pageBreak()
                + p("<w:r><w:br w:type=\"page\"/></w:r>" + bmS(1, "AfterBreak") + bmE(1))
                + p(t("After break target"));
        DocxDoc.Rendered r = render("afterbreak", body);
        assertEquals(3, r.word("After").page());
        try (PDDocument doc = r.open()) {
            assertEquals(Map.of("AfterBreak", 3), namedPages(doc));
            assertEquals(List.of(3), linkPages(doc, 0));
            float height = doc.getPage(2).getMediaBox().getHeight();
            assertEquals(height - 72, namedDest(doc, "AfterBreak").getTop(), 2);
        }
    }

    @Test
    void anchorsMatchBookmarksIgnoringCaseAndMissingTargetsLeaveNoLink() throws IOException {
        String body = p(link("casemark", "GoCase")) + p(link("MissingMark", "GoMissing")) + pageBreak()
                + p(bmS(1, "CaseMark") + t("Case target") + bmE(1));
        DocxDoc.Rendered r = render("case", body);
        try (PDDocument doc = r.open()) {
            assertEquals(Map.of("CaseMark", 2), namedPages(doc));
            assertEquals(List.of(2), linkPages(doc, 0));
        }
    }

    @Test
    void aDuplicatedBookmarkNameKeepsItsFirstPage() throws IOException {
        String body = p(link("DupMark", "GoDup")) + pageBreak()
                + p(bmS(1, "DupMark") + t("First dup") + bmE(1)) + pageBreak()
                + p(bmS(2, "DupMark") + t("Second dup") + bmE(2));
        DocxDoc.Rendered r = render("duplicate", body);
        try (PDDocument doc = r.open()) {
            assertEquals(3, doc.getNumberOfPages());
            assertEquals(Map.of("DupMark", 2), namedPages(doc));
            assertEquals(List.of(2), linkPages(doc, 0));
        }
    }

    @Test
    void bookmarkInASectionMarkPointsAtTheEndOfItsSection() throws IOException {
        String sectPr = "<w:sectPr><w:pgSz w:w=\"12240\" w:h=\"15840\"/><w:pgMar w:top=\"1440\" w:right=\"1440\""
                + " w:bottom=\"1440\" w:left=\"1440\" w:header=\"720\" w:footer=\"720\" w:gutter=\"0\"/></w:sectPr>";
        String markPara = "<w:p><w:pPr>" + sectPr + "</w:pPr>" + bmS(1, "SectionEndMark") + bmE(1) + "</w:p>";
        String body = p(link("SectionEndMark", "GoSectionEnd")) + pageBreak() + p(t("Section tail"))
                + markPara + p(t("Next section"));
        DocxDoc.Rendered r = render("sectionmark", body);
        assertEquals(3, r.word("Next").page());
        try (PDDocument doc = r.open()) {
            assertEquals(Map.of("SectionEndMark", 2), namedPages(doc));
            assertEquals(List.of(2), linkPages(doc, 0));
        }
    }

    @Test
    void fieldHyperlinksToBookmarksBecomeLinks() throws IOException {
        String fld = "<w:p><w:r><w:fldChar w:fldCharType=\"begin\"/></w:r>"
                + "<w:r><w:instrText xml:space=\"preserve\"> HYPERLINK \\l \"FldMark\" </w:instrText></w:r>"
                + "<w:r><w:fldChar w:fldCharType=\"separate\"/></w:r>" + t("GoFld")
                + "<w:r><w:fldChar w:fldCharType=\"end\"/></w:r></w:p>";
        String simple = "<w:p><w:fldSimple w:instr=\" HYPERLINK \\l &quot;SimpleMark&quot; \">" + t("GoSimple")
                + "</w:fldSimple></w:p>";
        String body = fld + simple + pageBreak()
                + p(bmS(1, "FldMark") + t("Field target") + bmE(1))
                + p(bmS(2, "SimpleMark") + t("Simple target") + bmE(2));
        DocxDoc.Rendered r = render("fields", body);
        try (PDDocument doc = r.open()) {
            assertEquals(Map.of("FldMark", 2, "SimpleMark", 2), namedPages(doc));
            assertEquals(List.of(2, 2), linkPages(doc, 0));
            assertTrue(namedDest(doc, "SimpleMark").retrievePageNumber() == 1);
        }
    }

    private static byte[] resource(String name) throws IOException {
        try (InputStream in = DocxBookmarksTest.class.getResourceAsStream(name)) {
            assertNotNull(in, name + " is missing from the test resources");
            return in.readAllBytes();
        }
    }
}

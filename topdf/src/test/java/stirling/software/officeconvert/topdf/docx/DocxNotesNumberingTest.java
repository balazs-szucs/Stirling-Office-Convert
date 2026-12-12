package stirling.software.officeconvert.topdf.docx;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DocxNotesNumberingTest {

    @TempDir
    Path dir;

    private static String ref(String kind, int id, String label) {
        return "<w:p><w:r><w:t>" + label + "</w:t></w:r><w:r><w:" + kind + "Reference w:id=\"" + id
                + "\"/></w:r></w:p>";
    }

    private static String sectBreak() {
        return "<w:p><w:pPr><w:sectPr><w:pgSz w:w=\"12240\" w:h=\"15840\"/><w:type w:val=\"nextPage\"/>"
                + "</w:sectPr></w:pPr></w:p>";
    }

    @Test
    void perSectionFootnoteFormatAndStartAndEndnoteRestartApply() throws IOException {
        String footnotes = "<w:footnote w:type=\"separator\" w:id=\"-1\"><w:p><w:r><w:separator/></w:r></w:p>"
                + "</w:footnote><w:footnote w:id=\"1\">" + DocxDoc.p("FOOTNOTEONE") + "</w:footnote>"
                + "<w:footnote w:id=\"2\">" + DocxDoc.p("FOOTNOTETWO") + "</w:footnote>";
        String endnotes = "<w:endnote w:type=\"separator\" w:id=\"-1\"><w:p><w:r><w:separator/></w:r></w:p>"
                + "</w:endnote><w:endnote w:id=\"1\">" + DocxDoc.p("ENDNOTEONE") + "</w:endnote>"
                + "<w:endnote w:id=\"2\">" + DocxDoc.p("ENDNOTETWO") + "</w:endnote>";
        String body = ref("footnote", 1, "FootOne") + ref("endnote", 1, "EndOne") + sectBreak()
                + ref("footnote", 2, "FootTwo") + ref("endnote", 2, "EndTwo");
        DocxDoc doc = new DocxDoc().footnotes(footnotes).body(body)
                .part("endnotes.xml", "endnotes",
                        "application/vnd.openxmlformats-officedocument.wordprocessingml.endnotes+xml",
                        "<w:endnotes " + DocxDoc.NS + ">" + endnotes + "</w:endnotes>")
                .part("settings.xml", "settings",
                        "application/vnd.openxmlformats-officedocument.wordprocessingml.settings+xml",
                        "<w:settings " + DocxDoc.NS + "><w:footnotePr><w:numFmt w:val=\"decimal\"/>"
                                + "<w:numStart w:val=\"1\"/><w:numRestart w:val=\"continuous\"/></w:footnotePr>"
                                + "<w:endnotePr><w:numFmt w:val=\"decimal\"/><w:numStart w:val=\"1\"/>"
                                + "<w:numRestart w:val=\"eachSect\"/></w:endnotePr></w:settings>")
                .section("<w:sectPr><w:pgSz w:w=\"12240\" w:h=\"15840\"/><w:footnotePr>"
                        + "<w:numFmt w:val=\"lowerRoman\"/><w:numStart w:val=\"5\"/>"
                        + "<w:numRestart w:val=\"eachSect\"/></w:footnotePr></w:sectPr>");
        DocxDoc.Rendered r = DocxDoc.render(dir, "notesnum", doc.bytes());
        String p1 = r.text(1);
        String p2 = r.text(2);
        assertTrue(p1.contains("FootOne1"), p1);
        assertTrue(p1.contains("EndOne1"), p1);
        assertTrue(p2.contains("FootTwov"), p2);
        assertTrue(p2.contains("EndTwo1"), p2);
        assertTrue(r.text().contains("FOOTNOTETWO"), r.text());
        assertTrue(r.text().contains("ENDNOTETWO"), r.text());
    }
}

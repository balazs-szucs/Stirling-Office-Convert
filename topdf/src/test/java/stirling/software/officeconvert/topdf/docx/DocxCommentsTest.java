package stirling.software.officeconvert.topdf.docx;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotation;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationText;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.topdf.OfficeToPdf;

class DocxCommentsTest {

    @TempDir
    Path dir;

    private record Note(String title, String contents, PDRectangle rect) {}

    private static List<Note> notes(PDDocument doc, int page) throws IOException {
        List<Note> out = new ArrayList<>();
        for (PDAnnotation a : doc.getPage(page).getAnnotations()) {
            if (a instanceof PDAnnotationText text) {
                out.add(new Note(text.getCOSObject().getString(COSName.T),
                        text.getContents(), text.getRectangle()));
            }
        }
        return out;
    }

    private static String run(String text) {
        return "<w:r><w:t xml:space=\"preserve\">" + DocxDoc.escape(text) + "</w:t></w:r>";
    }

    private static String commentPara(String text, String paraId) {
        return "<w:p w14:paraId=\"" + paraId + "\"><w:r><w:t xml:space=\"preserve\">"
                + DocxDoc.escape(text) + "</w:t></w:r></w:p>";
    }

    // comments.xml; the w14 paragraph ids are what the extended part links and marks done
    private static String comments(String inner) {
        return "<w:comments " + DocxDoc.NS
                + " xmlns:w14=\"http://schemas.microsoft.com/office/word/2010/wordml\">" + inner + "</w:comments>";
    }

    private static String comment(String id, String author, String paraId, String text) {
        return "<w:comment w:id=\"" + id + "\" w:author=\"" + author + "\" w:initials=\"X\">"
                + commentPara(text, paraId) + "</w:comment>";
    }

    private static DocxDoc doc(String body, String commentsXml, String extendedXml) {
        DocxDoc doc = new DocxDoc().body(body);
        if (commentsXml != null) {
            doc.part("comments.xml", "comments",
                    "application/vnd.openxmlformats-officedocument.wordprocessingml.comments+xml", commentsXml);
        }
        if (extendedXml != null) {
            doc.part("commentsExtended.xml", "commentsExtended",
                    "application/vnd.ms-word.commentsExtended+xml", extendedXml);
        }
        return doc;
    }

    private static String ranged(String before, String anchored, String after, String... ids) {
        StringBuilder b = new StringBuilder("<w:p>").append(run(before));
        for (String id : ids) {
            b.append("<w:commentRangeStart w:id=\"").append(id).append("\"/>");
        }
        b.append(run(anchored));
        for (int i = ids.length - 1; i >= 0; i--) {
            b.append("<w:commentRangeEnd w:id=\"").append(ids[i]).append("\"/>");
        }
        for (String id : ids) {
            b.append("<w:r><w:commentReference w:id=\"").append(id).append("\"/></w:r>");
        }
        return b.append(run(after)).append("</w:p>").toString();
    }

    @Test
    void commentBecomesTextAnnotationAtRangeStart() throws IOException {
        String body = ranged("Alpha ", "beta", " gamma delta.", "0");
        String comments = comments(comment("0", "Ann Author", "11111111", "Please check beta wording."));
        DocxDoc.Rendered r = DocxDoc.render(dir, "note", doc(body, comments, null).bytes());
        assertEquals(1, r.pages());
        assertTrue(r.text().contains("Alpha beta gamma delta."), r.text());
        try (PDDocument d = r.open()) {
            List<Note> notes = notes(d, 0);
            assertEquals(1, notes.size(), "annotations: " + notes);
            Note note = notes.get(0);
            assertEquals("Ann Author", note.title());
            assertEquals("Please check beta wording.", note.contents());
            assertNotNull(note.rect());
            DocxDoc.Word beta = r.word("beta");
            // the annotation sits at the start of the anchored word, inside the page
            assertEquals(beta.x(), note.rect().getLowerLeftX(), 30);
            PDRectangle box = d.getPage(0).getMediaBox();
            assertTrue(note.rect().getLowerLeftX() >= 0 && note.rect().getLowerLeftY() >= 0
                    && note.rect().getUpperRightX() <= box.getWidth()
                    && note.rect().getUpperRightY() <= box.getHeight(), note.rect().toString());
        }
    }

    @Test
    void threadedReplyIsMergedIntoParentAnnotation() throws IOException {
        String body = ranged("Alpha ", "beta", " gamma.", "0", "2");
        String comments = comments(comment("0", "Ann Author", "11111111", "Parent note.")
                + comment("2", "Bob Reply", "22222222", "Reply from Bob."));
        String extended = "<w15:commentsEx xmlns:w15=\"http://schemas.microsoft.com/office/word/2012/wordml\">"
                + "<w15:commentEx w15:paraId=\"11111111\" w15:done=\"0\"/>"
                + "<w15:commentEx w15:paraId=\"22222222\" w15:paraIdParent=\"11111111\" w15:done=\"0\"/>"
                + "</w15:commentsEx>";
        DocxDoc.Rendered r = DocxDoc.render(dir, "thread", doc(body, comments, extended).bytes());
        try (PDDocument d = r.open()) {
            List<Note> notes = notes(d, 0);
            assertEquals(1, notes.size(), "annotations: " + notes);
            assertTrue(notes.get(0).contents().contains("Parent note."), notes.get(0).contents());
            assertTrue(notes.get(0).contents().contains("Bob Reply"), notes.get(0).contents());
            assertTrue(notes.get(0).contents().contains("Reply from Bob."), notes.get(0).contents());
        }
    }

    @Test
    void resolvedCommentIsLeftOut() throws IOException {
        String body = ranged("A ", "resolvedword", " is settled.", "3");
        String comments = comments(comment("3", "Dee Done", "44444444", "Resolved old note."));
        String extended = "<w15:commentsEx xmlns:w15=\"http://schemas.microsoft.com/office/word/2012/wordml\">"
                + "<w15:commentEx w15:paraId=\"44444444\" w15:done=\"1\"/></w15:commentsEx>";
        DocxDoc.Rendered r = DocxDoc.render(dir, "done", doc(body, comments, extended).bytes());
        assertTrue(r.text().contains("resolvedword"), r.text());
        try (PDDocument d = r.open()) {
            assertEquals(0, notes(d, 0).size());
        }
    }

    @Test
    void commentOnSecondPageAnchorsOnSecondPage() throws IOException {
        String body = DocxDoc.p("First page")
                + "<w:p><w:r><w:br w:type=\"page\"/></w:r></w:p>"
                + ranged("On ", "secondpage", " now.", "1");
        String comments = comments(comment("1", "Cy Second", "33333333", "Page two note."));
        DocxDoc.Rendered r = DocxDoc.render(dir, "page2", doc(body, comments, null).bytes());
        assertEquals(2, r.pages());
        try (PDDocument d = r.open()) {
            assertEquals(0, notes(d, 0).size());
            List<Note> notes = notes(d, 1);
            assertEquals(1, notes.size());
            assertEquals("Page two note.", notes.get(0).contents());
            assertEquals("Cy Second", notes.get(0).title());
        }
    }

    @Test
    void rangeTestWithoutMatchingCommentIsIgnored() throws IOException {
        String body = ranged("Alpha ", "beta", " gamma.", "7");
        DocxDoc.Rendered r = DocxDoc.render(dir, "orphan", doc(body, null, null).bytes());
        assertTrue(r.text().contains("beta"), r.text());
        try (PDDocument d = r.open()) {
            assertEquals(0, notes(d, 0).size());
        }
    }

    @Test
    void commentInTableCellAnchorsOnItsPage() throws IOException {
        String cell = ranged("Cell ", "anchored", " text.", "0");
        String body = "<w:tbl><w:tblPr><w:tblW w:w=\"0\" w:type=\"auto\"/></w:tblPr>"
                + "<w:tblGrid><w:gridCol w:w=\"4000\"/></w:tblGrid><w:tr><w:tc>" + cell + "</w:tc></w:tr></w:tbl>";
        String comments = comments(comment("0", "Ann Author", "11111111", "Table note."));
        DocxDoc.Rendered r = DocxDoc.render(dir, "cell", doc(body, comments, null).bytes());
        assertTrue(r.text().contains("anchored"), r.text());
        try (PDDocument d = r.open()) {
            List<Note> notes = notes(d, 0);
            assertEquals(1, notes.size(), "annotations: " + notes);
            assertEquals("Table note.", notes.get(0).contents());
        }
    }

    @Test
    void synthFixtureConvertsWithCommentAnnotations() throws IOException {
        Path src = dir.resolve("synth-comments.docx");
        try (InputStream in = getClass().getResourceAsStream("/synth/docx-comments/input.docx")) {
            assertNotNull(in, "synth docx-comments/input.docx missing");
            try (OutputStream out = Files.newOutputStream(src)) {
                in.transferTo(out);
            }
        }
        Path pdf = dir.resolve("synth-comments.pdf");
        OfficeToPdf.convert(src, pdf, OfficeToPdf.Options.defaults().timeout(java.time.Duration.ofMinutes(2)));
        assertEquals(2, countPages(pdf));
        try (PDDocument d = Loader.loadPDF(Files.readAllBytes(pdf))) {
            String text = new PDFTextStripper().getText(d);
            assertTrue(text.contains("beta") && text.contains("secondpage")
                    && text.contains("resolvedword"), text);
            List<Note> first = notes(d, 0);
            assertEquals(1, first.size(), "page 1 annotations: " + first);
            assertEquals("Ann Author", first.get(0).title());
            assertTrue(first.get(0).contents().contains("Please check beta wording."), first.get(0).contents());
            assertTrue(first.get(0).contents().contains("Second line of the note."), first.get(0).contents());
            assertTrue(first.get(0).contents().contains("Bob Reply"), first.get(0).contents());
            assertTrue(first.get(0).contents().contains("Reply from Bob: agreed."), first.get(0).contents());
            List<Note> second = notes(d, 1);
            assertEquals(1, second.size(), "page 2 annotations: " + second);
            assertEquals("Cy Second", second.get(0).title());
            assertEquals("Page two note.", second.get(0).contents());
        }
        try (InputStream in = getClass().getResourceAsStream("/synth/docx-comments/output.pdf")) {
            assertNotNull(in, "synth docx-comments/output.pdf missing");
            byte[] bytes = in.readAllBytes();
            try (PDDocument d = Loader.loadPDF(bytes)) {
                assertEquals(2, d.getNumberOfPages());
                assertEquals(1, notes(d, 0).size());
                assertTrue(notes(d, 0).get(0).contents().contains("Please check beta wording."));
                assertEquals(1, notes(d, 1).size());
                assertEquals("Page two note.", notes(d, 1).get(0).contents());
            }
        }
    }

    private static int countPages(Path pdf) throws IOException {
        try (PDDocument d = Loader.loadPDF(Files.readAllBytes(pdf))) {
            return d.getNumberOfPages();
        }
    }
}

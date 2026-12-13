package stirling.software.officeconvert.topdf.xlsx;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotation;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationText;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CellNotesTest {

    @TempDir
    Path dir;

    private record Found(String title, String contents, boolean open) {}

    private List<Found> notes(String name) throws Exception {
        List<Found> out = new ArrayList<>();
        try (PDDocument doc = Loader.loadPDF(dir.resolve(name + ".pdf").toFile())) {
            for (int i = 0; i < doc.getNumberOfPages(); i++) {
                for (PDAnnotation a : doc.getPage(i).getAnnotations()) {
                    if (a instanceof PDAnnotationText text) {
                        out.add(new Found(text.getTitlePopup(), text.getContents(), text.getOpen()));
                    }
                }
            }
        }
        return out;
    }

    // Pure-red pixels of the printed corner triangle on the first page
    private int redPixels(String name) throws Exception {
        try (PDDocument doc = Loader.loadPDF(dir.resolve(name + ".pdf").toFile())) {
            BufferedImage img = new PDFRenderer(doc).renderImageWithDPI(0, 72);
            int red = 0;
            for (int y = 0; y < img.getHeight(); y++) {
                for (int x = 0; x < img.getWidth(); x++) {
                    int rgb = img.getRGB(x, y);
                    if ((rgb >> 16 & 0xFF) > 240 && (rgb >> 8 & 0xFF) < 40 && (rgb & 0xFF) < 40) {
                        red++;
                    }
                }
            }
            return red;
        }
    }

    private static RawXlsx sheet(String rows) {
        return new RawXlsx().sheet("Data", "<sheetData>" + rows + "</sheetData>");
    }

    private static RawXlsx withLegacy(RawXlsx x, String comments) {
        return x.part("xl/comments/comment1.xml",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.comments+xml",
                "<comments xmlns=\"" + RawXlsx.MAIN + "\"><authors><author>Ann Author</author></authors>"
                        + "<commentList>" + comments + "</commentList></comments>")
                .rel("xl/worksheets/sheet1.xml", "rIdC", "comments", "../comments/comment1.xml");
    }

    private static RawXlsx withThreaded(RawXlsx x, String threaded) {
        return x.part("xl/threadedComments/threadedComment1.xml",
                "application/vnd.ms-excel.threadedComment+xml",
                "<ThreadedComments xmlns=\"http://schemas.microsoft.com/office/spreadsheetml/2018/threadedcomments\">"
                        + threaded + "</ThreadedComments>")
                .part("xl/persons/person.xml", "application/vnd.ms-excel.person+xml",
                        "<personList xmlns=\"http://schemas.microsoft.com/office/spreadsheetml/2018/threadedcomments\">"
                                + "<person displayName=\"Bob Reviewer\" id=\"{p1}\" userId=\"bob@example.com\""
                                + " providerId=\"AD\"/>"
                                + "<person displayName=\"Ann Author\" id=\"{p2}\" userId=\"ann@example.com\""
                                + " providerId=\"AD\"/>"
                                + "</personList>")
                .rel("xl/worksheets/sheet1.xml", "rIdT",
                        "http://schemas.microsoft.com/office/2017/10/relationships/threadedComment",
                        "../threadedComments/threadedComment1.xml")
                .rel("xl/workbook.xml", "rIdP", "http://schemas.microsoft.com/office/2017/10/relationships/person",
                        "persons/person.xml");
    }

    private static String legacy(String ref, String text) {
        return "<comment ref=\"" + ref + "\" authorId=\"0\"><text><t>" + text + "</t></text></comment>";
    }

    private static String threaded(String ref, String id, String person, String parent, String done, String text) {
        return "<threadedComment ref=\"" + ref + "\" id=\"" + id + "\" personId=\"" + person + "\""
                + (parent == null ? "" : " parentId=\"" + parent + "\"")
                + (done == null ? "" : " done=\"" + done + "\"") + "><text>" + text + "</text></threadedComment>";
    }

    @Test
    void legacyCommentBecomesCornerTriangleAndClosedAnnotation() throws Exception {
        byte[] xlsx = withLegacy(sheet("<row r=\"1\">" + RawXlsx.inline("A1", "ALPHA")
                + RawXlsx.inline("B1", "BETA") + "</row>"),
                legacy("A1", "Alpha legacy note: verify the invoice total.")).bytes();
        XlsxTesting.Converted c = XlsxTesting.convert(dir, "legacy.xlsx", xlsx);
        assertTrue(c.all().contains("ALPHA") && c.all().contains("BETA"), c.all());
        assertFalse(c.all().contains("Alpha legacy note"), c.all());
        List<Found> found = notes("legacy.xlsx");
        assertEquals(1, found.size(), found.toString());
        assertEquals("Ann Author", found.get(0).title());
        assertTrue(found.get(0).contents().contains("Alpha legacy note: verify the invoice total."),
                found.toString());
        assertFalse(found.get(0).open(), found.toString());
        assertTrue(redPixels("legacy.xlsx") > 2, "the red corner triangle is printed");
        assertTrue(c.result().warnings().stream().noneMatch(w -> w.toLowerCase().contains("comment")),
                c.result().warnings().toString());
    }

    @Test
    void noCommentNoTriangleAndNoAnnotation() throws Exception {
        byte[] xlsx = sheet("<row r=\"1\">" + RawXlsx.inline("A1", "ALPHA") + "</row>").bytes();
        XlsxTesting.convert(dir, "plain.xlsx", xlsx);
        assertEquals(0, notes("plain.xlsx").size());
        assertEquals(0, redPixels("plain.xlsx"));
    }

    @Test
    void threadedCommentWithReplyBecomesOneAnnotation() throws Exception {
        String thread = threaded("A1", "{t1}", "{p1}", null, "0", "Threaded root: chase the supplier reply.")
                + threaded("A1", "{t2}", "{p2}", "{t1}", null, "Threaded reply: supplier confirmed Tuesday.");
        byte[] xlsx = withThreaded(sheet("<row r=\"1\">" + RawXlsx.inline("A1", "OPEN") + "</row>"), thread).bytes();
        XlsxTesting.Converted c = XlsxTesting.convert(dir, "threaded.xlsx", xlsx);
        assertFalse(c.all().contains("Threaded root") || c.all().contains("Threaded reply"), c.all());
        List<Found> found = notes("threaded.xlsx");
        assertEquals(1, found.size(), found.toString());
        assertEquals("Bob Reviewer", found.get(0).title());
        assertTrue(found.get(0).contents().contains("Bob Reviewer: Threaded root: chase the supplier reply."),
                found.toString());
        assertTrue(found.get(0).contents().contains("Ann Author: Threaded reply: supplier confirmed Tuesday."),
                found.toString());
        assertTrue(redPixels("threaded.xlsx") > 2, "the red corner triangle is printed");
    }

    @Test
    void resolvedThreadedCommentIsLeftOut() throws Exception {
        String thread = threaded("A1", "{t1}", "{p1}", null, "1", "Resolved old threaded note that should stay out.");
        byte[] xlsx = withThreaded(sheet("<row r=\"1\">" + RawXlsx.inline("A1", "CLOSED") + "</row>"), thread).bytes();
        XlsxTesting.convert(dir, "resolved.xlsx", xlsx);
        assertEquals(0, notes("resolved.xlsx").size(), notes("resolved.xlsx").toString());
        assertEquals(0, redPixels("resolved.xlsx"));
    }

    @Test
    void legacyMirrorOfAThreadedCommentIsNotDuplicated() throws Exception {
        String thread = threaded("A1", "{t1}", "{p1}", null, "0", "Same root text.")
                + threaded("A1", "{t2}", "{p2}", "{t1}", null, "Extra threaded reply.");
        RawXlsx x = withLegacy(sheet("<row r=\"1\">" + RawXlsx.inline("A1", "OPEN") + "</row>"),
                legacy("A1", "Same root text."));
        byte[] xlsx = withThreaded(x, thread).bytes();
        XlsxTesting.convert(dir, "both.xlsx", xlsx);
        List<Found> found = notes("both.xlsx");
        assertEquals(1, found.size(), found.toString());
        String contents = found.get(0).contents();
        assertEquals(1, contents.split("Same root text").length - 1, contents);
        assertTrue(contents.contains("Extra threaded reply."), contents);
    }

    @Test
    void commentOnAnEmptyCellStillPrintsItsIndicator() throws Exception {
        byte[] xlsx = withLegacy(sheet("<row r=\"1\">" + RawXlsx.inline("A1", "ALPHA")
                + RawXlsx.inline("B1", "Memo") + "</row>"),
                legacy("C1", "Empty-cell legacy note.")).bytes();
        XlsxTesting.convert(dir, "empty.xlsx", xlsx);
        List<Found> found = notes("empty.xlsx");
        assertEquals(1, found.size(), found.toString());
        assertTrue(found.get(0).contents().contains("Empty-cell legacy note."), found.toString());
        assertTrue(redPixels("empty.xlsx") > 2, "the red corner triangle is printed");
    }

    @Test
    void aDamagedCommentsPartLeavesTheSheet() throws Exception {
        RawXlsx x = sheet("<row r=\"1\">" + RawXlsx.inline("A1", "Still here") + "</row>")
                .part("xl/comments/comment1.xml",
                        "application/vnd.openxmlformats-officedocument.spreadsheetml.comments+xml",
                        "<comments><unclosed></comments>")
                .rel("xl/worksheets/sheet1.xml", "rIdC", "comments", "../comments/comment1.xml");
        XlsxTesting.Converted c = XlsxTesting.convert(dir, "broken.xlsx", x.bytes());
        assertTrue(c.all().contains("Still here"), c.all());
    }

    @Test
    void dataValidationsAreEditingAidsAndPrintNothing() throws Exception {
        String validations = "<dataValidations count=\"2\">"
                + "<dataValidation sqref=\"B1\" showInputMessage=\"1\" showErrorMessage=\"1\""
                + " errorTitle=\"Amount out\" error=\"Enter an amount from 0 to 100.\" promptTitle=\"Amount\""
                + " prompt=\"Amounts run 0 to 100.\""
                + " type=\"decimal\" operator=\"between\"><formula1>0</formula1><formula2>100</formula2></dataValidation>"
                + "<dataValidation sqref=\"A1\" type=\"list\"><formula1>\"Open,Closed\"</formula1></dataValidation>"
                + "</dataValidations>";
        byte[] xlsx = new RawXlsx()
                .sheet("Data", "<sheetData><row r=\"1\">" + RawXlsx.inline("A1", "Open")
                        + RawXlsx.number("B1", 0, "42") + "</row></sheetData>" + validations)
                .bytes();
        XlsxTesting.Converted c = XlsxTesting.convert(dir, "validated.xlsx", xlsx);
        assertTrue(c.all().contains("Open") && c.all().contains("42"), c.all());
        for (String prompt : new String[] {"Enter an amount", "Amounts run", "Amount out"}) {
            assertFalse(c.all().contains(prompt), c.all());
        }
        assertEquals(0, notes("validated.xlsx").size());
        assertTrue(c.result().warnings().stream().noneMatch(w -> w.toLowerCase().contains("validation")),
                c.result().warnings().toString());
    }

    @Test
    void synthXlsxNotesConvertsAsItsGoldenPdf() throws Exception {
        byte[] input;
        byte[] golden;
        try (InputStream in = getClass().getResourceAsStream("/synth/xlsx-notes/input.xlsx")) {
            input = in.readAllBytes();
        }
        try (InputStream in = getClass().getResourceAsStream("/synth/xlsx-notes/output.pdf")) {
            golden = in.readAllBytes();
        }
        XlsxTesting.Converted out = XlsxTesting.convert(dir, "synth.xlsx", input);
        for (String token : new String[] {"ALPHA", "BETA", "GAMMA", "42", "Open", "Closed", "Pending"}) {
            assertTrue(out.all().contains(token), token + " in: " + out.all());
        }
        for (String dropped : new String[] {"Alpha legacy note", "Empty-cell legacy note", "Threaded root",
                "Threaded reply", "Resolved old threaded note", "Enter an amount from 0 to 100",
                "Amounts run from 0 to 100", "Pick a status"}) {
            assertFalse(out.all().contains(dropped), dropped + " not printed: " + out.all());
        }
        List<Found> found = notes("synth.xlsx");
        assertEquals(3, found.size(), found.toString());
        String all = found.toString();
        assertTrue(all.contains("Alpha legacy note: verify the invoice total."), all);
        assertTrue(all.contains("Empty-cell legacy note."), all);
        assertTrue(all.contains("Threaded root: chase the supplier reply."), all);
        assertTrue(all.contains("Threaded reply: supplier confirmed Tuesday."), all);
        assertFalse(all.contains("Resolved old threaded note"), all);
        assertTrue(found.stream().noneMatch(Found::open), all);
        assertTrue(redPixels("synth.xlsx") > 2, "the red corner triangles are printed");
        assertTrue(out.result().warnings().stream()
                .noneMatch(w -> w.toLowerCase().contains("comment") || w.toLowerCase().contains("validation")),
                out.result().warnings().toString());

        Path goldenPdf = dir.resolve("golden.pdf");
        Files.write(goldenPdf, golden);
        List<String> goldenPages = new ArrayList<>();
        try (PDDocument doc = Loader.loadPDF(goldenPdf.toFile())) {
            PDFTextStripper strip = new PDFTextStripper();
            for (int i = 1; i <= doc.getNumberOfPages(); i++) {
                strip.setStartPage(i);
                strip.setEndPage(i);
                goldenPages.add(strip.getText(doc));
            }
        }
        assertEquals(goldenPages.size(), out.pages().size());
        for (int i = 0; i < goldenPages.size(); i++) {
            assertEquals(normalize(goldenPages.get(i)), normalize(out.pages().get(i)), "page " + i);
        }
    }

    private static String normalize(String text) {
        return text.replaceAll("\\s+", " ").trim();
    }
}

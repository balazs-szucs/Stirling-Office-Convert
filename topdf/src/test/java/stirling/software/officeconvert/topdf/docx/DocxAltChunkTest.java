package stirling.software.officeconvert.topdf.docx;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.topdf.testing.Fixtures;

class DocxAltChunkTest {

    @TempDir
    Path dir;

    private static String xhtml() {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
                + "<html xmlns=\"http://www.w3.org/1999/xhtml\"><head><title>Chunk</title>"
                + "<style>p.note { color: #ff0000; }</style></head><body>"
                + "<h1>ChunkHeading</h1>"
                + "<p class=\"note\">Chunk <strong>boldword</strong> and <em>italicword</em> tail.</p>"
                + "<ul><li>firstitem</li><li>seconditem</li></ul>"
                + "<p><a href=\"https://example.com/page\">chunklink</a></p>"
                + "<script>scriptword()</script>"
                + "<p style=\"display:none\">hiddenword</p>"
                + "</body></html>";
    }

    private static byte[] altChunkDocx(String part, String contentType, String bytes, String body) {
        DocxDoc doc = new DocxDoc();
        doc.relationship("rIdChunk", Fixtures.REL + "aFChunk", part, false);
        doc.zip().put("word/" + part, bytes);
        doc.zip().override("/word/" + part, contentType);
        return doc.body(body).bytes();
    }

    @Test
    void anHtmlAltChunkRendersInPlace() throws IOException {
        String body = DocxDoc.p("beforepara") + "<w:altChunk r:id=\"rIdChunk\"/>" + DocxDoc.p("afterpara");
        DocxDoc.Rendered r = DocxDoc.render(dir, "htmlaltchunk",
                altChunkDocx("afchunk.htm", "text/html", xhtml(), body));
        String text = r.text();
        for (String word : new String[] {"beforepara", "ChunkHeading", "boldword", "italicword", "tail.",
                "firstitem", "seconditem", "chunklink", "afterpara"}) {
            assertTrue(text.contains(word), word + " missing from: " + text);
        }
        assertEquals(1, r.pages());
        assertTrue(r.word("beforepara").y() < r.word("ChunkHeading").y(), "heading below the first paragraph");
        assertTrue(r.word("ChunkHeading").y() < r.word("boldword").y(), "chunk body below its heading");
        assertTrue(r.word("boldword").y() < r.word("afterpara").y(), "following paragraph below the chunk");
        assertTrue(r.word("firstitem").y() < r.word("seconditem").y(), "list items in order");
        assertFalse(text.contains("scriptword"), text);
        assertFalse(text.contains("hiddenword"), text);
        assertFalse(r.result().truncated(), "a rendered chunk loses nothing: " + r.result().warnings());
        assertTrue(r.result().warnings().stream().noneMatch(w -> w.contains("altChunk was not shown")),
                r.result().warnings().toString());
    }

    @Test
    void anHtmlTableAltChunkRendersAsATable() throws IOException {
        String html = "<html xmlns=\"http://www.w3.org/1999/xhtml\"><body>"
                + "<table border=\"1\"><thead><tr><th>North</th><th>South</th></tr></thead>"
                + "<tbody><tr><td>cellone</td><td>celltwo</td></tr></tbody></table>"
                + "</body></html>";
        String body = DocxDoc.p("beforepara") + "<w:altChunk r:id=\"rIdChunk\"/>" + DocxDoc.p("afterpara");
        DocxDoc.Rendered r = DocxDoc.render(dir, "tablealtchunk",
                altChunkDocx("afchunk.htm", "text/html", html, body));
        String text = r.text();
        for (String word : new String[] {"North", "South", "cellone", "celltwo", "afterpara"}) {
            assertTrue(text.contains(word), word + " missing from: " + text);
        }
        assertTrue(r.word("North").x() < r.word("South").x(), "second column right of the first");
        assertEquals(r.word("North").y(), r.word("South").y(), 1f, "header cells on one line");
        assertTrue(r.word("cellone").y() > r.word("North").y(), "body row below the header row");
        assertTrue(r.word("afterpara").y() > r.word("cellone").y(), "following paragraph below the table");
    }

    @Test
    void aRelativePictureInAnHtmlAltChunkIsDrawnFromThePackage() throws IOException {
        DocxDoc doc = new DocxDoc();
        doc.relationship("rIdChunk", Fixtures.REL + "aFChunk", "afchunk.htm", false);
        doc.zip().put("word/media/chunk.png", Fixtures.png(8, 8, Color.GREEN));
        doc.zip().defaultType("png", "image/png");
        String html = "<html xmlns=\"http://www.w3.org/1999/xhtml\"><body>"
                + "<p>beforepic</p>"
                + "<p><img src=\"media/chunk.png\" width=\"40\" height=\"30\" alt=\"packagepic\">"
                + "<img src=\"https://example.com/remote.png\" width=\"40\" height=\"30\" alt=\"remotepic\"></p>"
                + "</body></html>";
        doc.zip().put("word/afchunk.htm", html);
        doc.zip().override("/word/afchunk.htm", "text/html");
        String body = DocxDoc.p("beforepara") + "<w:altChunk r:id=\"rIdChunk\"/>" + DocxDoc.p("afterpara");
        DocxDoc.Rendered r = DocxDoc.render(dir, "picturealtchunk", doc.body(body).bytes());
        assertTrue(r.text().contains("beforepic") && r.text().contains("afterpara"), r.text());
        assertTrue(r.text().contains("remotepic"), "an unfetched picture shows its alt text: " + r.text());
        assertFalse(r.text().contains("packagepic"), "a drawn picture does not also show its alt text: " + r.text());
        try (PDDocument pdf = r.open()) {
            PDPage page = pdf.getPage(0);
            PDResources resources = page.getResources();
            assertTrue(resources != null && resources.getXObjectNames() != null
                    && resources.getXObjectNames().iterator().hasNext(), "the package picture is in the PDF");
        }
    }

    @Test
    void theSynthTrioConvertsTheSameWay() throws IOException {
        byte[] input;
        byte[] expected;
        try (InputStream in = DocxAltChunkTest.class.getResourceAsStream("/synth/altchunk/input.docx")) {
            assertTrue(in != null, "synth/altchunk/input.docx is on the test classpath");
            input = in.readAllBytes();
        }
        try (InputStream in = DocxAltChunkTest.class.getResourceAsStream("/synth/altchunk/output.pdf")) {
            assertTrue(in != null, "synth/altchunk/output.pdf is on the test classpath");
            expected = in.readAllBytes();
        }
        DocxDoc.Rendered r = DocxDoc.render(dir, "trio", input);
        assertEquals(1, r.pages());
        assertTrue(r.word("beforepara").y() < r.word("ChunkHeading").y());
        assertTrue(r.word("ChunkHeading").y() < r.word("boldword").y());
        assertTrue(r.word("boldword").y() < r.word("afterpara").y());
        assertTrue(r.word("North").x() < r.word("South").x());
        String expectedText;
        try (PDDocument pdf = Loader.loadPDF(expected)) {
            expectedText = new PDFTextStripper().getText(pdf);
        }
        for (String word : new String[] {"beforepara", "ChunkHeading", "boldword", "cellone", "afterpara"}) {
            assertTrue(expectedText.contains(word), word + " missing from the trio output.pdf: " + expectedText);
            assertTrue(r.text().contains(word), word + " missing from the fresh conversion: " + r.text());
        }
    }

    @Test
    void aMissingAltChunkPartIsWarnedAndLeftOut() throws IOException {
        String body = DocxDoc.p("beforepara") + "<w:altChunk r:id=\"rIdNoSuch\"/>" + DocxDoc.p("afterpara");
        DocxDoc.Rendered r = DocxDoc.render(dir, "missingaltchunk", new DocxDoc().body(body).bytes());
        assertTrue(r.text().contains("beforepara") && r.text().contains("afterpara"), r.text());
        assertTrue(r.result().warnings().stream().anyMatch(w -> w.contains("altChunk")), r.result().warnings().toString());
    }

    @Test
    void aNonHtmlAltChunkIsWarnedAndLeftOut() throws IOException {
        String body = DocxDoc.p("beforepara") + "<w:altChunk r:id=\"rIdChunk\"/>" + DocxDoc.p("afterpara");
        DocxDoc.Rendered r = DocxDoc.render(dir, "rtfaltchunk",
                altChunkDocx("afchunk.rtf", "application/rtf", "{\\rtf1 rtfword}", body));
        assertTrue(r.text().contains("beforepara") && r.text().contains("afterpara"), r.text());
        assertFalse(r.text().contains("rtfword"), r.text());
        assertTrue(r.result().warnings().stream().anyMatch(w -> w.contains("altChunk")), r.result().warnings().toString());
    }
}

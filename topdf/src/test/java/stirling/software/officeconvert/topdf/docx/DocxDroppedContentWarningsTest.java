package stirling.software.officeconvert.topdf.docx;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DocxDroppedContentWarningsTest {

    @TempDir
    Path dir;

    @Test
    void anAltChunkIsWarnedInsteadOfDroppedSilently() throws IOException {
        String body = DocxDoc.p("beforealt") + "<w:altChunk r:id=\"rIdAlt\"/>" + DocxDoc.p("afteralt");
        DocxDoc.Rendered r = DocxDoc.render(dir, "altchunk", new DocxDoc().body(body).bytes());
        assertEquals(1, r.pages());
        assertTrue(r.text().contains("beforealt") && r.text().contains("afteralt"), r.text());
        assertTrue(r.result().warnings().stream().anyMatch(w -> w.contains("altChunk")),
                r.result().warnings().toString());
    }

    @Test
    void aChartWhoseRelationshipIsMissingIsWarned() throws IOException {
        String body = DocxDoc.p("beforechart") + "<w:p>" + DocxDoc.chartRun("rIdMissingChart") + "</w:p>"
                + DocxDoc.p("afterchart");
        DocxDoc.Rendered r = DocxDoc.render(dir, "missingchart", new DocxDoc().body(body).bytes());
        assertTrue(r.text().contains("beforechart") && r.text().contains("afterchart"), r.text());
        assertTrue(r.result().warnings().stream().anyMatch(w -> w.contains("chart could not be read")),
                r.result().warnings().toString());
    }

    @Test
    void aChartWithItsPartPresentIsNotWarnedAbout() throws IOException {
        String chart = DocxDoc.chartXml("Sales", "Revenue", "North", "South");
        String body = DocxDoc.p("beforechart") + "<w:p>" + DocxDoc.chartRun("rIdChart") + "</w:p>";
        DocxDoc.Rendered r = DocxDoc.render(dir, "goodchart",
                new DocxDoc().chart("chart1.xml", "rIdChart", chart).body(body).bytes());
        assertTrue(r.result().warnings().stream().noneMatch(w -> w.contains("chart could not be read")),
                r.result().warnings().toString());
    }
}

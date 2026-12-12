package stirling.software.officeconvert.topdf.html;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.topdf.OfficeToPdf;

class TableCaptionTest {

    @TempDir
    Path dir;

    private String convert(String html) throws IOException {
        Path in = Files.write(dir.resolve("t.html"), html.getBytes(StandardCharsets.UTF_8));
        Path out = dir.resolve("t.pdf");
        OfficeToPdf.convert(in, out, OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            return new PDFTextStripper().getText(doc);
        }
    }

    @Test
    void captionReadsAboveAndBelowItsTable() throws IOException {
        String top = convert("<table><caption>Table 1 - apples</caption>"
                + "<tr><td>cellone</td><td>celltwo</td></tr></table>");
        assertTrue(top.contains("Table 1 - apples"), top);
        assertTrue(top.indexOf("Table 1 - apples") < top.indexOf("cellone"), top);

        String bottom = convert("<table><caption style='caption-side:bottom'>Table 2 - pears</caption>"
                + "<tr><td>cellthree</td></tr></table><p>afterwards</p>");
        assertTrue(bottom.contains("Table 2 - pears"), bottom);
        assertTrue(bottom.indexOf("cellthree") < bottom.indexOf("Table 2 - pears"), bottom);
        assertTrue(bottom.indexOf("Table 2 - pears") < bottom.indexOf("afterwards"), bottom);
    }

    @Test
    void onlyTheFirstCaptionShows() throws IOException {
        String text = convert("<table><caption>firstcap</caption><caption>secondcap</caption>"
                + "<tr><td>xcell</td></tr></table>");
        assertTrue(text.contains("firstcap"), text);
        assertTrue(!text.contains("secondcap"), text);
    }
}

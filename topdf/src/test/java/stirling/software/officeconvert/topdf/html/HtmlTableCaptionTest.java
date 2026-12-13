package stirling.software.officeconvert.topdf.html;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.model.Block;
import stirling.software.officeconvert.model.Inline;
import stirling.software.officeconvert.model.Paragraph;
import stirling.software.officeconvert.model.Table;
import stirling.software.officeconvert.topdf.OfficeToPdf;

/** A table caption is document content: it renders before or after its table by caption-side, never dropped. */
class HtmlTableCaptionTest {

    @TempDir
    Path dir;

    private List<Block> blocks(String html) throws IOException {
        Path in = Files.writeString(dir.resolve("c.html"), html, StandardCharsets.UTF_8);
        HtmlTablesTest.Blocks sink = new HtmlTablesTest.Blocks();
        HtmlDocument.write(in, sink);
        return sink.blocks;
    }

    private static String text(Block block) {
        return switch (block) {
            case Paragraph p -> p.inlines.stream()
                    .filter(i -> i instanceof Inline.Text t)
                    .map(i -> ((Inline.Text) i).text())
                    .reduce("", String::concat);
            case Table t -> t.rows.stream()
                    .flatMap(r -> r.cells.stream())
                    .map(c -> c.blocks().stream().map(HtmlTableCaptionTest::text).reduce("", String::concat))
                    .reduce("", String::concat);
            default -> "";
        };
    }

    private static int blockWith(List<Block> blocks, String marker) {
        for (int i = 0; i < blocks.size(); i++) {
            if (text(blocks.get(i)).contains(marker)) {
                return i;
            }
        }
        return -1;
    }

    private static String allText(List<Block> blocks) {
        return blocks.stream().map(HtmlTableCaptionTest::text).reduce("", String::concat);
    }

    private String pdfText(Path in) throws IOException {
        Path out = dir.resolve("out.pdf");
        OfficeToPdf.convert(in, out, OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            return new PDFTextStripper().getText(doc);
        }
    }

    @Test
    void topCaptionStandsBeforeItsTable() throws IOException {
        List<Block> blocks = blocks("<p>Intro549</p><table><caption>CAPTIONTOP549 Quarterly results</caption>"
                + "<thead><tr><th>HEAD549</th></tr></thead><tbody><tr><td>CELLTOP549</td></tr></tbody></table>"
                + "<p>Outro549</p>");
        int caption = blockWith(blocks, "CAPTIONTOP549");
        int table = blockWith(blocks, "CELLTOP549");
        assertTrue(caption >= 0, allText(blocks));
        assertTrue(table > caption, allText(blocks));
        assertTrue(blockWith(blocks, "HEAD549") == table, allText(blocks));
    }

    @Test
    void bottomCaptionFromTheTableStandsAfterItsTable() throws IOException {
        List<Block> blocks = blocks("<style>.capbot549 { caption-side: bottom; }</style>"
                + "<table class='capbot549'><caption>CAPTIONBOT549 Table foot note</caption>"
                + "<tr><td>CELLBOT549</td></tr></table><p>After549</p>");
        int table = blockWith(blocks, "CELLBOT549");
        int caption = blockWith(blocks, "CAPTIONBOT549");
        assertTrue(table >= 0, allText(blocks));
        assertTrue(caption > table, allText(blocks));
    }

    @Test
    void bottomCaptionFromTheCaptionItselfStandsAfterItsTable() throws IOException {
        List<Block> blocks = blocks("<table><caption style='caption-side:bottom'>CAPTIONOWN549 Own side</caption>"
                + "<tr><td>CELLOWSIDE549</td></tr></table>");
        int table = blockWith(blocks, "CELLOWSIDE549");
        int caption = blockWith(blocks, "CAPTIONOWN549");
        assertTrue(table >= 0 && caption > table, allText(blocks));
    }

    @Test
    void formattedCaptionTextSurvivesOnce() throws IOException {
        List<Block> blocks = blocks("<table><caption>Table <b>CAPTIONFMT549</b> note</caption>"
                + "<tr><td>CELLFMT549</td></tr></table>");
        String all = allText(blocks);
        assertTrue(all.contains("CAPTIONFMT549"), all);
        assertEquals(all.indexOf("CAPTIONFMT549"), all.lastIndexOf("CAPTIONFMT549"), all);
    }

    @Test
    void hiddenCaptionStaysHidden() throws IOException {
        List<Block> blocks = blocks("<table><caption style='display:none'>CAPTIONHIDDEN549</caption>"
                + "<tr><td>CELLHIDDEN549</td></tr></table>");
        String all = allText(blocks);
        assertFalse(all.contains("CAPTIONHIDDEN549"), all);
        assertTrue(all.contains("CELLHIDDEN549"), all);
    }

    @Test
    void captionOfARowlessTableStillSurvives() throws IOException {
        List<Block> blocks = blocks("<table><caption>CAPTIONONLY549 Lone caption</caption></table><p>Next549</p>");
        assertTrue(allText(blocks).contains("CAPTIONONLY549"), allText(blocks));
    }

    @Test
    void captionOfAStackedLayoutTableSurvives() throws IOException {
        List<Block> blocks = blocks("<table><caption>CAPTIONSTACK549 Stack heading</caption>"
                + "<tr><td>STACKEDCELL549</td></tr></table>");
        int caption = blockWith(blocks, "CAPTIONSTACK549");
        int cell = blockWith(blocks, "STACKEDCELL549");
        assertTrue(caption >= 0 && cell > caption, allText(blocks));
    }

    @Test
    void captionOfANestedTableSurvivesInsideItsCell() throws IOException {
        List<Block> blocks = blocks("<table><tr><td>Outer549 <table><caption>CAPTIONNEST549 Inner note</caption>"
                + "<tr><td>INNERCELL549</td></tr></table></td></tr></table>");
        String all = allText(blocks);
        assertTrue(all.contains("CAPTIONNEST549"), all);
        assertTrue(all.contains("INNERCELL549"), all);
        assertTrue(all.indexOf("CAPTIONNEST549") < all.indexOf("INNERCELL549"), all);
    }

    @Test
    void trioInputRendersCaptionsInThePdfAndTheStoredOutputAgrees() throws IOException {
        try (InputStream in = getClass().getResourceAsStream("/synth/table-caption/input.html")) {
            assertTrue(in != null, "trio input.html missing");
            Path html = dir.resolve("trio.html");
            Files.copy(in, html);
            String text = pdfText(html);
            assertTrue(text.contains("CAPTIONTOP549"), text);
            assertTrue(text.contains("CAPTIONBOT549"), text);
            assertTrue(text.contains("CELLTOP549"), text);
            assertTrue(text.indexOf("CAPTIONTOP549") < text.indexOf("CELLTOP549"), text);
            assertTrue(text.indexOf("CELLBOT549") < text.indexOf("CAPTIONBOT549"), text);
        }
        try (InputStream in = getClass().getResourceAsStream("/synth/table-caption/output.pdf")) {
            assertTrue(in != null, "trio output.pdf missing");
            Path pdf = dir.resolve("trio-output.pdf");
            Files.copy(in, pdf);
            try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
                String text = new PDFTextStripper().getText(doc);
                assertTrue(text.contains("CAPTIONTOP549"), text);
                assertTrue(text.contains("CAPTIONBOT549"), text);
                assertTrue(text.contains("CELLTOP549"), text);
            }
        }
    }
}

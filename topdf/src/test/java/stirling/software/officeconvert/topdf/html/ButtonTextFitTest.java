package stirling.software.officeconvert.topdf.html;

import static org.junit.jupiter.api.Assertions.assertEquals;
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

class ButtonTextFitTest {

    @TempDir
    Path dir;

    private String convert(String html) throws IOException {
        Path in = Files.write(dir.resolve("b.html"), html.getBytes(StandardCharsets.UTF_8));
        Path out = dir.resolve("b.pdf");
        OfficeToPdf.convert(in, out, OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            return new PDFTextStripper().getText(doc);
        }
    }

    @Test
    void nestedTableButtonKeepsItsWholeLabel() throws IOException {
        String text = convert("<style>body{margin:0;font:16px Helvetica,Arial,sans-serif}"
                + ".btn{width:100%}.btn a{display:inline-block;background-color:#0867ec;"
                + "border:solid 2px #0867ec;color:#ffffff;font-size:16px;font-weight:bold;"
                + "padding:12px 24px;text-transform:capitalize}"
                + ".inner td{background-color:#0867ec}</style>"
                + "<table class=btn><tr><td><table class=inner><tr><td>"
                + "<a href='http://example.com'>call to action</a>"
                + "</td></tr></table></td></tr></table>");
        // the width cap keeps the button inside the room it is given, so in the nested
        // table the label wraps onto a second line instead of overflowing: every word shows
        assertTrue(text.contains("Call To") && text.contains("Action"), text);
    }

    @Test
    void aButtonIsCappedAtTheRoomItIsGiven() {
        var look = new Look();
        look.size = 20;
        var e = org.jsoup.Jsoup.parseBodyFragment("<span>ALongButtonLabelHere</span>").body().child(0);
        var roomy = Controls.button(e, java.util.Map.of(), look, 10_000, "ALongButtonLabelHere", null);
        assertTrue(roomy.width() > 100, "the label needs more than the small room: " + roomy.width());
        var capped = Controls.button(e, java.util.Map.of(), look, 60, "ALongButtonLabelHere", null);
        assertEquals(60, capped.width(), 0.01f);
    }

    @Test
    void inlineBlockButtonAppliesTextTransform() throws IOException {
        String text = convert("<span style='display:inline-block;padding:6px 11px;"
                + "border:1px solid #333333;text-transform:uppercase'>Pack gear</span>");
        assertTrue(text.contains("PACK GEAR"), text);
    }
}

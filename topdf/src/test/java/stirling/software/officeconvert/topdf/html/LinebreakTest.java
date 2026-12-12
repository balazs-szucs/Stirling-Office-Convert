package stirling.software.officeconvert.topdf.html;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.topdf.OfficeToPdf;

class LinebreakTest {

    @TempDir
    Path dir;

    // normal keeps the word whole; break-word/anywhere split it.
    @Test
    void overflowWrapNormalOverflowsInsteadOfSplitting() throws IOException {
        String token = "abcdefghijklmnopqrstuvwxyzabcdef";
        Path in = dir.resolve("overflow-wrap.html");
        try (InputStream src = getClass().getResourceAsStream("/synth/linebreak/overflow-wrap.html")) {
            Files.copy(src, in);
        }
        Path out = dir.resolve("overflow-wrap.pdf");
        OfficeToPdf.convert(in, out, OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        List<String> lines;
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            lines = new PDFTextStripper().getText(doc).lines().map(String::trim).filter(l -> !l.isEmpty()).toList();
        }
        assertEquals(2, lines.stream().filter(token::equals).count(), lines.toString());
        assertEquals(3, lines.stream().filter("abcdefghijklmnopqrstu"::equals).count(), lines.toString());
        assertEquals(3, lines.stream().filter("vwxyzabcdef"::equals).count(), lines.toString());
        assertTrue(lines.contains("short") && lines.contains("tail"), lines.toString());
    }

    // With no overflow-wrap declared anywhere the value stays unset (inherit), so a
    // long URL-like token splits across lines exactly as it did before this carried
    // overflow-wrap through paragraphs at all
    @Test
    void unsetOverflowWrapSplitsLongTokensAsBefore() throws IOException {
        String token = "abcdefghijklmnopqrstuvwxyzabcdef";
        Path in = dir.resolve("overflow-unset.html");
        Files.writeString(in, "<!doctype html><html lang=\"en\"><head><meta charset=\"utf-8\"><style>"
                + "body { font-size:16px; }"
                + ".box { width:200px; border:1px solid #999; padding:4px; font-family:monospace; }"
                + "</style></head><body><div class=\"box\">" + token + "</div></body></html>");
        Path out = dir.resolve("overflow-unset.pdf");
        OfficeToPdf.convert(in, out, OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        List<String> lines;
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            lines = new PDFTextStripper().getText(doc).lines().map(String::trim).filter(l -> !l.isEmpty()).toList();
        }
        assertEquals(0, lines.stream().filter(token::equals).count(), lines.toString());
        assertEquals(1, lines.stream().filter("abcdefghijklmnopqrstu"::equals).count(), lines.toString());
        assertEquals(1, lines.stream().filter("vwxyzabcdef"::equals).count(), lines.toString());
    }
}

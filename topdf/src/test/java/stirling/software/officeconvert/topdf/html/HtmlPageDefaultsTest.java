package stirling.software.officeconvert.topdf.html;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.model.Section;
import stirling.software.officeconvert.topdf.OfficeToPdf;

class HtmlPageDefaultsTest {

    @TempDir
    Path dir;

    @Test
    void percentPageMarginsResolveAgainstThePageBox() {
        Section a4 = HtmlDocument.page(Map.of("size", "A4", "margin-top", "10%", "margin-right", "10%",
                "margin-bottom", "10%", "margin-left", "10%"));
        assertEquals(59.53f, a4.marginLeft, 0.5f);
        assertEquals(59.53f, a4.marginRight, 0.5f);
        assertEquals(84.19f, a4.marginTop, 0.5f);
        assertEquals(84.19f, a4.marginBottom, 0.5f);
    }

    @Test
    void percentPageMarginsFollowLandscapeOrientation() {
        Section letter = HtmlDocument.page(Map.of("size", "letter landscape", "margin-top", "10%",
                "margin-left", "10%"));
        assertEquals(792f, letter.pageWidth, 0.5f);
        assertEquals(612f, letter.pageHeight, 0.5f);
        assertEquals(79.2f, letter.marginLeft, 0.5f);
        assertEquals(61.2f, letter.marginTop, 0.5f);
    }

    @Test
    void percentPageMarginsPlaceTheText() throws Exception {
        String html = "<html><head><style>@page{size:A4;margin:10%}body{margin:0}p{margin:0}</style></head>"
                + "<body><p>PercentMarginProbe</p></body></html>";
        Path in = Files.writeString(dir.resolve("pct.html"), html, StandardCharsets.UTF_8);
        Path out = dir.resolve("pct.pdf");
        OfficeToPdf.convert(in, out, OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        List<TextPosition> glyphs = new ArrayList<>();
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            new PDFTextStripper() {
                @Override
                protected void writeString(String text, List<TextPosition> positions) {
                    glyphs.addAll(positions);
                }
            }.getText(doc);
        }
        TextPosition first = glyphs.stream().filter(g -> "P".equals(g.getUnicode())).findFirst().orElse(null);
        assertNotNull(first, "probe text missing");
        assertEquals(59.5f, first.getXDirAdj(), 3f);
        assertEquals(95f, first.getYDirAdj(), 6f);
    }
}

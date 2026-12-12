package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;

import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSInteger;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.font.PDTrueTypeFont;
import org.apache.pdfbox.pdmodel.font.encoding.WinAnsiEncoding;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// A simple font whose /Widths array was zeroed carries a usable embedded program.
class ZeroWidthsSimpleFontTest {

    @Test
    void zeroWidthsFallBackToProgramAdvances(@TempDir Path dir) throws IOException {
        try (PDDocument document = new PDDocument()) {
            PDPage page = new PDPage();
            PDResources resources = new PDResources();
            resources.put(COSName.getPDFName("F1"), zeroWidthsFont(document));
            page.setResources(resources);
            document.addPage(page);
            PDStream stream = new PDStream(document);
            String content = "BT /F1 12 Tf 1 0 0 1 70 700 Tm (Zero Widths) Tj ET\n";
            try (OutputStream out = stream.createOutputStream()) {
                out.write(content.getBytes(StandardCharsets.US_ASCII));
            }
            page.setContents(stream);
            List<PageData> pages = new ArrayList<>();
            new PageReader(document).read(0, 0, false, pages::add);
            List<Glyph> glyphs = pages.getFirst().glyphs();
            String byX = glyphs.stream()
                    .sorted(Comparator.comparingDouble(g -> g.x))
                    .map(g -> g.text)
                    .collect(Collectors.joining());
            assertEquals("Zero Widths", byX, glyphs.toString());
            assertTrue(glyphs.stream().allMatch(g -> g.width > 0), glyphs.toString());
            Path pdf = dir.resolve("zero-widths.pdf");
            document.save(pdf.toFile());
            assertTrue(stirling.software.officeconvert.OfficeConvert.text(pdf).contains("Zero Widths"),
                    stirling.software.officeconvert.OfficeConvert.text(pdf));
        }
    }

    @Test
    void zeroWidthsFixtureExtractsWithSpace(@TempDir Path dir) throws IOException {
        Path pdf = dir.resolve("fixture.pdf");
        try (InputStream in = getClass().getResourceAsStream("/synth/zero-widths-simple/input.pdf")) {
            if (in == null) {
                return;
            }
            Files.copy(in, pdf);
        }
        String text = stirling.software.officeconvert.OfficeConvert.text(pdf);
        assertTrue(text.contains("Zero Widths"), text);
    }

    private static PDTrueTypeFont zeroWidthsFont(PDDocument document) throws IOException {
        PDTrueTypeFont font;
        try (InputStream in = PDTrueTypeFont.class
                .getResourceAsStream("/org/apache/pdfbox/resources/ttf/LiberationSans-Regular.ttf")) {
            font = PDTrueTypeFont.load(document, in, WinAnsiEncoding.INSTANCE);
        }
        COSArray widths = new COSArray();
        for (int i = 0; i < 256; i++) {
            widths.add(COSInteger.get(0));
        }
        font.getCOSObject().setItem(COSName.WIDTHS, widths);
        font.getCOSObject().setInt(COSName.FIRST_CHAR, 0);
        font.getCOSObject().setInt(COSName.LAST_CHAR, 255);
        return font;
    }
}

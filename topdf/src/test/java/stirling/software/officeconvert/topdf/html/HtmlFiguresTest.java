package stirling.software.officeconvert.topdf.html;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.topdf.OfficeToPdf;
import stirling.software.officeconvert.topdf.font.FontFace;
import stirling.software.officeconvert.topdf.font.FontLibrary;
import stirling.software.officeconvert.topdf.testing.TestFonts;

/** HTML digits under their figure variants: the glyphs and widths change, the extracted text never does. */
class HtmlFiguresTest {

    @TempDir
    Path dir;

    private Path fontDir() throws Exception {
        Path fonts = Files.createDirectories(dir.resolve("fonts"));
        Files.write(fonts.resolve("FigureFont.ttf"), TestFonts.withFigures("Figure Font"));
        return fonts;
    }

    private record Digits(String text, List<Float> widths, List<String> glyphs) {}

    private Digits convert(String name, String html, Path fonts) throws Exception {
        Path in = Files.writeString(dir.resolve(name + ".html"), html, StandardCharsets.UTF_8);
        Path out = dir.resolve(name + ".pdf");
        OfficeToPdf.Options options = OfficeToPdf.Options.defaults().fontDirs(List.of(fonts))
                .timeout(Duration.ofMinutes(2));
        OfficeToPdf.convert(in, out, options);
        List<TextPosition> positions = new ArrayList<>();
        String text;
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            text = new PDFTextStripper().getText(doc);
            new PDFTextStripper() {
                @Override
                protected void processTextPosition(TextPosition p) {
                    positions.add(p);
                }
            }.getText(doc);
        }
        List<Float> widths = new ArrayList<>();
        List<String> glyphs = new ArrayList<>();
        for (TextPosition p : positions) {
            if (p.getUnicode().isBlank()) {
                continue;
            }
            widths.add(p.getWidthDirAdj());
            glyphs.add(p.getUnicode());
        }
        return new Digits(text.strip(), widths, glyphs);
    }

    private String page(String style) {
        return "<p style='font-family:\"Figure Font\";font-size:20px;" + style + "'>0123456789</p>";
    }

    @Test
    void tabularAndOldStyleFiguresChangeWidthsButNotTheText() throws Exception {
        Path fonts = fontDir();
        FontFace face = FontLibrary.of(List.of(fonts)).find("Figure Font", false, false);
        float size = 15f;
        float plain = face.advance('1') * size / face.unitsPerEm();
        float tabular = face.advance('m') * size / face.unitsPerEm();

        Digits own = convert("default", page(""), fonts);
        Digits tabs = convert("tnum", page("font-variant-numeric:tabular-nums;"), fonts);
        Digits olds = convert("onum", page("font-variant-numeric:oldstyle-nums;"), fonts);
        Digits feat = convert("feat", page("font-feature-settings:\"tnum\" 1;"), fonts);

        for (Digits digits : List.of(own, tabs, olds, feat)) {
            assertEquals("0123456789", digits.text(), "extraction is the same under every figure variant");
            assertEquals(List.of("0", "1", "2", "3", "4", "5", "6", "7", "8", "9"), digits.glyphs());
            assertEquals(10, digits.widths().size());
        }
        for (float width : own.widths()) {
            assertEquals(plain, width, 0.05f, "the font's own figures at 15pt");
        }
        for (float width : tabs.widths()) {
            assertEquals(tabular, width, 0.05f, "tabular figures are all one width, the m width here");
        }
        assertEquals(tabs.widths(), feat.widths(), "font-feature-settings tnum asks for the same figures");
        assertEquals(face.advance('b') * size / face.unitsPerEm(), olds.widths().get(1), 0.05f,
                "old style ones are drawn as the b glyph here");
        assertTrue(Math.abs(olds.widths().get(1) - tabs.widths().get(1)) > 0.1f,
                "old style and tabular ones differ in width");
    }

    @Test
    void theHtmlLayoutWritesTheFiguresIntoItsWordPackage() throws Exception {
        Path fonts = fontDir();
        Path in = Files.writeString(dir.resolve("tnum.html"), page("font-variant-numeric:tabular-nums;"),
                StandardCharsets.UTF_8);
        ByteArrayOutputStream docx = new ByteArrayOutputStream();
        HtmlDocument.write(in, docx, FontLibrary.of(List.of(fonts)));
        String document = "";
        try (ZipInputStream zip = new ZipInputStream(new java.io.ByteArrayInputStream(docx.toByteArray()))) {
            for (ZipEntry entry; (entry = zip.getNextEntry()) != null; ) {
                if (entry.getName().equals("word/document.xml")) {
                    document = new String(zip.readAllBytes(), StandardCharsets.UTF_8);
                }
            }
        }
        assertTrue(document.contains("<so:figures so:val=\"tnum\"/>"),
                "the figures survive the HTML layout's own Word package: " + document);
    }
}

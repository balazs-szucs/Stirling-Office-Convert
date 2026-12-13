package stirling.software.officeconvert.topdf.html;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipInputStream;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.topdf.OfficeToPdf;
import stirling.software.officeconvert.topdf.font.FontLibrary;

class HtmlFontStretchTest {

    @TempDir
    Path dir;

    private Path html(String name, String style) throws IOException {
        return Files.writeString(dir.resolve(name + ".html"),
                "<p style=\"font-family:Arial,Liberation Sans,sans-serif;font-size:28px" + style
                        + "\">MMMM office</p>",
                StandardCharsets.UTF_8);
    }

    private float mmmmWidth(String name, String style) throws IOException {
        Path out = dir.resolve(name + ".pdf");
        OfficeToPdf.convert(html(name, style), out, OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        List<Float> widths = new ArrayList<>();
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            PDFTextStripper stripper = new PDFTextStripper() {
                @Override
                protected void writeString(String text, List<TextPosition> positions) {
                    for (TextPosition p : positions) {
                        if ("M".equals(p.getUnicode())) {
                            widths.add(p.getWidth());
                        }
                    }
                }
            };
            stripper.setSortByPosition(true);
            stripper.getText(doc);
        }
        assertEquals(4, widths.size(), widths.toString());
        float total = 0;
        for (float w : widths) {
            total += w;
        }
        return total;
    }

    @Test
    void fontStretchScalesTheTextITIsDrawnWith() throws IOException {
        float normal = mmmmWidth("normal", "");
        assertTrue(normal > 0);
        assertEquals(0.5f, mmmmWidth("half", ";font-stretch:50%") / normal, 0.04);
        assertEquals(0.75f, mmmmWidth("condensed", ";font-stretch:condensed") / normal, 0.04);
        assertEquals(1.5f, mmmmWidth("wide", ";font-stretch:150%") / normal, 0.04);
        assertEquals(2f, mmmmWidth("ultra", ";font-stretch:ultra-expanded") / normal, 0.06);
    }

    @Test
    void aStretchedRunIsWrittenToWordAtThatScaleAndNormalRunsAreNot() throws IOException {
        assertTrue(wordXml("stretched", ";font-stretch:50%").contains("<w:w w:val=\"50\"/>"));
        assertTrue(wordXml("expanded", ";font-stretch:expanded").contains("<w:w w:val=\"125\"/>"));
        assertFalse(wordXml("plain", "").contains("<w:w w:val=\"50\"/>"));
    }

    @Test
    void svgTextPicksTheCondensedFaceItsFamilyCarries() throws IOException {
        assumeTrue(FontLibrary.system().exact("Arial Narrow", false, false) != null
                && FontLibrary.system().exact("Arial", false, false) != null,
                "this machine has no Arial Narrow to pick");
        String normal = svgText("svgnormal", "");
        String condensed = svgText("svgcondensed", "font-stretch:75%;");
        assertTrue(normal.contains("Arial"), normal);
        assertTrue(condensed.toLowerCase().contains("narrow"), condensed);
    }

    @Test
    void inlineSvgLabelsCarryTheirStretch() throws IOException {
        float normal = inlineSvgWidth("inlinenormal", "");
        assertTrue(normal > 0);
        assertEquals(0.5f, inlineSvgWidth("inlinehalf", "font-stretch:50%;") / normal, 0.08);
    }

    private float inlineSvgWidth(String name, String style) throws IOException {
        String html = "<svg width=\"300\" height=\"60\" viewBox=\"0 0 300 60\">"
                + "<text x=\"10\" y=\"40\" font-size=\"28\" font-family=\"Arial\" style=\"" + style
                + "\">MMMM</text></svg>";
        Path in = Files.writeString(dir.resolve(name + ".html"), html, StandardCharsets.UTF_8);
        Path out = dir.resolve(name + ".pdf");
        OfficeToPdf.convert(in, out, OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        List<Float> widths = new ArrayList<>();
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            PDFTextStripper stripper = new PDFTextStripper() {
                @Override
                protected void writeString(String text, List<TextPosition> positions) {
                    for (TextPosition p : positions) {
                        if ("M".equals(p.getUnicode())) {
                            widths.add(p.getWidth());
                        }
                    }
                }
            };
            stripper.setSortByPosition(true);
            stripper.getText(doc);
        }
        assertEquals(4, widths.size(), widths.toString());
        float total = 0;
        for (float w : widths) {
            total += w;
        }
        return total;
    }

    private String svgText(String name, String style) throws IOException {
        String html = "<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"300\" height=\"60\" viewBox=\"0 0 300 60\">"
                + "<text x=\"10\" y=\"40\" font-size=\"28\" font-family=\"Arial\" style=\"" + style
                + "\">MMMM</text></svg>";
        Path in = Files.writeString(dir.resolve(name + ".svg"), html, StandardCharsets.UTF_8);
        Path out = dir.resolve(name + ".pdf");
        OfficeToPdf.convert(in, out, OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        StringBuilder seen = new StringBuilder();
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            PDFTextStripper stripper = new PDFTextStripper() {
                @Override
                protected void writeString(String text, List<TextPosition> positions) {
                    for (TextPosition p : positions) {
                        seen.append(p.getUnicode()).append('@').append(p.getFont().getName())
                                .append('=').append(p.getWidth()).append(' ');
                    }
                }
            };
            stripper.setSortByPosition(true);
            stripper.getText(doc);
        }
        return seen.toString();
    }

    private String wordXml(String name, String style) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        HtmlDocument.write(html(name, style), out);
        try (ZipInputStream zip = new ZipInputStream(new java.io.ByteArrayInputStream(out.toByteArray()))) {
            for (var e = zip.getNextEntry(); e != null; e = zip.getNextEntry()) {
                if (e.getName().endsWith("document.xml")) {
                    return new String(zip.readAllBytes(), StandardCharsets.UTF_8);
                }
            }
        }
        return "";
    }
}

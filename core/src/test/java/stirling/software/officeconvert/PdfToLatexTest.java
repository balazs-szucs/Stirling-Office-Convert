package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.apache.pdfbox.pdmodel.interactive.action.PDActionURI;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.latex.LatexWriter;

class PdfToLatexTest {

    private static final PDType1Font REGULAR = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
    private static final PDType1Font BOLD = new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD);

    @TempDir static Path dir;
    static Path pdf;
    static String latex;

    @BeforeAll
    static void makePdf() throws IOException {
        pdf = dir.resolve("report.pdf");
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.LETTER);
            doc.addPage(page);
            BufferedImage img = new BufferedImage(90, 60, BufferedImage.TYPE_INT_RGB);
            Graphics2D g = img.createGraphics();
            g.setColor(Color.GREEN);
            g.fillRect(0, 0, 90, 60);
            g.dispose();
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                text(cs, BOLD, 22, 72, 700, "Quarterly Report");
                text(cs, REGULAR, 11, 72, 664, "Costs rose 50% & $7 rose_wide #tag {x} ~ok ^up.");
                text(cs, REGULAR, 11, 72, 640, "See the dashboard for details.");
                text(cs, BOLD, 13, 72, 616, "Methods");
                text(cs, REGULAR, 11, 72, 592, "The method holds for every region in the sample.");
                text(cs, REGULAR, 11, 72, 566, "x");
                text(cs, REGULAR, 7.5f, 79, 571, "2");
                text(cs, REGULAR, 11, 88, 566, " plus y in the model.");
                String[][] cells = {{"Region", "Sales"}, {"North", "1,200"}, {"South|East", "950"}};
                float[] cols = {72, 222, 372};
                float top = 520;
                for (int r = 0; r < cells.length; r++) {
                    for (int c = 0; c < 2; c++) {
                        text(cs, r == 0 ? BOLD : REGULAR, 11, cols[c] + 5, top - 20 * r - 14, cells[r][c]);
                    }
                }
                cs.setLineWidth(0.75f);
                for (int r = 0; r <= cells.length; r++) {
                    cs.moveTo(cols[0], top - 20 * r);
                    cs.lineTo(cols[2], top - 20 * r);
                }
                for (float x : cols) {
                    cs.moveTo(x, top);
                    cs.lineTo(x, top - 20 * cells.length);
                }
                cs.stroke();
                cs.drawImage(LosslessFactory.createFromImage(doc, img), 72, 340, 135, 90);
            }
            PDAnnotationLink link = new PDAnnotationLink();
            link.setRectangle(new PDRectangle(72, 636, 160, 14));
            PDActionURI uri = new PDActionURI();
            uri.setURI("https://example.com/dash");
            link.setAction(uri);
            page.getAnnotations().add(link);
            doc.save(Files.newOutputStream(pdf));
        }
        Path tex = dir.resolve("report.tex");
        OfficeConvert.convert(pdf, tex);
        latex = Files.readString(tex, StandardCharsets.UTF_8);
    }

    private static void text(PDPageContentStream cs, PDType1Font font, float size, float x, float y, String s)
            throws IOException {
        cs.beginText();
        cs.setFont(font, size);
        cs.newLineAtOffset(x, y);
        cs.showText(s);
        cs.endText();
    }

    @Test
    void documentHasPreambleTitleAndClosing() {
        assertTrue(latex.startsWith("\\documentclass{article}"), latex);
        assertTrue(latex.contains("\\usepackage{hyperref}"), latex);
        assertTrue(latex.contains("\\title{Quarterly Report}"), latex);
        assertTrue(latex.contains("\\maketitle"), latex);
        assertTrue(latex.stripTrailing().endsWith("\\end{document}"), latex);
    }

    @Test
    void texSpecialsAreEscaped() {
        assertTrue(latex.contains("Costs rose 50\\% \\& \\$7 rose\\_wide \\#tag \\{x\\} "
                + "\\textasciitilde{}ok \\textasciicircum{}up."), latex);
    }

    @Test
    void inferredHeadingBecomesSection() {
        // 13pt bold sits one tier below the 22pt title tier, so it lands at Heading1, not a plain line
        assertTrue(latex.contains("\\section{Methods}"), latex);
    }

    @Test
    void superscriptRunBecomesTextSuperscript() {
        assertTrue(latex.contains("\\textsuperscript{2}"), latex);
        assertTrue(latex.contains("x \\textsuperscript{2} plus"), latex);
    }

    @Test
    void linksKeepTheirTarget() {
        assertTrue(latex.contains("\\href{https://example.com/dash}"), latex);
    }

    @Test
    void ruledTableBecomesTabular() {
        assertTrue(latex.contains("\\begin{tabular}{|l|l|}"), latex);
        assertTrue(latex.contains("North & 1,200"), latex);
        assertTrue(latex.contains("South\\textbar{}East & 950"), latex);
    }

    @Test
    void singleFileReferencesPictureWithoutEmbedding() {
        assertTrue(latex.contains("\\includegraphics[width=\\linewidth]{images/picture1.png}"), latex);
        assertFalse(latex.contains("data:image"), latex);
    }

    @Test
    void packageKeepsPicturesAsFiles() throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            PdfToLatex.convertPackage(doc, out, PdfToDocx.Options.defaults());
        }
        Map<String, byte[]> parts = new LinkedHashMap<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(out.toByteArray()))) {
            for (ZipEntry e; (e = zip.getNextEntry()) != null;) {
                parts.put(e.getName(), zip.readAllBytes());
            }
        }
        String tex = new String(parts.get(LatexWriter.PACKAGE_DOCUMENT), StandardCharsets.UTF_8);
        assertTrue(tex.contains("\\includegraphics[width=\\linewidth]{images/picture1.png}"), tex);
        assertFalse(tex.contains("data:image"), tex);
        assertFalse(tex.contains("figure file is not embedded"), tex);
        assertEquals(2, parts.size(), parts.keySet().toString());
        assertTrue(tex.contains("\\end{document}"), tex);
    }
}

package stirling.software.officeconvert.pdfa;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Path;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDFontDescriptor;
import org.apache.pdfbox.pdmodel.font.PDTrueTypeFont;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.apache.pdfbox.pdmodel.font.encoding.WinAnsiEncoding;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class FontCompactionTest {

    private static final String FONT = "/org/apache/pdfbox/resources/ttf/LiberationSans-Regular.ttf";

    private static final String TEXT = "Compact fonts keep every glyph a page shows";

    @TempDir
    Path dir;

    private Path sample() throws Exception {
        Path in = dir.resolve("full-fonts.pdf");
        try (PDDocument d = new PDDocument()) {
            PDFont simple;
            PDFont cid;
            try (InputStream a = PDDocument.class.getResourceAsStream(FONT);
                    InputStream b = PDDocument.class.getResourceAsStream(FONT)) {
                simple = PDTrueTypeFont.load(d, a, WinAnsiEncoding.INSTANCE);
                cid = PDType0Font.load(d, b, false);
            }
            PDPage p = Samples.page(d);
            try (PDPageContentStream cs = new PDPageContentStream(d, p)) {
                Samples.text(cs, simple, 14, 72, 700, TEXT);
                Samples.text(cs, cid, 14, 72, 650, TEXT + " \u00e9\u00df");
            }
            d.save(in.toFile());
        }
        return in;
    }

    @ParameterizedTest
    @EnumSource(value = PdfALevel.class, names = {"A1B", "A2B", "A2U"})
    void fullyEmbeddedTrueTypeFontsShrinkToTheGlyphsInUse(PdfALevel level) throws Exception {
        Path in = sample();
        Path out = dir.resolve("out-" + level + ".pdf");
        PdfToPdfA.convert(in, out, PdfToPdfA.Options.defaults().level(level));
        try (PDDocument before = Loader.loadPDF(in.toFile()); PDDocument after = Loader.loadPDF(out.toFile())) {
            for (COSName name : after.getPage(0).getResources().getFontNames()) {
                PDFont f = after.getPage(0).getResources().getFont(name);
                PDFontDescriptor fd = f instanceof PDType0Font t0 ? t0.getDescendantFont().getFontDescriptor()
                        : f.getFontDescriptor();
                assertTrue(fd.getFontFile2().getCOSObject().getLength() < 40_000, f.getName());
                assertTrue(fd.getFontName().matches("[A-Z]{6}\\+.*"), fd.getFontName());
            }
            BufferedImage a = new PDFRenderer(before).renderImage(0, 1.5f);
            BufferedImage b = new PDFRenderer(after).renderImage(0, 1.5f);
            int differ = 0;
            for (int y = 0; y < a.getHeight(); y++) {
                for (int x = 0; x < a.getWidth(); x++) {
                    if (a.getRGB(x, y) != b.getRGB(x, y)) {
                        differ++;
                    }
                }
            }
            assertEquals(0, differ);
        }
        assertEquals(Converted.text(in), Converted.text(out));
        VeraPdf.assertCompliant(out, level);
    }

    // A subset program that dropped the glyph for 'A' (and whose .notdef is
    // empty, as fontTools subsets leave it): rebuilding from its own outlines
    // renumbers 'A' onto the blank .notdef and extraction loses the character.
    // The verdict must be substitution, which supplies a real 'A' outline.
    @Test
    void aFontMissingAGlyphForUsedTextSubstitutesInsteadOfBlanking() throws Exception {
        Path in = dir.resolve("missing-glyph.pdf");
        try (PDDocument d = new PDDocument()) {
            PDFont simple;
            try (InputStream a = new java.io.ByteArrayInputStream(subsetWithoutA())) {
                simple = PDTrueTypeFont.load(d, a, WinAnsiEncoding.INSTANCE);
            }
            PDPage p = Samples.page(d);
            // Raw content: PDFBox refuses to encode a character the subset lacks,
            // but a producer that dropped the glyph still emitted its code.
            org.apache.pdfbox.pdmodel.PDResources resources = new org.apache.pdfbox.pdmodel.PDResources();
            resources.put(COSName.getPDFName("F1"), simple);
            p.setResources(resources);
            org.apache.pdfbox.pdmodel.common.PDStream stream = new org.apache.pdfbox.pdmodel.common.PDStream(d);
            try (OutputStream out = stream.createOutputStream()) {
                out.write("BT /F1 14 Tf 72 700 Td (Missing A glyph) Tj ET"
                        .getBytes(java.nio.charset.StandardCharsets.US_ASCII));
            }
            p.setContents(stream);
            d.save(in.toFile());
        }
        Path out = dir.resolve("missing-glyph-out.pdf");
        PdfToPdfA.convert(in, out, PdfToPdfA.Options.defaults().level(PdfALevel.A2B));
        assertTrue(stirling.software.officeconvert.OfficeConvert.text(out).contains("Missing A glyph"),
                stirling.software.officeconvert.OfficeConvert.text(out));
        try (PDDocument after = Loader.loadPDF(out.toFile())) {
            for (COSName name : after.getPage(0).getResources().getFontNames()) {
                PDFont f = after.getPage(0).getResources().getFont(name);
                PDFontDescriptor fd = f.getFontDescriptor();
                byte[] program;
                try (InputStream s = fd.getFontFile2().getCOSObject().createInputStream()) {
                    program = s.readAllBytes();
                }
                try (org.apache.fontbox.ttf.TrueTypeFont ttf = new org.apache.fontbox.ttf.TTFParser(true)
                        .parse(new org.apache.pdfbox.io.RandomAccessReadBuffer(program))) {
                    int gid = -1;
                    org.apache.fontbox.ttf.CmapTable cmap = ttf.getCmap();
                    if (cmap != null) {
                        for (org.apache.fontbox.ttf.CmapSubtable sub : cmap.getCmaps()) {
                            int g = sub.getGlyphId(0xF000 + 'A');
                            if (g <= 0) {
                                g = sub.getGlyphId('A');
                            }
                            gid = Math.max(gid, g);
                        }
                    }
                    assertTrue(gid > 0 && ttf.getGlyph() != null
                            && ttf.getGlyph().getGlyph(gid).getNumberOfContours() > 0,
                            "glyph for A is blank in rebuilt font");
                }
            }
        }
    }

    private static byte[] subsetWithoutA() throws Exception {
        byte[] full;
        try (InputStream in = PDDocument.class.getResourceAsStream(FONT)) {
            full = in.readAllBytes();
        }
        try (org.apache.fontbox.ttf.TrueTypeFont ttf = new org.apache.fontbox.ttf.TTFParser(true)
                .parse(new org.apache.pdfbox.io.RandomAccessReadBuffer(full))) {
            TrueTypeWriter w = new TrueTypeWriter(ttf);
            w.replaceNotdef(new java.awt.geom.GeneralPath(), 500);
            java.util.TreeMap<Integer, Integer> cmap = new java.util.TreeMap<>();
            java.util.Set<Integer> done = new java.util.HashSet<>();
            for (char c : "Missing glyph ".toCharArray()) {
                if (!done.add((int) c)) {
                    continue;
                }
                int gid = ttf.getCmap().getSubtable(3, 1).getGlyphId(c);
                int slot = w.addCopy(gid, ttf.getHorizontalMetrics().getAdvanceWidth(gid));
                cmap.put((int) c, slot);
            }
            return w.build("LiberationSans", cmap, 1);
        }
    }
}

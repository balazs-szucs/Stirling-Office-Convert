package stirling.software.officeconvert.optimize;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;

import org.apache.fontbox.ttf.GlyphData;
import org.apache.fontbox.ttf.TTFParser;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSObjectKey;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.io.RandomAccessReadBuffer;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDFontDescriptor;
import org.apache.pdfbox.pdmodel.font.PDTrueTypeFont;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.apache.pdfbox.pdmodel.font.encoding.WinAnsiEncoding;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class FontDedupTest {

    @TempDir
    Path dir;

    private static byte[] liberation() throws Exception {
        try (InputStream in = PDTrueTypeFont.class.getResourceAsStream(
                "/org/apache/pdfbox/resources/ttf/LiberationSans-Regular.ttf")) {
            return in.readAllBytes();
        }
    }

    private static PDPage page(PDDocument d) {
        PDPage page = new PDPage(PDRectangle.A6);
        d.addPage(page);
        return page;
    }

    private static void show(PDDocument d, PDPage page, PDFont font, String text) throws Exception {
        try (PDPageContentStream cs = new PDPageContentStream(d, page)) {
            cs.beginText();
            cs.setFont(font, 12);
            cs.newLineAtOffset(20, 200);
            cs.showText(text);
            cs.endText();
        }
    }

    private Path optimized(Path in, String name) throws Exception {
        Path out = dir.resolve(name);
        PdfOptimizer.optimize(in, out, PdfOptimizer.Options.defaults().alwaysRewrite(true));
        return out;
    }

    private static PDFont onlyFont(PDDocument d, int page) throws Exception {
        PDResources res = d.getPage(page).getResources();
        return res.getFont(res.getFontNames().iterator().next());
    }

    private static Set<COSObjectKey> fontFileKeys(Path pdf) throws Exception {
        Set<COSObjectKey> keys = new HashSet<>();
        try (PDDocument d = Loader.loadPDF(pdf.toFile())) {
            for (int p = 0; p < d.getNumberOfPages(); p++) {
                PDResources res = d.getPage(p).getResources();
                for (COSName name : res.getFontNames()) {
                    PDFontDescriptor fd = res.getFont(name).getFontDescriptor();
                    if (fd == null) {
                        continue;
                    }
                    if (fd.getFontFile2() != null) {
                        keys.add(fd.getFontFile2().getCOSObject().getKey());
                    }
                    if (fd.getFontFile3() != null) {
                        keys.add(fd.getFontFile3().getCOSObject().getKey());
                    }
                    if (fd.getFontFile() != null) {
                        keys.add(fd.getFontFile().getCOSObject().getKey());
                    }
                }
            }
        }
        return keys;
    }

    private static void retag(PDType0Font font, String tag) {
        String base = font.getCOSObject().getNameAsString(COSName.BASE_FONT);
        String rest = base.contains("+") ? base.substring(base.indexOf('+') + 1) : base;
        String named = tag.isEmpty() ? rest : tag + "+" + rest;
        font.getCOSObject().setName(COSName.BASE_FONT, named);
        font.getDescendantFont().getCOSObject().setName(COSName.BASE_FONT, named);
        font.getDescendantFont().getFontDescriptor().getCOSObject().setName(COSName.FONT_NAME, named);
    }

    private Path disjoint(String file, boolean retagSecond) throws Exception {
        Path in = dir.resolve(file);
        try (PDDocument d = new PDDocument()) {
            PDPage first = page(d);
            PDPage second = page(d);
            PDType0Font f1 = PDType0Font.load(d, new ByteArrayInputStream(liberation()), false);
            PDType0Font f2 = PDType0Font.load(d, new ByteArrayInputStream(liberation()), false);
            if (retagSecond) {
                retag(f1, "GHIJKL");
                retag(f2, "ABCDEF");
            }
            show(d, first, f1, "Hello");
            show(d, second, f2, "World");
            d.save(in.toFile());
        }
        return in;
    }

    @Test
    void duplicateProgramsWithDisjointGlyphsShareOneUnionSubset() throws Exception {
        Path in = disjoint("disjoint.pdf", false);
        assertEquals(2, fontFileKeys(in).size());
        Path out = optimized(in, "disjoint-out.pdf");
        // One shared union subset instead of two per-page subsets (measured at 12,276 bytes before).
        assertTrue(Files.size(out) < 10_500, Files.size(out) + " vs " + Files.size(in));
        assertEquals(1, fontFileKeys(out).size());
        try (PDDocument d = Loader.loadPDF(out.toFile())) {
            assertEquals("Hello\nWorld", new PDFTextStripper().getText(d).strip());
            PDFontDescriptor fd = onlyFont(d, 0).getFontDescriptor();
            byte[] keptProgram;
            try (InputStream s = fd.getFontFile2().createInputStream()) {
                keptProgram = s.readAllBytes();
            }
            assertTrue(keptProgram.length < liberation().length / 4, String.valueOf(keptProgram.length));
            try (org.apache.fontbox.ttf.TrueTypeFont kept = new TTFParser(true)
                    .parse(new RandomAccessReadBuffer(keptProgram));
                    org.apache.fontbox.ttf.TrueTypeFont whole = new TTFParser()
                            .parse(new RandomAccessReadBuffer(liberation()))) {
                for (char c : "HeloWrd".toCharArray()) {
                    assertTrue(outlined(kept, whole.getUnicodeCmapLookup().getGlyphId(c)), String.valueOf(c));
                }
                assertFalse(outlined(kept, whole.getUnicodeCmapLookup().getGlyphId('Z')));
            }
        }
    }

    @Test
    void duplicateSimpleTrueTypeProgramsShareOneUnionSubset() throws Exception {
        Path in = dir.resolve("simple.pdf");
        try (PDDocument d = new PDDocument()) {
            PDPage first = page(d);
            PDPage second = page(d);
            PDTrueTypeFont f1 = PDTrueTypeFont.load(d, new ByteArrayInputStream(liberation()),
                    WinAnsiEncoding.INSTANCE);
            PDTrueTypeFont f2 = PDTrueTypeFont.load(d, new ByteArrayInputStream(liberation()),
                    WinAnsiEncoding.INSTANCE);
            show(d, first, f1, "Hello");
            show(d, second, f2, "World");
            d.save(in.toFile());
        }
        assertEquals(2, fontFileKeys(in).size());
        Path out = optimized(in, "simple-out.pdf");
        assertEquals(1, fontFileKeys(out).size());
        try (PDDocument d = Loader.loadPDF(out.toFile())) {
            assertEquals("Hello\nWorld", new PDFTextStripper().getText(d).strip());
        }
    }

    @Test
    void duplicateProgramsWithDifferentSubsetTagsStaySeparate() throws Exception {
        Path in = disjoint("tags.pdf", true);
        assertEquals(2, fontFileKeys(in).size());
        Path out = optimized(in, "tags-out.pdf");
        assertEquals(2, fontFileKeys(out).size());
        try (PDDocument d = Loader.loadPDF(out.toFile())) {
            assertEquals("Hello\nWorld", new PDFTextStripper().getText(d).strip());
        }
    }

    @Test
    void duplicateProgramsWithDifferentCidToGidMapsStaySeparate() throws Exception {
        Path in = dir.resolve("cidmap.pdf");
        try (PDDocument d = new PDDocument()) {
            PDPage first = page(d);
            PDPage second = page(d);
            PDType0Font f1 = PDType0Font.load(d, new ByteArrayInputStream(liberation()), false);
            PDType0Font f2 = PDType0Font.load(d, new ByteArrayInputStream(liberation()), false);
            COSStream map = d.getDocument().createCOSStream();
            try (OutputStream o = map.createOutputStream(COSName.FLATE_DECODE)) {
                byte[] buf = new byte[8192];
                int cid = 0;
                while (cid < 65536) {
                    int chunk = Math.min(buf.length / 2, 65536 - cid);
                    for (int i = 0; i < chunk; i++) {
                        buf[2 * i] = (byte) ((cid + i) >> 8);
                        buf[2 * i + 1] = (byte) (cid + i);
                    }
                    o.write(buf, 0, chunk * 2);
                    cid += chunk;
                }
            }
            f2.getDescendantFont().getCOSObject().setItem(COSName.CID_TO_GID_MAP, map);
            show(d, first, f1, "Hello");
            show(d, second, f2, "World");
            d.save(in.toFile());
        }
        assertEquals(2, fontFileKeys(in).size());
        Path out = optimized(in, "cidmap-out.pdf");
        assertEquals(2, fontFileKeys(out).size());
        try (PDDocument d = Loader.loadPDF(out.toFile())) {
            assertEquals("Hello\nWorld", new PDFTextStripper().getText(d).strip());
        }
    }

    @Test
    void synthTrioInputOptimizesToOneSharedProgram() throws Exception {
        byte[] inputBytes;
        try (InputStream in = getClass().getResourceAsStream("/synth/font-dedup/input.pdf")) {
            assertNotNull(in);
            inputBytes = in.readAllBytes();
        }
        Path in = dir.resolve("trio-input.pdf");
        Files.write(in, inputBytes);
        assertEquals(2, fontFileKeys(in).size());
        Path out = optimized(in, "trio-out.pdf");
        assertEquals(1, fontFileKeys(out).size());
        assertTrue(Files.size(in) > Files.size(out) * 10, Files.size(in) + " vs " + Files.size(out));
        try (InputStream expectedIn = getClass().getResourceAsStream("/synth/font-dedup/output.pdf")) {
            assertNotNull(expectedIn);
            Path expected = dir.resolve("trio-expected.pdf");
            Files.write(expected, expectedIn.readAllBytes());
            assertEquals(1, fontFileKeys(expected).size());
            try (PDDocument d = Loader.loadPDF(expected.toFile())) {
                assertEquals("Hello\nWorld", new PDFTextStripper().getText(d).strip());
            }
        }
        try (PDDocument d = Loader.loadPDF(out.toFile())) {
            assertEquals("Hello\nWorld", new PDFTextStripper().getText(d).strip());
        }
    }

    private static boolean outlined(org.apache.fontbox.ttf.TrueTypeFont font, int gid) throws Exception {
        GlyphData g = font.getGlyph().getGlyph(gid);
        return g != null && g.getNumberOfContours() != 0;
    }
}

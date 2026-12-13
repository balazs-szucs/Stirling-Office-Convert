package stirling.software.officeconvert.pdfa;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

import org.apache.fontbox.ttf.TTFParser;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.io.RandomAccessReadBuffer;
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

    @Test
    void aFontWithAnSvgTableIsLeftWhole() throws Exception {
        byte[] whole;
        try (InputStream in = PDDocument.class.getResourceAsStream(FONT)) {
            whole = in.readAllBytes();
        }
        int gidA = new TTFParser(true).parse(new RandomAccessReadBuffer(whole))
                .getUnicodeCmapLookup().getGlyphId('A');
        byte[] svgFont = withSvgTable(whole, gidA);

        Path in = dir.resolve("svg-fonts.pdf");
        try (PDDocument d = new PDDocument()) {
            PDFont simple = PDTrueTypeFont.load(d, new ByteArrayInputStream(svgFont), WinAnsiEncoding.INSTANCE);
            PDFont cid = PDType0Font.load(d, new ByteArrayInputStream(svgFont), false);
            PDPage p = Samples.page(d);
            try (PDPageContentStream cs = new PDPageContentStream(d, p)) {
                Samples.text(cs, simple, 14, 72, 700, TEXT);
                Samples.text(cs, cid, 14, 72, 650, TEXT);
            }
            d.save(in.toFile());
        }
        Path out = dir.resolve("out-svg.pdf");
        PdfToPdfA.convert(in, out, PdfToPdfA.Options.defaults().level(PdfALevel.A2B));
        try (PDDocument after = Loader.loadPDF(out.toFile())) {
            for (COSName name : after.getPage(0).getResources().getFontNames()) {
                PDFont f = after.getPage(0).getResources().getFont(name);
                PDFontDescriptor fd = f instanceof PDType0Font t0
                        ? t0.getDescendantFont().getFontDescriptor() : f.getFontDescriptor();
                COSStream file = fd.getFontFile2().getCOSObject();
                byte[] program;
                try (InputStream s = file.createInputStream()) {
                    program = s.readAllBytes();
                }
                // Compaction renumbers glyphs and cannot carry SVG documents, so the
                // program must survive whole rather than shrink.
                assertEquals(svgFont.length, program.length, f.getName());
                assertTrue(hasTable(program, "SVG "), f.getName());
            }
        }
        assertEquals(Converted.text(in), Converted.text(out));
    }

    private static boolean hasTable(byte[] font, String tag) {
        ByteBuffer b = ByteBuffer.wrap(font);
        for (int i = 0; i < (b.getShort(4) & 0xFFFF); i++) {
            if (new String(font, 12 + 16 * i, 4, StandardCharsets.ISO_8859_1).equals(tag)) {
                return true;
            }
        }
        return false;
    }

    private static byte[] withSvgTable(byte[] font, int gid) {
        ByteBuffer in = ByteBuffer.wrap(font);
        int n = in.getShort(4) & 0xFFFF;
        Map<String, byte[]> entries = new LinkedHashMap<>();
        for (int i = 0; i < n; i++) {
            int r = 12 + 16 * i;
            String tag = new String(font, r, 4, StandardCharsets.ISO_8859_1);
            int off = in.getInt(r + 8);
            int len = in.getInt(r + 12);
            entries.put(tag, Arrays.copyOfRange(font, off, off + len));
        }
        byte[] doc = "<svg xmlns=\"http://www.w3.org/2000/svg\"><rect width=\"10\" height=\"10\"/></svg>"
                .getBytes(StandardCharsets.UTF_8);
        int indexAt = 8;
        int docAt = indexAt + 2 + 12;
        ByteBuffer svg = ByteBuffer.allocate(docAt + 2 + doc.length);
        svg.putShort(0, (short) 0);
        svg.putInt(2, indexAt);
        svg.putShort(indexAt, (short) 1);
        svg.putShort(indexAt + 2, (short) gid);
        svg.putShort(indexAt + 4, (short) gid);
        svg.putInt(indexAt + 6, docAt);
        svg.putInt(indexAt + 10, 2 + doc.length);
        svg.putShort(docAt, (short) 0);
        svg.put(docAt + 2, doc);
        entries.put("SVG ", svg.array());
        int count = entries.size();
        long size = 12L + 16L * count;
        for (byte[] t : entries.values()) {
            size += t.length + 3L & ~3L;
        }
        byte[] out = new byte[(int) size];
        ByteBuffer b = ByteBuffer.wrap(out);
        b.putInt(0, in.getInt(0));
        b.putShort(4, (short) count);
        int entry = 31 - Integer.numberOfLeadingZeros(count);
        b.putShort(6, (short) (16 << entry));
        b.putShort(8, (short) entry);
        b.putShort(10, (short) (count * 16 - (16 << entry)));
        int at = 12 + 16 * count;
        int r = 12;
        int headAt = -1;
        for (Map.Entry<String, byte[]> e : entries.entrySet()) {
            byte[] data = e.getValue();
            System.arraycopy(data, 0, out, at, data.length);
            if (e.getKey().equals("head")) {
                headAt = at;
            }
            b.put(r, e.getKey().getBytes(StandardCharsets.ISO_8859_1));
            b.putInt(r + 4, sum(out, at, data.length));
            b.putInt(r + 8, at);
            b.putInt(r + 12, data.length);
            r += 16;
            at += data.length + 3 & ~3;
        }
        if (headAt >= 0) {
            b.putInt(headAt + 8, 0);
            b.putInt(headAt + 8, 0xB1B0AFBA - sum(out, 0, out.length));
        }
        return out;
    }

    private static int sum(byte[] data, int from, int length) {
        int total = 0;
        int end = from + length;
        for (int i = from; i < end; i += 4) {
            int v = 0;
            for (int k = 0; k < 4; k++) {
                v = v << 8 | (i + k < end ? data[i + k] & 0xFF : 0);
            }
            total += v;
        }
        return total;
    }
}

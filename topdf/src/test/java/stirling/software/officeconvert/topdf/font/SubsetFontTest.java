package stirling.software.officeconvert.topdf.font;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.apache.fontbox.ttf.TTFParser;
import org.apache.fontbox.ttf.TrueTypeFont;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSObject;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.io.RandomAccessReadBuffer;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.junit.jupiter.api.Test;

import stirling.software.officeconvert.fonts.Unhinted;
import stirling.software.officeconvert.topdf.testing.TestFonts;

class SubsetFontTest {

    private static final String TEXT = "Hello, world! ÀÉîõü 0123456789 ​­ fi ffl € 😀";

    @Test
    void writesWhatPdfBoxWritesForTheSameSubset() throws IOException {
        same(TestFonts.bundled(), TEXT, Set.of(3, 40));
        same(TestFonts.renamed("Subset Face"), TEXT, Set.of());
        same(TestFonts.bundled(), "", Set.of());
    }

    @Test
    void aTrickyFontKeepsItsHinting() throws IOException {
        for (String family : List.of("PMingLiU", "Liberation Sans")) {
            try (PDDocument doc = new PDDocument()) {
                SubsetFont font = new SubsetFont(doc, parse(TestFonts.renamed(family)));
                "Hello".codePoints().forEach(font::addCodePoint);
                font.subset();
                COSDictionary cid = (COSDictionary) ((COSArray) font.dictionary()
                        .getDictionaryObject(COSName.DESCENDANT_FONTS)).getObject(0);
                COSDictionary fd = (COSDictionary) cid.getDictionaryObject(COSName.FONT_DESC);
                byte[] file = decoded((COSStream) fd.getDictionaryObject(COSName.FONT_FILE2));
                TrueTypeFont embedded = new TTFParser().parseEmbedded(new ByteArrayInputStream(file));
                assertEquals(family.equals("PMingLiU"), embedded.getTableMap().containsKey("fpgm"), family);
            }
        }
    }

    @Test
    void failsWherePdfBoxFails() throws IOException {
        same(TestFonts.damagedGlyph("Damaged Face", 'A'), "ABC", Set.of());
    }

    @Test
    void anSvgFontIsRefusedSoPdfFontsEmbedsItWhole() throws IOException {
        byte[] font = withSvgTable(TestFonts.bundled());
        try (PDDocument doc = new PDDocument()) {
            SubsetFont subset = new SubsetFont(doc, parse(font));
            subset.addCodePoint('A');
            // PdfFonts.finish turns this refusal into a whole-program embed.
            IOException e = assertThrows(IOException.class, subset::subset);
            assertTrue(e.getMessage().contains("SVG"), e.getMessage());
        }
    }

    private static byte[] withSvgTable(byte[] font) throws IOException {
        int gid = parse(font).getUnicodeCmapLookup().getGlyphId('A');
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

    private static void same(byte[] font, String text, Set<Integer> glyphs) throws IOException {
        try (PDDocument a = new PDDocument(); PDDocument b = new PDDocument()) {
            PDType0Font pdfbox = PDType0Font.load(a, parse(font), true);
            SubsetFont ours = new SubsetFont(b, parse(font));
            text.codePoints().forEach(cp -> {
                pdfbox.addToSubset(cp);
                ours.addCodePoint(cp);
            });
            if (!glyphs.isEmpty()) {
                pdfbox.addGlyphsToSubset(glyphs);
                ours.addGlyphs(glyphs);
            }
            compare(pdfbox.getCOSObject(), ours.dictionary(), new ArrayList<>(), true);
            String theirs = failure(pdfbox::subset);
            assertEquals(theirs, failure(ours::subset));
            compare(pdfbox.getCOSObject(), ours.dictionary(), new ArrayList<>(), theirs != null);
            assertEquals(a.getVersion(), b.getVersion());
        }
    }

    private interface Step {
        void run() throws IOException;
    }

    private static String failure(Step step) {
        try {
            step.run();
            return null;
        } catch (IOException | RuntimeException e) {
            return e.getClass().getName() + ": " + e.getMessage();
        }
    }

    private static TrueTypeFont parse(byte[] font) throws IOException {
        return new TTFParser().parse(new RandomAccessReadBuffer(font));
    }

    // Until a subset is made PDFBox holds a width for every glyph, which PdfFonts replaces either way; ours holds none
    private static void compare(COSBase x, COSBase y, List<String> path, boolean loaded) throws IOException {
        x = x instanceof COSObject o ? o.getObject() : x;
        y = y instanceof COSObject o ? o.getObject() : y;
        String at = String.join("/", path);
        if (loaded && at.equals("DescendantFonts/0/W")) {
            return;
        }
        if (at.endsWith("FontDescriptor/FontFile2")) {
            COSStream theirs = assertInstanceOf(COSStream.class, x, at);
            COSStream ours = assertInstanceOf(COSStream.class, y, at);
            byte[] unhinted = Unhinted.strip(decoded(theirs));
            assertArrayEquals(unhinted, decoded(ours), at);
            assertEquals(unhinted.length, ours.getInt(COSName.LENGTH1), at);
            return;
        }
        if (x instanceof COSDictionary dx) {
            COSDictionary dy = assertInstanceOf(COSDictionary.class, y, at);
            assertEquals(new ArrayList<>(dx.keySet()), new ArrayList<>(dy.keySet()), at);
            for (COSName key : dx.keySet()) {
                path.add(key.getName());
                compare(dx.getItem(key), dy.getItem(key), path, loaded);
                path.removeLast();
            }
            if (x instanceof COSStream sx) {
                assertArrayEquals(bytes(sx), bytes(assertInstanceOf(COSStream.class, y, at)), at);
            }
        } else if (x instanceof COSArray ax) {
            COSArray ay = assertInstanceOf(COSArray.class, y, at);
            assertEquals(ax.size(), ay.size(), at);
            for (int i = 0; i < ax.size(); i++) {
                path.add(Integer.toString(i));
                compare(ax.get(i), ay.get(i), path, loaded);
                path.removeLast();
            }
        } else {
            assertEquals(String.valueOf(x), String.valueOf(y), at);
        }
    }

    private static byte[] decoded(COSStream s) throws IOException {
        try (InputStream in = s.createInputStream()) {
            return in.readAllBytes();
        }
    }

    private static byte[] bytes(COSStream s) throws IOException {
        try (InputStream in = s.createRawInputStream()) {
            return in.readAllBytes();
        }
    }
}

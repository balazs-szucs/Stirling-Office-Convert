package stirling.software.officeconvert.topdf.html;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.zip.Deflater;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.testing.BrotliData;
import stirling.software.officeconvert.topdf.HtmlAssets;
import stirling.software.officeconvert.topdf.OfficeToPdf;
import stirling.software.officeconvert.topdf.font.FontLibrary;

class WebFontsTest {

    @TempDir
    Path dir;

    private static byte[] ttf() throws IOException {
        try (InputStream in = FontLibrary.class.getResourceAsStream(
                "/org/apache/pdfbox/resources/ttf/LiberationSans-Regular.ttf")) {
            assertNotNull(in);
            return in.readAllBytes();
        }
    }

    private static byte[] woff(byte[] sfnt) {
        ByteBuffer b = ByteBuffer.wrap(sfnt);
        int n = b.getShort(4) & 0xFFFF;
        List<byte[]> tags = new ArrayList<>();
        List<byte[]> bodies = new ArrayList<>();
        List<Integer> lengths = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            int at = 12 + 16 * i;
            byte[] tag = new byte[4];
            System.arraycopy(sfnt, at, tag, 0, 4);
            int offset = b.getInt(at + 8);
            int length = b.getInt(at + 12);
            byte[] table = new byte[length];
            System.arraycopy(sfnt, offset, table, 0, length);
            Deflater d = new Deflater();
            d.setInput(table);
            d.finish();
            ByteArrayOutputStream z = new ByteArrayOutputStream();
            byte[] buf = new byte[1 << 16];
            while (!d.finished()) {
                z.write(buf, 0, d.deflate(buf));
            }
            d.end();
            byte[] packed = z.size() < length ? z.toByteArray() : table;
            tags.add(tag);
            bodies.add(packed);
            lengths.add(length);
        }
        int size = 44 + 20 * n;
        for (byte[] body : bodies) {
            size += (body.length + 3) & ~3;
        }
        ByteBuffer out = ByteBuffer.allocate(size);
        out.putInt(0x774F4646).putInt(0x00010000).putInt(size).putShort((short) n).putShort((short) 0)
                .putInt(sfnt.length).putInt(0).putInt(0).putInt(0).putInt(0).putInt(0).putInt(0);
        int offset = 44 + 20 * n;
        for (int i = 0; i < n; i++) {
            out.put(tags.get(i)).putInt(offset).putInt(bodies.get(i).length).putInt(lengths.get(i)).putInt(0);
            System.arraycopy(bodies.get(i), 0, out.array(), offset, bodies.get(i).length);
            offset += (bodies.get(i).length + 3) & ~3;
        }
        return out.array();
    }

    private static String page(String src) {
        return "<!DOCTYPE html><html><head><style>@font-face{font-family:'Brandish Sans';src:" + src
                + "}body{font-family:'Brandish Sans',monospace}</style></head><body><p>Webfont words here</p>"
                + "</body></html>";
    }

    private record Out(List<String> fonts, String text, OfficeToPdf.Result result) {}

    private Out convert(String name, String html, OfficeToPdf.Options options) throws IOException {
        Path in = dir.resolve(name + ".html");
        Files.writeString(in, html, StandardCharsets.UTF_8);
        Path out = dir.resolve(name + ".pdf");
        OfficeToPdf.Result r = OfficeToPdf.convert(in, out, options);
        try (PDDocument doc = Loader.loadPDF(out.toFile())) {
            List<String> fonts = new ArrayList<>();
            PDResources res = doc.getPage(0).getResources();
            for (COSName f : res.getFontNames()) {
                PDFont font = res.getFont(f);
                fonts.add(font.getName());
            }
            return new Out(fonts, new PDFTextStripper().getText(doc), r);
        }
    }

    private static boolean uses(Out out) {
        return out.fonts().stream().anyMatch(f -> f.contains("BrandishSans"));
    }

    @Test
    void aFaceHasOneFamilyWhileQuotedCommasBelongToItsName() throws IOException {
        assertNull(WebFonts.family("Alpha, Beta"));
        assertNull(WebFonts.family("'Alpha', 'Beta'"));
        assertNull(WebFonts.family("'Unclosed, Name"));
        assertEquals("Alpha, Beta", WebFonts.family("'Alpha, Beta'"));
        assertEquals("Alpha, Beta", WebFonts.family("\"Alpha, Beta\""));
        assertEquals("Alpha Beta", WebFonts.family("Alpha Beta"));
        byte[] renamed = WebFonts.renamed(ttf(), WebFonts.family("'Alpha, Beta'"), false, false);
        assertNotNull(FontLibrary.of(List.of()).withFonts(List.of(renamed)).exact("Alpha, Beta", false, false));
    }

    @Test
    void aQuotedCommaFamilyCanBeSelectedByThePage() throws IOException {
        String uri = "data:font/ttf;base64," + Base64.getEncoder().encodeToString(ttf());
        String html = page("url(" + uri + ") format('truetype')").replace("Brandish Sans", "Brandish, Sans");
        Out out = convert("quoted-comma", html, OfficeToPdf.Options.defaults());
        assertTrue(uses(out), out.fonts().toString());
        assertTrue(out.text().contains("Webfont words here"), out.text());
    }

    @Test
    void aTrueTypeFontInADataUriDrawsTheText() throws IOException {
        String uri = "data:font/ttf;base64," + Base64.getEncoder().encodeToString(ttf());
        Out out = convert("ttf", page("url(" + uri + ") format('truetype')"), OfficeToPdf.Options.defaults());
        assertTrue(uses(out), out.fonts().toString());
        assertTrue(out.text().contains("Webfont words here"), out.text());
    }

    @Test
    void aWoffFontIsUnpacked() throws IOException {
        byte[] sfnt = ttf();
        assertNotNull(WebFonts.woff(woff(sfnt)));
        String uri = "data:application/font-woff;base64," + Base64.getEncoder().encodeToString(woff(sfnt));
        Out out = convert("woff", page("url(data:font/woff2;base64,AAAA) format('woff2'), url(" + uri
                + ") format('woff')"), OfficeToPdf.Options.defaults());
        assertTrue(uses(out), out.fonts().toString());
    }

    @Test
    void aFontBesideThePageIsReadOnlyThroughTheAssets() throws IOException {
        Files.write(dir.resolve("brand.ttf"), ttf());
        String html = page("url(brand.ttf)");
        Out closed = convert("closed", html, OfficeToPdf.Options.defaults());
        assertFalse(uses(closed), closed.fonts().toString());
        assertTrue(closed.result().warnings().stream().anyMatch(w -> w.contains("@font-face")),
                closed.result().warnings().toString());
        Out open = convert("open", html, OfficeToPdf.Options.defaults().htmlAssets(HtmlAssets.folder(dir,
                "open.html")));
        assertTrue(uses(open), open.fonts().toString());
    }

    @Test
    void aRenamedFontAnswersToItsCssFamilyAndDescriptors() throws IOException {
        byte[] bold = WebFonts.renamed(ttf(), "House Face", true, false);
        FontLibrary fonts = FontLibrary.of(List.of()).withFonts(List.of(bold));
        assertNotNull(fonts.exact("House Face", true, false));
        assertNull(WebFonts.renamed(new byte[64], "House Face", false, false));
        assertNull(WebFonts.sfnt("wOF2 not supported".getBytes(StandardCharsets.US_ASCII)));
    }

    @Test
    void anUnreadableTrueTypeSourceDoesNotHideTheNextValidSource() throws IOException {
        byte[] malformed = ByteBuffer.allocate(12).putInt(0x00010000).array();
        String bad = "data:font/ttf;base64," + Base64.getEncoder().encodeToString(malformed);
        String good = "data:font/ttf;base64," + Base64.getEncoder().encodeToString(ttf());
        Out out = convert("next-source", page("url(" + bad + ") format('truetype'), url(" + good
                + ") format('truetype')"), OfficeToPdf.Options.defaults());
        assertTrue(uses(out), out.fonts().toString());
        assertTrue(out.text().contains("Webfont words here"), out.text());
    }

    @Test
    void unsupportedWoff2AndPostscriptOutlinesWarnAndKeepReadableText() throws IOException {
        for (String format : new String[] {"woff2", "opentype"}) {
            int tag = format.equals("woff2") ? 0x774F4632 : 0x4F54544F;
            byte[] program = ByteBuffer.allocate(64).putInt(tag).array();
            String uri = "data:font/" + format + ";base64," + Base64.getEncoder().encodeToString(program);
            Out out = convert("unsupported-" + format, page("url(" + uri + ") format('" + format + "')"),
                    OfficeToPdf.Options.defaults());
            assertFalse(uses(out), out.fonts().toString());
            assertTrue(out.text().contains("Webfont words here"), out.text());
            assertTrue(out.result().warnings().stream().anyMatch(w -> w.contains("@font-face")));
        }
    }


    private static byte[] overlappingTables() {
        int count = 256;
        int offset = 12 + 16 * count;
        int length = FontLibrary.MAX_DOCUMENT_FONT_BYTES / count + 1;
        ByteBuffer out = ByteBuffer.allocate(offset + length);
        out.putInt(0x00010000).putShort((short) count);
        for (int i = 0; i < count; i++) {
            String tag = i == 0 ? "head" : i == 1 ? "glyf" : String.format(java.util.Locale.ROOT, "t%03d", i);
            out.position(12 + 16 * i);
            out.put(tag.getBytes(StandardCharsets.US_ASCII)).putInt(0).putInt(offset).putInt(length);
        }
        return out.array();
    }

    @Test
    void overlappingSfntTablesCannotExpandBeyondTheFontByteLimit() {
        byte[] source = overlappingTables();
        assertTrue(source.length < 140000);
        assertTrue(WebFonts.renamed(source, "Bounded Face", false, false) == null, "expanded sfnt exceeded its byte budget");
    }

    @Test
    void overlappingWoffTablesCannotExpandBeyondTheirDeclaredFontSize() {
        byte[] source = woff(overlappingTables());
        assertTrue(source.length < 140000);
        assertTrue(WebFonts.woff(source) == null, "expanded WOFF exceeded its declared byte budget");
    }


    private static byte[] unusableFont() {
        ByteBuffer bad = ByteBuffer.allocate(104);
        bad.putInt(0x00010000).putShort((short) 2);
        bad.position(12);
        bad.put("head".getBytes(StandardCharsets.US_ASCII)).putInt(0).putInt(44).putInt(54);
        bad.put("glyf".getBytes(StandardCharsets.US_ASCII)).putInt(0).putInt(100).putInt(4);
        bad.putInt(56, 0x5F0F3CF5).putShort(62, (short) 1000);
        return bad.array();
    }

    @Test
    void aRenameableButUnusableFontDoesNotHideTheNextValidSource() throws IOException {
        byte[] bad = unusableFont();
        assertNotNull(WebFonts.renamed(bad, "Brandish Sans", false, false));
        String broken = "data:font/ttf;base64," + Base64.getEncoder().encodeToString(bad);
        String good = "data:font/ttf;base64," + Base64.getEncoder().encodeToString(ttf());
        Out out = convert("unusable-source", page("url(" + broken + "), url(" + good + ")"),
                OfficeToPdf.Options.defaults());
        assertTrue(uses(out), out.fonts().toString());
        assertTrue(out.text().contains("Webfont words here"), out.text());
    }


    @Test
    void aBundledFamilyCannotMakeAnUnusableSourceLookUsable() throws IOException {
        byte[] good = ttf();
        String family = "Liberation Sans";
        String broken = "data:font/ttf;base64," + Base64.getEncoder().encodeToString(unusableFont());
        String source = "url(" + broken + "), url(data:font/ttf;base64," + Base64.getEncoder().encodeToString(good) + ")";
        var face = new WebFonts.Face(Map.of("font-family", family, "src", source), "");
        var loaded = WebFonts.load(List.of(face), new Linked(HtmlAssets.NONE), new ArrayList<>());
        assertTrue(loaded.fonts().size() == 1);
        assertTrue(java.util.Arrays.equals(WebFonts.renamed(good, family, false, false), loaded.fonts().getFirst()));
    }


    private static byte[] synthFace(String family, int advance, int w, int h) {
        Map<String, byte[]> t = new java.util.TreeMap<>();
        ByteBuffer head = ByteBuffer.allocate(54);
        head.putInt(0x00010000).putInt(0x00010000).putInt(0).putInt(0x5F0F3CF5).putShort((short) 0)
                .putShort((short) 1000).putLong(0).putLong(0).putShort((short) 0).putShort((short) 0)
                .putShort((short) w).putShort((short) h).putShort((short) 0).putShort((short) 8)
                .putShort((short) 2).putShort((short) 1).putShort((short) 0);
        t.put("head", head.array());
        ByteBuffer hhea = ByteBuffer.allocate(36);
        hhea.putInt(0x00010000).putShort((short) 800).putShort((short) -200).putShort((short) 0)
                .putShort((short) advance).putShort((short) 0).putShort((short) 0).putShort((short) w);
        hhea.position(34).putShort((short) 3);
        t.put("hhea", hhea.array());
        ByteBuffer maxp = ByteBuffer.allocate(32);
        maxp.putInt(0x00010000).putShort((short) 3);
        t.put("maxp", maxp.array());
        ByteBuffer hmtx = ByteBuffer.allocate(12);
        for (int i = 0; i < 3; i++) {
            hmtx.putShort((short) advance).putShort((short) 0);
        }
        t.put("hmtx", hmtx.array());
        int[][] segs = {{0x20, 0x20, 2}, {0x41, 0x5A, 1}, {0x61, 0x7A, 1}};
        ByteBuffer cmap = ByteBuffer.allocate(12 + 14 + 8 * 4);
        cmap.putShort((short) 0).putShort((short) 1).putShort((short) 3).putShort((short) 1).putInt(12);
        cmap.putShort((short) 4).putShort((short) (14 + 8 * 4)).putShort((short) 0).putShort((short) 8)
                .putShort((short) 0).putShort((short) 0).putShort((short) 0);
        for (int[] s : segs) {
            cmap.putShort((short) s[1]);
        }
        cmap.putShort((short) 0xFFFF);
        cmap.putShort((short) 0);
        for (int[] s : segs) {
            cmap.putShort((short) s[0]);
        }
        cmap.putShort((short) 0xFFFF);
        for (int[] s : segs) {
            cmap.putShort((short) (s[2] - s[0]));
        }
        cmap.putShort((short) 0).putShort((short) 0).putShort((short) 0).putShort((short) 0);
        t.put("cmap", cmap.array());
        ByteBuffer glyf = ByteBuffer.allocate(24);
        glyf.putShort((short) 1).putShort((short) 0).putShort((short) 0).putShort((short) w)
                .putShort((short) h).putShort((short) 3).putShort((short) 0);
        glyf.put(new byte[] {0x31, 0x33, 0x35, 0x07, (byte) w, (byte) w});
        glyf.put(new byte[] {(byte) h, (byte) h});
        t.put("glyf", glyf.array());
        t.put("loca", ByteBuffer.allocate(16).putInt(0).putInt(0).putInt(24).putInt(24).array());
        String ps = family.replace(" ", "");
        String[][] names = {{"1", family}, {"2", "Regular"}, {"4", family + " Regular"}, {"6", ps + "-Regular"}};
        ByteArrayOutputStream strings = new ByteArrayOutputStream();
        ByteBuffer name = ByteBuffer.allocate(6 + 12 * names.length);
        name.putShort((short) 0).putShort((short) names.length).putShort((short) (6 + 12 * names.length));
        for (String[] nm : names) {
            byte[] s = nm[1].getBytes(StandardCharsets.UTF_16BE);
            name.putShort((short) 3).putShort((short) 1).putShort((short) 0x409)
                    .putShort(Short.parseShort(nm[0])).putShort((short) s.length)
                    .putShort((short) strings.size());
            strings.writeBytes(s);
        }
        ByteArrayOutputStream nameAll = new ByteArrayOutputStream();
        nameAll.writeBytes(name.array());
        nameAll.writeBytes(strings.toByteArray());
        t.put("name", nameAll.toByteArray());
        t.put("post", ByteBuffer.allocate(32).putInt(0x00030000).array());
        ByteBuffer os2 = ByteBuffer.allocate(96);
        os2.putShort((short) 4).putShort((short) advance).putShort((short) 400).putShort((short) 5);
        os2.position(62).putShort((short) 0x40);
        t.put("OS/2", os2.array());
        int n = t.size();
        ByteBuffer font = ByteBuffer.allocate(12 + 16 * n + 4096);
        font.putInt(0x00010000).putShort((short) n).putShort((short) 0).putShort((short) 0)
                .putShort((short) 0);
        int at = 12 + 16 * n;
        int i = 0;
        for (Map.Entry<String, byte[]> e : t.entrySet()) {
            font.position(12 + 16 * i);
            font.put(e.getKey().getBytes(StandardCharsets.US_ASCII)).putInt(0).putInt(at)
                    .putInt(e.getValue().length);
            font.position(at);
            font.put(e.getValue());
            at += (e.getValue().length + 3) & ~3;
            i++;
        }
        return java.util.Arrays.copyOf(font.array(), at);
    }

    private static Map<String, byte[]> tablesOf(byte[] sfnt) {
        ByteBuffer b = ByteBuffer.wrap(sfnt);
        int n = b.getShort(4) & 0xFFFF;
        Map<String, byte[]> out = new java.util.TreeMap<>();
        for (int i = 0; i < n; i++) {
            int at = 12 + 16 * i;
            String tag = new String(sfnt, at, 4, StandardCharsets.ISO_8859_1);
            int off = b.getInt(at + 8);
            int len = b.getInt(at + 12);
            out.put(tag, java.util.Arrays.copyOfRange(sfnt, off, off + len));
        }
        return out;
    }

    private static byte[] ttcOf(byte[]... faces) {
        List<Map<String, byte[]>> all = new ArrayList<>();
        int dirsSize = 0;
        for (byte[] f : faces) {
            Map<String, byte[]> t = tablesOf(f);
            all.add(t);
            dirsSize += 12 + 16 * t.size();
        }
        int header = 12 + 4 * faces.length;
        Map<String, Integer> seen = new java.util.TreeMap<>();
        ByteArrayOutputStream bodies = new ByteArrayOutputStream();
        List<Map<String, Integer>> offsets = new ArrayList<>();
        int base = header + dirsSize;
        for (Map<String, byte[]> t : all) {
            Map<String, Integer> map = new java.util.TreeMap<>();
            for (Map.Entry<String, byte[]> e : t.entrySet()) {
                String key = e.getKey() + new String(e.getValue(), StandardCharsets.ISO_8859_1);
                Integer off = seen.get(key);
                if (off == null) {
                    off = base + bodies.size();
                    seen.put(key, off);
                    bodies.writeBytes(e.getValue());
                    while (bodies.size() % 4 != 0) {
                        bodies.write(0);
                    }
                }
                map.put(e.getKey(), off);
            }
            offsets.add(map);
        }
        ByteBuffer out = ByteBuffer.allocate(base + bodies.size());
        out.putInt(0x74746366).putInt(0x00010000).putInt(faces.length);
        int dirAt = header;
        for (int f = 0; f < faces.length; f++) {
            out.putInt(dirAt);
            dirAt += 12 + 16 * all.get(f).size();
        }
        dirAt = header;
        for (int f = 0; f < faces.length; f++) {
            out.position(dirAt);
            out.putInt(0x00010000).putShort((short) all.get(f).size()).putShort((short) 0)
                    .putShort((short) 0).putShort((short) 0);
            int i = 0;
            for (String tag : all.get(f).keySet()) {
                out.position(dirAt + 12 + 16 * i);
                out.put(tag.getBytes(StandardCharsets.ISO_8859_1)).putInt(0)
                        .putInt(offsets.get(f).get(tag)).putInt(all.get(f).get(tag).length);
                i++;
            }
            dirAt += 12 + 16 * all.get(f).size();
        }
        out.position(base);
        out.put(bodies.toByteArray());
        return out.array();
    }

    private static void base128(ByteArrayOutputStream out, long value) {
        int groups = 1;
        for (long v = value; v >= 128; v >>= 7) {
            groups++;
        }
        for (int i = groups - 1; i >= 0; i--) {
            int b = (int) (value >> (7 * i) & 0x7F);
            out.write(i == 0 ? b : b | 0x80);
        }
    }

    private static final Map<String, Integer> KNOWN = Map.of("cmap", 0, "head", 1, "hhea", 2, "hmtx", 3,
            "maxp", 4, "name", 5, "OS/2", 6, "post", 7, "glyf", 10, "loca", 11);

    private static byte[] woff2Of(Map<String, byte[]> tables, Map<String, Integer> versions,
            Map<String, byte[]> slices, long totalSfnt) {
        ByteArrayOutputStream dir = new ByteArrayOutputStream();
        ByteArrayOutputStream raw = new ByteArrayOutputStream();
        for (Map.Entry<String, byte[]> e : tables.entrySet()) {
            String tag = e.getKey();
            int version = versions.getOrDefault(tag, tag.equals("glyf") || tag.equals("loca") ? 3 : 0);
            byte[] slice = slices.getOrDefault(tag, e.getValue());
            Integer idx = KNOWN.get(tag);
            if (idx == null) {
                dir.write(version << 6 | 63);
                dir.writeBytes(tag.getBytes(StandardCharsets.ISO_8859_1));
            } else {
                dir.write(version << 6 | idx);
            }
            base128(dir, e.getValue().length);
            boolean transformed = tag.equals("glyf") || tag.equals("loca") ? version != 3 : version != 0;
            if (transformed) {
                base128(dir, slice.length);
            }
            raw.writeBytes(slice);
        }
        byte[] compressed = BrotliData.stored(raw.toByteArray());
        ByteBuffer out = ByteBuffer.allocate(48 + dir.size() + compressed.length);
        out.putInt(0x774F4632).putInt(0x00010000).putInt(out.capacity()).putShort((short) tables.size())
                .putShort((short) 0).putInt((int) totalSfnt).putInt(compressed.length);
        out.position(48);
        out.put(dir.toByteArray());
        out.put(compressed);
        return out.array();
    }

    private static long sfntSize(Map<String, byte[]> tables) {
        long size = 12 + 16L * tables.size();
        for (byte[] t : tables.values()) {
            size += (t.length + 3L) & ~3L;
        }
        return size;
    }

    private static byte[] transformedGlyf(int w, int h) {
        ByteArrayOutputStream nContour = new ByteArrayOutputStream();
        for (int c : new int[] {0, 1, 0}) {
            nContour.write(c >> 8);
            nContour.write(c);
        }
        byte[] flagsAndGlyph = {0, (byte) w, (byte) h, (byte) w, 0};
        if (w > 255 || h > 255) {
            throw new IllegalArgumentException("synth square too big for one-byte triplets");
        }
        ByteBuffer out = ByteBuffer.allocate(36 + nContour.size() + 1 + 4 + flagsAndGlyph.length + 4);
        out.putShort((short) 0).putShort((short) 0).putShort((short) 3).putShort((short) 1);
        out.putInt(nContour.size()).putInt(1).putInt(4).putInt(flagsAndGlyph.length).putInt(0).putInt(4)
                .putInt(0);
        out.put(nContour.toByteArray());
        out.put((byte) 4);
        out.put(new byte[] {1, 11, 1, 10});
        out.put(flagsAndGlyph);
        out.putInt(0);
        return java.util.Arrays.copyOf(out.array(), out.position());
    }

    private int[] renderPixels(String name) throws IOException {
        try (PDDocument doc = Loader.loadPDF(dir.resolve(name + ".pdf").toFile())) {
            java.awt.image.BufferedImage img = new PDFRenderer(doc).renderImageWithDPI(0, 72);
            int[] px = new int[img.getWidth() * img.getHeight()];
            return img.getRGB(0, 0, img.getWidth(), img.getHeight(), px, 0, img.getWidth());
        }
    }

    private static String dataUri(String mime, byte[] font) {
        return "url(data:" + mime + ";base64," + Base64.getEncoder().encodeToString(font) + ")";
    }

    private static int advanceOf(byte[] sfnt, int glyph) {
        Map<String, byte[]> t = tablesOf(sfnt);
        return ByteBuffer.wrap(t.get("hmtx")).getShort(4 * glyph) & 0xFFFF;
    }

    @Test
    void synthFaceIsUsableAfterRename() throws IOException {
        byte[] face = synthFace("FaceA", 600, 200, 200);
        byte[] renamed = WebFonts.renamed(face, "Brandish Sans", false, false);
        assertNotNull(renamed, "renamed() rejected the synth face");
        var found = FontLibrary.of(List.of()).withFonts(List.of(renamed)).exact("Brandish Sans", false, false);
        assertNotNull(found, "FontLibrary cannot use the renamed synth face");
    }

    @Test
    void aTtcFontDrawsItsFirstFace() throws IOException {
        byte[] a = synthFace("FaceA", 600, 200, 200);
        byte[] b = synthFace("FaceB", 200, 80, 80);
        byte[] ttc = ttcOf(a, b);
        assertEquals(0x00010000, ByteBuffer.wrap(WebFonts.sfnt(ttc)).getInt(0));
        assertEquals(600, advanceOf(WebFonts.sfnt(ttc), 1));
        assertEquals(200, advanceOf(WebFonts.sfnt(ttc, "FaceB"), 1));
        Out out = convert("ttc-first", page(dataUri("font/ttc", ttc) + " format('collection')"),
                OfficeToPdf.Options.defaults());
        assertTrue(uses(out), out.fonts().toString());
        assertTrue(out.text().contains("Webfont words here"), out.text());
        assertTrue(out.result().warnings().stream().noneMatch(w -> w.contains("@font-face")),
                out.result().warnings().toString());
    }

    @Test
    void aTtcFontDrawsTheNamedFaceAndNotTheFirst() throws IOException {
        byte[] a = synthFace("FaceA", 600, 200, 200);
        byte[] b = synthFace("FaceB", 200, 80, 80);
        byte[] ttc = ttcOf(a, b);
        String htmlFirst = page(dataUri("font/ttc", ttc));
        Out first = convert("ttc-plain-first", htmlFirst, OfficeToPdf.Options.defaults());
        assertTrue(uses(first), first.fonts().toString());
        String html = "<!DOCTYPE html><html><head><style>@font-face{font-family:'FaceB';src:"
                + dataUri("font/ttc", ttc) + "}body{font-family:'FaceB',monospace}</style></head>"
                + "<body><p>Webfont words here</p></body></html>";
        Out named = convert("ttc-named", html, OfficeToPdf.Options.defaults());
        assertTrue(named.fonts().stream().anyMatch(f -> f.contains("FaceB")), named.fonts().toString());
        assertTrue(named.text().contains("Webfont words here"), named.text());
        assertFalse(java.util.Arrays.equals(renderPixels("ttc-plain-first"), renderPixels("ttc-named")),
                "named face rendered the first face's glyphs");
        Out plainB = convert("ttc-plain-b", page(dataUri("font/ttf", b)).replace("Brandish Sans", "FaceB"),
                OfficeToPdf.Options.defaults());
        assertTrue(java.util.Arrays.equals(renderPixels("ttc-named"), renderPixels("ttc-plain-b")),
                "named TTC face renders differently from the same plain face");
    }

    @Test
    void aNullTransformWoff2FontDraws() throws IOException {
        byte[] face = synthFace("FaceA", 600, 200, 200);
        byte[] woff2 = woff2Of(tablesOf(face), Map.of(), Map.of(), sfntSize(tablesOf(face)));
        assertNotNull(WebFonts.woff2(woff2));
        Out plain = convert("woff2null-plain", page(dataUri("font/ttf", face)),
                OfficeToPdf.Options.defaults());
        Out packed = convert("woff2null-packed", page(dataUri("font/woff2", woff2) + " format('woff2')"),
                OfficeToPdf.Options.defaults());
        assertTrue(uses(packed), packed.fonts().toString());
        assertTrue(packed.text().contains("Webfont words here"), packed.text());
        assertTrue(java.util.Arrays.equals(renderPixels("woff2null-plain"), renderPixels("woff2null-packed")));
    }

    @Test
    void aTransformedWoff2FontDrawsTheSameGlyphsAsItsPlainFace() throws IOException {
        byte[] face = synthFace("FaceA", 600, 200, 200);
        Map<String, byte[]> tables = tablesOf(face);
        ByteBuffer hmtx = ByteBuffer.allocate(7);
        hmtx.put((byte) 3);
        for (int i = 0; i < 3; i++) {
            hmtx.putShort((short) 600);
        }
        Map<String, byte[]> slices = Map.of("glyf", transformedGlyf(200, 200), "loca", new byte[0],
                "hmtx", hmtx.array());
        byte[] woff2 = woff2Of(tables, Map.of("glyf", 0, "loca", 0, "hmtx", 1), slices,
                sfntSize(tables));
        byte[] rebuilt = WebFonts.woff2(woff2);
        assertNotNull(rebuilt);
        assertEquals(600, advanceOf(rebuilt, 1));
        Out plain = convert("woff2tr-plain", page(dataUri("font/ttf", face)),
                OfficeToPdf.Options.defaults());
        Out packed = convert("woff2tr-packed", page(dataUri("font/woff2", woff2) + " format('woff2')"),
                OfficeToPdf.Options.defaults());
        assertTrue(uses(packed), packed.fonts().toString());
        assertTrue(packed.text().contains("Webfont words here"), packed.text());
        assertTrue(java.util.Arrays.equals(renderPixels("woff2tr-plain"), renderPixels("woff2tr-packed")),
                "transformed WOFF2 glyphs differ from the plain face");
    }

    @Test
    void hostileTtcAndWoff2ProgramsAreRejected() throws IOException {
        byte[] face = synthFace("FaceA", 600, 200, 200);
        byte[] ttc = ttcOf(face, synthFace("FaceB", 200, 80, 80));
        byte[] badCount = ttc.clone();
        ByteBuffer.wrap(badCount).putInt(8, 0x7FFFFFFF);
        assertNull(WebFonts.sfnt(badCount));
        byte[] badOffset = ttc.clone();
        ByteBuffer.wrap(badOffset).putInt(12, 0x7FFFFFFF);
        assertNotNull(WebFonts.sfnt(badOffset), "a bad face offset falls back to a readable face");
        byte[] woff2 = woff2Of(tablesOf(face), Map.of(), Map.of(), sfntSize(tablesOf(face)));
        byte[] huge = woff2.clone();
        ByteBuffer.wrap(huge).putInt(16, 0xFFFFFFFF);
        assertNull(WebFonts.woff2(huge));
        byte[] leadingZero = woff2.clone();
        leadingZero[49] = (byte) 0x80;
        assertNull(WebFonts.woff2(leadingZero));
        assertNull(WebFonts.woff2(java.util.Arrays.copyOf(woff2, woff2.length - 3)));
        byte[] badLoca = woff2Of(tablesOf(face), Map.of("glyf", 0, "loca", 0),
                Map.of("glyf", transformedGlyf(200, 200), "loca", new byte[] {1, 2, 3, 4}),
                sfntSize(tablesOf(face)));
        assertNull(WebFonts.woff2(badLoca));
    }

    @Test
    void cancelledFontLoadingStopsBeforeTryingSources() {
        var face = new WebFonts.Face(Map.of("font-family", "Brandish Sans", "src", "url(unread.ttf)"), "");
        Thread.currentThread().interrupt();
        try {
            assertThrows(InterruptedIOException.class,
                    () -> WebFonts.load(List.of(face), new Linked(HtmlAssets.NONE), new ArrayList<>()));
            assertTrue(Thread.currentThread().isInterrupted());
        } finally {
            Thread.interrupted();
        }
    }

}

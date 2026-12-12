package stirling.software.officeconvert.pdfa;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSInteger;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDFontDescriptor;
import org.apache.pdfbox.pdmodel.font.PDFontFactory;
import org.apache.pdfbox.pdmodel.font.PDTrueTypeFont;
import org.apache.pdfbox.pdmodel.font.encoding.WinAnsiEncoding;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Embedded TrueType/CFF programs whose tables disagree with each other: directory
 * checksums lying about the table bytes, maxp.numGlyphs not matching the loca
 * entry count for head.indexToLocFormat, loca offsets running backwards or past
 * glyf, CharStrings INDEX offsets shifted or reordered. Cmap and hmtx still claim
 * the used glyphs and widths still match, so only cross-validation between head,
 * maxp, loca, glyf and the CFF INDEX can see them; strict readers draw garbage
 * or nothing (FreeType/MuPDF ink) while extraction keeps working.
 */
class FontProgramConsistencyTest {

    @TempDir
    Path dir;

    // --- TrueType: checksum lies ---

    @Test
    void validProgramIsSaneConsistentAndOk() throws Exception {
        byte[] good = liberationBytes();
        assertTrue(TrueTypeSanity.sane(good));
        assertFalse(TrueTypeSanity.structurallyBroken(good));
        assertEquals(FontCheck.Verdict.OK, verdict(good));
    }

    @Test
    void directoryChecksumLieIsInsaneAndRebuilds() throws Exception {
        byte[] broken = liberationBytes();
        int at = tableAt(broken, "glyf");
        ByteBuffer.wrap(broken).putInt(at + 4, ByteBuffer.wrap(broken).getInt(at + 4) ^ 0xFF);
        assertFalse(TrueTypeSanity.sane(broken));
        assertFalse(TrueTypeSanity.structurallyBroken(broken));
        assertEquals(FontCheck.Verdict.REBUILD, verdict(broken));
        Path out = convertTt("cksum-dir", broken);
        assertEquals("AB", Converted.text(out).trim());
        assertTrue(ColourRenderingTest.dark(ColourRenderingTest.render(out))
                >= ColourRenderingTest.dark(ColourRenderingTest.render(dir.resolve("cksum-dir.pdf"))),
                "rebuilt glyphs must draw as the originals did");
        VeraPdf.assertCompliant(out, PdfALevel.A2B);
    }

    @Test
    void checksumAdjustmentLieIsInsane() throws Exception {
        byte[] broken = liberationBytes();
        int head = tableOff(broken, "head");
        ByteBuffer.wrap(broken).putInt(head + 8, ByteBuffer.wrap(broken).getInt(head + 8) ^ 0xFF);
        assertFalse(TrueTypeSanity.sane(broken));
        assertFalse(TrueTypeSanity.structurallyBroken(broken));
        assertEquals(FontCheck.Verdict.REBUILD, verdict(broken));
    }

    // --- TrueType: numGlyphs vs loca count, indexToLocFormat ---

    @Test
    void numGlyphsInflatedPastLocaSubstitutes() throws Exception {
        byte[] broken = mutatedGlyphs(5);
        assertTrue(TrueTypeSanity.structurallyBroken(broken));
        assertEquals(FontCheck.Verdict.SUBSTITUTE, verdict(broken));
    }

    @Test
    void numGlyphsDeflatedBelowLocaSubstitutes() throws Exception {
        byte[] broken = mutatedGlyphs(-3);
        assertTrue(TrueTypeSanity.structurallyBroken(broken));
        assertEquals(FontCheck.Verdict.SUBSTITUTE, verdict(broken));
    }

    @Test
    void locaDirectoryTruncatedSubstitutes() throws Exception {
        byte[] broken = liberationBytes();
        TTInfo info = ttInfo(broken);
        ByteBuffer.wrap(broken).putInt(tableAt(broken, "loca") + 12, (info.fmt == 0 ? 2 : 4) * 2);
        fixChecksums(broken);
        assertTrue(TrueTypeSanity.structurallyBroken(broken));
        assertEquals(FontCheck.Verdict.SUBSTITUTE, verdict(broken));
    }

    @Test
    void indexToLocFormatFlipSubstitutesAndDraws() throws Exception {
        byte[] broken = mutatedTables(t -> {
            int fmt = ttInfo(liberationBytes()).fmt;
            ByteBuffer.wrap(t.get("head")).putShort(50, (short) (1 - fmt));
        });
        assertTrue(TrueTypeSanity.structurallyBroken(broken));
        assertEquals(FontCheck.Verdict.SUBSTITUTE, verdict(broken));
        Path out = convertTt("format-flip", broken);
        assertEquals("AB", Converted.text(out).trim());
        assertTrue(ColourRenderingTest.dark(ColourRenderingTest.render(out))
                > ColourRenderingTest.dark(ColourRenderingTest.render(dir.resolve("format-flip.pdf"))),
                "substituted glyphs must draw more than the flipped original");
        VeraPdf.assertCompliant(out, PdfALevel.A2B);
    }

    @Test
    void indexToLocFormatInvalidIsInsane() throws Exception {
        // FontBox already refuses to load such a program ("unknown offset
        // format"), so this is judged at the byte level: sane() and the
        // structural cross-check both reject it before any verdict.
        byte[] broken = mutatedTables(t -> ByteBuffer.wrap(t.get("head")).putShort(50, (short) 2));
        assertFalse(TrueTypeSanity.sane(broken));
        assertTrue(TrueTypeSanity.structurallyBroken(broken));
    }

    @Test
    void locaNonMonotonicSubstitutes() throws Exception {
        // Entries 1 and 2 are equal in Liberation (empty space glyph), so
        // swapping neighbours would be a no-op: drop entry 2 below entry 1.
        byte[] broken = mutatedTables(t -> {
            TTInfo info = ttInfo(liberationBytes());
            byte[] loca = t.get("loca");
            if (info.fmt == 0) {
                ByteBuffer.wrap(loca).putShort(4, (short) ((ByteBuffer.wrap(loca).getShort(2) & 0xFFFF) - 1));
            } else {
                ByteBuffer.wrap(loca).putInt(8, ByteBuffer.wrap(loca).getInt(4) - 4);
            }
        });
        assertTrue(TrueTypeSanity.structurallyBroken(broken));
        assertEquals(FontCheck.Verdict.SUBSTITUTE, verdict(broken));
    }

    @Test
    void locaPastGlyfSubstitutes() throws Exception {
        byte[] broken = mutatedTables(t -> {
            TTInfo info = ttInfo(liberationBytes());
            byte[] loca = t.get("loca");
            if (info.fmt == 0) {
                ByteBuffer.wrap(loca).putShort(2 * info.glyphs, (short) ((info.glyflen + 512) / 2));
            } else {
                ByteBuffer.wrap(loca).putInt(4 * info.glyphs, info.glyflen + 512);
            }
        });
        assertTrue(TrueTypeSanity.structurallyBroken(broken));
        assertEquals(FontCheck.Verdict.SUBSTITUTE, verdict(broken));
    }

    // --- CFF: CharStrings INDEX damage ---

    @Test
    void validCffIsOk() throws Exception {
        assertEquals(FontCheck.Verdict.OK, cffVerdict(FontPrograms.cff("TestCff")));
        try (PDDocument d = new PDDocument()) {
            PDFont f = PDFontFactory.createFont(cidFont(d, FontPrograms.cidCff("TestCid")));
            assertEquals(FontCheck.Verdict.OK, FontCheck.check(f, Set.of(2, 3, 5), PdfALevel.A2B));
        }
    }

    @Test
    void cffOffSizeZeroSubstitutes() throws Exception {
        assertEquals(FontCheck.Verdict.SUBSTITUTE, cffVerdict(corruptCff("offsize0")));
    }

    @Test
    void cffCharStringsCountOneSubstitutes() throws Exception {
        assertEquals(FontCheck.Verdict.SUBSTITUTE, cffVerdict(corruptCff("count1")));
    }

    @Test
    void cffShiftedCharStringsSubstitutesAndDraws() throws Exception {
        Path out = convertCff("shift", corruptCff("shift"));
        assertEquals("AB", Converted.text(out).trim());
        assertTrue(ColourRenderingTest.dark(ColourRenderingTest.render(out)) > 100,
                "substituted glyphs must draw");
        VeraPdf.assertCompliant(out, PdfALevel.A2B);
    }

    @Test
    void cffNonMonotonicCharStringsSubstituteAndDraw() throws Exception {
        assertEquals(FontCheck.Verdict.SUBSTITUTE, cffVerdict(corruptCff("nonmono")));
        Path out = convertCff("nonmono", corruptCff("nonmono"));
        assertEquals("AB", Converted.text(out).trim());
        assertTrue(ColourRenderingTest.dark(ColourRenderingTest.render(out)) > 100,
                "substituted glyphs must draw");
    }

    @Test
    void cffLastOffsetPastProgramSubstitutes() throws Exception {
        assertEquals(FontCheck.Verdict.SUBSTITUTE, cffVerdict(corruptCff("lastpast")));
    }

    @Test
    void cffFirstOffsetNotOneSubstitutes() throws Exception {
        assertEquals(FontCheck.Verdict.SUBSTITUTE, cffVerdict(corruptCff("first2")));
    }

    @Test
    void cidCffCharStringsCountOneSubstitutes() throws Exception {
        try (PDDocument d = new PDDocument()) {
            PDFont f = PDFontFactory.createFont(cidFont(d, corruptCff("count1", FontPrograms.cidCff("TestCid"))));
            assertEquals(FontCheck.Verdict.SUBSTITUTE, FontCheck.check(f, Set.of(2, 3, 5), PdfALevel.A2B));
        }
    }

    // --- trio helpers: TrueType ---

    private FontCheck.Verdict verdict(byte[] program) throws Exception {
        try (PDDocument d = new PDDocument()) {
            PDTrueTypeFont f = PDTrueTypeFont.load(d, new ByteArrayInputStream(program), WinAnsiEncoding.INSTANCE);
            return FontCheck.check(f, Set.of(65, 66), PdfALevel.A2B);
        }
    }

    private Path convertTt(String name, byte[] program) throws Exception {
        Path in = dir.resolve(name + ".pdf");
        try (PDDocument d = new PDDocument()) {
            PDTrueTypeFont f = PDTrueTypeFont.load(d, new ByteArrayInputStream(program), WinAnsiEncoding.INSTANCE);
            PDPage p = Samples.page(d);
            try (PDPageContentStream cs = new PDPageContentStream(d, p)) {
                Samples.text(cs, f, 36, 72, 700, "AB");
            }
            d.save(in.toFile());
        }
        Path out = dir.resolve(name + "-out.pdf");
        PdfToPdfA.convert(in, out, PdfToPdfA.Options.defaults().level(PdfALevel.A2B));
        return out;
    }

    // --- trio helpers: CFF ---

    private FontCheck.Verdict cffVerdict(byte[] program) throws Exception {
        try (PDDocument d = new PDDocument()) {
            PDFont f = PDFontFactory.createFont(cffFont(d, program));
            return FontCheck.check(f, Set.of(65, 66), PdfALevel.A2B);
        }
    }

    private Path convertCff(String name, byte[] program) throws Exception {
        Path in = dir.resolve("cff-" + name + ".pdf");
        try (PDDocument d = new PDDocument()) {
            PDPage p = Samples.page(d);
            PDResources res = new PDResources();
            res.put(COSName.getPDFName("T"), PDFontFactory.createFont(cffFont(d, program)));
            p.setResources(res);
            Samples.raw(p, d, "BT /T 40 Tf 50 700 Td (AB) Tj ET");
            d.save(in.toFile());
        }
        Path out = dir.resolve("cff-" + name + "-out.pdf");
        PdfToPdfA.convert(in, out, PdfToPdfA.Options.defaults().level(PdfALevel.A2B));
        return out;
    }

    private static COSDictionary cffFont(PDDocument d, byte[] program) throws Exception {
        COSStream file = d.getDocument().createCOSStream();
        try (OutputStream o = file.createOutputStream(COSName.FLATE_DECODE)) {
            o.write(program);
        }
        file.setItem(COSName.SUBTYPE, COSName.getPDFName("Type1C"));
        COSDictionary f = new COSDictionary();
        f.setItem(COSName.TYPE, COSName.FONT);
        f.setItem(COSName.SUBTYPE, COSName.TYPE1);
        f.setName(COSName.BASE_FONT, "TestCff");
        f.setItem(COSName.ENCODING, COSName.WIN_ANSI_ENCODING);
        f.setInt(COSName.FIRST_CHAR, 32);
        f.setInt(COSName.LAST_CHAR, 255);
        COSArray w = new COSArray();
        for (int c = 32; c <= 255; c++) {
            String g = WinAnsiEncoding.INSTANCE.getName(c);
            w.add(COSInteger.get(FontPrograms.NAMES.contains(g) ? FontPrograms.width("Aacute".equals(g) ? "A" : g) : 0));
        }
        f.setItem(COSName.WIDTHS, w);
        PDFontDescriptor fd = new PDFontDescriptor(new COSDictionary());
        fd.setFontName("TestCff");
        fd.setFlags(32);
        fd.setFontBoundingBox(new PDRectangle(0, -10, 900, 770));
        fd.setItalicAngle(0);
        fd.setAscent(760);
        fd.setDescent(-10);
        fd.setCapHeight(700);
        fd.setStemV(80);
        fd.getCOSObject().setItem(COSName.FONT_FILE3, file);
        f.setItem(COSName.FONT_DESC, fd.getCOSObject());
        return f;
    }

    private static COSDictionary cidFont(PDDocument d, byte[] program) throws Exception {
        COSStream file = d.getDocument().createCOSStream();
        try (OutputStream o = file.createOutputStream(COSName.FLATE_DECODE)) {
            o.write(program);
        }
        file.setItem(COSName.SUBTYPE, COSName.getPDFName("CIDFontType0C"));
        PDFontDescriptor fd = new PDFontDescriptor(new COSDictionary());
        fd.setFontName("TestCid");
        fd.setFlags(4);
        fd.setFontBoundingBox(new PDRectangle(0, -10, 900, 770));
        fd.setItalicAngle(0);
        fd.setAscent(760);
        fd.setDescent(-10);
        fd.setCapHeight(700);
        fd.setStemV(80);
        fd.getCOSObject().setItem(COSName.FONT_FILE3, file);
        COSDictionary cid = new COSDictionary();
        cid.setItem(COSName.TYPE, COSName.FONT);
        cid.setItem(COSName.SUBTYPE, COSName.CID_FONT_TYPE0);
        cid.setName(COSName.BASE_FONT, "TestCid");
        COSDictionary info = new COSDictionary();
        info.setString(COSName.REGISTRY, "Adobe");
        info.setString(COSName.ORDERING, "Identity");
        info.setInt(COSName.SUPPLEMENT, 0);
        cid.setItem(COSName.CIDSYSTEMINFO, info);
        cid.setItem(COSName.FONT_DESC, fd.getCOSObject());
        cid.setInt(COSName.DW, 500);
        COSDictionary t0 = new COSDictionary();
        t0.setItem(COSName.TYPE, COSName.FONT);
        t0.setItem(COSName.SUBTYPE, COSName.TYPE0);
        t0.setName(COSName.BASE_FONT, "TestCid");
        t0.setItem(COSName.ENCODING, COSName.IDENTITY_H);
        COSArray kids = new COSArray();
        kids.add(cid);
        t0.setItem(COSName.DESCENDANT_FONTS, kids);
        return t0;
    }

    // --- font program mutation helpers (in code only) ---

    record TTInfo(int fmt, int glyphs, int glyflen, int localen) {}

    private static TTInfo ttInfo(byte[] ttf) {
        Map<String, byte[]> t = tables(ttf);
        int fmt = ByteBuffer.wrap(t.get("head")).getShort(50) & 0xFFFF;
        int glyphs = ByteBuffer.wrap(t.get("maxp")).getShort(4) & 0xFFFF;
        return new TTInfo(fmt, glyphs, t.get("glyf").length, t.get("loca").length);
    }

    private static byte[] liberationBytes() throws Exception {
        try (InputStream in = PDDocument.class.getResourceAsStream(
                "/org/apache/pdfbox/resources/ttf/LiberationSans-Regular.ttf")) {
            return in.readAllBytes();
        }
    }

    private static Map<String, byte[]> tables(byte[] ttf) {
        ByteBuffer buf = ByteBuffer.wrap(ttf);
        int n = buf.getShort(4) & 0xFFFF;
        Map<String, byte[]> out = new TreeMap<>();
        for (int i = 0; i < n; i++) {
            int at = 12 + 16 * i;
            String tag = new String(ttf, at, 4, StandardCharsets.ISO_8859_1);
            int off = buf.getInt(at + 8);
            int len = buf.getInt(at + 12);
            byte[] t = new byte[len];
            System.arraycopy(ttf, off, t, 0, len);
            out.put(tag, t);
        }
        return out;
    }

    private static int tableAt(byte[] ttf, String tag) {
        ByteBuffer buf = ByteBuffer.wrap(ttf);
        int n = buf.getShort(4) & 0xFFFF;
        for (int i = 0; i < n; i++) {
            int at = 12 + 16 * i;
            if (new String(ttf, at, 4, StandardCharsets.ISO_8859_1).equals(tag)) return at;
        }
        throw new IllegalArgumentException(tag);
    }

    private static int tableOff(byte[] ttf, String tag) {
        return ByteBuffer.wrap(ttf).getInt(tableAt(ttf, tag) + 8);
    }

    interface Mut {
        void run(Map<String, byte[]> t) throws Exception;
    }

    private static byte[] mutatedTables(Mut m) throws Exception {
        Map<String, byte[]> base = tables(liberationBytes());
        TreeMap<String, byte[]> t = new TreeMap<>();
        base.forEach((k, v) -> t.put(k, v.clone()));
        m.run(t);
        // Zero the copied adjustment first (the head checksum counts it as zero),
        // then Sfnt.write recomputes directory checksums and the adjustment.
        ByteBuffer.wrap(t.get("head")).putInt(8, 0);
        return Sfnt.write(t);
    }

    private static byte[] mutatedGlyphs(int delta) throws Exception {
        TTInfo info = ttInfo(liberationBytes());
        return mutatedTables(t -> ByteBuffer.wrap(t.get("maxp")).putShort(4, (short) (info.glyphs + delta)));
    }

    private static void fixChecksums(byte[] b) {
        ByteBuffer buf = ByteBuffer.wrap(b);
        int n = buf.getShort(4) & 0xFFFF;
        int headOff = -1;
        for (int i = 0; i < n; i++) {
            int at = 12 + 16 * i;
            String tag = new String(b, at, 4, StandardCharsets.ISO_8859_1);
            int off = buf.getInt(at + 8);
            int len = buf.getInt(at + 12);
            byte[] data = java.util.Arrays.copyOfRange(b, off, off + ByteBuffer.wrap(b).getInt(at + 12));
            if (tag.equals("head")) {
                headOff = off;
                ByteBuffer.wrap(data).putInt(8, 0);
            }
            buf.putInt(at + 4, (int) Sfnt.checksum(data));
        }
        if (headOff >= 0) {
            buf.putInt(headOff + 8, 0);
            long adjust = (0xB1B0AFBAL - Sfnt.checksum(b)) & 0xFFFFFFFFL;
            buf.putInt(headOff + 8, (int) adjust);
        }
    }

    private static byte[] corruptCff(String mode) {
        return corruptCff(mode, FontPrograms.cff("TestCff"));
    }

    private static byte[] corruptCff(String mode, byte[] program) {
        byte[] b = program.clone();
        int at = charStringsAt(b);
        int count = ((b[at] & 0xFF) << 8) | (b[at + 1] & 0xFF);
        int offSize = b[at + 2] & 0xFF;
        java.util.function.IntUnaryOperator readOff = i -> {
            int p = at + 3 + i * offSize, v = 0;
            for (int k = 0; k < offSize; k++) v = (v << 8) | (b[p + k] & 0xFF);
            return v;
        };
        java.util.function.BiConsumer<Integer, Integer> writeOff = (i, value) -> {
            int p = at + 3 + i * offSize;
            int v = value;
            for (int k = offSize - 1; k >= 0; k--) { b[p + k] = (byte) v; v >>= 8; }
        };
        switch (mode) {
            case "count1" -> { b[at] = 0; b[at + 1] = 1; }
            case "offsize0" -> b[at + 2] = 0;
            case "shift" -> {
                for (int i = 1; i <= count; i++) writeOff.accept(i, readOff.applyAsInt(i) + 1);
            }
            case "nonmono" -> {
                int v1 = readOff.applyAsInt(1), v2 = readOff.applyAsInt(2);
                writeOff.accept(1, v2); writeOff.accept(2, v1);
            }
            case "lastpast" -> writeOff.accept(count, readOff.applyAsInt(count) + 5000);
            case "first2" -> writeOff.accept(0, 2);
            default -> throw new IllegalArgumentException(mode);
        }
        return b;
    }

    private static int indexSpan(byte[] d, int at) {
        int count = ((d[at] & 0xFF) << 8) | (d[at + 1] & 0xFF);
        if (count == 0) return 2;
        int offSize = d[at + 2] & 0xFF;
        int lastAt = at + 3 + count * offSize;
        int last = 0;
        for (int k = 0; k < offSize; k++) last = (last << 8) | (d[lastAt + k] & 0xFF);
        return 3 + (count + 1) * offSize + (last - 1);
    }

    private static int charStringsAt(byte[] d) {
        int pos = d[2] & 0xFF;
        pos += indexSpan(d, pos);
        int count = ((d[pos] & 0xFF) << 8) | (d[pos + 1] & 0xFF);
        int offSize = d[pos + 2] & 0xFF;
        int dataStart = pos + 3 + (count + 1) * offSize;
        int first = 0;
        for (int k = 0; k < offSize; k++) first = (first << 8) | (d[pos + 3 + k] & 0xFF);
        int i = dataStart + first - 1;
        int end = i + 4000;
        List<Long> operands = new ArrayList<>();
        while (i < end) {
            int b = d[i] & 0xFF;
            if (b == 12) { i += 2; operands.clear(); }
            else if (b <= 21) {
                i++;
                if (b == 17) return operands.get(operands.size() - 1).intValue();
                operands.clear();
            } else if (b == 28) {
                operands.add((long) (short) (((d[i + 1] & 0xFF) << 8) | (d[i + 2] & 0xFF))); i += 3;
            } else if (b == 29 || b == 255) {
                operands.add(((d[i + 1] & 0xFFL) << 24) | ((d[i + 2] & 0xFFL) << 16) | ((d[i + 3] & 0xFFL) << 8)
                        | (d[i + 4] & 0xFFL)); i += 5;
            } else if (b == 30) {
                i++;
                boolean done = false;
                while (!done && i < end) {
                    int hi = (d[i] & 0xFF) >> 4, lo = d[i] & 0xF; i++;
                    done = hi == 15 || lo == 15;
                }
                operands.add(0L);
            } else if (b >= 32 && b <= 246) { operands.add((long) (b - 139)); i++; }
            else if (b >= 247 && b <= 250) { operands.add((long) ((b - 247) * 256 + (d[i + 1] & 0xFF) + 108)); i += 2; }
            else { operands.add((long) (-(b - 251) * 256 - (d[i + 1] & 0xFF) - 108)); i += 2; }
        }
        throw new IllegalStateException("no CharStrings op");
    }
}

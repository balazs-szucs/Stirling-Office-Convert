package stirling.software.officeconvert.pdfa;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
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

import org.apache.fontbox.ttf.TrueTypeFont;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSInteger;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDFontDescriptor;
import org.apache.pdfbox.pdmodel.font.PDFontFactory;
import org.apache.pdfbox.pdmodel.font.PDTrueTypeFont;
import org.apache.pdfbox.pdmodel.font.encoding.WinAnsiEncoding;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.Test;

/**
 * Embedded-but-broken subset programs: the cmap and metrics still claim a used
 * glyph, but the outline bytes are gone (empty glyf slot, a CharStrings INDEX
 * with the wrong count, offsets shifted off the buffer, loca running past
 * glyf). Strict readers draw nothing for such text while extraction keeps
 * working, so the check must not pass them through as embedded.
 */
class BrokenEmbeddedFontTest {

    @TempDir
    Path dir;

    // --- TrueType: used glyph with an empty glyf slot ---

    @Test
    void usedGlyphWithEmptyGlyfSubstitutesInsteadOfStayingBlank() throws Exception {
        byte[] broken = emptyGlyph(liberationBytes(), "B");
        Path in = dir.resolve("empty-glyf.pdf");
        try (PDDocument d = new PDDocument()) {
            PDTrueTypeFont f = PDTrueTypeFont.load(d, new ByteArrayInputStream(broken), WinAnsiEncoding.INSTANCE);
            assertEquals(FontCheck.Verdict.SUBSTITUTE, FontCheck.check(f, Set.of(65, 66), PdfALevel.A2B));
            PDPage p = Samples.page(d);
            try (PDPageContentStream cs = new PDPageContentStream(d, p)) {
                Samples.text(cs, f, 36, 72, 700, "AB");
            }
            d.save(in.toFile());
        }
        Path out = dir.resolve("empty-glyf-out.pdf");
        PdfToPdfA.convert(in, out, PdfToPdfA.Options.defaults().level(PdfALevel.A2B));
        assertEquals("AB", Converted.text(out).trim());
        assertTrue(ColourRenderingTest.dark(ColourRenderingTest.render(out))
                > ColourRenderingTest.dark(ColourRenderingTest.render(in)), "B must be drawn after substitution");
        VeraPdf.assertCompliant(out, PdfALevel.A2B);
    }

    @Test
    void invisibleRenderMode3BrokenFontIsNotSubstituted() throws Exception {
        // OCR text under render mode 3 is never drawn, so the missing outline cannot blank visible
        // text: the font (and its mapping) is kept exactly as embedded instead of being substituted.
        byte[] broken = emptyGlyph(liberationBytes(), "B");
        Path in = dir.resolve("invisible-empty-glyf.pdf");
        try (PDDocument d = new PDDocument()) {
            PDTrueTypeFont f = PDTrueTypeFont.load(d, new ByteArrayInputStream(broken), WinAnsiEncoding.INSTANCE);
            assertEquals(FontCheck.Verdict.SUBSTITUTE, FontCheck.check(f, Set.of(65, 66), PdfALevel.A2B));
            PDPage p = Samples.page(d);
            PDResources res = new PDResources();
            res.put(COSName.getPDFName("F1"), f);
            p.setResources(res);
            Samples.raw(p, d, "BT /F1 36 Tf 3 Tr 72 700 Td (AB) Tj ET");
            d.save(in.toFile());
        }
        Path out = dir.resolve("invisible-empty-glyf-out.pdf");
        PdfToPdfA.convert(in, out, PdfToPdfA.Options.defaults().level(PdfALevel.A2B));
        assertEquals("AB", Converted.text(out).trim());
        boolean found = false;
        try (PDDocument d = Loader.loadPDF(out.toFile())) {
            for (COSName name : d.getPage(0).getResources().getFontNames()) {
                PDFont f = d.getPage(0).getResources().getFont(name);
                if (f instanceof PDTrueTypeFont) {
                    found = true;
                    assertEquals(FontCheck.Verdict.SUBSTITUTE, FontCheck.check(f, Set.of(65, 66), PdfALevel.A2B),
                            "the broken program must be kept, not swapped for a library font");
                }
            }
        }
        assertTrue(found, "output font found");
    }

    @Test
    void renderMode3OnlyUseIsInvisibleOnlyAndMixedUseIsNot() throws Exception {
        assertTrue(invisibleOnly("BT /F1 36 Tf 3 Tr 72 700 Td (AB) Tj ET"));
        assertFalse(invisibleOnly("BT /F1 36 Tf 72 700 Td (AB) Tj ET"));
        assertFalse(invisibleOnly("BT /F1 36 Tf 3 Tr 72 700 Td (AB) Tj ET "
                + "BT /F1 36 Tf 0 Tr 72 640 Td (AB) Tj ET"));
        // q/Q restores the render mode in force before the save.
        assertFalse(invisibleOnly("q BT /F1 36 Tf 3 Tr 72 700 Td (AB) Tj ET Q "
                + "BT /F1 36 Tf 72 640 Td (AB) Tj ET"));
    }

    private boolean invisibleOnly(String content) throws Exception {
        Path in = dir.resolve("mode" + content.hashCode() + ".pdf");
        try (PDDocument d = new PDDocument()) {
            PDTrueTypeFont f = PDTrueTypeFont.load(d, new ByteArrayInputStream(liberationBytes()),
                    WinAnsiEncoding.INSTANCE);
            PDPage p = Samples.page(d);
            PDResources res = new PDResources();
            res.put(COSName.getPDFName("F1"), f);
            p.setResources(res);
            Samples.raw(p, d, content);
            d.save(in.toFile());
        }
        try (PDDocument d = Loader.loadPDF(in.toFile())) {
            FontUsage usage = new FontUsage();
            ContentFixer.run(ContentGraph.of(d), PdfALevel.A2B, new Report(), usage, new DeviceColours());
            COSDictionary font = d.getPage(0).getResources().getFont(COSName.getPDFName("F1")).getCOSObject();
            return usage.invisibleOnly(font);
        }
    }

    @Test
    void emptySpaceGlyphStaysEmbedded() throws Exception {
        // Space legitimately has no outline; only used non-space glyphs count.
        try (PDDocument d = new PDDocument()) {
            PDTrueTypeFont f = PDTrueTypeFont.load(d, new ByteArrayInputStream(liberationBytes()),
                    WinAnsiEncoding.INSTANCE);
            assertEquals(FontCheck.Verdict.OK, FontCheck.check(f, Set.of(32, 65), PdfALevel.A2B));
        }
    }

    @Test
    void locaRunningPastGlyfIsInsane() throws Exception {
        byte[] good = liberationBytes();
        assertTrue(TrueTypeSanity.sane(good));
        assertFalse(TrueTypeSanity.sane(locaPastGlyf(good)));
    }

    // --- CFF: CharStrings INDEX damage ---

    @Test
    void cffWithCountOneCharStringsSubstitutes() throws Exception {
        byte[] broken = corruptCharStrings(FontPrograms.cff("TestCff"), "count1");
        Path in = cffDoc("count1.pdf", broken, "BT /T 40 Tf 50 700 Td (AB) Tj ET");
        Path out = dir.resolve("count1-out.pdf");
        PdfToPdfA.convert(in, out, PdfToPdfA.Options.defaults().level(PdfALevel.A2B));
        assertEquals("AB", Converted.text(out).trim());
        assertTrue(ColourRenderingTest.dark(ColourRenderingTest.render(out)) > 100,
                "substituted glyphs must draw");
        VeraPdf.assertCompliant(out, PdfALevel.A2B);
    }

    @Test
    void cffWithShiftedCharStringsDoesNotAbortConversion() throws Exception {
        byte[] broken = corruptCharStrings(FontPrograms.cff("TestCff"), "shift");
        Path in = cffDoc("shift.pdf", broken, "BT /T 40 Tf 50 700 Td (AB) Tj ET");
        Path out = dir.resolve("shift-out.pdf");
        PdfToPdfA.convert(in, out, PdfToPdfA.Options.defaults().level(PdfALevel.A2B));
        assertEquals("AB", Converted.text(out).trim());
        assertTrue(ColourRenderingTest.dark(ColourRenderingTest.render(out)) > 100,
                "substituted glyphs must draw");
        VeraPdf.assertCompliant(out, PdfALevel.A2B);
    }

    @Test
    void cidCffWithCountOneCharStringsSubstitutes() throws Exception {
        byte[] broken = corruptCharStrings(FontPrograms.cidCff("TestCid"), "count1");
        try (PDDocument d = new PDDocument()) {
            PDFont f = PDFontFactory.createFont(cidFont(d, broken));
            assertEquals(FontCheck.Verdict.SUBSTITUTE, FontCheck.check(f, Set.of(2, 3, 5), PdfALevel.A2B));
        }
    }

    // --- fixture builders ---

    private Path cffDoc(String name, byte[] program, String content) throws Exception {
        Path in = dir.resolve(name);
        try (PDDocument d = new PDDocument()) {
            PDPage p = Samples.page(d);
            PDResources res = new PDResources();
            res.put(COSName.getPDFName("T"), PDFontFactory.createFont(cffFont(d, program)));
            p.setResources(res);
            Samples.raw(p, d, content);
            d.save(in.toFile());
        }
        return in;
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
        fd.setFontBoundingBox(new org.apache.pdfbox.pdmodel.common.PDRectangle(0, -10, 900, 770));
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
        fd.setFontBoundingBox(new org.apache.pdfbox.pdmodel.common.PDRectangle(0, -10, 900, 770));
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

    private static byte[] assemble(Map<String, byte[]> tables) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        DataOutputStream o = new DataOutputStream(out);
        o.writeInt(0x00010000);
        o.writeShort(tables.size());
        o.writeShort(0);
        o.writeShort(0);
        o.writeShort(0);
        int offset = 12 + 16 * tables.size();
        for (Map.Entry<String, byte[]> e : tables.entrySet()) {
            o.writeBytes(e.getKey());
            o.writeInt(0);
            o.writeInt(offset);
            o.writeInt(e.getValue().length);
            offset += (e.getValue().length + 3) & ~3;
        }
        for (byte[] t : tables.values()) {
            o.write(t);
            o.write(new byte[((t.length + 3) & ~3) - t.length]);
        }
        o.flush();
        return out.toByteArray();
    }

    /** Zero-length glyf slot for one glyph; cmap and hmtx still claim it. */
    private static byte[] emptyGlyph(byte[] ttf, String glyphName) throws Exception {
        TrueTypeFont font = Samples.liberation();
        int gid = font.nameToGID(glyphName);
        Map<String, byte[]> t = tables(ttf);
        byte[] glyf = t.get("glyf");
        byte[] loca = t.get("loca");
        long[] offs = font.getIndexToLocation().getOffsets();
        int from = (int) offs[gid];
        int to = (int) offs[gid + 1];
        int removed = to - from;
        byte[] slim = new byte[glyf.length - removed];
        System.arraycopy(glyf, 0, slim, 0, from);
        System.arraycopy(glyf, to, slim, from, glyf.length - to);
        t.put("glyf", slim);
        ByteBuffer lb = ByteBuffer.wrap(loca);
        boolean shortFormat = (ByteBuffer.wrap(t.get("head")).getShort(50) & 0xFFFF) == 0;
        for (int g = gid + 1; g < offs.length; g++) {
            if (shortFormat) {
                lb.putShort(2 * g, (short) ((offs[g] - removed) / 2));
            } else {
                lb.putInt(4 * g, (int) (offs[g] - removed));
            }
        }
        t.put("loca", loca);
        return assemble(t);
    }

    private static byte[] locaPastGlyf(byte[] ttf) throws Exception {
        Map<String, byte[]> t = tables(ttf);
        byte[] loca = t.get("loca");
        boolean shortFormat = (ByteBuffer.wrap(t.get("head")).getShort(50) & 0xFFFF) == 0;
        int last = loca.length / (shortFormat ? 2 : 4) - 1;
        int past = t.get("glyf").length + 512;
        if (shortFormat) {
            past = (past / 2) * 2;
            ByteBuffer.wrap(loca).putShort(2 * last, (short) (past / 2));
        } else {
            ByteBuffer.wrap(loca).putInt(4 * last, past);
        }
        t.put("loca", loca);
        return assemble(t);
    }

    // --- CFF CharStrings INDEX location and damage ---

    private static int indexSpan(byte[] d, int at) {
        int count = ((d[at] & 0xFF) << 8) | (d[at + 1] & 0xFF);
        if (count == 0) {
            return 2;
        }
        int offSize = d[at + 2] & 0xFF;
        int lastAt = at + 3 + count * offSize;
        int last = 0;
        for (int k = 0; k < offSize; k++) {
            last = (last << 8) | (d[lastAt + k] & 0xFF);
        }
        return 3 + (count + 1) * offSize + (last - 1);
    }

    private static int charStringsAt(byte[] d) {
        int pos = d[2] & 0xFF;
        pos += indexSpan(d, pos);
        int count = ((d[pos] & 0xFF) << 8) | (d[pos + 1] & 0xFF);
        int offSize = d[pos + 2] & 0xFF;
        int dataStart = pos + 3 + (count + 1) * offSize;
        int first = 0;
        int second = 0;
        for (int k = 0; k < offSize; k++) {
            first = (first << 8) | (d[pos + 3 + k] & 0xFF);
            second = (second << 8) | (d[pos + 3 + offSize + k] & 0xFF);
        }
        int i = dataStart + first - 1;
        int end = i + (second - first);
        List<Long> operands = new ArrayList<>();
        while (i < end) {
            int b = d[i] & 0xFF;
            if (b == 12) {
                i += 2;
                operands.clear();
            } else if (b <= 21) {
                i++;
                if (b == 17) {
                    return operands.get(operands.size() - 1).intValue();
                }
                operands.clear();
            } else if (b == 28) {
                operands.add((long) (short) (((d[i + 1] & 0xFF) << 8) | (d[i + 2] & 0xFF)));
                i += 3;
            } else if (b == 29 || b == 255) {
                operands.add(((d[i + 1] & 0xFFL) << 24) | ((d[i + 2] & 0xFFL) << 16) | ((d[i + 3] & 0xFFL) << 8)
                        | (d[i + 4] & 0xFFL));
                i += 5;
            } else if (b == 30) {
                i++;
                boolean done = false;
                while (!done && i < end) {
                    int hi = (d[i] & 0xFF) >> 4;
                    int lo = d[i] & 0xF;
                    i++;
                    done = hi == 15 || lo == 15;
                }
                operands.add(0L);
            } else if (b >= 32 && b <= 246) {
                operands.add((long) (b - 139));
                i++;
            } else if (b >= 247 && b <= 250) {
                operands.add((long) ((b - 247) * 256 + (d[i + 1] & 0xFF) + 108));
                i += 2;
            } else {
                operands.add((long) (-(b - 251) * 256 - (d[i + 1] & 0xFF) - 108));
                i += 2;
            }
        }
        throw new IllegalStateException("no CharStrings operator in Top DICT");
    }

    private static byte[] corruptCharStrings(byte[] program, String mode) {
        byte[] b = program.clone();
        int at = charStringsAt(b);
        int count = ((b[at] & 0xFF) << 8) | (b[at + 1] & 0xFF);
        int offSize = b[at + 2] & 0xFF;
        if (mode.equals("count1")) {
            b[at] = 0;
            b[at + 1] = 1;
        } else if (mode.equals("shift")) {
            for (int i = 1; i <= count; i++) {
                int p = at + 3 + i * offSize;
                int v = 0;
                for (int k = 0; k < offSize; k++) {
                    v = (v << 8) | (b[p + k] & 0xFF);
                }
                v++;
                for (int k = offSize - 1; k >= 0; k--) {
                    b[p + k] = (byte) v;
                    v >>= 8;
                }
            }
        } else {
            throw new IllegalArgumentException(mode);
        }
        return b;
    }
}

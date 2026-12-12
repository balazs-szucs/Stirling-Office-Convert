package stirling.software.officeconvert.pdfa;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.ByteBuffer;
import java.util.List;
import java.util.TreeMap;

import org.apache.fontbox.ttf.TTFParser;
import org.apache.fontbox.ttf.TrueTypeFont;
import org.apache.pdfbox.io.RandomAccessReadBuffer;
import org.junit.jupiter.api.Test;

class SfntRepairLocaTest {

    private static TreeMap<String, byte[]> tables(TrueTypeFont lib) throws Exception {
        TreeMap<String, byte[]> tables = new TreeMap<>();
        for (String tag : List.of("glyf", "loca", "head", "hhea", "hmtx", "maxp", "cmap", "post", "name", "OS/2")) {
            if (lib.getTableMap().get(tag) != null) {
                tables.put(tag, lib.getTableBytes(lib.getTableMap().get(tag)));
            }
        }
        return tables;
    }

    private static long lastLoca(TrueTypeFont font) throws Exception {
        TrueTypeFont parsed = font;
        byte[] loca = parsed.getTableBytes(parsed.getTableMap().get("loca"));
        byte[] head = parsed.getTableBytes(parsed.getTableMap().get("head"));
        boolean longOffsets = ByteBuffer.wrap(head).getShort(50) == 1;
        int glyphs = parsed.getNumberOfGlyphs();
        ByteBuffer b = ByteBuffer.wrap(loca);
        return longOffsets ? b.getInt(glyphs * 4) & 0xFFFFFFFFL : (b.getShort(glyphs * 2) & 0xFFFFL) * 2L;
    }

    private static TrueTypeFont parse(byte[] ttf) throws Exception {
        return new TTFParser().parse(new RandomAccessReadBuffer(ttf));
    }

    private static long locaTableEntry(byte[] sfnt, int index) {
        ByteBuffer in = ByteBuffer.wrap(sfnt);
        int count = in.getShort(4) & 0xFFFF;
        for (int i = 0; i < count; i++) {
            int at = 12 + 16 * i;
            String tag = new String(sfnt, at, 4, java.nio.charset.StandardCharsets.ISO_8859_1);
            if ("loca".equals(tag)) {
                int offset = in.getInt(at + 8);
                return in.getShort(offset + index * 2) & 0xFFFFL;
            }
        }
        throw new AssertionError("no loca table");
    }

    private static byte[] breakLastLoca(TreeMap<String, byte[]> tables, int glyphs, boolean longOffsets) {
        byte[] loca = tables.get("loca").clone();
        ByteBuffer b = ByteBuffer.wrap(loca);
        if (longOffsets) {
            b.putInt(glyphs * 4, 0);
        } else {
            b.putShort(glyphs * 2, (short) 0);
        }
        tables.put("loca", loca);
        return Sfnt.write(tables);
    }

    @Test
    void aFinalLocaEntryOfZeroIsRepairedToTheEndOfGlyf() throws Exception {
        try (TrueTypeFont lib = Samples.liberation()) {
            TreeMap<String, byte[]> tables = tables(lib);
            int glyphs = lib.getNumberOfGlyphs();
            boolean longOffsets = ByteBuffer.wrap(tables.get("head")).getShort(50) == 1;
            byte[] broken = breakLastLoca(tables, glyphs, longOffsets);
            assertTrue(SfntRepair.locaEndBroken(broken));
            byte[] fixed = SfntRepair.repair(broken);
            try (TrueTypeFont parsed = parse(fixed)) {
                assertEquals(tables.get("glyf").length, lastLoca(parsed));
            }
            assertFalse(SfntRepair.locaEndBroken(fixed));
        }
    }

    @Test
    void aSaneFinalLocaEntryIsLeftAlone() throws Exception {
        try (TrueTypeFont lib = Samples.liberation()) {
            byte[] sane = Sfnt.write(tables(lib));
            assertFalse(SfntRepair.locaEndBroken(sane));
            long before = lastLoca(lib);
            try (TrueTypeFont parsed = parse(SfntRepair.repair(sane))) {
                assertEquals(before, lastLoca(parsed));
            }
        }
    }

    @Test
    void offsetsOutOfOrderBeforeTheLastAreNotRepaired() throws Exception {
        try (TrueTypeFont lib = Samples.liberation()) {
            TreeMap<String, byte[]> tables = tables(lib);
            byte[] loca = tables.get("loca").clone();
            ByteBuffer b = ByteBuffer.wrap(loca);
            b.putInt(4, b.getInt(8) + 8);
            b.putInt(lib.getNumberOfGlyphs() * 4, 0);
            tables.put("loca", loca);
            byte[] broken = Sfnt.write(tables);
            assertFalse(SfntRepair.locaEndBroken(broken));
            try (TrueTypeFont parsed = parse(SfntRepair.repair(broken))) {
                assertEquals(0, lastLoca(parsed));
            }
        }
    }

    @Test
    void theCheckerReadsShortOffsets() throws Exception {
        byte[] glyf = new byte[90];
        byte[] loca = new byte[8];
        ByteBuffer lb = ByteBuffer.wrap(loca);
        lb.putShort(0, (short) 0).putShort(2, (short) 15).putShort(4, (short) 30).putShort(6, (short) 0);
        byte[] head = new byte[54];
        ByteBuffer.wrap(head).putShort(50, (short) 0);
        byte[] maxp = new byte[6];
        ByteBuffer.wrap(maxp).putShort(4, (short) 3);
        TreeMap<String, byte[]> tables = new TreeMap<>();
        tables.put("glyf", glyf);
        tables.put("loca", loca);
        tables.put("head", head);
        tables.put("maxp", maxp);
        byte[] post = new byte[32];
        ByteBuffer.wrap(post).putInt(0, 0x00030000);
        tables.put("post", post);
        tables.put("name", new byte[] {0, 0, 0, 0, 0, 6});
        byte[] broken = Sfnt.write(tables);
        assertTrue(SfntRepair.locaEndBroken(broken));
        assertEquals(90, locaTableEntry(SfntRepair.repair(broken), 3) * 2L);
        ByteBuffer.wrap(loca).putShort(6, (short) 45);
        assertFalse(SfntRepair.locaEndBroken(Sfnt.write(tables)));
    }
}

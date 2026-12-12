package stirling.software.officeconvert.fonts;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import org.apache.fontbox.cff.CFFStandardString;
import org.junit.jupiter.api.Test;

class CffSubsetTest {

    private static byte[] num(int v) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        CffCodec.writeShortInt(o, v);
        return o.toByteArray();
    }

    private static byte[] concat(byte[]... parts) {
        return CffCodec.concat(parts);
    }

    private static byte[] box(int w, int x, int y, int bw, int bh) {
        return concat(num(w), num(x), num(y), new byte[] {21}, num(bw), num(0), new byte[] {5}, num(0), num(bh),
                new byte[] {5}, num(-bw), num(0), new byte[] {5}, num(0), num(-bh), new byte[] {5},
                new byte[] {14});
    }

    private static int sid(String name) {
        for (int i = 0; i < 391; i++) {
            if (name.equals(CFFStandardString.getName(i))) {
                return i;
            }
        }
        throw new IllegalArgumentException(name);
    }

    private static byte[] top(int charset, int charstrings, int privateSize, int privateAt) {
        return concat(num(0), num(-10), num(900), num(760), new byte[] {5}, CffCodec.int5(charset),
                new byte[] {15}, CffCodec.int5(charstrings), new byte[] {17}, CffCodec.int5(privateSize),
                CffCodec.int5(privateAt), new byte[] {18});
    }

    private static byte[] nestedSeacCff() throws Exception {
        List<String> names = List.of("A", "E", "AE", "acute", "B");
        byte[][] glyphs = {
                concat(num(250), new byte[] {14}),
                box(600, 0, 0, 500, 700),
                box(600, 600, 0, 500, 700),
                concat(num(600), num(0), num(0), num(65), num(69), new byte[] {14}),
                box(300, 100, 800, 150, 150),
                concat(num(600), num(0), num(0), num(225), num(194), new byte[] {14}),
        };
        byte[] name = CffCodec.index(List.of("TestNested".getBytes(StandardCharsets.ISO_8859_1)));
        byte[] strings = CffCodec.index(List.of());
        byte[] gsubrs = CffCodec.index(List.of());
        ByteArrayOutputStream charset = new ByteArrayOutputStream();
        charset.write(0);
        for (String g : names) {
            int s = sid(g);
            charset.write(s >> 8);
            charset.write(s);
        }
        byte[] charstrings = CffCodec.index(List.of(glyphs));
        byte[] priv = concat(num(0), new byte[] {20}, num(0), new byte[] {21});
        byte[] probe = CffCodec.index(List.of(top(0, 0, 0, 0)));
        int charsetAt = 4 + name.length + probe.length + strings.length + gsubrs.length;
        int charstringsAt = charsetAt + charset.size();
        int privateAt = charstringsAt + charstrings.length;
        byte[] topIndex = CffCodec.index(List.of(top(charsetAt, charstringsAt, priv.length, privateAt)));
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.writeBytes(new byte[] {1, 0, 4, 4});
        o.writeBytes(name);
        o.writeBytes(topIndex);
        o.writeBytes(strings);
        o.writeBytes(gsubrs);
        o.writeBytes(charset.toByteArray());
        o.writeBytes(charstrings);
        o.writeBytes(priv);
        return o.toByteArray();
    }

    @Test
    void seacComponentsAreTransitiveThroughAccentedComponents() throws Exception {
        byte[] cff = nestedSeacCff();
        Map<Integer, Integer> codeToGid = Map.of(65, 1, 69, 2, 225, 3, 194, 4, 66, 5);
        assertEquals(List.of(225, 194), CffSubset.seacComponents(cff, Set.of(5)));
        TreeSet<Integer> kept = CffSubset.withSeacComponents(cff, Set.of(5),
                code -> codeToGid.getOrDefault(code, -1));
        assertEquals(new TreeSet<>(Set.of(1, 2, 3, 4, 5)), kept);
    }

    @Test
    void unparseableFontsAreRefused() {
        assertNull(CffSubset.withSeacComponents(new byte[] {1, 2, 3}, Set.of(0), code -> 0));
    }
}

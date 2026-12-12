package stirling.software.officeconvert.pdfa;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import org.apache.fontbox.cff.CFFStandardString;

final class FontPrograms {

    record Type1(byte[] data, int length1, int length2, int length3) {}

    static final List<String> NAMES = List.of("space", "A", "B", "C", "D", "E", "F", "G", "H", "I", "J", "K", "L",
            "M", "N", "O", "P", "Q", "R", "S", "T", "U", "V", "W", "X", "Y", "Z", "a", "b", "c", "d", "e", "f", "g",
            "h", "i", "j", "k", "l", "m", "n", "o", "p", "q", "r", "s", "t", "u", "v", "w", "x", "y", "z", "acute", "Aacute");

    private FontPrograms() {}

    static int width(String name) {
        return "space".equals(name) ? 250 : 400 + (name.hashCode() & 0xFF);
    }

    static Type1 type1(String fontName, int subrPadding) {
        return type1(fontName, subrPadding, 0);
    }

    static Type1 type1(String fontName, int subrPadding, int widthTenths) {
        return type1(fontName, subrPadding, widthTenths, false);
    }

    static Type1 plainType1(String fontName) {
        return type1(fontName, 0, 0, true);
    }

    static Type1 fanOutType1(String fontName, int levels) {
        return type1(fontName, 0, 0, false, levels, false);
    }

    static Type1 missingComponentsType1(String fontName, int notdefLevels) {
        return type1(fontName, 0, 0, false, notdefLevels, true);
    }

    private static Type1 type1(String fontName, int subrPadding, int widthTenths, boolean plain) {
        return type1(fontName, subrPadding, widthTenths, plain, 0, false);
    }

    private static Type1 type1(String fontName, int subrPadding, int widthTenths, boolean plain, int fanOut,
            boolean fanOutOnNotdef) {
        StringBuilder clear = new StringBuilder();
        clear.append("%!PS-AdobeFont-1.0: ").append(fontName).append(" 001\n")
                .append("12 dict begin\n/FontInfo 2 dict dup begin /FullName (").append(fontName)
                .append(") readonly def end readonly def\n/FontName /").append(fontName).append(" def\n")
                .append("/Encoding StandardEncoding def\n/PaintType 0 def\n/FontType 1 def\n")
                .append("/FontMatrix [0.001 0 0 0.001 0 0] readonly def\n/FontBBox {0 -10 900 760} readonly def\n")
                .append("currentdict end\ncurrentfile eexec\n");
        ByteArrayOutputStream priv = new ByteArrayOutputStream();
        write(priv, "dup /Private 9 dict dup begin\n/RD{string currentfile exch readstring pop}executeonly def\n"
                + "/ND{noaccess def}executeonly def\n/NP{noaccess put}executeonly def\n/lenIV " + (plain ? -1 : 4)
                + " def\n"
                + "/BlueValues [] def\n/MinFeature{16 16}def\n/password 5839 def\n");
        int subrs = 5 + subrPadding + (fanOut > 0 ? fanOut + 1 : 0);
        write(priv, "/Subrs " + subrs + " array\n");
        for (int i = 0; i < subrs; i++) {
            byte[] cs = i == 4 ? concat(num(0), num(700), new byte[] {5}, num(400), num(0), new byte[] {5}, num(0),
                    num(-700), new byte[] {5, 11})
                    : fanOut > 0 && i >= 5 ? (i < 5 + fanOut
                            ? concat(repeat(concat(num(i + 1), new byte[] {10}), 2), new byte[] {11})
                            : new byte[] {11})
                    : i >= 5 ? concat(repeat(num(1), 40), new byte[] {11}) : new byte[] {11};
            byte[] enc = plain ? cs : charstring(cs);
            write(priv, "dup " + i + " " + enc.length + " RD ");
            priv.writeBytes(enc);
            write(priv, " NP\n");
        }
        write(priv, "ND\n2 index /CharStrings " + (NAMES.size() + 1) + " dict dup begin\n");
        byte[] notdefFan = fanOutOnNotdef ? concat(num(5), new byte[] {10}) : new byte[0];
        glyph(priv, plain, ".notdef", concat(num(0), num(250), new byte[] {13}, notdefFan, new byte[] {14}));
        for (String n : NAMES) {
            byte[] body;
            if ("space".equals(n)) {
                body = concat(num(0), num(250), new byte[] {13, 14});
            } else if ("Aacute".equals(n)) {
                body = concat(num(0), num(width("A")), new byte[] {13}, num(0), num(100), num(200),
                        num(fanOutOnNotdef ? 199 : 65), num(fanOutOnNotdef ? 200 : 194), new byte[] {12, 6});
            } else {
                int w = width(n);
                byte[] advance = widthTenths == 0 ? num(w) : concat(num(w * 10 + widthTenths), num(10),
                        new byte[] {12, 12});
                byte[] fan = fanOut > 0 && !fanOutOnNotdef && "A".equals(n) ? concat(num(5), new byte[] {10})
                        : new byte[0];
                body = concat(num(0), advance, new byte[] {13}, fan, num(50), num(0), new byte[] {21}, num(4),
                        new byte[] {10, 9},
                        repeat(concat(num(10), num(0), new byte[] {5}, num(-10), num(0), new byte[] {5}), 30),
                        new byte[] {14});
            }
            glyph(priv, plain, n, body);
        }
        write(priv, "end\nend\nreadonly put\nnoaccess put\ndup/FontName get exch definefont pop\n"
                + "mark currentfile closefile\n");
        byte[] encrypted = eexec(priv.toByteArray());
        String tail = ("0".repeat(64) + "\n").repeat(8) + "cleartomark\n";
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] head = clear.toString().getBytes(StandardCharsets.ISO_8859_1);
        out.writeBytes(head);
        out.writeBytes(encrypted);
        out.writeBytes(tail.getBytes(StandardCharsets.ISO_8859_1));
        return new Type1(out.toByteArray(), head.length, encrypted.length, tail.length());
    }

    private static void glyph(ByteArrayOutputStream plain, boolean unencrypted, String name, byte[] body) {
        byte[] enc = unencrypted ? body : charstring(body);
        write(plain, "/" + name + " " + enc.length + " RD ");
        plain.writeBytes(enc);
        write(plain, " ND\n");
    }

    static byte[] num(int v) {
        if (v >= -107 && v <= 107) {
            return new byte[] {(byte) (v + 139)};
        }
        if (v >= 108 && v <= 1131) {
            int w = v - 108;
            return new byte[] {(byte) (w / 256 + 247), (byte) (w % 256)};
        }
        if (v <= -108 && v >= -1131) {
            int w = -v - 108;
            return new byte[] {(byte) (w / 256 + 251), (byte) (w % 256)};
        }
        return new byte[] {(byte) 255, (byte) (v >> 24), (byte) (v >> 16), (byte) (v >> 8), (byte) v};
    }

    static byte[] concat(byte[]... parts) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        for (byte[] p : parts) {
            o.writeBytes(p);
        }
        return o.toByteArray();
    }

    static byte[] repeat(byte[] b, int n) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        for (int i = 0; i < n; i++) {
            o.writeBytes(b);
        }
        return o.toByteArray();
    }

    static byte[] charstring(byte[] plain) {
        return encrypt(concat(new byte[4], plain), 4330);
    }

    static byte[] eexec(byte[] plain) {
        return encrypt(concat(new byte[4], plain), 55665);
    }

    static byte[] encrypt(byte[] plain, int key) {
        int r = key;
        byte[] out = new byte[plain.length];
        for (int i = 0; i < plain.length; i++) {
            int c = (plain[i] & 0xFF) ^ (r >> 8);
            out[i] = (byte) c;
            r = ((c + r) * 52845 + 22719) & 0xFFFF;
        }
        return out;
    }

    private static void write(ByteArrayOutputStream o, String s) {
        o.writeBytes(s.getBytes(StandardCharsets.ISO_8859_1));
    }

    static byte[] cff(String fontName) {
        return cff(fontName, new byte[0], false);
    }

    static byte[] cff(String fontName, byte[] topExtra, boolean hinted) {
        return cff(fontName, topExtra, hinted, 0);
    }

    static byte[] cff(String fontName, byte[] topExtra, boolean hinted, int headerPadding) {
        return cff(fontName, topExtra, hinted, headerPadding, 0);
    }

    static byte[] cff(String fontName, byte[] topExtra, boolean hinted, int headerPadding, double widthFraction) {
        int n = NAMES.size() + 1;
        byte[][] glyphs = new byte[n][];
        glyphs[0] = concat(num2(250), new byte[] {14});
        for (int i = 1; i < n; i++) {
            String name = NAMES.get(i - 1);
            if ("space".equals(name)) {
                glyphs[i] = concat(num2(250), new byte[] {14});
            } else if ("Aacute".equals(name)) {
                glyphs[i] = concat(num2(width("A")), num2(0), num2(200), num2(65), num2(194), new byte[] {14});
            } else {
                java.util.Random r = new java.util.Random(name.hashCode());
                ByteArrayOutputStream noise = new ByteArrayOutputStream();
                for (int k = 0; k < 60; k++) {
                    int dx = r.nextInt(400) - 200;
                    noise.writeBytes(concat(num2(dx), num2(r.nextInt(400) - 200), new byte[] {5}));
                }
                byte[] hints = hinted ? concat(num2(0), num2(20), num2(680), num2(20), new byte[] {18}, num2(50),
                        num2(30), new byte[] {19, (byte) 0xC0}) : new byte[0];
                byte[] advance = widthFraction == 0 ? num2(width(name)) : fixed(width(name) + widthFraction);
                glyphs[i] = concat(advance, hints, num2(50), num2(0), new byte[] {21}, num2(300), num2(0),
                        new byte[] {5}, num2(0), num2(700), new byte[] {5}, num2(-300), num2(0), new byte[] {5},
                        noise.toByteArray(), new byte[] {14});
            }
        }
        byte[] name = index(new byte[][] {fontName.getBytes(StandardCharsets.US_ASCII)});
        byte[] strings = index(new byte[0][]);
        byte[] gsubrs = index(new byte[0][]);
        ByteArrayOutputStream charset = new ByteArrayOutputStream();
        charset.write(0);
        for (String g : NAMES) {
            int sid = sid(g);
            charset.write(sid >> 8);
            charset.write(sid);
        }
        byte[] charstrings = index(glyphs);
        byte[] priv = concat(num2(0), new byte[] {20}, num2(0), new byte[] {21});
        byte[] probe = index(new byte[][] {concat(topExtra, top(0, 0, 0, 0))});
        int charsetAt = 4 + headerPadding + name.length + probe.length + strings.length + gsubrs.length;
        int charstringsAt = charsetAt + charset.size();
        int privateAt = charstringsAt + charstrings.length;
        byte[] topIndex = index(new byte[][] {concat(topExtra, top(charsetAt, charstringsAt, priv.length, privateAt))});
        return concat(new byte[] {1, 0, (byte) (4 + headerPadding), 4}, new byte[headerPadding], name, topIndex,
                strings, gsubrs, charset.toByteArray(), charstrings, priv);
    }

    static byte[] nestedSeacCff(String fontName) {
        java.util.List<String> names = new java.util.ArrayList<>(NAMES);
        names.add("AE");
        int n = names.size() + 1;
        byte[][] glyphs = new byte[n][];
        glyphs[0] = concat(num2(250), new byte[] {14});
        for (int i = 1; i < n; i++) {
            String name = names.get(i - 1);
            glyphs[i] = switch (name) {
                case "space" -> concat(num2(250), new byte[] {14});
                case "A" -> box(600, 0, 0, 500, 700);
                case "E" -> box(600, 600, 0, 500, 700);
                case "acute" -> box(300, 100, 800, 150, 150);
                case "AE" -> concat(num2(600), num2(0), num2(0), num2(65), num2(69), new byte[] {14});
                case "B" -> concat(num2(600), num2(0), num2(0), num2(225), num2(194), new byte[] {14});
                default -> {
                    java.util.Random r = new java.util.Random(name.hashCode());
                    ByteArrayOutputStream noise = new ByteArrayOutputStream();
                    for (int k = 0; k < 60; k++) {
                        noise.writeBytes(concat(num2(r.nextInt(400) - 200), num2(r.nextInt(400) - 200),
                                new byte[] {5}));
                    }
                    yield concat(num2(width(name)), num2(50), num2(0), new byte[] {21}, num2(300), num2(0),
                            new byte[] {5}, num2(0), num2(700), new byte[] {5}, num2(-300), num2(0), new byte[] {5},
                            noise.toByteArray(), new byte[] {14});
                }
            };
        }
        byte[] name = index(new byte[][] {fontName.getBytes(StandardCharsets.US_ASCII)});
        byte[] strings = index(new byte[0][]);
        byte[] gsubrs = index(new byte[0][]);
        ByteArrayOutputStream charset = new ByteArrayOutputStream();
        charset.write(0);
        for (String g : names) {
            int sid = sid(g);
            charset.write(sid >> 8);
            charset.write(sid);
        }
        byte[] charstrings = index(glyphs);
        byte[] priv = concat(num2(0), new byte[] {20}, num2(0), new byte[] {21});
        byte[] probe = index(new byte[][] {top(0, 0, 0, 0)});
        int charsetAt = 4 + name.length + probe.length + strings.length + gsubrs.length;
        int charstringsAt = charsetAt + charset.size();
        int privateAt = charstringsAt + charstrings.length;
        byte[] topIndex = index(new byte[][] {top(charsetAt, charstringsAt, priv.length, privateAt)});
        return concat(new byte[] {1, 0, 4, 4}, name, topIndex, strings, gsubrs, charset.toByteArray(), charstrings,
                priv);
    }

    private static byte[] box(int w, int x, int y, int bw, int bh) {
        return concat(num2(w), num2(x), num2(y), new byte[] {21}, num2(bw), num2(0), new byte[] {5}, num2(0),
                num2(bh), new byte[] {5}, num2(-bw), num2(0), new byte[] {5}, num2(0), num2(-bh), new byte[] {5},
                new byte[] {14});
    }

    static byte[] real(double v) {
        String t = Double.toString(v).replace("E", "e");
        ByteArrayOutputStream nibbles = new ByteArrayOutputStream();
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            if (c >= '0' && c <= '9') {
                nibbles.write(c - '0');
            } else if (c == '.') {
                nibbles.write(0xA);
            } else if (c == '-' && i > 0) {
                nibbles.write(0xC);
            } else if (c == '-') {
                nibbles.write(0xE);
            } else if (c == 'e' && i + 1 < t.length() && t.charAt(i + 1) != '-') {
                nibbles.write(0xB);
            }
        }
        nibbles.write(0xF);
        byte[] n = nibbles.toByteArray();
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.write(30);
        for (int i = 0; i < n.length; i += 2) {
            o.write(n[i] << 4 | (i + 1 < n.length ? n[i + 1] : 0xF));
        }
        return o.toByteArray();
    }

    private static byte[] top(int charset, int charstrings, int privateSize, int privateAt) {
        return concat(num2(0), num2(-10), num2(900), num2(760), new byte[] {5}, int5(charset), new byte[] {15},
                int5(charstrings), new byte[] {17}, int5(privateSize), int5(privateAt), new byte[] {18});
    }

    private static int sid(String name) {
        for (int i = 0; i < 391; i++) {
            if (name.equals(CFFStandardString.getName(i))) {
                return i;
            }
        }
        throw new IllegalArgumentException(name);
    }

    static byte[] fixed(double v) {
        int f = (int) Math.round(v * 65_536);
        return new byte[] {(byte) 255, (byte) (f >> 24), (byte) (f >> 16), (byte) (f >> 8), (byte) f};
    }

    static byte[] num2(int v) {
        if (v >= -107 && v <= 107) {
            return new byte[] {(byte) (v + 139)};
        }
        return new byte[] {28, (byte) (v >> 8), (byte) v};
    }

    static byte[] int5(int v) {
        return new byte[] {29, (byte) (v >> 24), (byte) (v >> 16), (byte) (v >> 8), (byte) v};
    }

    static byte[] index(byte[][] items) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.write(items.length >> 8);
        o.write(items.length);
        if (items.length == 0) {
            return o.toByteArray();
        }
        int total = 1;
        for (byte[] b : items) {
            total += b.length;
        }
        int offSize = total < 256 ? 1 : total < 65536 ? 2 : 3;
        o.write(offSize);
        int off = 1;
        for (int i = 0; i <= items.length; i++) {
            for (int k = offSize - 1; k >= 0; k--) {
                o.write(off >> (8 * k));
            }
            if (i < items.length) {
                off += items[i].length;
            }
        }
        for (byte[] b : items) {
            o.writeBytes(b);
        }
        return o.toByteArray();
    }

    static byte[] cidCff(String fontName) {
        int n = NAMES.size() + 1;
        byte[][] glyphs = new byte[n][];
        glyphs[0] = concat(num2(500), new byte[] {14});
        for (int i = 1; i < n; i++) {
            java.util.Random r = new java.util.Random(i * 7919L);
            ByteArrayOutputStream noise = new ByteArrayOutputStream();
            for (int k = 0; k < 60; k++) {
                noise.writeBytes(concat(num2(r.nextInt(400) - 200), num2(r.nextInt(400) - 200), new byte[] {5}));
            }
            glyphs[i] = concat(num2(500), num2(50), num2(0), new byte[] {21}, num2(300), num2(0), new byte[] {5},
                    num2(0), num2(700), new byte[] {5}, num2(-300), num2(0), new byte[] {5}, noise.toByteArray(),
                    new byte[] {14});
        }
        byte[] name = index(new byte[][] {fontName.getBytes(StandardCharsets.US_ASCII)});
        byte[] strings = index(new byte[][] {"Adobe".getBytes(StandardCharsets.US_ASCII),
                "Identity".getBytes(StandardCharsets.US_ASCII)});
        byte[] gsubrs = index(new byte[0][]);
        ByteArrayOutputStream charset = new ByteArrayOutputStream();
        charset.write(0);
        for (int i = 1; i < n; i++) {
            charset.write(i >> 8);
            charset.write(i);
        }
        byte[] fdSelect = {3, 0, 1, 0, 0, 0, 0, (byte) n};
        byte[] charstrings = index(glyphs);
        byte[] priv = concat(num2(0), new byte[] {20}, num2(0), new byte[] {21});
        byte[] probe = index(new byte[][] {cidTop(0, 0, 0, 0, n)});
        int charsetAt = 4 + name.length + probe.length + strings.length + gsubrs.length;
        int fdSelectAt = charsetAt + charset.size();
        int charstringsAt = fdSelectAt + fdSelect.length;
        int fdArrayAt = charstringsAt + charstrings.length;
        byte[] fdProbe = index(new byte[][] {concat(int5(0), int5(0), new byte[] {18})});
        int privateAt = fdArrayAt + fdProbe.length;
        byte[] fdArray = index(new byte[][] {concat(int5(priv.length), int5(privateAt), new byte[] {18})});
        byte[] topIndex = index(new byte[][] {cidTop(charsetAt, fdSelectAt, charstringsAt, fdArrayAt, n)});
        return concat(new byte[] {1, 0, 4, 4}, name, topIndex, strings, gsubrs, charset.toByteArray(), fdSelect,
                charstrings, fdArray, priv);
    }

    private static byte[] cidTop(int charset, int fdSelect, int charstrings, int fdArray, int count) {
        return concat(num2(391), num2(392), num2(0), new byte[] {12, 30}, num2(0), num2(-10), num2(900), num2(760),
                new byte[] {5}, int5(count), new byte[] {12, 34}, int5(charset), new byte[] {15}, int5(fdSelect),
                new byte[] {12, 37}, int5(charstrings), new byte[] {17}, int5(fdArray), new byte[] {12, 36});
    }
}

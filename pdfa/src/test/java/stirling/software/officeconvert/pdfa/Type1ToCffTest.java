package stirling.software.officeconvert.pdfa;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.geom.GeneralPath;
import java.awt.geom.PathIterator;
import java.awt.geom.Rectangle2D;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.apache.fontbox.cff.CFFFont;
import org.apache.fontbox.cff.CFFParser;
import org.apache.fontbox.cff.CFFType1Font;
import org.apache.fontbox.type1.Type1Font;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSInteger;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.io.RandomAccessReadBuffer;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFontDescriptor;
import org.apache.pdfbox.pdmodel.font.PDFontFactory;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import stirling.software.officeconvert.fonts.CharStringExpansion;
import stirling.software.officeconvert.fonts.Type1ToCff;

class Type1ToCffTest {

    private static final int FILLERS = 40;

    @TempDir
    Path dir;

    private record Program(byte[] data, int length1, int length2, int length3) {}

    private static byte[] ops(Object... parts) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        for (Object p : parts) {
            if (p instanceof Integer i) {
                o.writeBytes(FontPrograms.num(i));
            } else {
                o.writeBytes((byte[]) p);
            }
        }
        return o.toByteArray();
    }

    private static final byte[] HSBW = {13};
    private static final byte[] HSTEM = {1};
    private static final byte[] VSTEM = {3};
    private static final byte[] RMOVETO = {21};
    private static final byte[] RLINETO = {5};
    private static final byte[] RRCURVETO = {8};
    private static final byte[] CLOSEPATH = {9};
    private static final byte[] ENDCHAR = {14};
    private static final byte[] DIV = {12, 12};
    private static final byte[] SBW = {12, 7};
    private static final byte[] SEAC = {12, 6};
    private static final byte[] CALLSUBR = {10};
    private static final byte[] CALLOTHERSUBR = {12, 16};
    private static final byte[] POP = {12, 17};
    private static final byte[] SETCURRENTPOINT = {12, 33};
    private static final byte[] REPLACE_HINTS = ops(4, 1, 3, CALLOTHERSUBR, POP, CALLSUBR);

    private static final Map<String, byte[]> GLYPHS = glyphs(FILLERS);

    private static byte[] box(int w, int h) {
        return ops(w, 0, RLINETO, 0, h, RLINETO, -w, 0, RLINETO, CLOSEPATH);
    }

    private static Map<String, byte[]> glyphs(int fillers) {
        Map<String, byte[]> g = new LinkedHashMap<>();
        g.put(".notdef", ops(0, 250, HSBW, ENDCHAR));
        g.put("A", ops(20, 600, HSBW, 0, 0, RMOVETO, 280, 700, RLINETO, 280, -700, RLINETO, CLOSEPATH, ENDCHAR));
        g.put("acute", ops(100, 300, HSBW, 0, 750, RMOVETO, 100, 0, RLINETO, 60, 120, RLINETO, CLOSEPATH, ENDCHAR));
        g.put("Aacute", ops(20, 600, HSBW, 100, 220, 40, 65, 194, SEAC));
        g.put("H", ops(40, 700, HSBW, 0, 50, HSTEM, 600, 50, HSTEM, 40, 60, VSTEM, 500, 60, VSTEM, 0, 0, RMOVETO,
                box(560, 650), ENDCHAR));
        g.put("I", ops(30, 300, HSBW, 0, 30, HSTEM, 10, 0, RMOVETO, 101, 2, DIV, 0, RLINETO, 0, 650, RLINETO, -50, 0,
                RLINETO, CLOSEPATH, ENDCHAR));
        g.put("O", ops(30, 650, HSBW, 0, 100, HSTEM, 50, 100, HSTEM, 0, 0, RMOVETO, box(590, 700), ENDCHAR));
        g.put("L", ops(30, 550, HSBW, 0, 0, RMOVETO, 0, 40, HSTEM, box(480, 680), ENDCHAR));
        g.put("E", ops(30, 600, HSBW, 0, 40, HSTEM, 10, 0, RMOVETO, 400, 0, RLINETO, 0, 300, RLINETO, REPLACE_HINTS,
                0, 300, RLINETO, -400, 0, RLINETO, CLOSEPATH, ENDCHAR));
        g.put("F", ops(0, 500, HSBW, 0, 50, HSTEM, 0, 0, RMOVETO, 300, 0, RLINETO, 0, 1, CALLOTHERSUBR,
                flex(0, 100, 0, -75, 0, 25, 0, 50, 0, 25, 0, 25, 0, 50), 50, 300, 200, 3, 0, CALLOTHERSUBR, POP, POP,
                SETCURRENTPOINT, REPLACE_HINTS, -300, 0, RLINETO, CLOSEPATH, ENDCHAR));
        for (int i = 0; i < fillers; i++) {
            byte[] body = new byte[0];
            for (int k = 0; k < 60; k++) {
                body = ops(body, (k * 7 + i) % 90 - 45, (k * 13 + i) % 80 - 40, RLINETO);
            }
            g.put("g" + i, ops(10, 500, HSBW, 0, 0, RMOVETO, body, CLOSEPATH, ENDCHAR));
        }
        return g;
    }

    private static byte[] flex(int... points) {
        byte[] out = new byte[0];
        for (int i = 0; i < points.length; i += 2) {
            out = ops(out, points[i], points[i + 1], RMOVETO, 0, 2, CALLOTHERSUBR);
        }
        return out;
    }

    private static Program program(String fontName) {
        return program(fontName, GLYPHS);
    }

    private static Program program(String fontName, Map<String, byte[]> glyphs) {
        String clear = "%!PS-AdobeFont-1.0: " + fontName + " 001\n12 dict begin\n/FontInfo 4 dict dup begin"
                + " /FullName (" + fontName + " Regular) readonly def /FamilyName (" + fontName + ") readonly def"
                + " /ItalicAngle -12.5 def end readonly def\n/FontName /" + fontName + " def\n"
                + "/Encoding StandardEncoding def\n/PaintType 0 def\n/FontType 1 def\n"
                + "/FontMatrix [0.001 0 0 0.001 0 0] readonly def\n/FontBBox {0 -10 900 900} readonly def\n"
                + "currentdict end\ncurrentfile eexec\n";
        ByteArrayOutputStream plain = new ByteArrayOutputStream();
        plain.writeBytes(("dup /Private 12 dict dup begin\n/RD{string currentfile exch readstring pop}executeonly def\n"
                + "/ND{noaccess def}executeonly def\n/NP{noaccess put}executeonly def\n/lenIV 4 def\n"
                + "/BlueValues [-10 0 700 710] def\n/StdHW [50] def\n/StdVW [60] def\n/BlueScale 0.0437917 def\n"
                + "/StemSnapH [50 100] def\n/MinFeature{16 16}def\n/password 5839 def\n/Subrs 5 array\n")
                .getBytes(StandardCharsets.ISO_8859_1));
        for (int i = 0; i < 5; i++) {
            byte[] subr = i < 4 ? new byte[] {11} : ops(0, 60, HSTEM, 300, 50, HSTEM, new byte[] {11});
            byte[] enc = FontPrograms.charstring(subr);
            plain.writeBytes(("dup " + i + " " + enc.length + " RD ").getBytes(StandardCharsets.ISO_8859_1));
            plain.writeBytes(enc);
            plain.writeBytes(" NP\n".getBytes(StandardCharsets.ISO_8859_1));
        }
        plain.writeBytes(("ND\n2 index /CharStrings " + glyphs.size() + " dict dup begin\n")
                .getBytes(StandardCharsets.ISO_8859_1));
        for (Map.Entry<String, byte[]> e : glyphs.entrySet()) {
            byte[] enc = FontPrograms.charstring(e.getValue());
            plain.writeBytes(("/" + e.getKey() + " " + enc.length + " RD ").getBytes(StandardCharsets.ISO_8859_1));
            plain.writeBytes(enc);
            plain.writeBytes(" ND\n".getBytes(StandardCharsets.ISO_8859_1));
        }
        plain.writeBytes(("end\nend\nreadonly put\nnoaccess put\ndup/FontName get exch definefont pop\n"
                + "mark currentfile closefile\n").getBytes(StandardCharsets.ISO_8859_1));
        byte[] head = clear.getBytes(StandardCharsets.ISO_8859_1);
        byte[] encrypted = FontPrograms.eexec(plain.toByteArray());
        byte[] tail = (("0".repeat(64) + "\n").repeat(8) + "cleartomark\n").getBytes(StandardCharsets.ISO_8859_1);
        return new Program(FontPrograms.concat(head, encrypted, tail), head.length, encrypted.length, tail.length);
    }

    private static Type1Font type1(Program p) throws Exception {
        return Type1Font.createWithSegments(Arrays.copyOfRange(p.data(), 0, p.length1()),
                Arrays.copyOfRange(p.data(), p.length1(), p.length1() + p.length2()));
    }

    private static CFFType1Font parse(byte[] cff) throws Exception {
        List<CFFFont> fonts = new CFFParser().parse(new RandomAccessReadBuffer(cff));
        assertEquals(1, fonts.size());
        return (CFFType1Font) fonts.get(0);
    }

    private static List<Integer> numbers(Object list) {
        return ((List<?>) list).stream().map(n -> ((Number) n).intValue()).toList();
    }

    private static byte[] charString(CFFType1Font cff, String name) {
        return cff.getCharStringBytes().get(cff.nameToGID(name));
    }

    private static boolean hasStems(byte[] cs) {
        for (int i = 0; i < cs.length;) {
            int v = cs[i] & 0xFF;
            if (v == 28) {
                i += 3;
            } else if (v >= 32 && v <= 246) {
                i++;
            } else if (v >= 247 && v <= 254) {
                i += 2;
            } else if (v == 255) {
                i += 5;
            } else {
                if (v == 1 || v == 3) {
                    return true;
                }
                i += v == 12 ? 2 : 1;
            }
        }
        return false;
    }

    private static boolean hasFixed(byte[] cs) {
        for (int i = 0; i < cs.length;) {
            int v = cs[i] & 0xFF;
            if (v == 255) {
                return true;
            }
            i += v == 28 ? 3 : v >= 247 && v <= 254 ? 2 : v == 12 ? 2 : 1;
        }
        return false;
    }

    @Test
    void outlinesWidthsCharsetAndEncodingSurvive() throws Exception {
        Type1Font t1 = type1(program("TestT1C"));
        Map<Integer, String> codes = Map.of(65, "A", 72, "H", 73, "I", 76, "L", 79, "O", 200, "Aacute", 201, "H");
        Set<String> used = Set.of("A", "H", "I", "L", "O", "Aacute");
        CFFType1Font cff = parse(Type1ToCff.convert(t1, codes, used));
        assertEquals("TestT1C", cff.getName());
        assertEquals(GLYPHS.size(), cff.getNumCharStrings());
        assertEquals(0, cff.nameToGID(".notdef"));
        for (String g : GLYPHS.keySet()) {
            assertTrue(".notdef".equals(g) || cff.hasGlyph(g), g);
            assertEquals(t1.getWidth(g), cff.getWidth(g), 0.001, g);
            Rectangle2D want = t1.getPath(g).getBounds2D();
            Rectangle2D got = cff.getPath(g).getBounds2D();
            if (used.contains(g)) {
                assertEquals(want.getMinX(), got.getMinX(), 1e-4, g);
                assertEquals(want.getMinY(), got.getMinY(), 1e-4, g);
                assertEquals(want.getMaxX(), got.getMaxX(), 1e-4, g);
                assertEquals(want.getMaxY(), got.getMaxY(), 1e-4, g);
            } else {
                assertTrue(got.isEmpty(), g + " keeps an outline it does not use");
            }
        }
        assertEquals("H", cff.getEncoding().getName(72));
        assertEquals("H", cff.getEncoding().getName(201));
        assertEquals("Aacute", cff.getEncoding().getName(200));
        assertTrue(cff.getPath("Aacute").getBounds2D().getMaxY() > 800, "accent of the seac glyph is drawn");
        assertEquals(-12.5, ((Number) cff.getTopDict().get("ItalicAngle")).doubleValue(), 1e-6);
        assertEquals(List.of(-10, 0, 700, 710), numbers(cff.getPrivateDict().get("BlueValues")));
        assertEquals(List.of(50, 100), numbers(cff.getPrivateDict().get("StemSnapH")));
        assertEquals(List.of(50), numbers(List.of(cff.getPrivateDict().get("StdHW"))));
        assertEquals(0.0437917, ((Number) cff.getPrivateDict().get("BlueScale")).doubleValue(), 1e-7);
    }

    private static List<String> operators(byte[] cs) {
        return decode(cs, new int[1]);
    }

    private static int tokens(byte[] cs) {
        int[] n = new int[1];
        return decode(cs, n).size() + n[0];
    }

    private static List<String> decode(byte[] cs, int[] numbers) {
        List<String> out = new ArrayList<>();
        int stems = 0;
        int args = 0;
        for (int i = 0; i < cs.length;) {
            int v = cs[i] & 0xFF;
            if (v == 28 || v >= 32) {
                i += v == 28 ? 3 : v <= 246 ? 1 : v <= 254 ? 2 : 5;
                args++;
                numbers[0]++;
                continue;
            }
            i++;
            if (v == 1 || v == 3 || v == 18 || v == 23) {
                stems += args / 2;
            }
            if (v == 19 || v == 20) {
                int bytes = (stems + 7) / 8;
                StringBuilder m = new StringBuilder(v + ":");
                for (int k = 0; k < bytes; k++) {
                    m.append(String.format("%02x", cs[i + k] & 0xFF));
                }
                out.add(m.toString());
                i += bytes;
            } else {
                out.add(v == 12 ? "12." + (cs[i++] & 0xFF) : Integer.toString(v));
            }
            args = 0;
        }
        return out;
    }

    private static List<List<Double>> contours(GeneralPath path) {
        List<List<Double>> out = new ArrayList<>();
        float[] c = new float[6];
        for (PathIterator it = path.getPathIterator(null); !it.isDone(); it.next()) {
            int seg = it.currentSegment(c);
            if (seg == PathIterator.SEG_MOVETO) {
                out.add(new ArrayList<>());
            }
            int n = seg == PathIterator.SEG_CUBICTO ? 6 : seg == PathIterator.SEG_CLOSE ? 0 : 2;
            for (int k = 0; k < n; k++) {
                out.get(out.size() - 1).add((double) c[k]);
            }
        }
        for (List<Double> p : out) {
            int n = p.size();
            if (n > 2 && Math.abs(p.get(n - 2) - p.get(0)) < 1e-4 && Math.abs(p.get(n - 1) - p.get(1)) < 1e-4) {
                p.subList(n - 2, n).clear();
            }
        }
        out.removeIf(p -> p.size() <= 2);
        return out;
    }

    private static void assertSameOutline(GeneralPath want, GeneralPath got, String g) {
        List<List<Double>> a = contours(want);
        List<List<Double>> b = contours(got);
        assertFalse(a.isEmpty(), g);
        assertEquals(a.size(), b.size(), g);
        for (int i = 0; i < a.size(); i++) {
            assertEquals(a.get(i).size(), b.get(i).size(), g);
            for (int k = 0; k < a.get(i).size(); k++) {
                assertEquals(a.get(i).get(k), b.get(i).get(k), 1e-4, g);
            }
        }
    }

    @Test
    void stemHintsAreKeptOnlyWhereType2CanCarryThem() throws Exception {
        Type1Font t1 = type1(program("TestHints"));
        CFFType1Font cff = parse(Type1ToCff.convert(t1, Map.of(72, "H", 73, "I", 76, "L", 79, "O"),
                Set.of("H", "I", "L", "O")));
        byte[] h = charString(cff, "H");
        byte[] prefix = ops(700, 0, 50, 550, 50, HSTEM, 80, 60, 400, 60, VSTEM);
        assertArrayEquals(prefix, Arrays.copyOf(h, prefix.length));
        assertTrue(hasStems(charString(cff, "I")));
        assertTrue(hasFixed(charString(cff, "I")), "the div result is kept as a fraction");
        assertEquals(List.of("18", "19:c0", "22", "6", "4", "14"), operators(charString(cff, "O")),
                "overlapping stems are declared for a hintmask that selects them all");
        assertEquals(List.of("18", "19:00", "22", "19:80", "6", "4", "14"), operators(charString(cff, "L")),
                "a stem set after the moveto takes effect from the next segment");
    }

    @Test
    void segmentsUseTheShortestType2Operators() throws Exception {
        Map<String, byte[]> glyphs = new LinkedHashMap<>();
        glyphs.put(".notdef", ops(0, 250, HSBW, ENDCHAR));
        glyphs.put("S", ops(0, 900, HSBW, 100, 100, RMOVETO, 200, 0, RLINETO, 0, 100, RLINETO, -50, 0, RLINETO,
                30, 40, RLINETO, -20, 50, RLINETO, 10, 20, 30, 40, 50, 60, RRCURVETO,
                50, 0, 20, 30, 0, 40, RRCURVETO, 0, 40, 30, 20, 50, 0, RRCURVETO,
                0, -30, -20, -20, -30, 0, RRCURVETO,
                -40, 0, -20, 10, -30, 0, RRCURVETO, -40, 0, -10, -10, -30, 0, RRCURVETO,
                0, -40, -10, -20, 0, -30, RRCURVETO, 0, -20, 10, -20, 0, -30, RRCURVETO,
                15, 25, 35, -45, -55, -65, RRCURVETO, -10, -20, RLINETO, CLOSEPATH,
                300, 0, RMOVETO, box(50, 50), 0, 100, RMOVETO, 0, 40, RLINETO, 40, 0, RLINETO, 0, -40, RLINETO,
                CLOSEPATH, ENDCHAR));
        Type1Font t1 = type1(program("TestOps", glyphs));
        CFFType1Font cff = parse(Type1ToCff.convert(t1, Map.of(83, "S"), Set.of("S")));
        List<String> ops = operators(charString(cff, "S"));
        for (String op : List.of("4", "6", "7", "22", "24", "25", "26", "27", "30", "31")) {
            assertTrue(ops.contains(op), op + " in " + ops);
        }
        assertSameOutline(t1.getPath("S"), cff.getPath("S"), "S");
    }

    @Test
    void hintReplacementBecomesHintmasks() throws Exception {
        Type1Font t1 = type1(program("TestMasks"));
        Set<String> used = Set.of("A", "H", "I", "L", "O", "E", "F");
        CFFType1Font cff = parse(Type1ToCff.convert(t1, Map.of(65, "A", 69, "E", 70, "F", 72, "H", 73, "I", 76, "L",
                79, "O"), used));
        assertEquals(List.of("18", "19:80", "22", "6", "19:60", "7", "4", "14"), operators(charString(cff, "E")));
        assertEquals(List.of("18", "19:80", "22", "6", "26", "19:60", "6", "4", "14"), operators(charString(cff, "F")),
                "the flex curves count as two segments before the replaced hints");
        byte[] declared = ops(600, 0, 40, -40, 60, 240, 50, new byte[] {18});
        assertArrayEquals(declared, Arrays.copyOf(charString(cff, "E"), declared.length),
                "the union of both groups is declared once, sorted, overlaps included");
        int hinted = 0;
        for (String g : used) {
            byte[] cs = charString(cff, g);
            if (operators(cs).stream().anyMatch(o -> o.equals("1") || o.equals("18"))) {
                hinted++;
            }
            List<String> o = operators(cs);
            assertEquals("14", o.get(o.size() - 1), g);
            assertEquals(CharStringExpansion.type2(cs, null, null).tokens(), tokens(cs), g);
            assertSameOutline(t1.getPath(g), cff.getPath(g), g);
        }
        assertEquals(used.size() - 1, hinted, "only A, which has no stems, is unhinted");
    }

    @Test
    void everyOneOf256CodesKeepsItsOwnGlyph() throws Exception {
        Type1Font t1 = type1(program("TestWide", glyphs(300)));
        Map<Integer, String> codes = new LinkedHashMap<>();
        for (int c = 0; c < 256; c++) {
            codes.put(c, "g" + c);
        }
        CFFType1Font cff = parse(Type1ToCff.convert(t1, codes, Set.of("g0", "g255")));
        for (int c = 0; c < 256; c++) {
            assertEquals("g" + c, cff.getEncoding().getName(c), "code " + c);
        }
        assertFalse(cff.getPath("g255").getBounds2D().isEmpty());
    }

    private static double firstOperand(byte[] cs) {
        int b = cs[0] & 0xFF;
        if (b == 255) {
            int v = (cs[1] & 0xFF) << 24 | (cs[2] & 0xFF) << 16 | (cs[3] & 0xFF) << 8 | cs[4] & 0xFF;
            return v / 65536.0;
        }
        if (b == 28) {
            return (short) ((cs[1] & 0xFF) << 8 | cs[2] & 0xFF);
        }
        if (b >= 32 && b <= 246) {
            return b - 139;
        }
        if (b >= 247 && b <= 254) {
            return b <= 250 ? (b - 247) * 256 + (cs[1] & 0xFF) + 108 : -((b - 251) * 256 + (cs[1] & 0xFF) + 108);
        }
        throw new AssertionError("first byte is an operator: " + b);
    }

    @Test
    void fractionalWidthsBuiltWithDivSurviveConversion() throws Exception {
        Map<String, byte[]> glyphs = new LinkedHashMap<>();
        glyphs.put(".notdef", ops(0, 250, HSBW, ENDCHAR));
        glyphs.put("A", ops(20, 600, HSBW, 0, 0, RMOVETO, box(500, 700), ENDCHAR));
        // sbw whose width is 1001/2: FontBox getWidth() truncates it to 500 on read,
        // so the converted width operand is decoded from the charstring bytes instead.
        glyphs.put("Bsbw", ops(10, 0, 1001, 2, DIV, 0, SBW, 0, 0, RMOVETO, box(400, 500), ENDCHAR));
        Type1Font t1 = type1(program("TestFracWidth", glyphs));
        CFFType1Font cff = parse(Type1ToCff.convert(t1, Map.of(65, "A", 66, "Bsbw"), Set.of("A", "Bsbw")));
        assertEquals(600.0, firstOperand(charString(cff, "A")), 0.001, "integer hsbw width");
        assertEquals(500.5, firstOperand(charString(cff, "Bsbw")), 0.001,
                "fractional sbw width built with div");
        assertSameOutline(t1.getPath("Bsbw"), cff.getPath("Bsbw"), "Bsbw");
    }

    @Test
    void unsupportedFontsAreLeftAlone() throws Exception {
        assertNull(Type1ToCff.convert(null, Map.of(), Set.of()));
        Type1Font t1 = type1(program("TestMissing"));
        assertNotNull(Type1ToCff.convert(t1, Map.of(65, "A"), Set.of("A")));
    }

    private Path pdf(Program p) throws Exception {
        Path in = dir.resolve("t1.pdf");
        try (PDDocument d = new PDDocument()) {
            COSStream file = d.getDocument().createCOSStream();
            try (OutputStream o = file.createOutputStream(COSName.FLATE_DECODE)) {
                o.write(p.data());
            }
            file.setInt(COSName.LENGTH1, p.length1());
            file.setInt(COSName.LENGTH2, p.length2());
            file.setInt(COSName.LENGTH3, p.length3());
            COSDictionary f = new COSDictionary();
            f.setItem(COSName.TYPE, COSName.FONT);
            f.setItem(COSName.SUBTYPE, COSName.TYPE1);
            f.setName(COSName.BASE_FONT, "TestT1C");
            COSDictionary enc = new COSDictionary();
            COSArray diffs = new COSArray();
            diffs.add(COSInteger.get(200));
            diffs.add(COSName.getPDFName("Aacute"));
            enc.setItem(COSName.DIFFERENCES, diffs);
            f.setItem(COSName.ENCODING, enc);
            f.setInt(COSName.FIRST_CHAR, 65);
            f.setInt(COSName.LAST_CHAR, 200);
            COSArray widths = new COSArray();
            Type1Font t1 = type1(p);
            for (int c = 65; c <= 200; c++) {
                String g = c == 200 ? "Aacute" : org.apache.fontbox.encoding.StandardEncoding.INSTANCE.getName(c);
                widths.add(COSInteger.get(t1.hasGlyph(g) ? Math.round(t1.getWidth(g)) : 0));
            }
            f.setItem(COSName.WIDTHS, widths);
            PDFontDescriptor fd = new PDFontDescriptor(new COSDictionary());
            fd.setFontName("TestT1C");
            fd.setFlags(32);
            fd.setFontBoundingBox(new PDRectangle(0, -10, 900, 910));
            fd.setItalicAngle(-12.5f);
            fd.setAscent(900);
            fd.setDescent(-10);
            fd.setCapHeight(700);
            fd.setStemV(60);
            fd.getCOSObject().setItem(COSName.FONT_FILE, file);
            f.setItem(COSName.FONT_DESC, fd.getCOSObject());
            PDPage page = Samples.page(d);
            PDResources res = new PDResources();
            res.put(COSName.getPDFName("T"), PDFontFactory.createFont(f));
            page.setResources(res);
            Samples.raw(page, d, "BT /T 40 Tf 50 700 Td (AHIOL) Tj <C8> Tj ET");
            d.save(in.toFile());
        }
        return in;
    }

    @ParameterizedTest
    @EnumSource(value = PdfALevel.class, names = {"A1B", "A2B", "A3B"})
    void pdfaWritesType1ProgramsAsCompactCff(PdfALevel level) throws Exception {
        Path in = pdf(program("TestT1C"));
        Path out = dir.resolve("out-" + level + ".pdf");
        PdfToPdfA.convert(in, out, PdfToPdfA.Options.defaults().level(level));
        VeraPdf.assertCompliant(out, level);
        long before = OutlineCompactionTest.program(in);
        try (PDDocument d = Loader.loadPDF(out.toFile())) {
            COSDictionary f = d.getPage(0).getResources().getFont(COSName.getPDFName("T")).getCOSObject();
            COSDictionary fd = (COSDictionary) f.getDictionaryObject(COSName.FONT_DESC);
            assertNull(fd.getDictionaryObject(COSName.FONT_FILE));
            COSStream file3 = (COSStream) fd.getDictionaryObject(COSName.FONT_FILE3);
            assertEquals(COSName.getPDFName("Type1C"), file3.getCOSName(COSName.SUBTYPE));
            try (InputStream s = file3.createInputStream()) {
                byte[] cff = s.readAllBytes();
                assertTrue(cff.length < before / 3, before + " to " + cff.length);
                assertEquals(GLYPHS.size(), parse(cff).getNumCharStrings());
            }
            assertEquals(new PDFTextStripper().getText(Loader.loadPDF(in.toFile())), new PDFTextStripper().getText(d));
        }
        assertTrue(ColourRenderingTest.dark(ColourRenderingTest.render(in)) > 100);
        assertEquals(0, ColourRenderingTest.differing(ColourRenderingTest.render(in), ColourRenderingTest.render(out)),
                0.0005);
    }

    @Test
    void refusesSubroutinesThatExpandExponentially() throws Exception {
        assertNotNull(Type1ToCff.convert(segments(FontPrograms.fanOutType1("FanOut", 3)), Map.of(65, "A"),
                Set.of("A")));
        FontPrograms.Type1 p = FontPrograms.fanOutType1("FanOut", 40);
        assertTimeoutPreemptively(Duration.ofSeconds(20),
                () -> assertNull(Type1ToCff.convert(segments(p), Map.of(65, "A"), Set.of("A"))));
    }

    @Test
    void anAccentedGlyphCountsTheNotdefItFallsBackToForMissingComponents() throws Exception {
        assertNotNull(Type1ToCff.convert(segments(FontPrograms.missingComponentsType1("Missing", 10)),
                Map.of(65, "A"), Set.of("A")));
        assertNull(Type1ToCff.convert(segments(FontPrograms.missingComponentsType1("Missing", 14)),
                Map.of(65, "A"), Set.of("A")));
    }

    private static Type1Font segments(FontPrograms.Type1 p) throws Exception {
        return Type1Font.createWithSegments(Arrays.copyOfRange(p.data(), 0, p.length1()),
                Arrays.copyOfRange(p.data(), p.length1(), p.length1() + p.length2()));
    }
}

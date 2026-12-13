package stirling.software.officeconvert.topdf.html;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.model.RunStyle;
import stirling.software.officeconvert.topdf.font.FontFace;
import stirling.software.officeconvert.topdf.font.FontLibrary;
import stirling.software.officeconvert.topdf.testing.TestFonts;

/** A variable font's 'wght' axis in matching: the scanner records the axis, a requested weight inside it
 * meets the face with a stroke in proportion to the distance from its default instance, and HTML keeps the
 * numeric weight instead of collapsing it to bold or not. */
class VariableWeightTest {

    @TempDir Path dir;

    private static final float UNIT = 0.035f / 300;

    // An fvar table: one 'wght' axis 100..900 with default 400, one instance at 700.
    static byte[] fvar() {
        ByteBuffer b = ByteBuffer.allocate(16 + 20 + 8);
        b.putShort((short) 1).putShort((short) 0).putShort((short) 16).putShort((short) 0)
                .putShort((short) 1).putShort((short) 20).putShort((short) 1).putShort((short) 8);
        b.put("wght".getBytes(StandardCharsets.ISO_8859_1));
        b.putInt(100 << 16).putInt(400 << 16).putInt(900 << 16);
        b.putShort((short) 0).putShort((short) 256);
        b.putShort((short) 257).putShort((short) 0);
        b.putInt(700 << 16);
        return b.array();
    }

    static byte[] withTable(byte[] ttf, String tag, byte[] data) {
        ByteBuffer in = ByteBuffer.wrap(ttf);
        int n = in.getShort(4) & 0xFFFF;
        TreeMap<String, byte[]> tables = new TreeMap<>();
        for (int i = 0; i < n; i++) {
            int at = 12 + 16 * i;
            String t = new String(ttf, at, 4, StandardCharsets.ISO_8859_1);
            int off = in.getInt(at + 8);
            int len = in.getInt(at + 12);
            tables.put(t, java.util.Arrays.copyOfRange(ttf, off, off + len));
        }
        tables.put(tag, data);
        int count = tables.size();
        int size = 12 + 16 * count;
        for (byte[] t : tables.values()) {
            size += (t.length + 3) & ~3;
        }
        ByteBuffer out = ByteBuffer.allocate(size);
        int selector = 31 - Integer.numberOfLeadingZeros(count);
        out.putInt(0x00010000).putShort((short) count).putShort((short) (16 << selector))
                .putShort((short) selector).putShort((short) (16 * count - (16 << selector)));
        int at = 12 + 16 * count;
        byte[] arr = out.array();
        for (Map.Entry<String, byte[]> e : tables.entrySet()) {
            out.put(e.getKey().getBytes(StandardCharsets.ISO_8859_1));
            out.putInt(0).putInt(at).putInt(e.getValue().length);
            System.arraycopy(e.getValue(), 0, arr, at, e.getValue().length);
            at += (e.getValue().length + 3) & ~3;
        }
        return out.array();
    }

    static byte[] variable(String family) {
        return withTable(TestFonts.renamed(family), "fvar", fvar());
    }

    static byte[] withWeight(byte[] ttf, int weight) {
        ByteBuffer b = ByteBuffer.wrap(ttf);
        int tables = b.getShort(4) & 0xFFFF;
        for (int i = 0; i < tables; i++) {
            int at = 12 + 16 * i;
            if (new String(ttf, at, 4, StandardCharsets.ISO_8859_1).equals("OS/2")) {
                b.putShort(b.getInt(at + 8) + 4, (short) weight);
                return ttf;
            }
        }
        throw new IllegalArgumentException("The font has no OS/2 table");
    }

    private FontLibrary library() throws Exception {
        Path fonts = Files.createDirectories(dir.resolve("fonts"));
        Files.write(fonts.resolve("Var.ttf"), variable("Var Sans"));
        Files.write(fonts.resolve("VarThin.ttf"), withWeight(variable("Var Thin"), 100));
        Files.write(fonts.resolve("PrefStatic.ttf"), TestFonts.renamed("Pref Sans"));
        Files.write(fonts.resolve("PrefVariable.ttf"), variable("Pref Sans"));
        Files.write(fonts.resolve("M100.ttf"), withWeight(TestFonts.renamed("Multi Sans"), 100));
        Files.write(fonts.resolve("M400.ttf"), withWeight(TestFonts.renamed("Multi Sans"), 400));
        Files.write(fonts.resolve("M900.ttf"), withWeight(TestFonts.renamed("Multi Sans"), 900));
        return FontLibrary.of(List.of(fonts));
    }

    @Test
    void theScannerRecordsTheWeightAxis() throws Exception {
        FontLibrary lib = library();
        FontFace var = lib.exact("Var Sans", 400, false);
        assertNotNull(var);
        assertTrue(var.variableWeight());
        assertEquals(100, var.weightMin());
        assertEquals(900, var.weightMax());
        assertEquals(400, var.weight(), "the default instance is the face's weight");
        FontFace multi = lib.exact("Multi Sans", 400, false);
        assertNotNull(multi);
        assertFalse(multi.variableWeight());
        assertEquals(0, multi.weightMin());
    }

    @Test
    void aWeightInsideTheAxisMeetsTheVariableFaceWithAProportionalStroke() throws Exception {
        FontLibrary lib = library();
        FontFace at400 = lib.exact("Var Sans", 400, false);
        assertEquals(0, at400.embolden(), 1e-6);
        assertFalse(at400.syntheticBold());
        FontFace at600 = lib.exact("Var Sans", 600, false);
        assertFalse(at600.syntheticBold(), "the axis serves 600, no synthetic bold cliff");
        assertEquals(200 * UNIT, at600.embolden(), 1e-5);
        FontFace at700 = lib.exact("Var Sans", 700, false);
        assertEquals(300 * UNIT, at700.embolden(), 1e-5);
        FontFace at900 = lib.exact("Var Sans", 900, false);
        assertEquals(500 * UNIT, at900.embolden(), 1e-5);
        assertTrue(at900.embolden() > at600.embolden());
        FontFace bold = lib.find("Var Sans", true, false);
        assertEquals(at700.embolden(), bold.embolden(), 1e-6, "boolean bold asks for 700");
        assertFalse(bold.syntheticBold());
    }

    @Test
    void aWeightBelowTheDefaultCannotBeThinnedByAStroke() throws Exception {
        FontLibrary lib = library();
        FontFace at100 = lib.exact("Var Sans", 100, false);
        assertNotNull(at100);
        assertEquals(0, at100.embolden(), 1e-6, "drawn at the 400 default until outlines can be instanced");
        assertFalse(at100.syntheticBold());
    }

    @Test
    void aWeightBeyondTheAxisFallsBackToSyntheticBold() throws Exception {
        FontLibrary lib = library();
        FontFace beyond = lib.exact("Var Sans", 1000, false);
        assertNotNull(beyond);
        assertTrue(beyond.syntheticBold());
        assertEquals(500 * UNIT, beyond.embolden(), 1e-5, "the stroke reaches the axis end, synthetic bold goes past it");
    }

    @Test
    void theVariableFaceWinsInsideItsAxisAndTheStaticFaceAtItsOwnWeight() throws Exception {
        FontLibrary lib = library();
        FontFace at700 = lib.exact("Pref Sans", 700, false);
        assertNotNull(at700);
        assertTrue(at700.variableWeight(), "700 is on the axis, the static Regular is not");
        FontFace at400 = lib.exact("Pref Sans", 400, false);
        assertNotNull(at400);
        assertFalse(at400.variableWeight(), "both meet 400; the static face is drawn at exactly 400");
        assertEquals(0, at400.embolden(), 1e-6);
    }

    @Test
    void aThinVariableFaceNearItsDefaultIsNotStrokedToRegular() throws Exception {
        FontLibrary lib = library();
        FontFace near = lib.find("Var Thin", 200, false);
        assertEquals(100, near.weight());
        assertEquals(0, near.embolden(), 1e-6, "200 is near the 100 default; the static Thin rule would stroke it to 400");
        FontFace regular = lib.find("Var Thin", 400, false);
        assertTrue(regular.embolden() > 0, "400 is 300 above the default and is stroked toward it");
    }

    @Test
    void numericWeightsPickTheClosestStaticFace() throws Exception {
        FontLibrary lib = library();
        assertEquals(100, lib.exact("Multi Sans", 100, false).weight());
        assertEquals(100, lib.exact("Multi Sans", 250, false).weight());
        assertEquals(400, lib.exact("Multi Sans", 600, false).weight());
        assertEquals(900, lib.exact("Multi Sans", 900, false).weight());
        assertEquals(900, lib.find("Multi Sans", true, false).weight(), "boolean bold still asks for the heaviest");
        assertEquals(400, lib.find("Multi Sans", false, false).weight());
    }

    @Test
    void htmlKeepsTheNumericWeight() {
        assertEquals(100, look("100").weight);
        assertEquals(300, look("300").weight);
        assertEquals(500, look("500").weight);
        assertFalse(look("500").bold);
        assertEquals(600, look("600").weight);
        assertTrue(look("600").bold);
        assertEquals(900, look("900").weight);
        assertEquals(700, look("bold").weight);
        assertEquals(400, look("normal").weight);
        assertEquals(400, look("99999999999").weight);
    }

    @Test
    void bolderAndLighterFollowTheInheritedWeight() {
        assertEquals(400, childOf(100, "bolder"));
        assertEquals(700, childOf(400, "bolder"));
        assertEquals(900, childOf(900, "bolder"));
        assertEquals(700, childOf(900, "lighter"));
        assertEquals(400, childOf(700, "lighter"));
        assertEquals(100, childOf(400, "lighter"));
        assertEquals(100, childOf(100, "lighter"));
        assertEquals(300, new Look().child(Map.of("font-weight", "300"), 300, true)
                .child(Map.of(), 300, true).weight, "an undeclared weight inherits");
    }

    @Test
    void theRunStyleCarriesTheWeight() {
        RunStyle run = look("900").run();
        assertEquals(900, run.weight());
        assertTrue(run.bold());
        RunStyle plain = new RunStyle("Arial", 11, true, false, false, false, 0, -1, 0, false);
        assertEquals(700, plain.weight(), "a boolean style weighs what its bold asks for");
        assertEquals(300, plain.withWeight(300).weight());
        assertFalse(plain.withWeight(300).bold());
    }

    private static Look look(String weight) {
        return new Look().child(Map.of("font-weight", weight), 300, true);
    }

    private static int childOf(int parent, String weight) {
        Look p = new Look().child(Map.of("font-weight", Integer.toString(parent)), 300, true);
        return p.child(Map.of("font-weight", weight), 300, true).weight;
    }
}

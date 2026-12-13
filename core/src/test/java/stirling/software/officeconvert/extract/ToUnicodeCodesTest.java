package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;

class ToUnicodeCodesTest {

    private static final String MIXED = """
            /CIDInit /ProcSet findresource begin
            12 dict begin
            begincmap
            /CMapName /Mixed-UCS def
            /CMapType 2 def
            3 begincodespacerange
            <00> <7F>
            <0000> <00FF>
            <8141> <815A>
            endcodespacerange
            5 beginbfchar
            <41> <0050>
            <42> <005A>
            <0041> <0059>
            <8141> <0058>
            <8142> <0061>
            endbfchar
            endcmap
            CMapName currentdict /CMap defineresource pop
            end
            end
            """;

    private static ToUnicodeCodes parse(String cmap) {
        return ToUnicodeCodes.parse(cmap.getBytes(StandardCharsets.US_ASCII));
    }

    @Test
    void sameIntegerAtDifferentLengthsKeepsBothMappings() {
        ToUnicodeCodes codes = parse(MIXED);
        assertTrue(codes.mixedLengths());
        assertEquals("P", codes.unicode(0x41, 1));
        assertEquals("Y", codes.unicode(0x0041, 2));
        assertEquals("a", codes.unicode(0x8142, 2));
        assertEquals(null, codes.unicode(0x41, 3));
    }

    @Test
    void longestCodespaceMatchWinsOverShorterRange() {
        ToUnicodeCodes codes = parse(MIXED);
        // 00 41 is a two-byte code, 42 then stands alone, 00 43 is two bytes, 44 is one byte.
        byte[] bytes = {0x00, 0x41, 0x42, 0x00, 0x43, 0x44};
        assertEquals(2, codes.longestMatch(bytes, 0));
        assertEquals(1, codes.longestMatch(bytes, 2));
        assertEquals(2, codes.longestMatch(bytes, 3));
        assertEquals(1, codes.longestMatch(bytes, 5));
        // A leading byte that starts no two-byte range stays one byte even with bytes following.
        byte[] other = {0x41, (byte) 0x81, 0x42};
        assertEquals(1, codes.longestMatch(other, 0));
        assertEquals(2, codes.longestMatch(other, 1));
        assertEquals(-1, codes.longestMatch(new byte[] {(byte) 0xFF, 0x41}, 0));
    }

    @Test
    void laterBfcharOverridesOverlappingBfrange() {
        String cmap = MIXED.replace(
                "5 beginbfchar\n<41> <0050>\n<42> <005A>\n<0041> <0059>\n"
                        + "<8141> <0058>\n<8142> <0061>\nendbfchar\n",
                """
                2 beginbfrange
                <8141> <8143> <0058>
                <45> <47> [<006D> <006E> <006F>]
                endbfrange
                1 beginbfchar
                <8142> <0061>
                endbfchar
                """);
        ToUnicodeCodes codes = parse(cmap);
        assertEquals("X", codes.unicode(0x8141, 2));
        assertEquals("a", codes.unicode(0x8142, 2));
        assertEquals("Z", codes.unicode(0x8143, 2));
        assertEquals("m", codes.unicode(0x45, 1));
        assertEquals("o", codes.unicode(0x47, 1));
    }

    @Test
    void bfrangeDestinationIncrementsWithCarry() {
        ToUnicodeCodes codes = parse("""
                1 begincodespacerange
                <41> <43>
                endcodespacerange
                1 beginbfrange
                <41> <43> <00FF>
                endbfrange
                """);
        assertFalse(codes.mixedLengths());
        assertEquals("\u00FF", codes.unicode(0x41, 1));
        assertEquals("\u0100", codes.unicode(0x42, 1));
        assertEquals("\u0101", codes.unicode(0x43, 1));
    }
}

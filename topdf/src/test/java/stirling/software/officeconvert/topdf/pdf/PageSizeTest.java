package stirling.software.officeconvert.topdf.pdf;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

class PageSizeTest {

    @Test
    void namedSizesAreCaseAndSpaceProof() {
        assertEquals(PageSize.A4, PageSize.parse("a4"));
        assertEquals(PageSize.A4, PageSize.parse(" A4 "));
        assertEquals(PageSize.LETTER, PageSize.parse("Letter"));
        assertEquals(PageSize.A5, PageSize.parse("A5"));
    }

    @Test
    void customSizesTakeUnitsPerSide() {
        assertEquals(new PageSize(400, 600), PageSize.parse("400x600"));
        assertEquals(new PageSize(400, 600), PageSize.parse("400pt x 600pt"));
        assertEquals(612f, PageSize.parse("8.5x11in").width(), 0.01f);
        assertEquals(792f, PageSize.parse("8.5x11in").height(), 0.01f);
        assertEquals(PageSize.A4.width(), PageSize.parse("210x297mm").width(), 0.1f);
        assertEquals(PageSize.A4.height(), PageSize.parse("210x297mm").height(), 0.1f);
        assertEquals(PageSize.A4.width(), PageSize.parse("210mmx297").width(), 0.1f);
        assertEquals(PageSize.A4.height(), PageSize.parse("210mmx297").height(), 0.1f);
        assertEquals(PageSize.A5.width(), PageSize.parse("14.8x21cm").width(), 0.1f);
        assertEquals(PageSize.A5.height(), PageSize.parse("210x148mm").width(), 0.1f);
        assertEquals(PageSize.A5.width(), PageSize.parse("210x148mm").height(), 0.1f);
        assertEquals(300 * 72 / 25.4f, PageSize.parse("300x400mm").width(), 0.01f);
        assertEquals(400 * 72 / 25.4f, PageSize.parse("300x400mm").height(), 0.01f);
    }

    @Test
    void badSizesFailWithTheGrammar() {
        for (String bad : List.of("a3", "tabloid", "210x", "x297mm", "0x10mm", "-5x10", "10x10x10", "wide", "",
                "14401x10", "10xNaN")) {
            IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> PageSize.parse(bad), bad);
            assertTrue(e.getMessage().contains("a4, letter, a5"), bad + ": " + e.getMessage());
        }
    }
}

package stirling.software.officeconvert.topdf.xlsx;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.topdf.pdf.PageSize;

class XlsxPrintTest {

    @TempDir
    Path dir;

    @Test
    void paperSizeCodesMapToTheirOwnSheets() {
        // ST_PaperSize codes that used to fall through to A4: Letter Small, the numbered US envelopes, the C65/B6/
        // Italy/Monarch/personal envelopes, the fanfolds, ISO B4 and the Japanese double postcard.
        assertSize(2, PageSize.LETTER.width(), PageSize.LETTER.height());
        assertSize(19, 279, 639);
        assertSize(21, 324, 747);
        assertSize(22, 342, 792);
        assertSize(23, 360, 828);
        assertSize(32, mm(114), mm(229));
        assertSize(35, mm(176), mm(125));
        assertSize(36, mm(110), mm(230));
        assertSize(37, 279, 540);
        assertSize(38, 261, 468);
        assertSize(39, 1071, 792);
        assertSize(40, 612, 864);
        assertSize(41, 612, 936);
        assertSize(42, mm(250), mm(353));
        assertSize(43, mm(200), mm(148));
        assertSize(999, PageSize.A4.width(), PageSize.A4.height());
    }

    @Test
    void wideFirstPaperSizesPrintSidewaysInLandscape() throws Exception {
        String fanfold = "<sheetData><row r=\"1\">" + RawXlsx.inline("A1", "FANFOLD") + "</row></sheetData>"
                + "<pageSetup paperSize=\"39\" orientation=\"landscape\"/>";
        String b6 = "<sheetData><row r=\"1\">" + RawXlsx.inline("A1", "B6ENV") + "</row></sheetData>"
                + "<pageSetup paperSize=\"35\" orientation=\"landscape\"/>";
        XlsxTesting.Converted c = XlsxTesting.convert(dir, "wide.xlsx",
                new RawXlsx().sheet("Fanfold", fanfold).sheet("B6", b6).bytes());
        assertEquals(2, c.pages().size());
        assertSize(c.sizes().get(0), 1071, 792);
        assertSize(c.sizes().get(1), mm(176), mm(125));
        assertTrue(c.pages().get(0).contains("FANFOLD"), c.pages().get(0));
        assertTrue(c.pages().get(1).contains("B6ENV"), c.pages().get(1));
    }

    @Test
    void synthPrintWorkbookFitsTitlesAndHeaders() throws Exception {
        byte[] bytes;
        try (InputStream in = getClass().getResourceAsStream("/synth/xlsx-print/input.xlsx")) {
            assertNotNull(in, "synth/xlsx-print/input.xlsx on the test classpath");
            bytes = in.readAllBytes();
        }
        XlsxTesting.Converted c = XlsxTesting.convert(dir, "input.xlsx", bytes);
        int total = c.pages().size();
        assertTrue(total >= 5, "pages: " + total);
        // FitTitles comes first: Legal landscape, fitted to one page wide, its title row and odd header/footer on
        // every page, the last column already on the first page.
        assertTrue(c.pages().get(0).contains("COLH"), c.pages().get(0));
        for (int i = 0; i < total - 2; i++) {
            assertSize(c.sizes().get(i), 1008, 612);
            String page = c.pages().get(i);
            assertTrue(page.contains("TITLEHDR"), page);
            assertTrue(page.contains("FitHeader"), page);
            assertTrue(page.contains("Page " + (i + 1) + " of " + total), page);
        }
        assertSize(c.sizes().get(total - 2), 279, 639);
        assertTrue(c.pages().get(total - 2).contains("ENVELOPE9"), c.pages().get(total - 2));
        assertSize(c.sizes().get(total - 1), 612, 792);
        assertTrue(c.pages().get(total - 1).contains("LETTERSMALL"), c.pages().get(total - 1));
    }

    private static float mm(double v) {
        return (float) (v * 72 / 25.4);
    }

    private static void assertSize(int code, float width, float height) {
        PageSize size = PageSetup.byCode(code);
        assertEquals(width, size.width(), 0.01f, "paperSize " + code + " width");
        assertEquals(height, size.height(), 0.01f, "paperSize " + code + " height");
    }

    private static void assertSize(float[] size, float width, float height) {
        assertEquals(width, size[0], 1f, "page width");
        assertEquals(height, size[1], 1f, "page height");
    }
}

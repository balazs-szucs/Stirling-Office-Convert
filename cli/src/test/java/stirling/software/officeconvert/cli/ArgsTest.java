package stirling.software.officeconvert.cli;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import stirling.software.officeconvert.PdfToXlsx;
import stirling.software.officeconvert.lineart.LineArt;
import stirling.software.officeconvert.topdf.pdf.PageSize;

class ArgsTest {

    @Test
    void pageRanges() throws Usage {
        assertArrayEquals(new int[] {2, 5}, Args.pages("2-5"));
        assertArrayEquals(new int[] {2, 5}, Args.pages(" 2 - 5 "));
        assertArrayEquals(new int[] {3, 3}, Args.pages("3"));
        assertArrayEquals(new int[] {2, 0}, Args.pages("2-"));
        assertArrayEquals(new int[] {0, 5}, Args.pages("-5"));
        assertArrayEquals(new int[] {123456789, 123456789}, Args.pages("123456789"));
    }

    @Test
    void badPageRanges() {
        for (String bad : List.of("", " ", "abc", "1-2-3", "1234567890", "1,2")) {
            Usage e = assertThrows(Usage.class, () -> Args.pages(bad));
            assertEquals("--pages needs a range like 2-5, 3, 2- or -5, not '" + bad + "'", e.getMessage());
        }
    }

    @Test
    void imageOptionsMakeOptimizationLossy() throws Usage {
        assertNull(Args.parse(new String[] {"in.pdf", "--optimize"}).images());
        assertEquals(new stirling.software.officeconvert.optimize.PdfOptimizer.Images(150, 0.75f),
                Args.parse(new String[] {"in.pdf", "--optimize", "--image-dpi", "150"}).images());
        assertEquals(new stirling.software.officeconvert.optimize.PdfOptimizer.Images(96, 0.4f),
                Args.parse(new String[] {"in.pdf", "--optimize", "--image-dpi", "96", "--image-quality", "0.4"})
                        .images());
        assertTrue(Args.parse(new String[] {"in.pdf", "--optimize", "--grayscale"}).grayscale());
        assertNull(Args.parse(new String[] {"in.pdf", "--optimize", "--grayscale"}).images());
    }

    @Test
    void badImageOptions() {
        assertEquals("--image-dpi is a resolution from 1 to 2400, not '0'", assertThrows(Usage.class,
                () -> Args.parse(new String[] {"in.pdf", "--optimize", "--image-dpi", "0"})).getMessage());
        assertEquals("--image-quality is above 0 and at most 1, not 'high'", assertThrows(Usage.class,
                () -> Args.parse(new String[] {"in.pdf", "--optimize", "--image-dpi", "150", "--image-quality",
                        "high"})).getMessage());
        assertEquals("--image-quality goes with --image-dpi", assertThrows(Usage.class,
                () -> Args.parse(new String[] {"in.pdf", "--optimize", "--image-quality", "0.5"})).getMessage());
    }

    @Test
    void helpWinsOnlyBeforeAMistake() throws Usage {
        assertNull(Args.parse(new String[] {"in.pdf", "--help", "--bogus"}));
        assertEquals("unknown option --bogus",
                assertThrows(Usage.class, () -> Args.parse(new String[] {"--bogus", "-h"})).getMessage());
    }

    @Test
    void missingValueAndInput() {
        assertEquals("-o needs a value", assertThrows(Usage.class, () -> Args.parse(new String[] {"in.pdf", "-o"}))
                .getMessage());
        assertEquals("no PDF or Office document given",
                assertThrows(Usage.class, () -> Args.parse(new String[] {"-q"})).getMessage());
    }

    @Test
    void tableFilterDefaultsToBalanced() throws Usage {
        assertEquals(PdfToXlsx.TableFilter.BALANCED, Args.parse(new String[] {"in.pdf"}).tableFilter());
        assertEquals(PdfToXlsx.TableFilter.STRICT,
                Args.parse(new String[] {"in.pdf", "--table-filter", "Strict"}).tableFilter());
        assertEquals("--table-filter is strict, balanced or lenient, not 'loose'", assertThrows(Usage.class,
                () -> Args.parse(new String[] {"in.pdf", "--table-filter", "loose"})).getMessage());
    }

    @Test
    void formatIsNormalised() throws Usage {
        Args a = Args.parse(new String[] {"in.pdf", "--format", ".TXT"});
        assertEquals("txt", a.format());
        assertTrue(a.asksForOfficeFormat());
        assertFalse(a.asksForPdf());
        Args pdf = Args.parse(new String[] {"in.docx", "--format", "pdf"});
        assertTrue(pdf.asksForPdf());
        assertFalse(pdf.asksForOfficeFormat());
        Args none = Args.parse(new String[] {"in.pdf"});
        assertEquals("docx", none.format());
        assertFalse(none.asksForPdf() || none.asksForOfficeFormat());
    }

    @Test
    void urlsAndPathsAreSeparated() throws Usage {
        Args a = Args.parse(new String[] {"HTTPS://example.com", "in.pdf", "-"});
        assertEquals(List.of("HTTPS://example.com"), a.urls());
        assertEquals(List.of(Path.of("in.pdf"), Path.of("-")), a.inputs());
    }

    @Test
    void rewritesAreCollected() throws Usage {
        Args a = Args.parse(new String[] {"in.pdf", "--pdfa", "2b", "--line-art", "otsu", "--optimize"});
        assertEquals(Set.of(Mode.PDFA, Mode.LINE_ART, Mode.OPTIMIZE), a.rewrites());
        assertFalse(a.lineArtTuned());
        assertEquals(LineArt.Method.OTSU, a.lineArt().method());
        assertTrue(Args.parse(new String[] {"in.pdf", "--ink-color"}).lineArtTuned());
        assertTrue(Args.parse(new String[] {"in.pdf"}).rewrites().isEmpty());
    }

    @Test
    void paperSizeAndMarginAreUnsetByDefault() throws Usage {
        Args a = Args.parse(new String[] {"in.html"});
        assertNull(a.office().paperSize());
        assertNull(a.office().marginPt());
    }

    @Test
    void paperSizeAndMarginAreRead() throws Usage {
        Args a = Args.parse(new String[] {"in.html", "--paper-size", "Letter", "--margin", "36"});
        assertEquals(PageSize.LETTER, a.office().paperSize());
        assertEquals(36f, a.office().marginPt());
        assertEquals(PageSize.A5, Args.parse(new String[] {"in.txt", "--paper-size", "a5"}).office().paperSize());
        Args custom = Args.parse(new String[] {"in.csv", "--paper-size", "210x297mm", "--margin", "0"});
        assertEquals(PageSize.A4.width(), custom.office().paperSize().width(), 0.1f);
        assertEquals(PageSize.A4.height(), custom.office().paperSize().height(), 0.1f);
        assertEquals(0f, custom.office().marginPt());
        assertEquals(new PageSize(400, 600),
                Args.parse(new String[] {"in.html", "--paper-size", "400x600pt"}).office().paperSize());
        assertEquals(new PageSize(612, 792),
                Args.parse(new String[] {"in.html", "--paper-size", "8.5x11in"}).office().paperSize());
    }

    @Test
    void badPaperSizesAndMargins() {
        for (String bad : List.of("a3", "210x", "0x10mm", "10x10x10", "wide", "14401x10")) {
            assertEquals("--paper-size is a4, letter, a5 or <width>x<height> in pt, mm, cm or in, not '" + bad + "'",
                    assertThrows(Usage.class, () -> Args.parse(new String[] {"in.html", "--paper-size", bad}))
                            .getMessage(), bad);
        }
        assertEquals("--paper-size needs a value",
                assertThrows(Usage.class, () -> Args.parse(new String[] {"in.html", "--paper-size"})).getMessage());
        assertEquals("--margin is a margin in points from 0 to 1440, not '-1'",
                assertThrows(Usage.class, () -> Args.parse(new String[] {"in.html", "--margin", "-1"})).getMessage());
        assertEquals("--margin is a margin in points from 0 to 1440, not '1441'",
                assertThrows(Usage.class, () -> Args.parse(new String[] {"in.html", "--margin", "1441"})).getMessage());
        assertEquals("--margin needs a number, not 'wide'",
                assertThrows(Usage.class, () -> Args.parse(new String[] {"in.html", "--margin", "wide"})).getMessage());
        Usage combo = assertThrows(Usage.class,
                () -> Args.parse(new String[] {"in.html", "--paper-size", "a5", "--margin", "300"}));
        assertEquals("A margin of 300.0 pt leaves no room on a page of 419.53x595.28 pt", combo.getMessage());
        Usage reversed = assertThrows(Usage.class,
                () -> Args.parse(new String[] {"in.html", "--margin", "300", "--paper-size", "a5"}));
        assertEquals(combo.getMessage(), reversed.getMessage());
    }

    @Test
    void pagesAndPicturesAreRead() throws Usage {
        Args a = Args.parse(new String[] {"in.pdf", "--pages", "2-", "--pictures", " LossLess "});
        assertEquals(2, a.first());
        assertEquals(0, a.last());
        assertTrue(a.pagesGiven());
        assertEquals("--pictures is compact or lossless, not 'raw'",
                assertThrows(Usage.class, () -> Args.parse(new String[] {"in.pdf", "--pictures", "raw"})).getMessage());
    }
}

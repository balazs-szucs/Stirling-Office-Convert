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
import stirling.software.officeconvert.pdfa.PdfALevel;
import stirling.software.officeconvert.pdfa.PdfUALevel;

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
    void uaTwoPairsWithPdfaFourInEitherOrder() throws Usage {
        for (String[] argv : new String[][] {
                {"in.pdf", "--pdfa", "4", "--ua", "2"},
                {"in.pdf", "--ua", "2", "--pdfa", "4"},
                {"in.pdf", "--pdfa", "4", "--ua", "ua2"}}) {
            Args a = Args.parse(argv);
            assertEquals(PdfALevel.A4, a.pdfaLevel());
            assertEquals(PdfUALevel.UA2, a.uaLevel());
            assertEquals(Set.of(Mode.PDFA), a.rewrites());
        }
        assertNull(Args.parse(new String[] {"in.pdf"}).uaLevel());
        assertNull(Args.parse(new String[] {"in.pdf", "--pdfa", "4"}).uaLevel());
    }

    @Test
    void uaWithoutPdfaFourIsAUsageError() {
        String paired = "--ua 2 goes with --pdfa 4; give --pdfa 4 with --ua 2 (the PDF/UA-2 identification"
                + " is stamped only on a PDF/A-4 file)";
        assertEquals(paired, assertThrows(Usage.class, () -> Args.parse(new String[] {"in.pdf", "--ua", "2"}))
                .getMessage());
        for (String level : new String[] {"1a", "1b", "2a", "2b", "2u", "3a", "3b", "3u"}) {
            assertEquals(paired, assertThrows(Usage.class,
                    () -> Args.parse(new String[] {"in.pdf", "--pdfa", level, "--ua", "2"})).getMessage());
            assertEquals(paired, assertThrows(Usage.class,
                    () -> Args.parse(new String[] {"in.pdf", "--ua", "2", "--pdfa", level})).getMessage());
        }
        assertEquals(paired, assertThrows(Usage.class,
                () -> Args.parse(new String[] {"in.pdf", "--ua", "2", "--optimize"})).getMessage());
        assertEquals(paired, assertThrows(Usage.class,
                () -> Args.parse(new String[] {"in.pdf", "--ua", "2", "--line-art", "otsu"})).getMessage());
    }

    @Test
    void badUaLevelsAreUsageErrors() {
        assertEquals("--ua: Unknown PDF/UA level '1': use 2 (PDF/UA-2, stamped only with PDF/A-4)",
                assertThrows(Usage.class, () -> Args.parse(new String[] {"in.pdf", "--pdfa", "4", "--ua", "1"}))
                        .getMessage());
        assertEquals("--ua: Unknown PDF/UA level '9': use 2 (PDF/UA-2, stamped only with PDF/A-4)",
                assertThrows(Usage.class, () -> Args.parse(new String[] {"in.pdf", "--pdfa", "4", "--ua", "9"}))
                        .getMessage());
        assertEquals("--ua needs a value",
                assertThrows(Usage.class, () -> Args.parse(new String[] {"in.pdf", "--pdfa", "4", "--ua"}))
                        .getMessage());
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

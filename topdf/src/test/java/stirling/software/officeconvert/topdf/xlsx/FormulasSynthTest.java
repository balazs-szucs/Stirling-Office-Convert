package stirling.software.officeconvert.topdf.xlsx;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The {@code synth/formulas} trio: formula cells whose cached values were removed render empty (the reader never
 * recalculates), cached ones render, and the new {@code CfFormula} functions drive the conditional fills.
 */
class FormulasSynthTest {

    @TempDir
    Path dir;

    @Test
    void noCacheFormulasRenderEmptyAndNewCfFunctionsApply() throws Exception {
        byte[] xlsx;
        try (InputStream in = getClass().getResourceAsStream("/synth/formulas/input.xlsx")) {
            assertNotNull(in, "synth/formulas/input.xlsx");
            xlsx = in.readAllBytes();
        }
        XlsxTesting.Converted converted = XlsxTesting.convert(dir, "formulas.xlsx", xlsx);
        String text = converted.all();
        assertTrue(text.contains("Apple") && text.contains("Banana") && text.contains("Cherry"), text);
        // Column F totals are cached (75/20/12); columns D/E have none, so each total appears exactly as
        // often as its cached/quantity occurrences, never once more from a recalculated D cell.
        assertEquals(1, occurrences(text, "75"), text);
        assertEquals(1, occurrences(text, "20"), text);
        assertEquals(2, occurrences(text, "12"), text);

        Path pdf = dir.resolve("formulas.xlsx.pdf");
        assertTrue(Files.exists(pdf), "converted pdf");
        BufferedImage img;
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            img = new PDFRenderer(doc).renderImageWithDPI(0, 72);
        }
        // VLOOKUP($A2,$A$2:$C$4,2,FALSE)>15 : only Apple (Qty 30) is red in column A.
        Color appleCell = pixelLeftOf(img, "Apple", pdf);
        assertTrue(appleCell.getRed() > 200 && appleCell.getGreen() < 120 && appleCell.getBlue() < 120,
                "Apple cell " + appleCell);
        Color bananaCell = pixelLeftOf(img, "Banana", pdf);
        assertTrue(bananaCell.getRed() > 240 && bananaCell.getGreen() > 240, "Banana cell " + bananaCell);
        // AND(B2>AVERAGE($B$2:$B$4),ROUND($C2,0)>=2) : only Qty 30 is green in column B.
        Color qty30 = pixelLeftOf(img, "30", pdf);
        assertTrue(qty30.getGreen() > 120 && qty30.getRed() < 120, "Qty 30 cell " + qty30);
        Color qty5 = pixelLeftOf(img, "Banana", pdf);
        assertTrue(qty5.getGreen() > 240, "Banana row is not the green one: " + qty5);
    }

    private static int occurrences(String text, String token) {
        int n = 0;
        int at = 0;
        while ((at = text.indexOf(token, at)) >= 0) {
            n++;
            at += token.length();
        }
        return n;
    }

    private static Color pixelLeftOf(BufferedImage img, String word, Path pdf) throws Exception {
        int[] at = find(word, pdf);
        assertTrue(at[0] > 2, "word not found: " + word);
        return new Color(img.getRGB(at[0] - 2, at[1]));
    }

    // Pixel position (72 dpi) of a word's first letter, as in XlsxContentTest.
    private static int[] find(String word, Path pdf) throws Exception {
        int[] out = new int[2];
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            new PDFTextStripper() {
                @Override
                protected void writeString(String text, List<org.apache.pdfbox.text.TextPosition> ps) {
                    int at = 0;
                    for (String token : text.split(" ", -1)) {
                        if (token.equals(word) && out[0] == 0 && at < ps.size()) {
                            out[0] = Math.round(ps.get(at).getXDirAdj());
                            out[1] = Math.round(ps.get(at).getYDirAdj() - ps.get(at).getHeightDir() / 2);
                        }
                        at += token.length() + 1;
                    }
                }
            }.getText(doc);
        }
        return out;
    }
}

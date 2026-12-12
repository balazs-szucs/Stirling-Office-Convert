package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.apache.pdfbox.cos.COSInteger;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDTrueTypeFont;
import org.apache.pdfbox.pdmodel.font.encoding.WinAnsiEncoding;
import org.junit.jupiter.api.Test;

/**
 * A letter must not come out bold just because its font dictionary says so
 * when the embedded program is a regular face (and vice versa): renderers
 * paint the embedded outlines, so the program's OS/2 weight wins.
 */
class BoldFontResolutionTest {

    @Test
    void regularProgramUnderBoldLabelIsNotBold() throws IOException {
        assertFalse(resolve(programBytes(400, "LiberationSans-Bold", 700)).bold());
    }

    @Test
    void boldProgramUnderRegularLabelIsBold() throws IOException {
        assertTrue(resolve(programBytes(700, "LiberationSans-Regular", 400)).bold());
    }

    @Test
    void strokeWidthAndModeDecideStrokeBold() throws IOException {
        Map<String, Boolean> boldByLetter = strokeBoldByWord();
        assertFalse(boldByLetter.get("e"), "plain fill");
        assertFalse(boldByLetter.get("o"), "hairline fill+stroke");
        assertTrue(boldByLetter.get("a"), "1pt fill+stroke");
        assertTrue(boldByLetter.get("n"), "1pt fill+stroke+clip");
        assertFalse(boldByLetter.get("u"), "stroke-only outline is not filled bold");
    }

    private static FontInfo resolve(PDFont font) {
        return new FontResolver().resolve(font);
    }

    /**
     * Loads Liberation Sans with its OS/2 weight class patched to {@code weight}
     * and the dictionary relabelled {@code baseFont} / {@code dictWeight}.
     */
    private static PDFont programBytes(int weight, String baseFont, int dictWeight) throws IOException {
        byte[] bytes;
        try (InputStream in = PDDocument.class.getResourceAsStream(
                "/org/apache/pdfbox/resources/ttf/LiberationSans-Regular.ttf")) {
            bytes = in.readAllBytes();
        }
        patchOs2Weight(bytes, weight);
        PDDocument document = new PDDocument();
        PDTrueTypeFont font = PDTrueTypeFont.load(document, new ByteArrayInputStream(bytes), WinAnsiEncoding.INSTANCE);
        font.getCOSObject().setItem(COSName.BASE_FONT, COSName.getPDFName(baseFont));
        var descriptor = font.getFontDescriptor().getCOSObject();
        descriptor.setItem(COSName.FONT_NAME, COSName.getPDFName(baseFont));
        descriptor.setItem(COSName.FONT_WEIGHT, COSInteger.get(dictWeight));
        return font;
    }

    private static void patchOs2Weight(byte[] ttf, int weight) {
        int numTables = (ttf[4] & 0xff) << 8 | ttf[5] & 0xff;
        for (int i = 0; i < numTables; i++) {
            int at = 12 + i * 16;
            if (ttf[at] == 'O' && ttf[at + 1] == 'S' && ttf[at + 2] == '/' && ttf[at + 3] == '2') {
                int offset = (ttf[at + 8] & 0xff) << 24 | (ttf[at + 9] & 0xff) << 16
                        | (ttf[at + 10] & 0xff) << 8 | ttf[at + 11] & 0xff;
                ttf[offset + 4] = (byte) (weight >>> 8);
                ttf[offset + 5] = (byte) weight;
                return;
            }
        }
        throw new AssertionError("no OS/2 table");
    }

    private static Map<String, Boolean> strokeBoldByWord() throws IOException {
        try (PDDocument document = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.LETTER);
            document.addPage(page);
            PDTrueTypeFont font;
            try (InputStream in = PDDocument.class.getResourceAsStream(
                    "/org/apache/pdfbox/resources/ttf/LiberationSans-Regular.ttf")) {
                font = PDTrueTypeFont.load(document, in, WinAnsiEncoding.INSTANCE);
            }
            PDResources resources = new PDResources();
            resources.put(COSName.getPDFName("F1"), font);
            page.setResources(resources);
            String content = "BT /F1 28 Tf 1 0 0 1 150 650 Tm (eeee) Tj ET\n"
                    + "q 0.1 w 2 Tr BT /F1 28 Tf 1 0 0 1 150 600 Tm (oooo) Tj ET Q\n"
                    + "q 1 w 2 Tr BT /F1 28 Tf 1 0 0 1 150 550 Tm (aaaa) Tj ET Q\n"
                    + "q 1 w 6 Tr BT /F1 28 Tf 1 0 0 1 150 500 Tm (nnnn) Tj ET Q\n"
                    + "q 1 w 1 Tr BT /F1 28 Tf 1 0 0 1 150 450 Tm (uuuu) Tj ET Q\n";
            PDStream stream = new PDStream(document);
            try (OutputStream out = stream.createOutputStream()) {
                out.write(content.getBytes(StandardCharsets.US_ASCII));
            }
            page.setContents(stream);
            List<PageData> pages = new ArrayList<>();
            new PageReader(document).read(0, 0, false, pages::add);
            java.util.Map<String, Boolean> byWord = new java.util.TreeMap<>();
            for (Glyph glyph : pages.getFirst().glyphs()) {
                byWord.merge(glyph.text, glyph.bold, (a, b) -> a && b);
            }
            assertEquals(5, byWord.size(), byWord.toString());
            return byWord;
        }
    }
}

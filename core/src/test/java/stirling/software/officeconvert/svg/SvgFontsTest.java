package stirling.software.officeconvert.svg;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.nio.ByteBuffer;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.junit.jupiter.api.Test;

class SvgFontsTest {

    @Test
    void codePointsABrowserWouldJoinToTheirNeighbourAreDrawnAsOutlines() {
        assertTrue(SvgFonts.shaped(0x1033));
        assertTrue(SvgFonts.shaped(0x0301));
        assertTrue(SvgFonts.shaped(0x200D));
        assertFalse(SvgFonts.shaped('A'));
        assertFalse(SvgFonts.shaped(0x0627));
        assertFalse(SvgFonts.shaped(0x4E2D));
    }

    @Test
    void aColourFontShipsWholeInsteadOfAGlyfOnlySubset() throws Exception {
        byte[] pdf;
        try (InputStream in = getClass().getResourceAsStream("/synth/colr-emoji/input.pdf")) {
            pdf = in.readAllBytes();
        }
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            PDFont font = doc.getPage(0).getResources().getFont(COSName.getPDFName("F1"));
            byte[] program;
            try (InputStream s = font.getFontDescriptor().getFontFile2().getCOSObject().createInputStream()) {
                program = s.readAllBytes();
            }
            SvgFonts fonts = new SvgFonts(f -> program);
            SvgFonts.Face face = fonts.face(font);
            face.used.add(0x1F600);
            byte[] subset = face.subset();
            assertArrayEquals(program, subset);
            ByteBuffer dir = ByteBuffer.wrap(subset);
            boolean colr = false;
            for (int i = 0; i < (dir.getShort(4) & 0xFFFF); i++) {
                colr |= dir.getInt(12 + 16 * i) == 0x434F4C52; // COLR
            }
            assertTrue(colr, "svg font lost its COLR table to subsetting");
        }
    }
}

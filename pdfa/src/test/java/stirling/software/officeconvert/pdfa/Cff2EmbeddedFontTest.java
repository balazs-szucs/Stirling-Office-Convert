package stirling.software.officeconvert.pdfa;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.geom.Rectangle2D;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;

import org.apache.fontbox.ttf.TTFParser;
import org.apache.fontbox.ttf.TrueTypeFont;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.io.RandomAccessReadBuffer;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * A FontFile3 /OpenType program with a CFF2 outline table: PDFBox cannot draw those
 * outlines, flags the font damaged and loads a substitute TrueType program. The PDF/A
 * pipeline instead rebuilds the font from its own converted outlines (; the synth
 * trio lives in core's test resources).
 */
class Cff2EmbeddedFontTest {

    @TempDir
    Path dir;

    private static final Set<Integer> CODES = Set.of(1, 2, 3, 4, 5, 6, 7, 8);

    private static Path trioInput() {
        Path in = Path.of("../core/src/test/resources/synth/cff2/input.pdf").toAbsolutePath().normalize();
        assertTrue(Files.exists(in), "synth trio input missing at " + in);
        return in;
    }

    private static PDFont font(PDDocument d) throws Exception {
        return d.getPage(0).getResources().getFont(COSName.getPDFName("F1"));
    }

    private static Rectangle2D hBounds(TrueTypeFont ttf) throws Exception {
        int gid = ttf.getUnicodeCmapLookup().getGlyphId('H');
        assertTrue(gid > 0, "converted font must carry an H glyph");
        return ttf.getGlyph().getGlyph(gid).getPath().getBounds2D();
    }

    @Test
    void aCff2FontIsRebuiltFromItsOwnOutlines() throws Exception {
        Path in = trioInput();
        Rectangle2D own;
        try (PDDocument d = Loader.loadPDF(in.toFile())) {
            PDFont f = font(d);
            var descriptor = ((PDType0Font) f).getDescendantFont().getFontDescriptor();
            assertTrue(TrueTypeSanity.cff2Outlines(descriptor));
            assertEquals(FontCheck.Verdict.REBUILD, FontCheck.check(f, CODES, PdfALevel.A1B));
            assertEquals(FontCheck.Verdict.REBUILD, FontCheck.check(f, CODES, PdfALevel.A2B));
            try (TrueTypeFont converted = new TTFParser()
                    .parse(new RandomAccessReadBuffer(WebFonts.toTrueType(f)))) {
                own = hBounds(converted);
            }
        }

        for (PdfALevel level : new PdfALevel[] {PdfALevel.A1B, PdfALevel.A2B}) {
            Path out = dir.resolve("a" + level.part() + ".pdf");
            PdfToPdfA.Result result = PdfToPdfA.convert(in, out, PdfToPdfA.Options.defaults().level(level));
            assertEquals(java.util.List.of(), result.substitutedFonts(),
                    level.label() + " must not substitute another font for the CFF2 program");
            assertEquals("pass",
                    Conformance.outcome(in, dir.resolve("check" + level.part() + ".pdf"),
                            PdfToPdfA.Options.defaults().level(level)));
            try (PDDocument d = Loader.loadPDF(out.toFile())) {
                assertEquals("Hello CFF2", new PDFTextStripper().getText(d).strip());
                PDFont f = font(d);
                var cid = ((PDType0Font) f).getDescendantFont();
                assertEquals("CIDFontType2", cid.getCOSObject().getNameAsString(COSName.SUBTYPE));
                assertNotNull(cid.getFontDescriptor().getFontFile2());
                byte[] program;
                try (InputStream s = cid.getFontDescriptor().getFontFile2().createInputStream()) {
                    program = s.readAllBytes();
                }
                try (TrueTypeFont rebuilt = new TTFParser().parse(new RandomAccessReadBuffer(program))) {
                    // A rebuilt Type0 program carries no cmap; its glyphs are addressed
                    // through the CIDToGIDMap (Identity-H: code 5 is the H glyph).
                    int gid = ((org.apache.pdfbox.pdmodel.font.PDCIDFontType2) cid).codeToGID(5);
                    assertTrue(gid > 0 && gid < rebuilt.getNumberOfGlyphs(), "H gid=" + gid);
                    Rectangle2D actual = rebuilt.getGlyph().getGlyph(gid).getPath().getBounds2D();
                    assertEquals(own.getMinX(), actual.getMinX(), 2, level.label() + " H minX");
                    assertEquals(own.getMinY(), actual.getMinY(), 2, level.label() + " H minY");
                    assertEquals(own.getMaxX(), actual.getMaxX(), 2, level.label() + " H maxX");
                    assertEquals(own.getMaxY(), actual.getMaxY(), 2, level.label() + " H maxY");
                }
            }
        }
    }

    @Test
    void theTrioInputKeepsItsOpenTypeProgramInTheRawObjects() throws Exception {
        // The program the verdicts above act on: CIDFontType0 with FontFile3 /OpenType.
        try (PDDocument d = Loader.loadPDF(trioInput().toFile())) {
            COSDictionary fonts = (COSDictionary) d.getPage(0).getResources().getCOSObject()
                    .getDictionaryObject(COSName.FONT);
            COSDictionary fontDict = (COSDictionary) fonts.getDictionaryObject(COSName.getPDFName("F1"));
            COSArray descendants = (COSArray) fontDict.getDictionaryObject(COSName.DESCENDANT_FONTS);
            COSDictionary cid = (COSDictionary) descendants.getObject(0);
            assertEquals("CIDFontType0", cid.getNameAsString(COSName.SUBTYPE));
            COSDictionary fd = (COSDictionary) cid.getDictionaryObject(COSName.FONT_DESC);
            COSStream stream = (COSStream) fd.getDictionaryObject(COSName.FONT_FILE3);
            assertNotNull(stream);
            assertEquals("OpenType", stream.getNameAsString(COSName.SUBTYPE));
        }
    }
}

package stirling.software.officeconvert.optimize;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.TreeSet;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * A FontFile3 /OpenType program with a CFF2 outline table cannot be shrunk by the
 * glyf-only Sfnt subsetter or the bare-CFF1 hollower, so the optimizer keeps it whole
 * (; the synth trio lives in core's test resources).
 */
class Cff2FontTest {

    @TempDir
    Path dir;

    private static Path trioInput() {
        Path in = Path.of("../core/src/test/resources/synth/cff2/input.pdf").toAbsolutePath().normalize();
        assertTrue(Files.exists(in), "synth trio input missing at " + in);
        return in;
    }

    private record Program(String descendantSubtype, byte[] bytes, String file3Subtype) {}

    // Raw COS walk, before any PDFontFactory font object renames FontFile3 in memory.
    private static Program rawProgram(Path pdf) throws Exception {
        try (PDDocument d = Loader.loadPDF(pdf.toFile())) {
            COSDictionary fonts = (COSDictionary) d.getPage(0).getResources().getCOSObject()
                    .getDictionaryObject(COSName.FONT);
            COSDictionary fontDict = (COSDictionary) fonts.getDictionaryObject(COSName.getPDFName("F1"));
            COSArray descendants = (COSArray) fontDict.getDictionaryObject(COSName.DESCENDANT_FONTS);
            COSDictionary cid = (COSDictionary) descendants.getObject(0);
            COSDictionary fd = (COSDictionary) cid.getDictionaryObject(COSName.FONT_DESC);
            assertFalse(fd.containsKey(COSName.FONT_FILE2), "program must stay in FontFile3");
            COSStream stream = (COSStream) fd.getDictionaryObject(COSName.FONT_FILE3);
            assertNotNull(stream, "FontFile3 missing");
            byte[] bytes;
            try (InputStream in = stream.createInputStream()) {
                bytes = in.readAllBytes();
            }
            return new Program(cid.getNameAsString(COSName.SUBTYPE), bytes,
                    stream.getNameAsString(COSName.SUBTYPE));
        }
    }

    private static Set<String> tables(byte[] sfnt) {
        Set<String> tags = new TreeSet<>();
        int n = ((sfnt[4] & 0xFF) << 8) | (sfnt[5] & 0xFF);
        for (int i = 0; i < n; i++) {
            tags.add(new String(sfnt, 12 + 16 * i, 4, StandardCharsets.ISO_8859_1));
        }
        return tags;
    }

    @Test
    void aCff2OpenTypeFontIsKeptWhole() throws Exception {
        Path in = trioInput();
        Program before = rawProgram(in);
        assertEquals("CIDFontType0", before.descendantSubtype());
        assertEquals("OpenType", before.file3Subtype());
        assertEquals("OTTO", new String(before.bytes(), 0, 4, StandardCharsets.ISO_8859_1));
        assertTrue(tables(before.bytes()).contains("CFF2"), tables(before.bytes()).toString());
        assertFalse(tables(before.bytes()).contains("glyf"));

        Path out = dir.resolve("optimized.pdf");
        PdfOptimizer.optimize(in, out, PdfOptimizer.Options.defaults().alwaysRewrite(true));

        Program after = rawProgram(out);
        assertEquals("CIDFontType0", after.descendantSubtype());
        assertEquals("OpenType", after.file3Subtype());
        assertArrayEquals(before.bytes(), after.bytes(), "the CFF2 program is kept whole, byte for byte");
        try (PDDocument d = Loader.loadPDF(out.toFile())) {
            assertEquals("Hello CFF2", new PDFTextStripper().getText(d).strip());
        }
    }
}

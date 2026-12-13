package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.apache.fontbox.ttf.TTFParser;
import org.apache.fontbox.ttf.TrueTypeFont;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.io.RandomAccessReadBuffer;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The EPUB {@code @font-face} stack for embedded PDF fonts: one subset file per
 * used face, descriptors (family, weight, style) matching that subset's name
 * table, the generic fallback last in the family stack, and manifest items.
 */
class PdfToEpubFontStackTest {

    @TempDir Path dir;

    private static byte[] liberation() throws Exception {
        try (InputStream in = PDDocument.class.getResourceAsStream(
                "/org/apache/pdfbox/resources/ttf/LiberationSans-Regular.ttf")) {
            assertNotNull(in);
            return in.readAllBytes();
        }
    }

    private record FaceSpec(String base, boolean bold, boolean italic, String text, String subfamily) {}

    private static final FaceSpec[] GEORGIA = {
        new FaceSpec("Georgia", false, false, "Regular Georgia quarter revenue grew", "Regular"),
        new FaceSpec("Georgia-Bold", true, false, "Bold Georgia quarter revenue grew", "Bold"),
        new FaceSpec("Georgia-Italic", false, true, "Italic Georgia quarter revenue grew", "Italic"),
        new FaceSpec("Georgia-BoldItalic", true, true, "BoldItalic Georgia quarter revenue grew", "Bold Italic"),
    };

    /** Four faces of one family (the shipped Liberation program renamed per face). */
    static Path georgiaPdf(Path file) throws Exception {
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.A4);
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                float y = 700;
                for (FaceSpec f : GEORGIA) {
                    PDType0Font font = PDType0Font.load(doc, new ByteArrayInputStream(liberation()), false);
                    var fd = font.getFontDescriptor();
                    fd.setFontFamily("Georgia");
                    fd.setFontName(f.base());
                    if (f.bold()) {
                        fd.setFontWeight(700);
                    }
                    if (f.italic()) {
                        fd.setItalicAngle(-12);
                    }
                    font.getCOSObject().setName(COSName.BASE_FONT, f.base());
                    font.getDescendantFont().getCOSObject().setName(COSName.BASE_FONT, f.base());
                    cs.beginText();
                    cs.setFont(font, 12);
                    cs.newLineAtOffset(72, y);
                    cs.showText(f.text());
                    cs.endText();
                    y -= 30;
                }
            }
            doc.getDocumentInformation().setTitle("Fontstack Probe");
            doc.save(file.toFile());
        }
        return file;
    }

    private static Map<String, byte[]> parts(Path epub) throws Exception {
        Map<String, byte[]> out = new LinkedHashMap<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(Files.readAllBytes(epub)))) {
            for (ZipEntry e; (e = zip.getNextEntry()) != null; ) {
                out.put(e.getName(), zip.readAllBytes());
            }
        }
        return out;
    }

    private static String text(Map<String, byte[]> parts, String name) {
        byte[] b = parts.get(name);
        assertNotNull(b, name + " in " + parts.keySet());
        return new String(b, StandardCharsets.UTF_8);
    }

    @Test
    void eachUsedFaceIsEmbeddedWithMatchingDescriptors() throws Exception {
        Path pdf = georgiaPdf(dir.resolve("stack.pdf"));
        Path epub = dir.resolve("stack.epub");
        PdfToEpub.convert(pdf, epub, PdfToDocx.Options.defaults());
        Map<String, byte[]> book = parts(epub);
        String css = text(book, "OEBPS/styles/book.css");
        String opf = text(book, "OEBPS/content.opf");

        StringBuilder faces = new StringBuilder();
        for (int i = 0; i < GEORGIA.length; i++) {
            FaceSpec f = GEORGIA[i];
            String file = "OEBPS/fonts/font" + (i + 1) + ".ttf";
            byte[] sfnt = book.get(file);
            assertNotNull(sfnt, file + " in " + book.keySet());
            assertTrue(sfnt.length < liberation().length / 10,
                    "subset only: " + file + " is " + sfnt.length + " of " + liberation().length);
            faces.append("@font-face{font-family:'Georgia';font-weight:")
                    .append(f.bold() ? "bold" : "normal").append(";font-style:")
                    .append(f.italic() ? "italic" : "normal").append(";src:url(../fonts/font")
                    .append(i + 1).append(".ttf) format('truetype')}\n");
            assertTrue(opf.contains("<item id=\"font" + (i + 1) + "\" href=\"fonts/font" + (i + 1)
                    + ".ttf\" media-type=\"font/ttf\"/>"), opf);
            try (TrueTypeFont font = new TTFParser(true).parse(new RandomAccessReadBuffer(sfnt))) {
                assertEquals("Georgia", font.getNaming().getFontFamily(), file + " family");
                assertEquals(f.subfamily(), font.getNaming().getFontSubFamily(), file + " subfamily");
                assertTrue(font.getNumberOfGlyphs() < 40, file + " glyphs " + font.getNumberOfGlyphs());
                assertTrue(font.getUnicodeCmapLookup().getGlyphId('e') > 0, file + " covers used text");
                assertEquals(0, font.getUnicodeCmapLookup().getGlyphId('Z'), file + " drops unused text");
            }
        }
        assertTrue(css.startsWith(faces.toString()),
                "font faces lead the sheet, in first-use order:\n" + css);
        // the stack itself: the documents family first, the generic fallback last
        assertTrue(css.contains("body{font-family:'Georgia', serif;"), css);
    }

    @Test
    void standard14OnlyPdfAddsNoFontFiles() throws Exception {
        Path pdf = dir.resolve("plain.pdf");
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.A4);
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.beginText();
                cs.setFont(new PDType1Font(Standard14Fonts.FontName.TIMES_ROMAN), 12);
                cs.newLineAtOffset(72, 700);
                cs.showText("No embedded program here");
                cs.endText();
            }
            doc.getDocumentInformation().setTitle("Plain");
            doc.save(pdf.toFile());
        }
        Path epub = dir.resolve("plain.epub");
        PdfToEpub.convert(pdf, epub, PdfToDocx.Options.defaults());
        Map<String, byte[]> book = parts(epub);
        assertFalse(book.keySet().stream().anyMatch(n -> n.startsWith("OEBPS/fonts/")), book.keySet().toString());
        assertFalse(text(book, "OEBPS/styles/book.css").contains("@font-face"));
        assertFalse(text(book, "OEBPS/content.opf").contains("\"font"));
    }

    @Test
    void theKindleBookStillCarriesNoFontProgram() throws Exception {
        Path pdf = georgiaPdf(dir.resolve("kindle.pdf"));
        Path epub = dir.resolve("kindle.epub");
        PdfToEpub.convert(pdf, epub, PdfToDocx.Options.defaults());
        byte[] subset = parts(epub).get("OEBPS/fonts/font1.ttf");
        assertNotNull(subset, "the EPUB carries the subset font");
        Path azw3 = dir.resolve("kindle.azw3");
        PdfToAzw3.convert(pdf, azw3, PdfToDocx.Options.defaults());
        assertEquals(-1, indexOf(Files.readAllBytes(azw3), subset), "no font program in the KF8 book");
    }

    private static int indexOf(byte[] haystack, byte[] needle) {
        outer: for (int i = 0; i + needle.length <= haystack.length; i++) {
            for (int j = 0; j < needle.length; j++) {
                if (haystack[i + j] != needle[j]) {
                    continue outer;
                }
            }
            return i;
        }
        return -1;
    }
}

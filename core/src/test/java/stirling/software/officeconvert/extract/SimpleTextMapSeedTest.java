package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;

import org.apache.fontbox.ttf.TTFParser;
import org.apache.fontbox.ttf.TrueTypeFont;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSInteger;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.io.RandomAccessReadBuffer;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.font.PDTrueTypeFont;
import org.apache.pdfbox.pdmodel.font.encoding.WinAnsiEncoding;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.PdfToDocx;
import stirling.software.officeconvert.PdfToText;

class SimpleTextMapSeedTest {

    private static final String FONT = "/org/apache/pdfbox/resources/ttf/LiberationSans-Regular.ttf";

    // Synth shape: simple TrueType subset without a text map whose
    // /Differences name glyphs glyphNNNNN (no AGL reading) while the embedded
    // program cmap carries the text. The drawn math symbols are absent from
    // the shape pool, so only program synthesis can read them.
    private static final String LINE = "∑∫≤≥×÷";

    @TempDir Path dir;

    @Test
    void simpleFontWithoutUsableEncodingNamesIsReadFromItsProgramCmap() throws Exception {
        Path txt = dir.resolve("seeded.txt");
        PdfToText.convert(glyphNamedPdf(), txt, PdfToDocx.Options.defaults());
        String text = Files.readString(txt, StandardCharsets.UTF_8);
        assertTrue(text.contains(LINE), text);
    }

    @Test
    void simpleFontWithUsableEncodingNamesKeepsReadingThroughThem() throws Exception {
        Path pdf = dir.resolve("winansi.pdf");
        try (PDDocument doc = new PDDocument(); InputStream ttf = PDTrueTypeFont.class.getResourceAsStream(FONT)) {
            PDPage page = new PDPage(PDRectangle.A4);
            doc.addPage(page);
            PDTrueTypeFont font = PDTrueTypeFont.load(doc, ttf, WinAnsiEncoding.INSTANCE);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.beginText();
                cs.setFont(font, 14);
                cs.newLineAtOffset(72, 720);
                cs.showText("Hello world.");
                cs.endText();
            }
            doc.save(pdf.toFile());
        }
        Path txt = dir.resolve("winansi.txt");
        PdfToText.convert(pdf, txt, PdfToDocx.Options.defaults());
        String text = Files.readString(txt, StandardCharsets.UTF_8);
        assertTrue(text.contains("Hello world."), text);
    }

    private Path glyphNamedPdf() throws IOException {
        byte[] program;
        try (InputStream in = PDTrueTypeFont.class.getResourceAsStream(FONT)) {
            program = in.readAllBytes();
        }
        TrueTypeFont original = new TTFParser().parse(new RandomAccessReadBuffer(program));
        Map<Character, Integer> gids = new LinkedHashMap<>();
        for (int i = 0; i < LINE.length(); i++) {
            char c = LINE.charAt(i);
            int gid = original.getUnicodeCmapLookup().getGlyphId(c);
            assertTrue(gid > 0, () -> "test font lacks U+" + Integer.toHexString(c));
            gids.putIfAbsent(c, gid);
        }
        Path pdf = dir.resolve("glyphnamed.pdf");
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.A4);
            doc.addPage(page);
            PDTrueTypeFont font = PDTrueTypeFont.load(doc,
                    new ByteArrayInputStream(program), WinAnsiEncoding.INSTANCE);
            try (OutputStream out = font.getFontDescriptor().getFontFile2().getCOSObject()
                    .createOutputStream(COSName.FLATE_DECODE)) {
                out.write(withGlyphNames(program, original.getNumberOfGlyphs()));
            }
            COSArray differences = new COSArray();
            differences.add(COSInteger.get(1));
            Map<Character, Integer> codes = new LinkedHashMap<>();
            for (Map.Entry<Character, Integer> e : gids.entrySet()) {
                codes.put(e.getKey(), codes.size() + 1);
                differences.add(COSName.getPDFName(glyphName(e.getValue())));
            }
            COSDictionary encoding = new COSDictionary();
            encoding.setItem(COSName.TYPE, COSName.ENCODING);
            encoding.setItem(COSName.DIFFERENCES, differences);
            font.getCOSObject().setItem(COSName.ENCODING, encoding);
            PDResources resources = new PDResources();
            resources.put(COSName.getPDFName("F1"), font);
            page.setResources(resources);
            StringBuilder hex = new StringBuilder();
            for (int i = 0; i < LINE.length(); i++) {
                hex.append(HexFormat.of().withUpperCase().toHexDigits((byte) codes.get(LINE.charAt(i)).intValue()));
            }
            PDStream content = new PDStream(doc);
            try (OutputStream out = content.createOutputStream()) {
                out.write(("BT /F1 30 Tf 72 600 Td <" + hex + "> Tj ET").getBytes(StandardCharsets.US_ASCII));
            }
            page.setContents(content);
            doc.save(pdf.toFile());
        }
        return pdf;
    }

    private static String glyphName(int gid) {
        return String.format("glyph%05d", gid);
    }

    private static byte[] withGlyphNames(byte[] program, int numGlyphs) {
        int strings = 0;
        for (int gid = 0; gid < numGlyphs; gid++) {
            strings += 1 + glyphName(gid).length();
        }
        ByteBuffer table = ByteBuffer.allocate(34 + 2 * numGlyphs + strings);
        table.putInt(0x00020000).putInt(0).putShort((short) -100).putShort((short) 50).putInt(0);
        table.putInt(0).putInt(0).putInt(0).putInt(0);
        table.putShort((short) numGlyphs);
        for (int gid = 0; gid < numGlyphs; gid++) {
            table.putShort((short) (258 + gid));
        }
        for (int gid = 0; gid < numGlyphs; gid++) {
            String name = glyphName(gid);
            table.put((byte) name.length());
            for (int i = 0; i < name.length(); i++) {
                table.put((byte) name.charAt(i));
            }
        }
        int at = (program.length + 3) & ~3;
        byte[] out = Arrays.copyOf(program, at + table.capacity());
        System.arraycopy(table.array(), 0, out, at, table.capacity());
        ByteBuffer font = ByteBuffer.wrap(out);
        int tables = font.getShort(4) & 0xFFFF;
        for (int i = 0; i < tables; i++) {
            int entry = 12 + 16 * i;
            if (font.getInt(entry) == ('p' << 24 | 'o' << 16 | 's' << 8 | 't')) {
                font.putInt(entry + 8, at).putInt(entry + 12, table.capacity());
            }
        }
        return out;
    }
}

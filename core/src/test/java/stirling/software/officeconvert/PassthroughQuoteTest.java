package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HexFormat;

import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSInteger;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDTrueTypeFont;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Quote glyphs at codes whose passthrough text-map value is an undefined C1 control must not vanish. */
class PassthroughQuoteTest {

    private static final String FONT = "/org/apache/pdfbox/resources/ttf/LiberationSans-Regular.ttf";

    @TempDir Path dir;

    @Test
    void type1DifferencesQuotesSurviveAPassthroughMapAtUndefinedSlots() throws Exception {
        Path pdf = dir.resolve("type1-passthrough.pdf");
        String line = probeHex('A', 0x81, 'B') + probeHex(' ', 0x20, ' ')
                + probeHex('A', 0x8D, 'B') + probeHex(' ', 0x20, ' ')
                + probeHex('A', 0x8F, 'B') + probeHex(' ', 0x20, ' ')
                + probeHex('A', 0x90, 'B') + probeHex(' ', 0x20, ' ')
                + probeHex('A', 0x9D, 'B');
        String content = "BT /F1 14 Tf 72 720 Td <" + line + "> Tj ET";
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.A4);
            doc.addPage(page);
            COSDictionary encoding = new COSDictionary();
            encoding.setItem(COSName.BASE_ENCODING, COSName.WIN_ANSI_ENCODING);
            COSArray differences = new COSArray();
            differences.add(COSInteger.get(0x81));
            differences.add(COSName.getPDFName("quoteleft"));
            differences.add(COSInteger.get(0x8D));
            differences.add(COSName.getPDFName("quoteright"));
            differences.add(COSInteger.get(0x8F));
            differences.add(COSName.getPDFName("grave"));
            differences.add(COSInteger.get(0x90));
            differences.add(COSName.getPDFName("acute"));
            differences.add(COSInteger.get(0x9D));
            differences.add(COSName.getPDFName("quotesingle"));
            encoding.setItem(COSName.DIFFERENCES, differences);
            COSDictionary font = new COSDictionary();
            font.setItem(COSName.TYPE, COSName.FONT);
            font.setItem(COSName.SUBTYPE, COSName.TYPE1);
            font.setName(COSName.BASE_FONT, "Helvetica");
            font.setItem(COSName.ENCODING, encoding);
            COSStream map = doc.getDocument().createCOSStream();
            try (OutputStream out = map.createOutputStream()) {
                out.write(passthroughCmap().getBytes(StandardCharsets.US_ASCII));
            }
            font.setItem(COSName.TO_UNICODE, map);
            COSDictionary fonts = new COSDictionary();
            fonts.setItem(COSName.getPDFName("F1"), font);
            PDResources resources = new PDResources();
            resources.getCOSObject().setItem(COSName.FONT, fonts);
            page.setResources(resources);
            page.setContents(new PDStream(doc, new ByteArrayInputStream(
                    content.getBytes(StandardCharsets.US_ASCII))));
            doc.save(pdf.toFile());
        }
        Path txt = dir.resolve("type1-passthrough.txt");
        PdfToText.convert(pdf, txt, PdfToDocx.Options.defaults());
        String text = Files.readString(txt, StandardCharsets.UTF_8);
        assertTrue(text.contains("A\u2018B A\u2019B A`B A\u00B4B A'B"), text);
    }

    @Test
    void compositeQuotesSurviveAPassthroughMapAtUndefinedSlots() throws Exception {
        String line = "A\u2018B A\u2019B A`B A\u00B4B A'B";
        Path pdf = dir.resolve("composite-passthrough.pdf");
        try (PDDocument doc = new PDDocument(); InputStream ttf = PDTrueTypeFont.class.getResourceAsStream(FONT)) {
            PDPage page = new PDPage(PDRectangle.A4);
            doc.addPage(page);
            PDType0Font font = PDType0Font.load(doc, ttf, false);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.beginText();
                cs.setFont(font, 14);
                cs.newLineAtOffset(72, 720);
                cs.showText(line);
                cs.endText();
            }
            int[] undefined = {'\u2018', '\u2019', '`', '\u00B4', '\''};
            int[] slots = {0x81, 0x8D, 0x8F, 0x90, 0x9D};
            StringBuilder chars = new StringBuilder();
            int mapped = 0;
            for (int i = 0; i < line.length(); i++) {
                char c = line.charAt(i);
                if (chars.indexOf("<") >= 0 && alreadyMapped(chars, font, c)) {
                    continue;
                }
                int slot = c;
                for (int k = 0; k < undefined.length; k++) {
                    if (undefined[k] == c) slot = slots[k];
                }
                String code = HexFormat.of().withUpperCase().formatHex(font.encode(String.valueOf(c)));
                if (chars.indexOf("<" + code + ">") < 0) {
                    chars.append('<').append(code).append("> <").append(String.format("%04X", slot)).append(">\n");
                    mapped++;
                }
            }
            String cmap = "/CIDInit /ProcSet findresource begin\n12 dict begin\nbegincmap\n/CMapName /Passthrough-UCS def\n"
                    + "/CMapType 2 def\n1 begincodespacerange\n<0000> <FFFF>\nendcodespacerange\n" + mapped
                    + " beginbfchar\n" + chars + "endbfchar\nendcmap\nCMapName currentdict /CMap defineresource pop\nend\nend\n";
            COSStream map = doc.getDocument().createCOSStream();
            try (OutputStream out = map.createOutputStream()) {
                out.write(cmap.getBytes(StandardCharsets.US_ASCII));
            }
            font.getCOSObject().setItem(COSName.TO_UNICODE, map);
            doc.save(pdf.toFile());
        }
        Path txt = dir.resolve("composite-passthrough.txt");
        PdfToText.convert(pdf, txt, PdfToDocx.Options.defaults());
        String text = Files.readString(txt, StandardCharsets.UTF_8);
        assertTrue(text.contains(line), text);
    }

    private static boolean alreadyMapped(StringBuilder chars, PDType0Font font, char c) throws IOException {
        String code = HexFormat.of().withUpperCase().formatHex(font.encode(String.valueOf(c)));
        return chars.indexOf("<" + code + ">") >= 0;
    }

    private static String probeHex(int a, int code, int b) {
        return String.format("%02X%02X%02X", a, code, b);
    }

    private static String passthroughCmap() {
        StringBuilder sb = new StringBuilder("/CIDInit /ProcSet findresource begin\n12 dict begin\nbegincmap\n"
                + "/CMapName /Passthrough-UCS def\n/CMapType 2 def\n1 begincodespacerange\n<00> <FF>\nendcodespacerange\n");
        int[] codes = {0x20, 0x41, 0x42, 0x81, 0x8D, 0x8F, 0x90, 0x9D};
        sb.append(codes.length).append(" beginbfchar\n");
        for (int code : codes) {
            sb.append(String.format("<%02X> <%04X>\n", code, code));
        }
        return sb.append("endbfchar\nendcmap\nCMapName currentdict /CMap defineresource pop\nend\nend\n").toString();
    }
}

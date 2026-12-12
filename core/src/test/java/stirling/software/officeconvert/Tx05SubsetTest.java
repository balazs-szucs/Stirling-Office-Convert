package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

import org.apache.fontbox.cff.CFFFont;
import org.apache.fontbox.cff.CFFParser;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSInteger;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.cos.COSString;
import org.apache.pdfbox.io.RandomAccessReadBuffer;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDTrueTypeFont;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// TeX engines (pdfTeX glyphtounicode misses, XeTeX/xdvipdfmx and LuaTeX
// subsets) map glyphs that have no Unicode entry to Private Use in the
// ToUnicode CMap, in the BMP plane or the supplementary planes. The drawn
// glyph identity survives only in the embedded program (cmap or charset
// names), so extraction must recover it from there.
class Tx05SubsetTest {

    private static final String FONT = "/org/apache/pdfbox/resources/ttf/LiberationSans-Regular.ttf";
    private static final String LINE = "Hello TeX world. Office flight stuff!";

    // Bare name-keyed CFF subset (fontTools subset of STIXGeneral.otf, OFL;
    // glyph names are plain/space/period/exclam, no uniXXXX forms).
    private static final String CFF = "/tx05/stix-namekeyed.cff";

    @TempDir Path dir;

    @Test
    void supplementaryPuaTextMapRecoversFromEmbeddedCmap() throws Exception {
        Path pdf = compositePdf("supplementary-pua.pdf", cid -> supplementary(0xF0000 + cid), null);
        assertTrue(text(pdf).contains(LINE), text(pdf));
    }

    @Test
    void puaTextMapOnSubstitutedFontRecoversFromEmbeddedCmap() throws Exception {
        // A TeX-named face resolves as substituted; PUA readings of drawn
        // glyphs must still come from the embedded program.
        Path pdf = compositePdf("pua-substituted.pdf", cid -> Integer.toString(0xE000 + cid, 16),
                "ABCDEF+CMR10");
        assertTrue(text(pdf).contains(LINE), text(pdf));
    }

    @Test
    void nameKeyedCffPuaTextMapRecoversFromCharsetNames() throws Exception {
        Path pdf = cffPdf("cff-pua.pdf", "pua");
        assertTrue(text(pdf).contains(LINE), text(pdf));
    }

    @Test
    void nameKeyedCffWithoutTextMapRecoversFromCharsetNames() throws Exception {
        Path pdf = cffPdf("cff-no-tu.pdf", null);
        assertTrue(text(pdf).contains(LINE), text(pdf));
    }

    @Test
    void nameKeyedCffWithCorrectTextMapKeepsItsText() throws Exception {
        Path pdf = cffPdf("cff-control.pdf", "control");
        assertTrue(text(pdf).contains(LINE), text(pdf));
    }

    private interface Dest {
        String hex(int cid);
    }

    private static String supplementary(int cp) {
        int hi = 0xD800 + ((cp - 0x10000) >> 10);
        int lo = 0xDC00 + ((cp - 0x10000) & 0x3FF);
        return String.format("%04X%04X", hi, lo);
    }

    private Path compositePdf(String name, Dest dest, String baseFont) throws Exception {
        Path pdf = dir.resolve(name);
        try (PDDocument doc = new PDDocument();
                InputStream ttf = PDTrueTypeFont.class.getResourceAsStream(FONT)) {
            PDPage page = new PDPage(PDRectangle.A4);
            doc.addPage(page);
            PDType0Font font = PDType0Font.load(doc, ttf, false);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.beginText();
                cs.setFont(font, 14);
                cs.newLineAtOffset(72, 720);
                cs.showText(LINE);
                cs.endText();
            }
            StringBuilder chars = new StringBuilder();
            int mapped = 0;
            Map<Integer, Integer> seen = new HashMap<>();
            for (int i = 0; i < LINE.length(); i++) {
                int cid = cidOf(font, LINE.charAt(i));
                if (seen.putIfAbsent(cid, 1) == null) {
                    chars.append('<').append(String.format("%04X", cid)).append("> <")
                            .append(dest.hex(cid).toUpperCase()).append(">\n");
                    mapped++;
                }
            }
            String cmap = "/CIDInit /ProcSet findresource begin\n12 dict begin\nbegincmap\n/CMapName /TX05-UCS def\n"
                    + "/CMapType 2 def\n1 begincodespacerange\n<0000> <FFFF>\nendcodespacerange\n" + mapped
                    + " beginbfchar\n" + chars + "endbfchar\nendcmap\nCMapName currentdict /CMap defineresource pop\nend\nend\n";
            COSStream map = doc.getDocument().createCOSStream();
            try (OutputStream out = map.createOutputStream()) {
                out.write(cmap.getBytes(StandardCharsets.US_ASCII));
            }
            font.getCOSObject().setItem(COSName.TO_UNICODE, map);
            if (baseFont != null) {
                font.getCOSObject().setItem(COSName.BASE_FONT, COSName.getPDFName(baseFont));
            }
            doc.save(pdf.toFile());
        }
        return pdf;
    }

    private static int cidOf(PDType0Font font, char c) throws Exception {
        byte[] code = font.encode(String.valueOf(c));
        int cid = 0;
        for (byte b : code) {
            cid = (cid << 8) | (b & 0xFF);
        }
        return cid;
    }

    private Path cffPdf(String name, String mode) throws Exception {
        byte[] program;
        try (InputStream in = Tx05SubsetTest.class.getResourceAsStream(CFF)) {
            program = in.readAllBytes();
        }
        CFFFont cff = new CFFParser().parse(new RandomAccessReadBuffer(program)).get(0);
        Map<String, Integer> byName = new HashMap<>();
        for (int gid = 0; gid < cff.getNumCharStrings(); gid++) {
            byName.putIfAbsent(cff.getCharset().getNameForGID(gid), gid);
        }
        StringBuilder hex = new StringBuilder();
        Map<Integer, Integer> codepoints = new HashMap<>();
        for (int i = 0; i < LINE.length(); i++) {
            char c = LINE.charAt(i);
            String glyph = switch (c) {
                case ' ' -> "space";
                case '.' -> "period";
                case '!' -> "exclam";
                default -> String.valueOf(c);
            };
            Integer gid = byName.get(glyph);
            assertTrue(gid != null, "no glyph " + glyph + " in test CFF");
            hex.append(String.format("%04X", gid));
            codepoints.put(gid, (int) c);
        }
        Path pdf = dir.resolve(name);
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.A4);
            doc.addPage(page);

            COSStream programStream = doc.getDocument().createCOSStream();
            programStream.setItem(COSName.SUBTYPE, COSName.getPDFName("CIDFontType0C"));
            try (OutputStream out = programStream.createOutputStream()) {
                out.write(program);
            }
            COSDictionary descriptor = new COSDictionary();
            descriptor.setItem(COSName.TYPE, COSName.getPDFName("FontDescriptor"));
            descriptor.setItem(COSName.FONT_NAME, COSName.getPDFName("ABCDEF+STIXTx05"));
            descriptor.setItem(COSName.FLAGS, COSInteger.get(32));
            descriptor.setItem(COSName.FONT_BBOX, bbox());
            descriptor.setItem(COSName.ITALIC_ANGLE, COSInteger.get(0));
            descriptor.setItem(COSName.ASCENT, COSInteger.get(800));
            descriptor.setItem(COSName.DESCENT, COSInteger.get(-200));
            descriptor.setItem(COSName.CAP_HEIGHT, COSInteger.get(700));
            descriptor.setItem(COSName.STEM_V, COSInteger.get(80));
            descriptor.setItem(COSName.FONT_FILE3, programStream);

            COSDictionary info = new COSDictionary();
            info.setItem(COSName.REGISTRY, new COSString("Adobe"));
            info.setItem(COSName.ORDERING, new COSString("Identity"));
            info.setItem(COSName.SUPPLEMENT, COSInteger.get(0));

            COSDictionary descendant = new COSDictionary();
            descendant.setItem(COSName.TYPE, COSName.FONT);
            descendant.setItem(COSName.SUBTYPE, COSName.CID_FONT_TYPE0);
            descendant.setItem(COSName.BASE_FONT, COSName.getPDFName("ABCDEF+STIXTx05"));
            descendant.setItem(COSName.CIDSYSTEMINFO, info);
            descendant.setItem(COSName.FONT_DESC, descriptor);
            descendant.setItem(COSName.DW, COSInteger.get(500));

            COSDictionary font = new COSDictionary();
            font.setItem(COSName.TYPE, COSName.FONT);
            font.setItem(COSName.SUBTYPE, COSName.TYPE0);
            font.setItem(COSName.BASE_FONT, COSName.getPDFName("ABCDEF+STIXTx05-Identity-H"));
            font.setItem(COSName.ENCODING, COSName.IDENTITY_H);
            COSArray descendants = new COSArray();
            descendants.add(descendant);
            font.setItem(COSName.DESCENDANT_FONTS, descendants);
            if (mode != null) {
                StringBuilder chars = new StringBuilder();
                for (Map.Entry<Integer, Integer> e : codepoints.entrySet()) {
                    int dest = "pua".equals(mode) ? 0xE000 + e.getKey() : e.getValue();
                    chars.append('<').append(String.format("%04X", e.getKey())).append("> <")
                            .append(String.format("%04X", dest)).append(">\n");
                }
                String cmapText = "/CIDInit /ProcSet findresource begin\n12 dict begin\nbegincmap\n"
                        + "/CMapName /TX05-UCS def\n/CMapType 2 def\n1 begincodespacerange\n<0000> <FFFF>\n"
                        + "endcodespacerange\n" + codepoints.size() + " beginbfchar\n" + chars
                        + "endbfchar\nendcmap\nCMapName currentdict /CMap defineresource pop\nend\nend\n";
                COSStream map = doc.getDocument().createCOSStream();
                try (OutputStream out = map.createOutputStream()) {
                    out.write(cmapText.getBytes(StandardCharsets.US_ASCII));
                }
                font.setItem(COSName.TO_UNICODE, map);
            }

            COSDictionary resources = new COSDictionary();
            COSDictionary fonts = new COSDictionary();
            fonts.setItem(COSName.getPDFName("F1"), font);
            resources.setItem(COSName.FONT, fonts);
            page.getCOSObject().setItem(COSName.RESOURCES, resources);

            COSStream content = doc.getDocument().createCOSStream();
            String show = "BT /F1 14 Tf 72 720 Td <" + hex + "> Tj ET\n";
            try (OutputStream out = content.createOutputStream()) {
                out.write(show.getBytes(StandardCharsets.US_ASCII));
            }
            page.getCOSObject().setItem(COSName.CONTENTS, content);
            doc.save(pdf.toFile());
        }
        return pdf;
    }

    private static COSArray bbox() {
        COSArray bbox = new COSArray();
        bbox.add(COSInteger.get(0));
        bbox.add(COSInteger.get(-200));
        bbox.add(COSInteger.get(1000));
        bbox.add(COSInteger.get(800));
        return bbox;
    }

    private String text(Path pdf) throws Exception {
        Path txt = pdf.resolveSibling(pdf.getFileName() + ".txt");
        PdfToText.convert(pdf, txt, PdfToDocx.Options.defaults());
        return Files.readString(txt, StandardCharsets.UTF_8);
    }
}

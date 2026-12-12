package stirling.software.officeconvert.extract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;

import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSInteger;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSString;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.junit.jupiter.api.Test;

// A truncated PDF can lose a CID font's /W array and its embedded program together.
class MissingWidthsGlyphOrderTest {

    @Test
    void glyphsStayInWrittenOrderWithoutWidths() throws IOException {
        try (PDDocument document = new PDDocument()) {
            PDPage page = new PDPage();
            PDResources resources = new PDResources();
            resources.put(COSName.getPDFName("F4"), missingWidthsFont(document));
            page.setResources(resources);
            document.addPage(page);
            PDStream stream = new PDStream(document);
            String content = "BT /F4 12 Tf 1 0 0 1 70 700 Tm [<0001><0002><0003>] TJ ET\n"
                    + "BT /F4 12 Tf 1 0 0 1 88 700 Tm [<0004><0005>] TJ ET\n";
            try (OutputStream out = stream.createOutputStream()) {
                out.write(content.getBytes(StandardCharsets.US_ASCII));
            }
            page.setContents(stream);
            List<PageData> pages = new ArrayList<>();
            new PageReader(document).read(0, 0, false, pages::add);
            List<Glyph> glyphs = pages.getFirst().glyphs();
            String byX = glyphs.stream()
                    .sorted(Comparator.comparingDouble(g -> g.x))
                    .map(g -> g.text)
                    .collect(Collectors.joining());
            assertEquals("ABCDE", byX, glyphs.toString());
            assertTrue(Math.abs(glyphs.get(0).width - 722f / 1000f * 12f) < 1.5f, glyphs.get(0).width + "");
        }
    }

    @Test
    void truncatedShapeFixtureStaysInOrder(@org.junit.jupiter.api.io.TempDir Path dir) throws IOException {
        Path pdf = dir.resolve("fixture.pdf");
        try (InputStream in = getClass().getResourceAsStream("/synth/truncated-missing-widths/input.pdf")) {
            Files.copy(in, pdf);
        }
        String text = stirling.software.officeconvert.OfficeConvert.text(pdf);
        assertTrue(text.contains("HelloWorld"), text);
    }

    private static PDType0Font missingWidthsFont(PDDocument document) throws IOException {
        COSDictionary descriptor = new COSDictionary();
        descriptor.setItem(COSName.TYPE, COSName.getPDFName("FontDescriptor"));
        descriptor.setItem(COSName.FONT_NAME, COSName.getPDFName("ABCDEE+TimesNewRoman"));
        descriptor.setItem(COSName.AVG_WIDTH, COSInteger.get(480));
        descriptor.setItem(COSName.MAX_WIDTH, COSInteger.get(1000));
        descriptor.setItem(COSName.MISSING_WIDTH, COSInteger.get(1000));
        descriptor.setItem(COSName.FLAGS, COSInteger.get(32));
        COSArray bbox = new COSArray();
        for (int v : new int[] {-568, -216, 2000, 693}) {
            bbox.add(COSInteger.get(v));
        }
        descriptor.setItem(COSName.FONT_BBOX, bbox);
        descriptor.setItem(COSName.ASCENT, COSInteger.get(891));
        descriptor.setItem(COSName.DESCENT, COSInteger.get(-216));
        descriptor.setItem(COSName.CAP_HEIGHT, COSInteger.get(693));
        descriptor.setItem(COSName.STEM_V, COSInteger.get(80));

        COSDictionary systemInfo = new COSDictionary();
        systemInfo.setItem(COSName.REGISTRY, new COSString("Adobe"));
        systemInfo.setItem(COSName.ORDERING, new COSString("UCS"));
        systemInfo.setItem(COSName.SUPPLEMENT, COSInteger.get(0));

        COSDictionary descendant = new COSDictionary();
        descendant.setItem(COSName.TYPE, COSName.FONT);
        descendant.setItem(COSName.SUBTYPE, COSName.getPDFName("CIDFontType2"));
        descendant.setItem(COSName.BASE_FONT, COSName.getPDFName("ABCDEE+TimesNewRoman"));
        descendant.setItem(COSName.getPDFName("CIDSystemInfo"), systemInfo);
        descendant.setItem(COSName.getPDFName("FontDescriptor"), descriptor);
        descendant.setItem(COSName.DW, COSInteger.get(1000));

        COSArray descendants = new COSArray();
        descendants.add(descendant);

        PDStream toUnicode = new PDStream(document);
        String cmap = "/CIDInit /ProcSet findresource begin\n12 dict begin\nbegincmap\n"
                + "/CIDSystemInfo << /Registry (Adobe) /Ordering (UCS) /Supplement 0 >> def\n"
                + "/CMapName /Adobe-Identity-UCS def\n/CMapType 2 def\n"
                + "1 begincodespacerange\n<0000> <FFFF>\nendcodespacerange\n"
                + "5 beginbfchar\n<0001> <0041>\n<0002> <0042>\n<0003> <0043>\n<0004> <0044>\n<0005> <0045>\n"
                + "endbfchar\nendcmap\nCMapName currentdict /CMap defineresource pop\nend\nend\n";
        try (OutputStream out = toUnicode.createOutputStream()) {
            out.write(cmap.getBytes(StandardCharsets.US_ASCII));
        }

        COSDictionary type0 = new COSDictionary();
        type0.setItem(COSName.TYPE, COSName.FONT);
        type0.setItem(COSName.SUBTYPE, COSName.TYPE0);
        type0.setItem(COSName.BASE_FONT, COSName.getPDFName("ABCDEE+TimesNewRoman"));
        type0.setItem(COSName.ENCODING, COSName.IDENTITY_H);
        type0.setItem(COSName.DESCENDANT_FONTS, descendants);
        type0.setItem(COSName.TO_UNICODE, toUnicode.getCOSObject());
        return new PDType0Font(type0);
    }
}

package stirling.software.officeconvert.topdf.docx;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.IntPredicate;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// WordArt beyond the plain stretch: gradient text fills, slant warps, shadows and letter outlines, in both the
// DrawingML (wps) and VML spellings Word writes. The synth trio in resources/synth/wordart stacks the same shapes.
class DocxWordArtEffectsTest {

    @TempDir
    Path dir;

    private static long emu(float pt) {
        return Math.round(pt * 12700);
    }

    private static final String STYLES = "<w:docDefaults><w:rPrDefault><w:rPr><w:rFonts w:ascii=\"Liberation Sans\""
            + " w:hAnsi=\"Liberation Sans\"/><w:sz w:val=\"20\"/></w:rPr></w:rPrDefault></w:docDefaults>";

    private DocxDoc doc() {
        return new DocxDoc().styles(STYLES);
    }

    private static String dmlArt(float y, String warp, String rPrExtra, String spPrExtra, String text) {
        return "<w:p><w:r><w:drawing><wp:anchor distT=\"0\" distB=\"0\" distL=\"0\" distR=\"0\" simplePos=\"0\""
                + " relativeHeight=\"1\" behindDoc=\"0\" locked=\"0\" layoutInCell=\"1\" allowOverlap=\"1\">"
                + "<wp:simplePos x=\"0\" y=\"0\"/><wp:positionH relativeFrom=\"page\"><wp:posOffset>" + emu(100)
                + "</wp:posOffset></wp:positionH><wp:positionV relativeFrom=\"page\"><wp:posOffset>" + emu(y)
                + "</wp:posOffset></wp:positionV><wp:extent cx=\"" + emu(300) + "\" cy=\"" + emu(120) + "\"/>"
                + "<wp:wrapNone/><wp:docPr id=\"5\" name=\"WordArt 5\"/><a:graphic><a:graphicData"
                + " uri=\"http://schemas.microsoft.com/office/word/2010/wordprocessingShape\"><wps:wsp><wps:cNvSpPr"
                + " txBox=\"1\"/><wps:spPr><a:xfrm><a:off x=\"0\" y=\"0\"/><a:ext cx=\"" + emu(300) + "\" cy=\""
                + emu(120) + "\"/></a:xfrm><a:prstGeom prst=\"rect\"/>" + spPrExtra
                + "</wps:spPr><wps:txbx><w:txbxContent><w:p><w:r>"
                + "<w:rPr xmlns:w14=\"http://schemas.microsoft.com/office/word/2010/wordml\"><w:rFonts"
                + " w:ascii=\"Liberation Sans\" w:hAnsi=\"Liberation Sans\"/><w:sz w:val=\"2\"/>" + rPrExtra
                + "</w:rPr><w:t>" + text + "</w:t></w:r>"
                + "</w:p></w:txbxContent></wps:txbx><wps:bodyPr fromWordArt=\"1\" wrap=\"square\"><a:prstTxWarp"
                + " prst=\"" + warp + "\"><a:avLst/></a:prstTxWarp><a:noAutofit/></wps:bodyPr></wps:wsp></a:graphicData>"
                + "</a:graphic></wp:anchor></w:drawing></w:r></w:p>";
    }

    private static String solidFill(String rgb, String alpha) {
        return "<w14:textFill><w14:solidFill><w14:srgbClr w14:val=\"" + rgb + "\">"
                + (alpha == null ? "" : "<w14:alpha w14:val=\"" + alpha + "\"/>")
                + "</w14:srgbClr></w14:solidFill></w14:textFill>";
    }

    private static String vmlArt(String attrs, String inner, String textpathStyle, String text) {
        return "<w:p><w:r><w:pict><v:shape id=\"wa\" type=\"#_x0000_t136\" style=\"position:absolute;"
                + "margin-left:100pt;margin-top:200pt;width:300pt;height:120pt;z-index:-1;"
                + "mso-position-horizontal-relative:page;mso-position-vertical-relative:page\" " + attrs + ">"
                + inner + "<v:textpath style=\"" + textpathStyle + "\" string=\"" + text + "\"/></v:shape></w:pict></w:r></w:p>";
    }

    private BufferedImage render(String name, String body) throws IOException {
        DocxDoc.Rendered r = DocxDoc.render(dir, name, doc().body(body + DocxDoc.p("Body")).bytes());
        assertTrue(r.text().contains("HOLD") || r.text().contains("GRADIENT") || r.text().contains("Body"),
                r.text());
        try (PDDocument d = r.open()) {
            return new PDFRenderer(d).renderImage(0, 1);
        }
    }

    private static int count(BufferedImage img, int x0, int y0, int x1, int y1, IntPredicate rgb) {
        int n = 0;
        for (int y = y0; y < y1 && y < img.getHeight(); y++) {
            for (int x = x0; x < x1 && x < img.getWidth(); x++) {
                if (rgb.test(img.getRGB(x, y) & 0xFFFFFF)) {
                    n++;
                }
            }
        }
        return n;
    }

    private static boolean red(int rgb) {
        return (rgb >> 16 & 0xFF) > 200 && (rgb >> 8 & 0xFF) < 80 && (rgb & 0xFF) < 80;
    }

    private static boolean blue(int rgb) {
        return (rgb & 0xFF) > 200 && (rgb >> 16 & 0xFF) < 80 && (rgb >> 8 & 0xFF) < 80;
    }

    private static boolean black(int rgb) {
        return rgb == 0;
    }

    private static Color pixel(BufferedImage page, int x, int y) {
        return new Color(page.getRGB(x, y));
    }

    private static int[] inkRows(BufferedImage img, int x0, int x1, int y0, int y1) {
        int top = -1;
        int bottom = -1;
        for (int y = y0; y < y1; y++) {
            for (int x = x0; x < x1; x++) {
                if ((img.getRGB(x, y) & 0xFFFFFF) != 0xFFFFFF) {
                    top = top < 0 ? y : top;
                    bottom = y;
                    break;
                }
            }
        }
        return new int[] {top, bottom};
    }

    @Test
    void gradientTextFillRunsRedToBlueAcrossDrawingMlWordArt() throws IOException {
        String grad = "<w14:textFill><w14:gradFill><a:gsLst>"
                + "<a:gs pos=\"0\"><a:srgbClr val=\"FF0000\"/></a:gs>"
                + "<a:gs pos=\"100000\"><a:srgbClr val=\"0000FF\"/></a:gs></a:gsLst>"
                + "<a:lin ang=\"0\" scaled=\"1\"/></w14:gradFill></w14:textFill>";
        BufferedImage page = render("dmlgrad", dmlArt(200, "textPlain", grad, "", "HOLD"));
        assertTrue(count(page, 100, 200, 200, 320, DocxWordArtEffectsTest::red) > 300,
                "red at the left of the text");
        assertTrue(count(page, 300, 200, 400, 320, DocxWordArtEffectsTest::blue) > 300,
                "blue at the right of the text");
    }

    @Test
    void solidTextFillAlphaIsOpacity() throws IOException {
        BufferedImage page = render("dmlalpha", dmlArt(200, "textPlain", solidFill("FF0000", "100000"), "", "HOLD"));
        assertTrue(count(page, 100, 200, 400, 320, DocxWordArtEffectsTest::red) > 1000,
                "a fully opaque text fill must not vanish");
    }

    @Test
    void drawingMlWordArtShadowFallsBelowTheText() throws IOException {
        String shadow = "<a:effectLst><a:outerShdw blurRad=\"0\" dist=\"190500\" dir=\"5400000\" rotWithShape=\"0\">"
                + "<a:srgbClr val=\"FF0000\"/></a:outerShdw></a:effectLst>";
        BufferedImage page = render("dmlshadow",
                dmlArt(200, "textPlain", solidFill("000000", null), shadow, "HOLD"));
        assertTrue(count(page, 100, 300, 400, 318, DocxWordArtEffectsTest::red) > 20,
                "the shadow copy sits 15 pt below the text, under its baseline");
    }

    @Test
    void drawingMlWordArtOutlineFollowsTheLettersNotTheBox() throws IOException {
        String ln = "<a:ln w=\"38100\"><a:solidFill><a:srgbClr val=\"FF0000\"/></a:solidFill></a:ln>";
        BufferedImage page = render("dmloutline",
                dmlArt(200, "textPlain", solidFill("000000", null), ln, "HOLD"));
        assertTrue(count(page, 100, 200, 400, 320, DocxWordArtEffectsTest::red) > 100, "red letter outline");
        assertEquals(Color.WHITE, pixel(page, 100, 200), "no red rectangle around the box");
        assertEquals(Color.WHITE, pixel(page, 400, 320), "no red rectangle around the box");
    }

    @Test
    void slantWordArtRisesAcrossItsBox() throws IOException {
        BufferedImage page = render("dmlslant", dmlArt(200, "textSlantUp", solidFill("000000", null), "", "HOLD"));
        int[] left = inkRows(page, 95, 130, 180, 340);
        int[] right = inkRows(page, 370, 400, 180, 340);
        assertTrue(left[0] > right[0] + 30, "the left ink sits below the right: " + left[0] + " vs " + right[0]);
        assertTrue(right[0] >= 195 && right[0] < 230, "the right ink top " + right[0]);
    }

    @Test
    void vmlWordArtStrokeOutlinesTheLetters() throws IOException {
        BufferedImage page = render("vmlstroke", vmlArt(
                "fillcolor=\"black\" stroked=\"t\" strokecolor=\"red\" strokeweight=\"3pt\"", "",
                "font-family:&quot;Liberation Sans&quot;;font-size:1pt", "HOLD"));
        assertTrue(count(page, 100, 200, 400, 320, DocxWordArtEffectsTest::red) > 100, "red stroke");
        assertTrue(count(page, 100, 200, 400, 320, DocxWordArtEffectsTest::black) > 1000, "black fill");
    }

    @Test
    void vmlWordArtWithoutColoursKeepsItsTextWhiteWithADarkOutline() throws IOException {
        DocxDoc.Rendered r = DocxDoc.render(dir, "vmlnone",
                doc().body(vmlArt("", "", "font-family:&quot;Liberation Sans&quot;;font-size:1pt", "HOLD")
                        + DocxDoc.p("Body")).bytes());
        assertTrue(r.text().contains("HOLD"), r.text());
        BufferedImage page;
        try (PDDocument d = r.open()) {
            page = new PDFRenderer(d).renderImage(0, 1);
        }
        int dark = count(page, 100, 200, 400, 320, rgb -> (rgb & 0xFF) < 128);
        assertTrue(dark > 300 && dark < 8000, "outline pixels " + dark);
    }

    @Test
    void vmlGradientFillRunsRedToBlueAcrossTheText() throws IOException {
        BufferedImage page = render("vmlgrad", vmlArt("stroked=\"f\"",
                "<v:fill type=\"gradient\" color=\"red\" color2=\"blue\" angle=\"90\"/>",
                "font-family:&quot;Liberation Sans&quot;;font-size:1pt", "HOLD"));
        assertTrue(count(page, 100, 200, 200, 320, DocxWordArtEffectsTest::red) > 300, "red at the left");
        assertTrue(count(page, 300, 200, 400, 320, DocxWordArtEffectsTest::blue) > 300, "blue at the right");
    }

    @Test
    void vmlShadowFallsBelowAndRightOfTheText() throws IOException {
        BufferedImage page = render("vmlshadow", vmlArt("fillcolor=\"black\" stroked=\"f\"",
                "<v:shadow on=\"t\" color=\"red\" offset=\"10pt,15pt\"/>",
                "font-family:&quot;Liberation Sans&quot;;font-size:1pt", "HOLD"));
        assertTrue(count(page, 100, 300, 420, 318, DocxWordArtEffectsTest::red) > 20,
                "shadow under the baseline, shifted right");
    }

    private Set<String> fontNames(String name, String body) throws IOException {
        DocxDoc.Rendered r = DocxDoc.render(dir, name, doc().body(body + DocxDoc.p("Body")).bytes());
        Set<String> out = new LinkedHashSet<>();
        try (PDDocument d = r.open()) {
            List<PDFont> fonts = new ArrayList<>();
            for (org.apache.pdfbox.cos.COSName n : d.getPage(0).getResources().getFontNames()) {
                fonts.add(d.getPage(0).getResources().getFont(n));
            }
            for (PDFont f : fonts) {
                if (f.getFontDescriptor() != null && f.getFontDescriptor().getFontName() != null) {
                    out.add(f.getFontDescriptor().getFontName().replaceFirst("^[A-Z]+\\+", ""));
                }
            }
            List<TextPosition> glyphs = new ArrayList<>();
            new PDFTextStripper() {
                @Override
                protected void writeString(String t, List<TextPosition> ps) {
                    for (TextPosition p : ps) {
                        if ("HOLD".contains(p.getUnicode())) {
                            glyphs.add(p);
                        }
                    }
                }
            }.getText(d);
            assertEquals(4, glyphs.size(), glyphs.toString());
        }
        return out;
    }

    @Test
    void vmlFamilyListUsesItsFirstEntry() throws IOException {
        Set<String> list = fontNames("vmlfamlist", vmlArt("fillcolor=\"black\" stroked=\"f\"", "",
                "font-family:&quot;Liberation Sans&quot;,Arial;font-size:1pt", "HOLD"));
        Set<String> single = fontNames("vmlfamsingle", vmlArt("fillcolor=\"black\" stroked=\"f\"", "",
                "font-family:&quot;Liberation Sans&quot;;font-size:1pt", "HOLD"));
        assertEquals(single, list, "the list must resolve exactly like its first entry");
    }

    @Test
    void synthTrioCarriesEveryEffectThroughToThePdf() throws IOException, InterruptedException {
        Path trio = Path.of("src/test/resources/synth/wordart/input.docx");
        byte[] input = Files.readAllBytes(trio);
        String xml = "";
        try (ZipInputStream zin = new ZipInputStream(new java.io.ByteArrayInputStream(input))) {
            ZipEntry e;
            while ((e = zin.getNextEntry()) != null) {
                if (e.getName().equals("word/document.xml")) {
                    xml = new String(zin.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
                }
            }
        }
        assertTrue(xml.contains("prst=\"textSlantUp\"") && xml.contains("w14:gradFill")
                && xml.contains("v:textpath") && xml.contains("v:shadow"), "the trio input carries the shapes");
        DocxDoc.Rendered r = DocxDoc.render(dir, "trio", input);
        // A sheared baseline splits SLANT across the stripper's lines, so it is checked by its ink below, not words
        String text = r.text().replaceAll("\\s", "");
        for (String word : List.of("GRADIENT", "SHADOW", "OUTLINE", "DEFAULT", "VMLGRAD")) {
            assertTrue(text.contains(word), word + " in " + text);
        }
        BufferedImage page;
        try (PDDocument d = r.open()) {
            page = new PDFRenderer(d).renderImage(0, 1);
        }
        assertTrue(count(page, 100, 100, 200, 160, DocxWordArtEffectsTest::red) > 100, "trio gradient left");
        assertTrue(count(page, 300, 100, 400, 160, DocxWordArtEffectsTest::blue) > 100, "trio gradient right");
        int[] slantLeft = inkRows(page, 100, 140, 255, 325);
        int[] slantRight = inkRows(page, 360, 400, 255, 325);
        assertTrue(slantLeft[0] > slantRight[0] + 12,
                "trio slant rises: " + slantLeft[0] + " vs " + slantRight[0]);
        // The checked-in output is the same conversion, kept for visual diffing; its text must match the input.
        try (InputStream in = getClass().getResourceAsStream("/synth/wordart/output.pdf");
                PDDocument d = Loader.loadPDF(in.readAllBytes())) {
            String kept = new PDFTextStripper().getText(d).replaceAll("\\s", "");
            for (String word : List.of("GRADIENT", "SHADOW", "OUTLINE", "DEFAULT", "VMLGRAD")) {
                assertTrue(kept.contains(word), word + " in the kept output");
            }
        }
    }
}

package stirling.software.officeconvert.topdf.docx;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.topdf.OfficeToPdf;
import stirling.software.officeconvert.topdf.testing.Fixtures;

// Floating picture placement: wp:anchor position resolution against page, margin, column, character, line and
// paragraph, the wrap distances text keeps, and behind-text layering. Expected geometry is the LibreOffice
// rendering of the same documents unless noted at the assertion.
class DocxFloatAnchorTest {

    private static final String STYLES = "<w:docDefaults><w:rPrDefault><w:rPr><w:rFonts w:ascii=\"Liberation Sans\""
            + " w:hAnsi=\"Liberation Sans\"/><w:sz w:val=\"20\"/></w:rPr></w:rPrDefault><w:pPrDefault><w:pPr>"
            + "<w:spacing w:after=\"0\" w:line=\"240\" w:lineRule=\"auto\"/></w:pPr></w:pPrDefault></w:docDefaults>";

    @TempDir
    Path dir;

    private static long emu(float pt) {
        return Math.round(pt * 12700);
    }

    private static String pic(float w, float h) {
        return "<a:graphic><a:graphicData uri=\"http://schemas.openxmlformats.org/drawingml/2006/picture\">"
                + "<pic:pic><pic:nvPicPr><pic:cNvPr id=\"1\" name=\"p\"/><pic:cNvPicPr/></pic:nvPicPr><pic:blipFill>"
                + "<a:blip r:embed=\"rIdImg\"/><a:stretch><a:fillRect/></a:stretch></pic:blipFill><pic:spPr>"
                + "<a:xfrm><a:off x=\"0\" y=\"0\"/><a:ext cx=\"" + emu(w) + "\" cy=\"" + emu(h)
                + "\"/></a:xfrm><a:prstGeom prst=\"rect\"/></pic:spPr></pic:pic></a:graphicData></a:graphic>";
    }

    private static String attrs(float distT, float distB, float distL, float distR, boolean behind) {
        return "distT=\"" + emu(distT) + "\" distB=\"" + emu(distB) + "\" distL=\"" + emu(distL) + "\" distR=\""
                + emu(distR) + "\" simplePos=\"0\" relativeHeight=\"2\" behindDoc=\"" + (behind ? 1 : 0)
                + "\" locked=\"0\" layoutInCell=\"1\" allowOverlap=\"1\"";
    }

    private static String drawRun(String attrs, String posH, String posV, float w, float h, String wrap) {
        return "<w:r><w:drawing><wp:anchor " + attrs + "><wp:simplePos x=\"0\" y=\"0\"/>" + posH + posV
                + "<wp:extent cx=\"" + emu(w) + "\" cy=\"" + emu(h) + "\"/>" + wrap
                + "<wp:docPr id=\"3\" name=\"f\"/>" + pic(w, h) + "</wp:anchor></w:drawing></w:r>";
    }

    private static String anchorPara(String attrs, String posH, String posV, float w, float h, String wrap) {
        return "<w:p>" + drawRun(attrs, posH, posV, w, h, wrap) + "</w:p>";
    }

    private static String posHOff(String rel, float pt) {
        return "<wp:positionH relativeFrom=\"" + rel + "\"><wp:posOffset>" + emu(pt)
                + "</wp:posOffset></wp:positionH>";
    }

    private static String posHAlign(String rel, String a) {
        return "<wp:positionH relativeFrom=\"" + rel + "\"><wp:align>" + a + "</wp:align></wp:positionH>";
    }

    private static String posVOff(String rel, float pt) {
        return "<wp:positionV relativeFrom=\"" + rel + "\"><wp:posOffset>" + emu(pt)
                + "</wp:posOffset></wp:positionV>";
    }

    private static String posVAlign(String rel, String a) {
        return "<wp:positionV relativeFrom=\"" + rel + "\"><wp:align>" + a + "</wp:align></wp:positionV>";
    }

    private static String words(String token, int n) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < n; i++) {
            b.append(token).append(' ');
        }
        return b.toString();
    }

    private static String textRun(String text) {
        return "<w:r><w:t xml:space=\"preserve\">" + text + "</w:t></w:r>";
    }

    private DocxDoc doc() {
        return new DocxDoc().styles(STYLES).media("blue.png", Fixtures.png(4, 4, Color.BLUE), "rIdImg");
    }

    private DocxDoc.Rendered render(String name, String body) throws IOException {
        return DocxDoc.render(dir, name, doc().body(body).bytes());
    }

    private static BufferedImage raster(DocxDoc.Rendered r, int page) throws IOException {
        try (PDDocument d = r.open()) {
            return new PDFRenderer(d).renderImage(pageIndex(page), 1);
        }
    }

    private static int pageIndex(int page) {
        return page - 1;
    }

    // The blue picture's bounds as {left, top, right, bottom} pixel rows and columns, 1 pt to 1 px at this scale
    private static int[] blueBox(BufferedImage img) {
        int minX = Integer.MAX_VALUE;
        int minY = Integer.MAX_VALUE;
        int maxX = -1;
        int maxY = -1;
        for (int y = 0; y < img.getHeight(); y++) {
            for (int x = 0; x < img.getWidth(); x++) {
                int rgb = img.getRGB(x, y);
                if ((rgb & 0xFF) > 200 && ((rgb >> 16) & 0xFF) < 80 && ((rgb >> 8) & 0xFF) < 80) {
                    minX = Math.min(minX, x);
                    maxX = Math.max(maxX, x);
                    minY = Math.min(minY, y);
                    maxY = Math.max(maxY, y);
                }
            }
        }
        return maxX < 0 ? null : new int[] {minX, minY, maxX, maxY};
    }

    private static float firstLineX(DocxDoc.Rendered r, float below) throws IOException {
        float x = Float.MAX_VALUE;
        for (DocxDoc.Word w : r.words()) {
            if (w.y() < below) {
                x = Math.min(x, w.x());
            }
        }
        return x;
    }

    @Test
    void squareWrapKeepsTextAtTheWrapDistances() throws IOException {
        String fold = anchorPara(attrs(20, 30, 25, 15, false), posHOff("column", 0), posVOff("paragraph", 0), 100,
                100, "<wp:wrapSquare wrapText=\"bothSides\"/>");
        String body = fold.replace("</w:p>", textRun(words("a", 700)) + "</w:p>");
        DocxDoc.Rendered r = render("sqdist", body);
        int[] box = blueBox(raster(r, 1));
        assertEquals(72, box[0], 1);
        assertEquals(72, box[1], 1);
        assertEquals(171, box[2], 1);
        assertEquals(187, firstLineX(r, 90), 1.5, "text starts past the picture and its right distance");
        for (DocxDoc.Word w : r.words()) {
            assertTrue(w.y() >= 190 || w.x() >= 186, "no text inside the wrap box: " + w);
        }
        assertTrue(r.words().stream().anyMatch(w -> w.x() < 73 && w.y() > 200),
                "text resumes at the margin below the picture and its bottom distance");
    }

    @Test
    void alignRightFollowsThePageAndTheMargin() throws IOException {
        String page = anchorPara(attrs(0, 0, 0, 0, false), posHAlign("page", "right"), posVOff("page", 100), 100,
                80, "<wp:wrapNone/>");
        int[] byPage = blueBox(raster(render("alignrightpage", page + DocxDoc.p("BodyText")), 1));
        assertEquals(512, byPage[0], 1);
        assertEquals(100, byPage[1], 1);
        String margin = anchorPara(attrs(0, 0, 0, 0, false), posHAlign("margin", "right"), posVOff("page", 100), 100,
                80, "<wp:wrapNone/>");
        int[] byMargin = blueBox(raster(render("alignrightmargin", margin + DocxDoc.p("BodyText")), 1));
        assertEquals(440, byMargin[0], 1);
        assertEquals(100, byMargin[1], 1);
    }

    @Test
    void centredOnTheMarginAndVerticallyCentredOnThePage() throws IOException {
        String body = anchorPara(attrs(0, 0, 0, 0, false), posHAlign("margin", "center"),
                posVAlign("page", "center"), 100, 80, "<wp:wrapNone/>") + DocxDoc.p("BodyText");
        int[] box = blueBox(raster(render("aligncentre", body), 1));
        assertEquals(256, box[0], 1);
        assertEquals(356, box[1], 1);
    }

    @Test
    void behindTextStillWrapsAndShowsUnderTheText() throws IOException {
        String square = anchorPara(attrs(0, 0, 0, 0, true), posHOff("column", 0), posVOff("paragraph", 0), 100, 100,
                "<wp:wrapSquare wrapText=\"bothSides\"/>");
        String wrapped = square.replace("</w:p>", textRun(words("a", 200)) + "</w:p>");
        DocxDoc.Rendered over = render("behindsquare", wrapped);
        assertEquals(172, firstLineX(over, 90), 1.5, "a behind-text picture with square wrap still moves the text");

        String none = anchorPara(attrs(0, 0, 0, 0, true), posHOff("column", 0), posVOff("paragraph", 0), 100, 100,
                "<wp:wrapNone/>");
        String flowing = none.replace("</w:p>", textRun(words("a", 200)) + "</w:p>");
        DocxDoc.Rendered under = render("behindnone", flowing);
        // The text runs over the picture at the margin, and its glyphs are dark on the blue
        assertEquals(72, firstLineX(under, 90), 1.5);
        BufferedImage img = raster(under, 1);
        int[] box = blueBox(img);
        boolean dark = false;
        for (int y = box[1]; y <= box[3] && !dark; y++) {
            for (int x = box[0]; x <= box[2]; x++) {
                int rgb = img.getRGB(x, y);
                if (((rgb >> 16) & 0xFF) < 80 && ((rgb >> 8) & 0xFF) < 80 && (rgb & 0xFF) < 80) {
                    dark = true;
                    break;
                }
            }
        }
        assertTrue(dark, "text glyphs print over the behind-text picture");
    }

    @Test
    void characterRelativePlacesThePictureAtTheAnchorCharacter() throws IOException {
        String at = "<w:p>" + textRun("Hello ")
                + drawRun(attrs(0, 0, 0, 0, false), posHOff("character", 0), posVOff("paragraph", 0), 50, 30,
                        "<wp:wrapNone/>")
                + textRun("World") + "</w:p>";
        DocxDoc.Rendered r = render("charoff", at);
        int[] box = blueBox(raster(r, 1));
        float world = r.word("World").x();
        assertTrue(Math.abs(box[0] - world) <= 2.5, "picture starts at the anchor character: " + box[0] + " vs " + world);

        String right = "<w:p>" + textRun("Hello ")
                + drawRun(attrs(0, 0, 0, 0, false), posHAlign("character", "right"), posVOff("paragraph", 0), 50, 30,
                        "<wp:wrapNone/>")
                + textRun("World") + "</w:p>";
        DocxDoc.Rendered r2 = render("charright", right);
        int[] box2 = blueBox(raster(r2, 1));
        float world2 = r2.word("World").x();
        assertTrue(Math.abs(box2[2] + 1 - world2) <= 2.5,
                "picture's right edge is at the anchor character: " + box2[2] + " vs " + world2);
        assertTrue(box2[0] >= 45 && box2[0] <= 50, "picture starts a picture width before it: " + box2[0]);
    }

    @Test
    void lineRelativePlacesThePictureAtTheAnchorLine() throws IOException {
        String run = drawRun(attrs(0, 0, 0, 0, false), posHOff("column", 300), posVOff("line", 0), 50, 30,
                "<wp:wrapNone/>");
        String body = "<w:p>" + textRun(words("a", 90)) + run + textRun(words("b", 90)) + "</w:p>";
        int[] box = blueBox(raster(render("lineoff", body), 1));
        assertEquals(372, box[0], 1);
        assertTrue(box[1] >= 82 && box[1] <= 86,
                "picture starts at the second line's top, not the paragraph's: " + box[1]);

        String bottom = drawRun(attrs(0, 0, 0, 0, false), posHOff("column", 300), posVAlign("line", "bottom"), 50,
                30, "<wp:wrapNone/>");
        String body2 = "<w:p>" + textRun(words("a", 90)) + bottom + textRun(words("b", 90)) + "</w:p>";
        int[] box2 = blueBox(raster(render("linebottom", body2), 1));
        assertTrue(box2[3] >= 82 && box2[3] <= 85,
                "align bottom to a line puts the picture's bottom at the line's top: " + box2[3]);
    }

    @Test
    void paragraphAlignBottomUsesTheWholeParagraph() throws IOException {
        String run = drawRun(attrs(0, 0, 0, 0, false), posHOff("column", 300), posVAlign("paragraph", "bottom"), 50,
                30, "<wp:wrapNone/>");
        String body = "<w:p>" + run + textRun("Short") + "</w:p>" + DocxDoc.p("Next");
        int[] box = blueBox(raster(render("parabottom", body), 1));
        assertTrue(box[3] >= 82 && box[3] <= 85,
                "picture's bottom is the single line's bottom: " + box[3]);
        assertTrue(box[1] >= 52 && box[1] <= 55, "picture rises its own height above it: " + box[1]);
    }

    @Test
    void insideAndOutsideFaceTheBindingEdgeOnEachPage() throws IOException {
        String mark = "<w:p><w:r><w:br w:type=\"page\"/></w:r></w:p>";
        String inside = anchorPara(attrs(0, 0, 0, 0, false), posHAlign("margin", "inside"), posVOff("page", 100), 100,
                80, "<wp:wrapNone/>");
        int[] in = blueBox(raster(render("insidep2", DocxDoc.p("PageOne") + mark + inside + DocxDoc.p("Two")), 2));
        assertEquals(440, in[0], 1, "inside is the right edge on an even page");
        String outside = anchorPara(attrs(0, 0, 0, 0, false), posHAlign("margin", "outside"), posVOff("page", 100),
                100, 80, "<wp:wrapNone/>");
        int[] out = blueBox(raster(render("outsidep2", DocxDoc.p("PageOne") + mark + outside + DocxDoc.p("Two")), 2));
        assertEquals(72, out[0], 1, "outside is the left edge on an even page");
    }

    @Test
    void insideAndOutsideMarginReferencesTurnWithThePage() throws IOException {
        String mark = "<w:p><w:r><w:br w:type=\"page\"/></w:r></w:p>";
        String inside = anchorPara(attrs(0, 0, 0, 0, false), posHOff("insideMargin", 0), posVOff("page", 100), 100,
                80, "<wp:wrapNone/>");
        int[] in = blueBox(raster(render("relinsidep2", DocxDoc.p("PageOne") + mark + inside + DocxDoc.p("Two")), 2));
        assertEquals(540, in[0], 1, "the inside margin strip is at the page's right on an even page");
        String outside = anchorPara(attrs(0, 0, 0, 0, false), posHOff("outsideMargin", 0), posVOff("page", 100), 100,
                80, "<wp:wrapNone/>");
        int[] out = blueBox(raster(render("reloutsidep2", DocxDoc.p("PageOne") + mark + outside + DocxDoc.p("Two")), 2));
        assertEquals(0, out[0], 1, "the outside margin strip is at the page's left on an even page");
    }

    @Test
    void tightWrapFollowsItsPolygonWithDistances() throws IOException {
        String poly = "<wp:wrapTight wrapText=\"bothSides\"><wp:wrapPolygon edited=\"1\">"
                + "<wp:start x=\"0\" y=\"0\"/><wp:lineTo x=\"21600\" y=\"0\"/><wp:lineTo x=\"0\" y=\"21600\"/>"
                + "<wp:lineTo x=\"0\" y=\"0\"/></wp:wrapPolygon></wp:wrapTight>";
        String fold = anchorPara(attrs(40, 5, 30, 10, false), posHOff("column", 0), posVOff("paragraph", 0), 200,
                100, poly);
        String body = fold.replace("</w:p>", textRun(words("a", 400)) + "</w:p>");
        DocxDoc.Rendered r = render("tightdist", body);
        assertEquals(282, firstLineX(r, 90), 2, "text starts past the polygon's wide top and its right distance");
        float nearBottom = Float.MAX_VALUE;
        for (DocxDoc.Word w : r.words()) {
            if (w.y() > 170 && w.y() < 190) {
                nearBottom = Math.min(nearBottom, w.x());
            }
        }
        assertTrue(nearBottom > 75 && nearBottom < 140,
                "text follows the sloping edge down: " + nearBottom);
    }

    @Test
    void theSynthTrioPlacesItsThreeAnchors() throws IOException {
        InputStream in = getClass().getResourceAsStream("/synth/float-anchor/input.docx");
        assertNotNull(in, "synth input missing");
        Path source = dir.resolve("trio.docx");
        try (in) {
            Files.copy(in, source);
        }
        Path out = dir.resolve("trio.pdf");
        OfficeToPdf.convert(source, out, OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        DocxDoc.Rendered r = new DocxDoc.Rendered(out, null);
        assertEquals(3, r.pages());

        int[] p1 = blueBox(raster(r, 1));
        assertEquals(72, p1[0], 1);
        assertEquals(72, p1[1], 1);
        float first1 = Float.MAX_VALUE;
        boolean resumed = false;
        for (DocxDoc.Word w : r.words()) {
            if (w.page() == 1 && w.y() < 90) {
                first1 = Math.min(first1, w.x());
            }
            if (w.page() == 1 && w.x() < 73 && w.y() > 200) {
                resumed = true;
            }
        }
        assertEquals(187, first1, 1.5, "page 1 text keeps the square wrap distances");
        assertTrue(resumed, "page 1 text resumes at the margin below the picture");

        int[] p2 = blueBox(raster(r, 2));
        assertEquals(512, p2[0], 1, "page 2 picture is right aligned to the page");
        assertEquals(100, p2[1], 1);

        int[] p3 = blueBox(raster(r, 3));
        assertEquals(72, p3[0], 1);
        assertEquals(72, p3[1], 1);
        float first3 = Float.MAX_VALUE;
        for (DocxDoc.Word w : r.words()) {
            if (w.page() == 3 && w.y() < 90) {
                first3 = Math.min(first3, w.x());
            }
        }
        assertEquals(72, first3, 1.5, "page 3 text flows over the behind-text picture");
    }
}

package stirling.software.officeconvert.topdf.docx;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Path;
import java.util.function.Predicate;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// DOCX run text effects: w:outline, w:shadow, w:emboss, w:imprint render; w:caps, w:smallCaps,
// w:color and w:highlight already did. A DrawingML a:glow in run properties is not rendered (see README).
class DocxTextEffectsTest {

    @TempDir
    Path dir;

    private static final int DPI = 144;

    private static final String SZ = "<w:sz w:val=\"72\"/>";

    private static String para(String rPr, String text) {
        return "<w:p><w:pPr><w:spacing w:after=\"0\" w:line=\"960\" w:lineRule=\"exact\"/></w:pPr><w:r><w:rPr>" + rPr
                + SZ + "</w:rPr><w:t xml:space=\"preserve\">" + text + "</w:t></w:r></w:p>";
    }

    private static String body() {
        return para("<w:color w:val=\"FF0000\"/>", "OOO1")
                + para("<w:outline/><w:color w:val=\"FF0000\"/>", "OOO2")
                + para("<w:shadow/>", "SHADOW3")
                + para("", "PLAIN4")
                + para("<w:emboss/>", "EMBOSS5")
                + para("<w:imprint/>", "IMPRINT6")
                + para("<w:caps/>", "caps7")
                + para("<w:smallCaps/>", "smallcaps8")
                + para("<w:color w:val=\"0000FF\"/>", "COLOR9")
                + para("<w:highlight w:val=\"yellow\"/>", "HIGHLIGHT10")
                + para("<a:effectLst><a:glow rad=\"76200\"><a:srgbClr val=\"FF0000\"/></a:glow></a:effectLst>",
                        "GLOW11")
                + para("<w:outline/><w:shadow/><w:color w:val=\"FF0000\"/>", "BOTH12");
    }

    @Test
    void outlineShadowAndReliefAreDrawnAndTextStaysSingle() throws IOException {
        DocxDoc.Rendered r = DocxDoc.render(dir, "texteffects", new DocxDoc().body(body()).bytes());
        assertEffects(r);
    }

    @Test
    void synthTextEffectsResourceRenders() throws IOException {
        byte[] docx;
        try (var in = getClass().getResourceAsStream("/synth/text-effects/input.docx")) {
            assertTrue(in != null, "synth/text-effects/input.docx missing");
            docx = in.readAllBytes();
        }
        assertEffects(DocxDoc.render(dir, "texteffects-synth", docx));
    }

    private static void assertEffects(DocxDoc.Rendered r) throws IOException {
        String text = r.text().replaceAll("\\s+", " ");
        for (String word : new String[] {"OOO1", "OOO2", "SHADOW3", "PLAIN4", "EMBOSS5", "IMPRINT6", "CAPS7",
                "SMALLCAPS8", "COLOR9", "HIGHLIGHT10", "GLOW11", "BOTH12"}) {
            int at = 0;
            int n = 0;
            while ((at = text.indexOf(word, at)) >= 0) {
                n++;
                at += word.length();
            }
            assertTrue(n == 1, word + " extracted " + n + " times in: " + text);
        }
        assertTrue(!text.contains("caps7"), text);
        assertTrue(!text.contains("smallcaps8"), text);

        BufferedImage page;
        try (PDDocument d = r.open()) {
            page = new PDFRenderer(d).renderImageWithDPI(0, DPI);
        }
        float scale = DPI / 72f;

        // A plain capital word bounds the ink: its cap top and baseline bottom calibrate the checks below
        DocxDoc.Word plain = r.word("PLAIN4");
        float[] plainBox = inkBox(page, scale, plain.x() - 2, plain.y() - 34, plain.x() + 220, plain.y() + 8,
                c -> dark(c));
        assertTrue(plainBox != null, "no ink for PLAIN4");
        float capTop = plainBox[1] - plain.y(); // negative offset from the baseline
        float baseBottom = plainBox[3] - plain.y();

        // Outline: on the midline of the first O the filled control is solid red across the ring, while the
        // outline run shows a page-white gap in the middle of the ring, between its outer and inner strokes
        DocxDoc.Word filled = r.word("OOO1");
        DocxDoc.Word outline = r.word("OOO2");
        Predicate<Color> red = c -> c.getRed() > 150 && c.getRed() > c.getGreen() + 40 && c.getRed() > c.getBlue() + 40;
        int filledInk = count(page, scale, filled.x() - 1, filled.y() - 30, filled.x() + 27, filled.y() + 3, red);
        int outlineInk = count(page, scale, outline.x() - 1, outline.y() - 30, outline.x() + 27, outline.y() + 3,
                red);
        assertTrue(filledInk > 0 && outlineInk > 0, "red ink filled " + filledInk + " outline " + outlineInk);
        int[] filledRuns = firstRuns(page, scale, filled, red);
        int[] outlineRuns = firstRuns(page, scale, outline, red);
        assertTrue(filledRuns != null && outlineRuns != null, "no red run on the O midline");
        assertTrue(outlineRuns[1] - outlineRuns[0] < filledRuns[1] - filledRuns[0],
                "outline first stroke " + (outlineRuns[1] - outlineRuns[0]) + "px vs filled ring "
                        + (filledRuns[1] - filledRuns[0]) + "px");
        int ringCentre = (filledRuns[0] + filledRuns[1]) / 2;
        int at = Math.round(outline.x() * scale) + (ringCentre - Math.round(filled.x() * scale));
        int midY = Math.round((outline.y() - 13) * scale);
        Color centre = new Color(page.getRGB(at, midY));
        assertTrue(centre.getRed() > 235 && centre.getGreen() > 235 && centre.getBlue() > 235,
                "outline ring centre should be page-white, was " + centre);

        // Shadow: solid grey glyphs offset down-right, below where plain capitals sit, and nowhere above
        DocxDoc.Word shadow = r.word("SHADOW3");
        Predicate<Color> grey = c -> Math.abs(c.getRed() - c.getGreen()) < 5 && Math.abs(c.getGreen() - c.getBlue()) < 5
                && c.getRed() > 60 && c.getRed() < 205;
        int shadowBelow = count(page, scale, shadow.x() - 1, shadow.y() + baseBottom + 1,
                shadow.x() + 220, shadow.y() + baseBottom + 7, grey);
        assertTrue(shadowBelow > 40, "shadow pixels below baseline: " + shadowBelow);
        int plainBelow = count(page, scale, plain.x() - 1, plain.y() + baseBottom + 1, plain.x() + 220,
                plain.y() + baseBottom + 7, grey);
        assertTrue(plainBelow < shadowBelow / 4, "plain grey below " + plainBelow + " vs shadow " + shadowBelow);

        // Emboss: a dark copy shows below-right of the black face; the white copy is invisible on white
        DocxDoc.Word emboss = r.word("EMBOSS5");
        int embossBelow = count(page, scale, emboss.x() - 1, emboss.y() + baseBottom + 1, emboss.x() + 220,
                emboss.y() + baseBottom + 7, c -> dark(c));
        assertTrue(embossBelow > 20, "emboss dark copy below baseline: " + embossBelow);

        // Engraved/imprint: the dark copy is up-left, so ink starts above the plain cap top
        DocxDoc.Word imprint = r.word("IMPRINT6");
        float[] imprintBox = inkBox(page, scale, imprint.x() - 2, imprint.y() - 34, imprint.x() + 220,
                imprint.y() + 8, c -> dark(c));
        assertTrue(imprintBox != null, "no ink for IMPRINT6");
        float imprintTop = imprintBox[1] - imprint.y();
        assertTrue(imprintTop < capTop - 0.6f,
                "imprint top " + imprintTop + " vs plain cap top " + capTop);

        // Colour and highlight, which already worked, stay put
        DocxDoc.Word color = r.word("COLOR9");
        int blue = count(page, scale, color.x() - 1, color.y() - 30, color.x() + 220, color.y() + 3,
                c -> c.getBlue() > 150 && c.getBlue() > c.getRed() + 40);
        assertTrue(blue > 100, "blue ink: " + blue);
        DocxDoc.Word highlight = r.word("HIGHLIGHT10");
        int yellow = count(page, scale, highlight.x() - 4, highlight.y() - 32, highlight.x() + 260,
                highlight.y() + 6, c -> c.getRed() > 200 && c.getGreen() > 200 && c.getBlue() < 100);
        assertTrue(yellow > 500, "yellow highlight pixels: " + yellow);

        // Outline plus shadow together: hollow red letters still cast the grey copy below
        DocxDoc.Word both = r.word("BOTH12");
        int bothBelow = count(page, scale, both.x() - 1, both.y() + baseBottom + 1, both.x() + 220,
                both.y() + baseBottom + 7, grey);
        assertTrue(bothBelow > 40, "outline+shadow grey pixels below: " + bothBelow);
    }

    // The first run of matching pixels on the row through the middle of the capitals, as pixel [start, end]
    private static int[] firstRuns(BufferedImage page, float scale, DocxDoc.Word word, Predicate<Color> ink) {
        int y = Math.round((word.y() - 13) * scale);
        int xa = Math.max(0, Math.round((word.x() - 2) * scale));
        int xb = Math.min(page.getWidth() - 1, Math.round((word.x() + 30) * scale));
        int start = -1;
        for (int x = xa; x <= xb; x++) {
            if (ink.test(new Color(page.getRGB(x, y)))) {
                if (start < 0) {
                    start = x;
                }
            } else if (start >= 0) {
                return new int[] {start, x - 1};
            }
        }
        return start < 0 ? null : new int[] {start, xb};
    }

    private static boolean dark(Color c) {
        return c.getRed() < 90 && c.getGreen() < 90 && c.getBlue() < 90;
    }

    // Ink bounding box [x0, y0, x1, y1] in points inside the given point rectangle, or null when empty
    private static float[] inkBox(BufferedImage page, float scale, float x0, float y0, float x1, float y1,
            Predicate<Color> ink) {
        int xa = Math.max(0, Math.round(x0 * scale));
        int ya = Math.max(0, Math.round(y0 * scale));
        int xb = Math.min(page.getWidth() - 1, Math.round(x1 * scale));
        int yb = Math.min(page.getHeight() - 1, Math.round(y1 * scale));
        float[] box = null;
        for (int y = ya; y <= yb; y++) {
            for (int x = xa; x <= xb; x++) {
                if (ink.test(new Color(page.getRGB(x, y)))) {
                    if (box == null) {
                        box = new float[] {x / scale, y / scale, x / scale, y / scale};
                    } else {
                        box[0] = Math.min(box[0], x / scale);
                        box[1] = Math.min(box[1], y / scale);
                        box[2] = Math.max(box[2], x / scale);
                        box[3] = Math.max(box[3], y / scale);
                    }
                }
            }
        }
        return box;
    }

    private static int count(BufferedImage page, float scale, float x0, float y0, float x1, float y1,
            Predicate<Color> ink) {
        int xa = Math.max(0, Math.round(x0 * scale));
        int ya = Math.max(0, Math.round(y0 * scale));
        int xb = Math.min(page.getWidth() - 1, Math.round(x1 * scale));
        int yb = Math.min(page.getHeight() - 1, Math.round(y1 * scale));
        int n = 0;
        for (int y = ya; y <= yb; y++) {
            for (int x = xa; x <= xb; x++) {
                if (ink.test(new Color(page.getRGB(x, y)))) {
                    n++;
                }
            }
        }
        return n;
    }
}

package stirling.software.officeconvert.topdf.ppt;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.geom.Rectangle2D;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;
import org.apache.poi.hslf.usermodel.HSLFSlide;
import org.apache.poi.hslf.usermodel.HSLFSlideShow;
import org.apache.poi.hslf.usermodel.HSLFTextBox;
import org.apache.poi.sl.usermodel.TextParagraph.TextAlign;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.topdf.OfficeToPdf;
import stirling.software.officeconvert.topdf.testing.Fixtures;

class CenteredTextTest {

    @TempDir
    Path dir;

    private static byte[] deck(Consumer<HSLFSlideShow> build) {
        try (HSLFSlideShow ppt = new HSLFSlideShow(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            build.accept(ppt);
            ppt.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static HSLFTextBox text(HSLFSlide slide, String text, double x, double y, double w, double h,
            boolean centered) {
        HSLFTextBox box = slide.createTextBox();
        box.setText(text);
        box.setHorizontalCentered(centered);
        box.setAnchor(new Rectangle2D.Double(x, y, w, h));
        return box;
    }

    private List<TextPosition> convert(String name, byte[] ppt) throws IOException {
        Path in = Fixtures.write(dir, name, ppt);
        Path out = dir.resolve(name + ".pdf");
        OfficeToPdf.convert(in, out, OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        List<TextPosition> glyphs = new ArrayList<>();
        try (PDDocument d = Loader.loadPDF(out.toFile())) {
            PDFTextStripper stripper = new PDFTextStripper() {
                @Override
                protected void processTextPosition(TextPosition t) {
                    glyphs.add(t);
                }
            };
            stripper.getText(d);
        }
        return glyphs;
    }

    private static float minX(List<TextPosition> glyphs, float yBelow) {
        float min = Float.MAX_VALUE;
        for (TextPosition t : glyphs) {
            if (t.getY() < yBelow) {
                min = Math.min(min, t.getX());
            }
        }
        return min;
    }

    private static float maxRight(List<TextPosition> glyphs, float yBelow) {
        float max = 0;
        for (TextPosition t : glyphs) {
            if (t.getY() < yBelow) {
                max = Math.max(max, t.getX() + t.getWidth());
            }
        }
        return max;
    }

    // A shape whose text anchor is horizontally centred: POI draws it at the left edge, PowerPoint centres the block
    @Test
    void centeredLeftTextMovesToTheMiddleOfItsBox() throws IOException {
        List<TextPosition> glyphs = convert("ctr-left.ppt", deck(p -> {
            HSLFSlide slide = p.createSlide();
            text(slide, "CENTERME", 60, 60, 600, 50, true);
            text(slide, "PLAINLEFT", 60, 140, 600, 50, false);
        }));
        float centeredCentre = (minX(glyphs, 120) + maxRight(glyphs, 120)) / 2;
        assertTrue(Math.abs(centeredCentre - 360) < 10, "centred text mid " + centeredCentre);
        assertTrue(Math.abs(minX(glyphs, 220) - 67) < 4, "plain text x " + minX(glyphs, 220));
    }

    @Test
    void centeredRightTextKeepsItsRightEdgesAndCentresAsABlock() throws IOException {
        List<TextPosition> glyphs = convert("ctr-right.ppt", deck(p -> {
            HSLFSlide slide = p.createSlide();
            HSLFTextBox box = text(slide, "RIGHTONE\nRIGHTONELONGER", 60, 100, 600, 120, true);
            box.getTextParagraphs().forEach(par -> par.setTextAlign(TextAlign.RIGHT));
        }));
        float firstY = Float.MAX_VALUE;
        for (TextPosition t : glyphs) {
            firstY = Math.min(firstY, t.getY());
        }
        float topRight = 0;
        float topLeft = Float.MAX_VALUE;
        float bottomRight = 0;
        float bottomLeft = Float.MAX_VALUE;
        for (TextPosition t : glyphs) {
            if (t.getUnicode().isBlank()) {
                continue;
            }
            if (t.getY() < firstY + 8) {
                topRight = Math.max(topRight, t.getX() + t.getWidth());
                topLeft = Math.min(topLeft, t.getX());
            } else {
                bottomRight = Math.max(bottomRight, t.getX() + t.getWidth());
                bottomLeft = Math.min(bottomLeft, t.getX());
            }
        }
        assertTrue(Math.abs(topRight - bottomRight) < 4, "right edges " + topRight + " " + bottomRight);
        float blockCentre = (bottomLeft + bottomRight) / 2;
        assertTrue(Math.abs(blockCentre - 360) < 10, "block mid " + blockCentre);
        assertTrue(topLeft > bottomLeft + 40, "short line " + topLeft + " long line " + bottomLeft);
    }

    // Wrapped text fills its box, so there is nothing to centre: every line, the last included, stays left
    @Test
    void wrappedCenteredTextStaysAtTheLeftEdge() throws IOException {
        String words = "one two three four five six seven eight nine ten eleven twelve thirteen fourteen fifteen";
        List<TextPosition> glyphs = convert("ctr-wrap.ppt", deck(p -> {
            HSLFSlide slide = p.createSlide();
            text(slide, words, 100, 100, 300, 250, true);
        }));
        float lastLineY = 0;
        for (TextPosition t : glyphs) {
            lastLineY = Math.max(lastLineY, t.getY());
        }
        float lastLeft = Float.MAX_VALUE;
        float firstLeft = Float.MAX_VALUE;
        for (TextPosition t : glyphs) {
            firstLeft = Math.min(firstLeft, t.getX());
            if (t.getY() > lastLineY - 5) {
                lastLeft = Math.min(lastLeft, t.getX());
            }
        }
        assertTrue(Math.abs(firstLeft - 107) < 6, "first line x " + firstLeft);
        assertTrue(lastLeft < 140, "last line x " + lastLeft);
    }
}

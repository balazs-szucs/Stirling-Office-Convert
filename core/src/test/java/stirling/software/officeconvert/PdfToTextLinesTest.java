package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PdfToTextLinesTest {

    @TempDir Path dir;

    private static final PDType1Font REG = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
    private static final List<String> VOCAB = List.of("alpha", "bravo", "charlie", "delta", "echo", "foxtrot", "golf",
            "hotel", "india", "juliet", "kilo", "lima", "mango", "novel", "ocean", "piano", "quiet", "river", "solar",
            "tango", "urban", "vivid", "water", "yellow", "zebra", "copper", "silver", "garden", "market", "window");

    private static float width(String s) throws IOException {
        return REG.getStringWidth(s) * 11f / 1000f;
    }

    private static String fill(float x, float right, int[] seed, String tail) throws IOException {
        StringBuilder sb = new StringBuilder();
        while (true) {
            String word = VOCAB.get(Math.floorMod(seed[0]++, VOCAB.size()));
            String trial = sb.isEmpty() ? word : sb + " " + word;
            if (x + width(trial) > right) {
                break;
            }
            sb.append(sb.isEmpty() ? "" : " ").append(word);
        }
        if (!tail.isEmpty()) {
            sb.append(' ').append(tail);
        }
        return sb.toString().strip();
    }

    private static void text(PDPageContentStream cs, float x, float y, String s) throws IOException {
        cs.beginText();
        cs.setFont(REG, 11);
        cs.newLineAtOffset(x, y);
        cs.showText(s);
        cs.endText();
    }

    private String convert(PDDocument doc, String name) throws Exception {
        Path pdf = dir.resolve(name + ".pdf");
        try (doc) {
            doc.save(pdf.toFile());
        }
        Path txt = dir.resolve(name + ".txt");
        PdfToText.convert(pdf, txt, PdfToDocx.Options.defaults());
        return Files.readString(txt, StandardCharsets.UTF_8);
    }

    // A justified paragraph keeps its visual lines in .txt (one per line).
    @Test
    void visualLinesAndHyphenSplitsInJustifiedText() throws Exception {
        PDDocument doc = new PDDocument();
        PDPage pg = new PDPage(PDRectangle.LETTER);
        doc.addPage(pg);
        int[] seed = {0};
        try (PDPageContentStream cs = new PDPageContentStream(doc, pg)) {
            float y = 720;
            text(cs, 72, y, fill(72, 540, seed, "well-known methods"));
            y -= 16;
            String[] tails = {"extraord-", "environ-", "well-", "extraord-", "manage-", "well-"};
            String[] heads = {"inary results improve overall efficiency for every reader of this report",
                "mental design shapes the whole system in careful and lasting ways today",
                "known approaches remain in use across teams and across many long projects now",
                "inary measures confirm the gains reported by independent reviewers this year",
                "ment tooling keeps the build reliable for large and small student projects alike",
                "known patterns appear again in the appendix and in the closing summary below"};
            for (int i = 0; i < tails.length; i++) {
                text(cs, 72, y, fill(72, 520, seed, tails[i]));
                y -= 16;
                text(cs, 72, y, heads[i]);
                y -= 16;
            }
            text(cs, 72, y, fill(72, 540, seed, "final"));
        }
        String text = convert(doc, "lines");
        List<String> lines = text.lines().filter(l -> !l.isBlank()).toList();
        assertEquals(8, lines.size(), text);
        assertTrue(text.contains("extraordinary results"), text);
        assertTrue(text.contains("environmental design"), text);
        assertTrue(text.contains("well-known approaches"), text);
        assertTrue(text.contains("well-known patterns"), text);
        assertTrue(!text.contains("extraord-inary"), text);
    }

    // A paragraph flowing over a page boundary keeps a form feed at the break, as MuPDF's txt output does.
    @Test
    void pageContinuationKeepsFormFeed() throws Exception {
        PDDocument doc = new PDDocument();
        int[] seed = {7};
        for (int p = 0; p < 2; p++) {
            PDPage pg = new PDPage(PDRectangle.LETTER);
            doc.addPage(pg);
            try (PDPageContentStream cs = new PDPageContentStream(doc, pg)) {
                float y = 720;
                for (int i = 0; i < 3; i++) {
                    text(cs, 72, y, fill(72, 540, seed, ""));
                    y -= 16;
                }
            }
        }
        String text = convert(doc, "pages");
        int ff = text.indexOf('\f');
        assertTrue(ff > 0, text);
        assertTrue(text.indexOf("zebra") < ff && ff < text.lastIndexOf("ocean"), text);
    }
}

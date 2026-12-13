package stirling.software.officeconvert.topdf.docx;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.topdf.OfficeToPdf;
import stirling.software.officeconvert.topdf.font.FontFace;
import stirling.software.officeconvert.topdf.font.FontLibrary;
import stirling.software.officeconvert.topdf.pdf.TextStyle;

/** Line breaking answers word and line widths from per-item prefix sums: the word measure, the
 * trailing-space measure, the trimmed line-end measure in {@code finish} and the long-word split
 * probes all read the same built prefix instead of rescanning the characters for every fit attempt.
 * The unit test pins the prefix arithmetic to the direct measurement for every range (kerning,
 * spacing, soft hyphens, controls and surrogate pairs included); the synth tests pin the breaks
 * themselves (ragged and justified narrow columns, a long unbroken word, soft-hyphen breaks) and
 * bound the measured code points to one pass over the paragraph text. */
class LinebreakMeasureTest {

    @TempDir
    Path dir;

    record Word(String text, int page, float left, float right, float top) {}

    private static String words(int n, int variant) {
        String[] pool = {"alpha", "bravo", "charlie", "delta", "echo", "foxtrot", "golf", "hotel",
            "india", "juliet", "kilo", "lima", "mike", "november", "oscar", "papa", "quebec", "romeo",
            "sierra", "tango", "uniform", "victor", "whiskey", "xray", "yankee", "zulu",
            "supercalifragilistic", "internationalization", "characteristically", "responsibilities"};
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < n; i++) {
            if (i > 0) {
                sb.append(' ');
            }
            sb.append(pool[(i * 7 + variant * 3) % pool.length]);
        }
        return sb.toString();
    }

    private static Item item(String text, TextStyle style) {
        Item it = new Item(Item.Kind.TEXT);
        it.text = text;
        it.look = new Look(style, 8, 2, 0, 0, null, null, false, false, null, null, null, style.size());
        it.extra = 1.25f;
        return it;
    }

    @Test
    void prefixWidthsMatchDirectWidthsForEveryRange() {
        FontFace face = FontLibrary.system().find("Liberation Sans", false, false);
        assumeTrue(face != null, "no Liberation Sans here");
        List<TextStyle> styles = List.of(TextStyle.of(face, 10), TextStyle.of(face, 10).kerning(true),
                TextStyle.of(face, 10).kerning(true).charSpacing(0.7f).wordSpacing(1.3f),
                TextStyle.of(face, 10).charSpacing(-0.5f));
        List<String> texts = List.of("The quick brown fox jumps over 13 lazy dogs. Waves visit exotic fjords!",
                "inter\u00ADnational\u00ADization a\u0001b c\td\u00AD e",
                "A\uD83D\uDE00B \u4E2D\u6587\u5B57 \u00C5v\u00F6 \u2014 dash", "a   b  c   ");
        for (TextStyle style : styles) {
            for (String text : texts) {
                Item it = item(text, style);
                for (int from = 0; from <= text.length(); from++) {
                    for (int to = from; to <= text.length(); to++) {
                        float expected = from >= to ? 0
                                : style.width(text, from, to) + (to == text.length() ? it.extra : 0);
                        assertEquals(expected, it.width(from, to), 0.0f,
                                "width(" + from + ", " + to + ") of [" + text + "] in " + style);
                    }
                }
            }
        }
    }

    @Test
    void repeatedRangeProbesScanEachCodePointOnce() {
        FontFace face = FontLibrary.system().find("Liberation Sans", false, false);
        assumeTrue(face != null, "no Liberation Sans here");
        String text = "The quick brown fox jumps over 13 lazy dogs. Waves visit exotic fjords!";
        Item it = item(text, TextStyle.of(face, 10).kerning(true));
        Item.scannedCodePoints = 0;
        for (int from = 0; from <= text.length(); from++) {
            for (int to = from; to <= text.length(); to++) {
                it.width(from, to);
                it.width(from, to);
            }
        }
        assertTrue(Item.scannedCodePoints <= text.length(),
                "scanned " + Item.scannedCodePoints + " code points of " + text.length());
    }

    private List<Word> lay(String html) throws IOException {
        Path in = Files.writeString(dir.resolve("page.html"), html);
        Path out = dir.resolve("page.pdf");
        OfficeToPdf.convert(in, out, OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        List<Word> words = new ArrayList<>();
        try (PDDocument pdf = Loader.loadPDF(out.toFile())) {
            new PDFTextStripper() {
                @Override
                protected void writeString(String text, List<TextPosition> positions) throws IOException {
                    List<TextPosition> run = new ArrayList<>();
                    for (TextPosition p : positions) {
                        boolean apart = !run.isEmpty() && Math.abs(run.getLast().getXDirAdj()
                                + run.getLast().getWidthDirAdj() - p.getXDirAdj()) > 2;
                        if (p.getUnicode().isBlank() || apart) {
                            add(run);
                            run.clear();
                        }
                        if (!p.getUnicode().isBlank()) {
                            run.add(p);
                        }
                    }
                    add(run);
                    super.writeString(text, positions);
                }

                private void add(List<TextPosition> run) {
                    if (run.isEmpty()) {
                        return;
                    }
                    StringBuilder sb = new StringBuilder();
                    run.forEach(p -> sb.append(p.getUnicode()));
                    TextPosition last = run.getLast();
                    words.add(new Word(sb.toString(), getCurrentPageNo(), run.getFirst().getXDirAdj(),
                            last.getXDirAdj() + last.getWidthDirAdj(), run.getFirst().getYDirAdj()));
                }
            }.getText(pdf);
        }
        return words;
    }

    private static String page(String style, String body) {
        return "<html><head><style>body{margin:0;font-size:10pt;line-height:1.3}" + style
                + "</style></head><body>" + body + "</body></html>";
    }

    private static List<List<Word>> lines(List<Word> words) {
        List<List<Word>> lines = new ArrayList<>();
        for (Word w : words) {
            if (lines.isEmpty() || w.page() != lines.getLast().getLast().page()
                    || Math.abs(w.top() - lines.getLast().getLast().top()) > 1) {
                lines.add(new ArrayList<>());
            }
            lines.getLast().add(w);
        }
        return lines;
    }

    @Test
    void narrowRaggedParagraphScansOnceAndKeepsItsBreaks() throws IOException {
        String text = words(3000, 1);
        Item.scannedCodePoints = 0;
        List<Word> laid = lay(page(".col{width:110pt}", "<div class=\"col\"><p>" + text + "</p></div>"));
        assertTrue(Item.scannedCodePoints <= text.length() + 16,
                "scanned " + Item.scannedCodePoints + " code points of " + text.length());
        List<List<Word>> lines = lines(laid);
        assertTrue(lines.size() > 300, "expected many breaks in a narrow column, got " + lines.size());
        List<String> flat = new ArrayList<>();
        for (List<Word> line : lines) {
            for (Word w : line) {
                flat.add(w.text());
            }
        }
        assertEquals(List.of(text.split(" ")), flat, "every word, in order, on some line");
    }

    @Test
    void justifiedNarrowParagraphKeepsTheRaggedBreaks() throws IOException {
        String text = words(3000, 1);
        List<List<Word>> ragged = lines(lay(page(".col{width:110pt}",
                "<div class=\"col\"><p>" + text + "</p></div>")));
        List<List<Word>> justified = lines(lay(page(".col{width:110pt;text-align:justify}",
                "<div class=\"col\"><p>" + text + "</p></div>")));
        assertEquals(ragged.size(), justified.size(), "justification must not move a break");
        for (int i = 0; i < ragged.size(); i++) {
            assertEquals(ragged.get(i).size(), justified.get(i).size(),
                    "line " + i + " holds a different number of words justified");
        }
        float raggedRight = ragged.get(0).getLast().right();
        float justifiedRight = justified.get(0).getLast().right();
        assertTrue(justifiedRight > raggedRight + 5,
                "first justified line should spread past the ragged one: " + justifiedRight + " vs " + raggedRight);
        float widest = 0;
        for (List<Word> line : justified) {
            widest = Math.max(widest, line.getLast().right());
        }
        assertTrue(justifiedRight >= widest - 2, "first justified line should reach the column edge");
    }

    @Test
    void longWordSplitsAndSoftHyphensBreakWithoutRescanning() throws IOException {
        String text = "a".repeat(2000) + " " + words(200, 5) + " " + "b".repeat(1500);
        Item.scannedCodePoints = 0;
        List<Word> laid = lay(page(".col{width:150pt}", "<div class=\"col\"><p>" + text + "</p></div>"));
        assertTrue(Item.scannedCodePoints <= text.length() + 16,
                "scanned " + Item.scannedCodePoints + " code points of " + text.length());
        StringBuilder joined = new StringBuilder();
        for (Word w : laid) {
            joined.append(w.text());
        }
        assertEquals(text.replace(" ", ""), joined.toString(),
                "every fragment of the long words, in order");
        List<List<Word>> lines = lines(laid);
        assertTrue(lines.size() > 50, "the long words should fill many lines, got " + lines.size());
        long solo = lines.stream().filter(line -> line.size() == 1 && line.getFirst().text().chars()
                .allMatch(c -> c == 'a' || c == 'b')).count();
        assertTrue(solo >= 10, "lines holding one whole fragment of a long word: " + solo);

        String hyphenText = "super\u00ADcali\u00ADfragi\u00ADlistic word ".repeat(30);
        List<Word> hyphenated = lay(page(".col{width:72pt}",
                "<div class=\"col\"><p>" + hyphenText + "</p></div>"));
        assertTrue(hyphenated.stream().anyMatch(w -> w.text().endsWith("-")
                        && "supercalifragilistic".startsWith(w.text().substring(0, w.text().length() - 1))),
                "a soft-hyphen break should end some line with a fragment: " + hyphenated);
        StringBuilder rejoined = new StringBuilder();
        for (Word w : hyphenated) {
            rejoined.append(w.text().endsWith("-") ? w.text().substring(0, w.text().length() - 1) : w.text());
        }
        assertEquals(hyphenText.replace(" ", "").replace("\u00AD", ""), rejoined.toString(),
                "soft-hyphen fragments reassemble into the words");
    }
}

package stirling.software.officeconvert.svg;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSFloat;
import org.apache.pdfbox.cos.COSInteger;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.font.PDType3Font;
import org.junit.jupiter.api.Test;

import stirling.software.officeconvert.PdfToSvg;
import stirling.software.officeconvert.extract.HiddenContent;
import stirling.software.officeconvert.extract.ParsedStreams;

class SvgType3CacheTest {

    private static final Pattern PATH_FILL = Pattern.compile("<path[^>]*\\bfill=\"([^\"]*)\"");

    private record Drawn(String svg, int parses, PageSvg.Stats stats) {}

    private static Drawn draw(PDDocument doc) throws IOException {
        return draw(doc, new ParsedStreams());
    }

    private static Drawn draw(PDDocument doc, ParsedStreams shared) throws IOException {
        PDPage page = doc.getPage(0);
        PDRectangle box = page.getCropBox();
        SvgFonts fonts = new SvgFonts(null);
        try {
            PageSvg svg = new PageSvg(doc, page, fonts, HiddenContent.of(doc), box.getWidth(),
                    box.getHeight(), PageSvg.toSvg(box, page.getRotation()), shared);
            StringWriter writer = new StringWriter();
            svg.write(page, writer);
            return new Drawn(writer.toString(), svg.type3Parses(), svg.stats());
        } finally {
            fonts.close();
        }
    }

    private static List<String> pathFills(String svg) {
        List<String> fills = new ArrayList<>();
        Matcher matcher = PATH_FILL.matcher(svg);
        while (matcher.find()) {
            fills.add(matcher.group(1));
        }
        return fills;
    }

    @Test
    void repeatedGlyphsAreParsedOncePerDistinctGlyph() throws IOException {
        try (PDDocument doc = repeated()) {
            Drawn drawn = draw(doc);
            assertEquals(300, drawn.stats().pathGlyphs());
            assertEquals(3, drawn.parses());
            // the green inside a is a d1 colour operator and must stay ignored
            assertFalse(drawn.svg().contains("#00ff00"), drawn.svg());
        }
    }

    @Test
    void repeatedGlyphFillsComeFromThePageOrTheGlyphByKind() throws IOException {
        try (PDDocument doc = repeated()) {
            List<String> fills = pathFills(draw(doc).svg());
            assertEquals(300, fills.size());
            assertEquals(200, fills.stream().filter("#0000ff"::equals).count());
            assertEquals(100, fills.stream().filter("#ff0000"::equals).count());
        }
    }

    @Test
    void aD1GlyphsOwnColourOperatorsStayIgnoredAndAD0OnesApply() throws IOException {
        try (PDDocument doc = document(new String[] {"a", "b"}, new String[] {
                "900 0 0 0 500 500 d1 0 1 0 rg 0 0 500 500 re f",
                "600 0 d0 1 0 0 rg 0 0 500 500 re f"}, "ab", 1, false)) {
            Drawn drawn = draw(doc);
            assertEquals(List.of("#0000ff", "#ff0000"), pathFills(drawn.svg()));
            assertEquals(2, drawn.parses());
        }
    }

    @Test
    void aD1GlyphWithScnKeepsTheStockColourBehaviour() throws IOException {
        // the single CharProc is bound to code 97 by the builder's Differences order
        try (PDDocument doc = document(new String[] {"d"}, new String[] {
                "800 0 0 0 500 500 d1 0 0.8 0 scn 0 0 500 500 re f"}, "aaaaaaaaaa", 2, false)) {
            Drawn drawn = draw(doc);
            // the stock scn processor does not honour the d1 colour flag, so the glyph paints green;
            // this path is left to the stock engine rather than changing that inherited behaviour
            assertEquals(1, drawn.parses());
            assertEquals(20, drawn.stats().pathGlyphs());
            assertTrue(pathFills(drawn.svg()).stream().allMatch("#00cc00"::equals), drawn.svg());
        }
    }

    @Test
    void aCodeWithoutACharProcDrawsNothingAndKeepsItsText() throws IOException {
        try (PDDocument doc = document(new String[] {"a"}, new String[] {
                "900 0 0 0 500 500 d1 0 0 500 500 re f"}, "ababababab", 10, false)) {
            Drawn drawn = draw(doc);
            assertEquals(100, drawn.stats().pathGlyphs());
            assertEquals(1, drawn.parses());
            // only a has a CharProc: 50 blue squares, b slots stay empty but its text remains
            assertEquals(50, pathFills(drawn.svg()).size());
            assertTrue(pathFills(drawn.svg()).stream().allMatch("#0000ff"::equals), drawn.svg());
            assertEquals(50, count(drawn.svg(), ">a</tspan>"));
            assertEquals(50, count(drawn.svg(), ">b</tspan>"));
        }
    }

    @Test
    void aGlyphWhoseFontCarriesResourcesKeepsTheStockPath() throws IOException {
        try (PDDocument doc = document(new String[] {"a"}, new String[] {
                "600 0 d0 1 0 0 rg 0 0 500 500 re f"}, "aaaaaaaaaa", 2, true)) {
            Drawn drawn = draw(doc);
            // a font /Resources entry means the replay cannot push the glyph's own resources,
            // so the glyph is negative-cached after one capture attempt and drawn by the stock engine
            assertEquals(1, drawn.parses());
            assertEquals(20, drawn.stats().pathGlyphs());
            assertTrue(pathFills(drawn.svg()).stream().allMatch("#ff0000"::equals), drawn.svg());
        }
    }

    @Test
    void aSharedCacheParsesNothingOnTheSecondPage() throws IOException {
        try (PDDocument doc = document(new String[] {"a", "b", "c"}, new String[] {
                "900 0 0 0 500 500 d1 0 1 0 rg 0 0 500 500 re f",
                "600 0 d0 1 0 0 rg 0 0 500 500 re f",
                complex()}, "abc".repeat(10), 2, false)) {
            ParsedStreams shared = new ParsedStreams();
            Drawn first = draw(doc, shared);
            Drawn second = draw(doc, shared);
            assertEquals(3, first.parses());
            assertEquals(0, second.parses());
            assertEquals(first.stats().pathGlyphs(), second.stats().pathGlyphs());
            assertEquals(first.svg(), second.svg());
        }
    }

    @Test
    void theSynthFixtureDrawsTheSameBytesAsTheStockEngine() throws IOException {
        byte[] pdf;
        byte[] expected;
        try (InputStream in = getClass().getResourceAsStream("/synth/svg-type3/input.pdf");
                InputStream svg = getClass().getResourceAsStream("/synth/svg-type3/output.svg")) {
            assertTrue(in != null && svg != null);
            pdf = in.readAllBytes();
            expected = svg.readAllBytes();
        }
        try (PDDocument doc = org.apache.pdfbox.Loader.loadPDF(pdf)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            PdfToSvg.writePage(doc, 0, out, PdfToSvg.Options.defaults());
            assertArrayEquals(expected, out.toByteArray());
            Drawn drawn = draw(doc);
            assertEquals(72, drawn.stats().pathGlyphs());
            assertEquals(4, drawn.parses());
            List<String> fills = pathFills(drawn.svg());
            assertEquals(36, fills.stream().filter("#0000ff"::equals).count());
            assertEquals(18, fills.stream().filter("#ff0000"::equals).count());
            assertEquals(18, fills.stream().filter("#00cc00"::equals).count());
        }
    }

    private static int count(String text, String needle) {
        int found = 0;
        int at = 0;
        while ((at = text.indexOf(needle, at)) >= 0) {
            found++;
            at += needle.length();
        }
        return found;
    }

    private static PDDocument repeated() throws IOException {
        return document(new String[] {"a", "b", "c"}, new String[] {
                "900 0 0 0 500 500 d1 0 1 0 rg 0 0 500 500 re f",
                "600 0 d0 1 0 0 rg 0 0 500 500 re f",
                complex()}, "abc".repeat(10), 10, false);
    }

    private static String complex() {
        StringBuilder ops = new StringBuilder("700 0 0 0 600 600 d1 0 0 m ");
        for (int i = 1; i <= 120; i++) {
            double angle = i * 0.37;
            ops.append(300 + (int) (280 * Math.cos(angle))).append(' ')
                    .append(300 + (int) (280 * Math.sin(angle))).append(" l ");
        }
        return ops.append("h f").toString();
    }

    private static PDDocument document(String[] names, String[] procs, String shown, int lines,
            boolean fontResources) throws IOException {
        PDDocument doc = new PDDocument();
        COSDictionary charProcs = new COSDictionary();
        COSArray differences = new COSArray();
        differences.add(COSInteger.get(97));
        COSArray widths = new COSArray();
        int[] advances = {900, 600, 700, 800};
        for (int i = 0; i < names.length; i++) {
            charProcs.setItem(COSName.getPDFName(names[i]), proc(doc, procs[i]));
            differences.add(COSName.getPDFName(names[i]));
            widths.add(COSInteger.get(advances[i]));
        }
        // codes past the supplied CharProcs (b in the missing-proc case) keep a declared width
        for (int code = 97 + names.length; code <= 100; code++) {
            if (shown.indexOf((char) code) >= 0) {
                differences.add(COSName.getPDFName(String.valueOf((char) code)));
                widths.add(COSInteger.get(advances[code - 97]));
            }
        }
        COSDictionary encoding = new COSDictionary();
        encoding.setItem(COSName.DIFFERENCES, differences);
        COSDictionary dict = new COSDictionary();
        dict.setItem(COSName.TYPE, COSName.FONT);
        dict.setItem(COSName.SUBTYPE, COSName.TYPE3);
        dict.setItem(COSName.FONT_MATRIX, numbers(0.001f, 0, 0, 0.001f, 0, 0));
        dict.setItem(COSName.FONT_BBOX, numbers(0, 0, 900, 600));
        dict.setItem(COSName.CHAR_PROCS, charProcs);
        dict.setItem(COSName.ENCODING, encoding);
        if (fontResources) {
            dict.setItem(COSName.RESOURCES, new COSDictionary());
        }
        dict.setInt(COSName.FIRST_CHAR, 97);
        dict.setInt(COSName.LAST_CHAR, 96 + widths.size());
        dict.setItem(COSName.WIDTHS, widths);
        PDPage page = new PDPage(PDRectangle.LETTER);
        doc.addPage(page);
        PDResources resources = new PDResources();
        resources.put(COSName.getPDFName("F1"), new PDType3Font(dict));
        page.setResources(resources);
        StringBuilder content = new StringBuilder("0 0 1 rg BT /F1 24 Tf 72 700 Td ");
        for (int line = 0; line < lines; line++) {
            content.append('(').append(shown).append(") Tj 0 -36 Td ");
        }
        content.append("ET");
        PDStream stream = new PDStream(doc);
        try (OutputStream out = stream.createOutputStream()) {
            out.write(content.toString().getBytes(StandardCharsets.US_ASCII));
        }
        page.setContents(stream);
        return doc;
    }

    private static COSStream proc(PDDocument doc, String ops) throws IOException {
        COSStream stream = doc.getDocument().createCOSStream();
        try (OutputStream out = stream.createOutputStream(COSName.FLATE_DECODE)) {
            out.write(ops.getBytes(StandardCharsets.US_ASCII));
        }
        return stream;
    }

    private static COSArray numbers(float... values) {
        COSArray array = new COSArray();
        for (float value : values) {
            array.add(new COSFloat(value));
        }
        return array;
    }
}

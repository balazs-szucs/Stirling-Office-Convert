package stirling.software.officeconvert.topdf.docx;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.topdf.OfficeToPdf;
import stirling.software.officeconvert.topdf.html.HtmlDocument;

class DocxEmphasisTest {

    @TempDir
    Path dir;

    private static final String STYLES = "<w:docDefaults><w:rPrDefault><w:rPr><w:rFonts w:ascii=\"Liberation Sans\""
            + " w:hAnsi=\"Liberation Sans\" w:eastAsia=\"Liberation Sans\"/><w:sz w:val=\"40\"/></w:rPr></w:rPrDefault>"
            + "<w:pPrDefault><w:pPr><w:spacing w:after=\"0\" w:line=\"384\" w:lineRule=\"auto\"/></w:pPr></w:pPrDefault></w:docDefaults>";

    private static String run(String em, String text) {
        return "<w:p><w:r><w:rPr>" + (em == null ? "" : "<w:em w:val=\"" + em + "\"/>")
                + "</w:rPr><w:t>" + text + "</w:t></w:r></w:p>";
    }

    private DocxDoc.Rendered plain(String name, String body) throws IOException {
        return DocxDoc.render(dir, name, new DocxDoc().styles(STYLES).body(body).bytes());
    }

    private record Group(int top, int bottom, int pixels, int clusters, int red) {}

    private record Bands(List<Group> above, List<Group> below) {}

    private record Box(float x0, float y0, float x1, float y1) {}

    private static BufferedImage render(Path pdf) throws IOException {
        try (PDDocument d = Loader.loadPDF(pdf.toFile())) {
            return new PDFRenderer(d).renderImage(0, 2);
        }
    }

    private static boolean dark(BufferedImage img, int x, int y) {
        int rgb = img.getRGB(x, y);
        return (rgb >> 16 & 0xFF) + (rgb >> 8 & 0xFF) + (rgb & 0xFF) < 450;
    }

    private static boolean red(BufferedImage img, int x, int y) {
        int rgb = img.getRGB(x, y);
        int r = rgb >> 16 & 0xFF;
        int g = rgb >> 8 & 0xFF;
        int b = rgb & 0xFF;
        return r > 120 && r > g + 40 && r > b + 40;
    }

    private static Box box(Path pdf, String target) throws IOException {
        return box(pdf, target, 0);
    }

    /** The box of the {@code nth} run of characters spelling {@code target}, in points with the origin at the top. */
    private static Box box(Path pdf, String target, int nth) throws IOException {
        List<TextPosition> all = new ArrayList<>();
        try (PDDocument d = Loader.loadPDF(pdf.toFile())) {
            PDFTextStripper strip = new PDFTextStripper() {
                @Override
                protected void writeString(String text, List<TextPosition> positions) {
                    all.addAll(positions);
                }
            };
            strip.setSortByPosition(true);
            strip.getText(d);
        }
        for (int start = 0; start < all.size(); start++) {
            StringBuilder sb = new StringBuilder();
            float x0 = Float.MAX_VALUE;
            float x1 = 0;
            float y0 = Float.MAX_VALUE;
            float y1 = 0;
            int end = start;
            for (int i = start; i < all.size() && sb.length() < target.length(); i++) {
                TextPosition p = all.get(i);
                sb.append(p.getUnicode());
                x0 = Math.min(x0, p.getXDirAdj());
                x1 = Math.max(x1, p.getXDirAdj() + p.getWidthDirAdj());
                y0 = Math.min(y0, p.getYDirAdj());
                y1 = Math.max(y1, p.getYDirAdj() + Math.max(1, p.getYScale()));
                end = i;
            }
            if (sb.toString().equals(target)) {
                if (nth-- == 0) {
                    return new Box(x0, y0, x1, y1);
                }
                start = end;
            }
        }
        throw new AssertionError("no characters spelling " + target + " in " + all.size() + " positions");
    }

    /** Dark row bands in the word's columns, split into the marks above and below the glyph band itself. */
    private static Bands bands(BufferedImage img, Box box) {
        int scale = 2;
        int x0 = Math.max(0, (int) (box.x0() * scale) - 3);
        int x1 = Math.min(img.getWidth() - 1, (int) (box.x1() * scale) + 3);
        int from = Math.max(0, (int) ((box.y0() - 26) * scale));
        int to = Math.min(img.getHeight() - 1, (int) ((box.y1() + 26) * scale));
        List<int[]> rows = new ArrayList<>();
        int at = -1;
        for (int y = from; y <= to; y++) {
            boolean any = false;
            for (int x = x0; x <= x1 && !any; x++) {
                any = dark(img, x, y);
            }
            if (any && at < 0) {
                at = y;
            } else if (!any && at >= 0) {
                rows.add(new int[] {at, y - 1});
                at = -1;
            }
        }
        if (at >= 0) {
            rows.add(new int[] {at, to});
        }
        int glyph = -1;
        int most = -1;
        for (int i = 0; i < rows.size(); i++) {
            int n = pixels(img, x0, x1, rows.get(i)[0], rows.get(i)[1]);
            if (n > most) {
                most = n;
                glyph = i;
            }
        }
        List<Group> above = new ArrayList<>();
        List<Group> below = new ArrayList<>();
        if (glyph > 0) {
            int[] r = rows.get(glyph - 1);
            if (rows.get(glyph)[0] - r[1] <= 44) {
                above.add(group(img, x0, x1, r[0], r[1]));
            }
        }
        if (glyph >= 0 && glyph + 1 < rows.size()) {
            int[] r = rows.get(glyph + 1);
            if (r[0] - rows.get(glyph)[1] <= 44) {
                below.add(group(img, x0, x1, r[0], r[1]));
            }
        }
        return new Bands(above, below);
    }

    private static int pixels(BufferedImage img, int x0, int x1, int y0, int y1) {
        int n = 0;
        for (int y = y0; y <= y1; y++) {
            for (int x = x0; x <= x1; x++) {
                if (dark(img, x, y)) {
                    n++;
                }
            }
        }
        return n;
    }

    private static Group group(BufferedImage img, int x0, int x1, int y0, int y1) {
        int n = 0;
        int red = 0;
        List<Integer> lit = new ArrayList<>();
        for (int x = x0; x <= x1; x++) {
            boolean any = false;
            for (int y = y0; y <= y1; y++) {
                if (dark(img, x, y)) {
                    n++;
                    any = true;
                }
                if (red(img, x, y)) {
                    red++;
                }
            }
            if (any) {
                lit.add(x);
            }
        }
        int clusters = 0;
        int last = 0;
        boolean first = true;
        for (int x : lit) {
            if (first || x - last > 3) {
                clusters++;
            }
            first = false;
            last = x;
        }
        return new Group(y0, y1, n, clusters, red);
    }

    private static int pixels(List<Group> groups) {
        return groups.stream().mapToInt(Group::pixels).sum();
    }

    @Test
    void aDotMarkIsDrawnAboveEachWordCharacter() throws IOException {
        DocxDoc.Rendered rendered = plain("dot", run("dot", "AB"));
        Bands bands = bands(render(rendered.pdf()), box(rendered.pdf(), "AB"));
        assertEquals(2, bands.above().stream().mapToInt(Group::clusters).sum(), bands.toString());
        assertTrue(pixels(bands.above()) > 15, bands.toString());
        assertTrue(bands.below().isEmpty(), bands.toString());
    }

    @Test
    void aCircleMarkIsAnOpenRingAndAnUnderDotSitsBelow() throws IOException {
        DocxDoc.Rendered ring = plain("ring", run("circle", "AB"));
        BufferedImage img = render(ring.pdf());
        Bands bands = bands(img, box(ring.pdf(), "AB"));
        assertEquals(2, bands.above().stream().mapToInt(Group::clusters).sum(), bands.toString());
        Group ringGroup = bands.above().get(0);
        int cx = (int) ((box(ring.pdf(), "A").x0() + box(ring.pdf(), "A").x1()) / 2 * 2);
        int cy = (ringGroup.top() + ringGroup.bottom()) / 2;
        assertTrue(!dark(img, cx, cy), "the middle of an open circle stays white");

        DocxDoc.Rendered under = plain("under", run("underDot", "AB"));
        Bands underBands = bands(render(under.pdf()), box(under.pdf(), "AB"));
        assertEquals(2, underBands.below().stream().mapToInt(Group::clusters).sum(), underBands.toString());
        assertTrue(underBands.above().isEmpty(), underBands.toString());
    }

    @Test
    void aCommaMarkIsFilledAboveTheText() throws IOException {
        DocxDoc.Rendered comma = plain("comma", run("comma", "AB"));
        Bands bands = bands(render(comma.pdf()), box(comma.pdf(), "AB"));
        assertEquals(2, bands.above().stream().mapToInt(Group::clusters).sum(), bands.toString());
        assertTrue(pixels(bands.above()) > 30, bands.toString());
    }

    @Test
    void noMarkIsDrawnWithoutAnEmphasisProperty() throws IOException {
        DocxDoc.Rendered rendered = plain("plain", run(null, "AB"));
        Bands bands = bands(render(rendered.pdf()), box(rendered.pdf(), "AB"));
        assertTrue(bands.above().isEmpty() && bands.below().isEmpty(), bands.toString());
    }

    @Test
    void emphasisNoneClearsTheDefaultRunMark() throws IOException {
        String styles = STYLES.replace("<w:sz w:val=\"40\"/>", "<w:sz w:val=\"40\"/><w:em w:val=\"dot\"/>");
        String body = run(null, "AB") + run("none", "CD");
        DocxDoc.Rendered rendered = DocxDoc.render(dir, "clear",
                new DocxDoc().styles(styles).body(body).bytes());
        BufferedImage img = render(rendered.pdf());
        assertTrue(pixels(bands(img, box(rendered.pdf(), "AB")).above()) > 15);
        assertTrue(bands(img, box(rendered.pdf(), "CD")).above().isEmpty());
    }

    private Path htmlPdf(String name, String html) throws IOException {
        Path in = Files.writeString(dir.resolve(name + ".html"), html, StandardCharsets.UTF_8);
        Path out = dir.resolve(name + ".pdf");
        OfficeToPdf.convert(in, out, OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        return out;
    }

    @Test
    void cssTextEmphasisReachesThePage() throws IOException {
        String html = "<html><head><style>@page{size:A4;margin:72pt}body{margin:0;font-size:20pt;line-height:2.4}"
                + "p{margin:0}.d{text-emphasis:dot}.c{text-emphasis:open circle under red}"
                + ".s{text-emphasis-style:sesame;text-emphasis-position:under}</style></head><body>"
                + "<p class=d>ABAB</p><p class=c>CDCD</p><p class=s>EFEF</p></body></html>";
        Path in = Files.writeString(dir.resolve("css.html"), html, StandardCharsets.UTF_8);
        ByteArrayOutputStream docx = new ByteArrayOutputStream();
        HtmlDocument.write(in, docx);
        String document = zipText(docx.toByteArray(), "word/document.xml");
        assertTrue(document.contains("<w:em w:val=\"dot\"/>"), document);
        assertTrue(document.contains("so:val=\"open-circle\""), document);
        assertTrue(document.contains("so:under=\"1\""), document);
        assertTrue(document.contains("so:color=\"FF0000\""), document);
        assertTrue(document.contains("so:val=\"sesame\""), document);

        Path pdf = htmlPdf("css", html);
        BufferedImage img = render(pdf);
        Bands dot = bands(img, box(pdf, "ABAB"));
        assertEquals(4, dot.above().stream().mapToInt(Group::clusters).sum(), dot.toString());
        Bands circle = bands(img, box(pdf, "CDCD"));
        assertEquals(4, circle.below().stream().mapToInt(Group::clusters).sum(), circle.toString());
        assertTrue(circle.below().stream().mapToInt(Group::red).sum() > 10, circle.toString());
        Bands sesame = bands(img, box(pdf, "EFEF"));
        assertEquals(4, sesame.below().stream().mapToInt(Group::clusters).sum(), sesame.toString());
    }

    @Test
    void cssEmphasisNoneOverridesAnInheritedMarkAndAStringMarkIsDrawn() throws IOException {
        String html = "<html><head><style>@page{size:A4;margin:72pt}body{margin:0;font-size:20pt;line-height:2.4}"
                + "p{margin:0}.d{text-emphasis:dot}.n{text-emphasis:none}.t{text-emphasis-style:\"+\"}</style></head><body>"
                + "<p class=d>AB<span class=n>CD</span>EF</p><p class=t>GHGH</p></body></html>";
        Path pdf = htmlPdf("cssnone", html);
        BufferedImage img = render(pdf);
        assertTrue(pixels(bands(img, box(pdf, "AB")).above()) > 10);
        assertTrue(bands(img, box(pdf, "CD")).above().isEmpty(), bands(img, box(pdf, "CD")).toString());
        assertTrue(pixels(bands(img, box(pdf, "EF")).above()) > 10);
        assertTrue(pixels(bands(img, box(pdf, "GHGH")).above()) > 10);
    }

    @Test
    void theSynthFixturesConvertWithTheirMarks() throws IOException {
        String html = readResource("/synth/text-emphasis/input.html");
        Path htmlIn = Files.writeString(dir.resolve("synth.html"), html, StandardCharsets.UTF_8);
        BufferedImage htmlImg = render(convert(htmlIn, "synth-html"));
        Path htmlPdf = dir.resolve("synth-html.pdf");
        assertTrue(bands(htmlImg, box(htmlPdf, "漢字漢字", 1)).above().stream().mapToInt(Group::clusters).sum() >= 4);
        Bands under = bands(htmlImg, box(htmlPdf, "日本語日本語"));
        assertEquals(6, under.below().stream().mapToInt(Group::clusters).sum(), under.toString());
        assertTrue(under.below().stream().mapToInt(Group::red).sum() > 10, under.toString());

        byte[] docx = readResourceBytes("/synth/text-emphasis/input.docx");
        Path docxIn = Files.write(dir.resolve("synth.docx"), docx);
        Path docxPdf = convert(docxIn, "synth-docx");
        BufferedImage docxImg = render(docxPdf);
        assertEquals(4, bands(docxImg, box(docxPdf, "漢字漢字", 1)).above().stream().mapToInt(Group::clusters).sum());
        assertTrue(bands(docxImg, box(docxPdf, "無印無印")).above().isEmpty());
        assertEquals(6, bands(docxImg, box(docxPdf, "ABCDEF")).above().stream().mapToInt(Group::clusters).sum());
    }

    private Path convert(Path in, String name) throws IOException {
        Path out = dir.resolve(name + ".pdf");
        OfficeToPdf.convert(in, out, OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
        return out;
    }

    private static String readResource(String name) throws IOException {
        return new String(readResourceBytes(name), StandardCharsets.UTF_8);
    }

    private static byte[] readResourceBytes(String name) throws IOException {
        try (InputStream in = DocxEmphasisTest.class.getResourceAsStream(name)) {
            if (in == null) {
                throw new AssertionError("no test resource " + name);
            }
            return in.readAllBytes();
        }
    }

    private static String zipText(byte[] zip, String part) throws IOException {
        try (java.util.zip.ZipInputStream in = new java.util.zip.ZipInputStream(new java.io.ByteArrayInputStream(zip))) {
            for (java.util.zip.ZipEntry e; (e = in.getNextEntry()) != null;) {
                if (e.getName().equals(part)) {
                    return new String(in.readAllBytes(), StandardCharsets.UTF_8);
                }
            }
        }
        throw new AssertionError("no part " + part);
    }
}

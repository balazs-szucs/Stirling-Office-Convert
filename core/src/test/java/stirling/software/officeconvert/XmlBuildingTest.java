package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.imageio.ImageIO;
import javax.xml.parsers.DocumentBuilderFactory;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.build.DocSink;
import stirling.software.officeconvert.docx.DocxWriter;
import stirling.software.officeconvert.html.EpubWriter;
import stirling.software.officeconvert.model.Block;
import stirling.software.officeconvert.model.Inline;
import stirling.software.officeconvert.model.Numbering;
import stirling.software.officeconvert.model.Paragraph;
import stirling.software.officeconvert.model.Picture;
import stirling.software.officeconvert.model.RunStyle;
import stirling.software.officeconvert.model.StyleSheet;
import stirling.software.officeconvert.model.Table;
import stirling.software.officeconvert.pptx.PptxWriter;
import stirling.software.officeconvert.sink.SampleDocument;
import stirling.software.officeconvert.sink.Timestamps;
import stirling.software.officeconvert.slides.Frame;
import stirling.software.officeconvert.slides.LineShape;
import stirling.software.officeconvert.slides.PictureShape;
import stirling.software.officeconvert.slides.RectShape;
import stirling.software.officeconvert.slides.Slide;
import stirling.software.officeconvert.slides.SlideShape;
import stirling.software.officeconvert.slides.TableShape;
import stirling.software.officeconvert.slides.TextPara;
import stirling.software.officeconvert.slides.TextShape;

class XmlBuildingTest {

    @TempDir Path dir;

    private static final RunStyle BODY = SampleDocument.BODY;

    @Test
    void largeDocumentBuildsStructuredDocxParts() throws Exception {
        Map<String, byte[]> parts = parts(runDocx());
        String document = text(parts, "word/document.xml");
        assertTrue(occurrences(document, "<w:p>") >= 1100, "paragraphs: " + occurrences(document, "<w:p>"));
        assertEquals(4, occurrences(document, "<w:tbl>"));
        assertTrue(occurrences(document, "<w:drawing>") >= 12, "drawings: " + occurrences(document, "<w:drawing>"));
        assertTrue(document.contains("<w:color w:val=\"C00000\"/>"));
        assertTrue(document.contains("descr=\"chart&#10;second line\""), document);
        assertTrue(document.contains("Paragraph 1099 plain"));
        assertWellFormed(parts.get("word/document.xml"));

        String footnotes = text(parts, "word/footnotes.xml");
        assertTrue(footnotes.contains("<w:footnote w:type=\"separator\" w:id=\"-1\">"), footnotes);
        assertTrue(footnotes.contains("<w:footnote w:id=\"53\">"), footnotes);
        assertTrue(footnotes.contains("Note text 53"));

        assertNotNull(parts.get("word/header1.xml"));
        assertNotNull(parts.get("word/footer2.xml"));
        assertWellFormed(parts.get("word/header1.xml"));
        String rels = text(parts, "word/_rels/document.xml.rels");
        assertTrue(rels.contains("https://example.com/find?x=1&amp;y=2"), rels);
        assertTrue(rels.contains("media/image1.png"), rels);

        List<byte[]> media = parts.entrySet().stream().filter(e -> e.getKey().startsWith("word/media/"))
                .map(Map.Entry::getValue).toList();
        assertEquals(4, media.size(), parts.keySet().toString());
        for (byte[] png : pngs()) {
            assertTrue(media.stream().anyMatch(m -> java.util.Arrays.equals(m, png)));
        }
    }

    @Test
    void largeDocumentBuildsStructuredEpubParts() throws Exception {
        Map<String, byte[]> parts = parts(runEpub());
        assertEquals("mimetype", parts.keySet().iterator().next());
        assertEquals("application/epub+zip", text(parts, "mimetype"));
        List<String> chapters = parts.keySet().stream().filter(k -> k.matches("OEBPS/text/ch\\d+\\.xhtml")).sorted()
                .toList();
        assertEquals(6, chapters.size(), parts.keySet().toString());
        String nav = text(parts, "OEBPS/nav.xhtml");
        assertTrue(nav.contains("Chapter 4 heading"), nav);
        String first = text(parts, "OEBPS/text/ch1.xhtml");
        assertTrue(first.contains("href=\"#target-1\""), first);
        assertTrue(first.contains("color:#c00000"), first);
        String all = chapters.stream().map(c -> text(parts, c)).reduce("", String::concat);
        assertTrue(all.contains("<br/>"), all);
        assertTrue(all.contains("<table"), all);
        assertTrue(all.contains("<th"), all);
        assertTrue(all.contains("background-color:#d9d9d9"), all);
        assertTrue(all.contains("src=\"../images/p"), all);
        assertEquals(4, parts.keySet().stream().filter(k -> k.startsWith("OEBPS/images/p")).count(),
                parts.keySet().toString());
        String notes = text(parts, "OEBPS/text/notes.xhtml");
        assertTrue(notes.contains("id=\"fn-53\""), notes);
        assertTrue(notes.contains("Note text 53"), notes);
        assertWellFormed(parts.get("OEBPS/text/ch1.xhtml"));
        assertWellFormed(parts.get("OEBPS/content.opf"));
    }

    @Test
    void slidesBuildStructuredPptxParts() throws Exception {
        Map<String, byte[]> parts = parts(runPptx());
        assertEquals(12, parts.keySet().stream().filter(k -> k.matches("ppt/slides/slide\\d+\\.xml")).count(),
                parts.keySet().toString());
        String slide1 = text(parts, "ppt/slides/slide1.xml");
        assertTrue(slide1.contains("Slide 0 line 0"), slide1);
        assertTrue(slide1.contains("<a:srgbClr val=\"C00000\"/>"), slide1);
        assertTrue(text(parts, "ppt/slides/_rels/slide1.xml.rels").contains("example.com/find?x=1&amp;y=2"));
        assertTrue(text(parts, "ppt/slides/slide3.xml").contains("descr=\"chart&#10;second line\""));
        assertTrue(text(parts, "ppt/slides/slide4.xml").contains("<a:tbl>"));
        assertTrue(text(parts, "ppt/slides/slide5.xml").contains("Rectangle"));
        assertTrue(text(parts, "ppt/slides/slide6.xml").contains("Straight Connector"));
        assertEquals(12, occurrences(text(parts, "ppt/presentation.xml"), "<p:sldId "));
        assertTrue(text(parts, "[Content_Types].xml").contains("/ppt/slides/slide12.xml"));
        assertWellFormed(parts.get("ppt/slides/slide1.xml"));
    }

    @Test
    void fixturePdfReproducesBundledDocxParts() throws Exception {
        byte[] pdf;
        byte[] expected;
        try (InputStream in = getClass().getResourceAsStream("/synth/xml-building/input.pdf")) {
            assertNotNull(in);
            pdf = in.readAllBytes();
        }
        try (InputStream in = getClass().getResourceAsStream("/synth/xml-building/output.docx")) {
            assertNotNull(in);
            expected = in.readAllBytes();
        }
        Path in = dir.resolve("input.pdf");
        Path out = dir.resolve("output.docx");
        Files.write(in, pdf);
        String old = System.getProperty(Timestamps.PROPERTY);
        System.setProperty(Timestamps.PROPERTY, "1700000000");
        try {
            OfficeConvert.convert(in, out);
        } finally {
            if (old == null) {
                System.clearProperty(Timestamps.PROPERTY);
            } else {
                System.setProperty(Timestamps.PROPERTY, old);
            }
        }
        Map<String, byte[]> actualParts = parts(Files.readAllBytes(out));
        Map<String, byte[]> expectedParts = parts(expected);
        assertEquals(new ArrayList<>(expectedParts.keySet()), new ArrayList<>(actualParts.keySet()));
        for (Map.Entry<String, byte[]> e : expectedParts.entrySet()) {
            assertArrayEquals(e.getValue(), actualParts.get(e.getKey()), e.getKey());
        }
        String document = text(actualParts, "word/document.xml");
        assertTrue(occurrences(document, "<w:p>") >= 250, "paragraphs: " + occurrences(document, "<w:p>"));
        assertTrue(document.contains("Page 20 line 40"));
        assertEquals(1, occurrences(document, "<w:tbl>"));
        assertEquals(1, actualParts.keySet().stream().filter(k -> k.startsWith("word/media/")).count());
    }

    private static byte[] runDocx() throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (DocxWriter writer = new DocxWriter(out)) {
            writeLarge(writer);
        }
        return out.toByteArray();
    }

    private static byte[] runEpub() throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (EpubWriter writer = new EpubWriter(out, Pictures.COMPACT)) {
            writeLarge(writer);
        }
        return out.toByteArray();
    }

    private static void writeLarge(DocSink sink) throws IOException {
        StyleSheet styles = styles();
        Paragraph header = SampleDocument.paragraph("Synth header ");
        header.inlines.add(new Inline.PageNumber(BODY, false));
        Paragraph footer = SampleDocument.paragraph("Synth footer ");
        footer.inlines.add(new Inline.PageNumber(BODY, false));
        sink.begin(styles, new DocSink.HeaderFooterSet(List.of(header), List.of(footer), List.of(), List.of(), false));
        byte[][] pngs = pngs();
        Picture.MediaRef[] refs = new Picture.MediaRef[pngs.length];
        for (int i = 0; i < pngs.length; i++) {
            refs[i] = sink.media(pngs[i], "png", 8, 6, "img" + i);
        }
        List<Integer> footnoteIds = new ArrayList<>();
        for (int i = 0; i < 1100; i++) {
            Paragraph p = SampleDocument.paragraph("Paragraph " + i + " plain & <text> ");
            if (i % 200 == 0) {
                p.style = "Heading1";
                p.inlines.clear();
                p.inlines.add(new Inline.Text("Chapter " + (i / 200 + 1) + " heading", BODY, null, -1));
            } else {
                p.inlines.add(new Inline.Text("bold red middle", SampleDocument.BOLD, null, -1));
                if (i == 10) {
                    p.bookmark = "target-1";
                }
                if (i == 20) {
                    p.inlines.add(new Inline.Text(" local anchor", BODY, "#target-1", -1));
                }
                if (i % 37 == 0) {
                    p.inlines.add(new Inline.Text(" link", BODY, "https://example.com/find?x=1&y=2", -1));
                }
                if (i % 53 == 0) {
                    p.inlines.add(new Inline.FootnoteRef(i, "n" + i, false, BODY));
                    footnoteIds.add(i);
                }
                if (i % 61 == 0) {
                    p.inlines.add(new Inline.Tab(BODY));
                    p.inlines.add(new Inline.Text(" after tab", BODY, null, -1));
                    p.tabs.add(new Paragraph.TabStop(300, Paragraph.TabStop.Kind.RIGHT, '.'));
                }
                if (i % 97 == 0) {
                    p.inlines.add(new Inline.Image(new Picture(refs[(i / 97) % refs.length], 80, 60)));
                }
                if (i == 401) {
                    Picture floating = new Picture(refs[0], 90, 60);
                    floating.wrap = Picture.Wrap.SQUARE;
                    floating.x = 400;
                    floating.y = 200;
                    floating.description = "chart\nsecond line";
                    p.inlines.addFirst(new Inline.Image(floating));
                }
                if (i == 500) {
                    p.inlines.addFirst(new Inline.TextBox(380, 400, 120, 60, 0xDDEEFF, 4, 4, 6,
                            List.of(SampleDocument.paragraph("Boxed words")), 0x000000, 0.5f, false, false));
                    p.inlines.addFirst(new Inline.Shape(36, 700, 540, 20, 0xEEEEEE));
                }
                if (i == 601) {
                    p.inlines.add(new Inline.Break());
                }
            }
            sink.block(p);
            if (i % 275 == 274) {
                sink.block(table(i));
            }
        }
        for (int id : footnoteIds) {
            sink.footnote(id, List.of(SampleDocument.paragraph("Note text " + id)));
        }
        sink.finish(SampleDocument.section(1), null, new Numbering(), styles, "Large & Synth", "Tester");
    }

    private static byte[] runPptx() throws IOException {
        byte[][] pngs = pngs();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (PptxWriter writer = new PptxWriter(out)) {
            writer.begin(720, 540, 1, 12);
            Picture.MediaRef ref = writer.media(pngs[0], "png", 8, 6, "slide-img");
            for (int s = 0; s < 12; s++) {
                List<SlideShape> shapes = new ArrayList<>();
                List<TextPara> paras = new ArrayList<>();
                for (int k = 0; k < 15; k++) {
                    Paragraph p = SampleDocument.paragraph("Slide " + s + " line " + k + " ");
                    p.inlines.add(new Inline.Text("bold red tail", SampleDocument.BOLD, null, -1));
                    if (s == 0 && k == 0) {
                        p.inlines.add(new Inline.Text(" link", BODY, "https://example.com/find?x=1&y=2", -1));
                    }
                    paras.add(new TextPara(p, Paragraph.Align.LEFT, 0, 0, 576, 13, 4, 0, 0, 11, null, Set.of()));
                }
                shapes.add(new TextShape(new Frame(36, 36, 648, 420), paras, 9, 5, 9, -1, -1, 0, 0, true, false));
                if (s == 0) {
                    Paragraph title = SampleDocument.paragraph("Synth title");
                    shapes.add(new TextShape(new Frame(36, 8, 648, 28),
                            List.of(new TextPara(title, Paragraph.Align.LEFT, 0, 0, 576, 13, 0, 0, 0, 18, null,
                                    Set.of())),
                            9, 5, 9, -1, -1, 0, 0, true, true));
                }
                if (s == 2) {
                    Picture picture = new Picture(ref, 80, 60);
                    picture.description = "chart\nsecond line";
                    shapes.add(new PictureShape(new Frame(400, 400, 80, 60), picture));
                }
                if (s == 3) {
                    shapes.add(new TableShape(36, 300, table(3)));
                }
                if (s == 4) {
                    shapes.add(new RectShape(new Frame(36, 400, 120, 40), 0xFF0000, -1, 0, 0, 1f));
                }
                if (s == 5) {
                    shapes.add(new LineShape(36, 36, 300, 36, 0x000000, 1f, 0));
                }
                writer.slide(new Slide(s + 1, -1, shapes));
            }
            writer.finish("Slides & Synth", "Tester");
        }
        return out.toByteArray();
    }

    private static StyleSheet styles() {
        StyleSheet styles = new StyleSheet(BODY);
        styles.use("Heading1", new RunStyle("Arial", 18, true, false, false, false, 0x1F3864, -1, 0, false));
        styles.use("Heading2", new RunStyle("Arial", 14, true, false, false, false, 0x2E5496, -1, 0, false));
        return styles;
    }

    private static Table table(int seed) {
        Table table = new Table();
        table.columnWidths.addAll(List.of(150f, 150f, 168f));
        Table.Border line = new Table.Border(0.5f, 0x808080);
        for (int r = 0; r < 6; r++) {
            Table.Row row = new Table.Row();
            row.height = 14;
            row.header = r == 0;
            for (int c = 0; c < 3; c++) {
                Table.Cell cell = new Table.Cell();
                cell.top = cell.bottom = cell.left = cell.right = line;
                if (r == 0) {
                    cell.shading = 0xD9D9D9;
                }
                Paragraph p = SampleDocument.paragraph("T" + seed + " R" + r + " C" + c);
                cell.paragraphs.add(p);
                row.cells.add(cell);
            }
            table.rows.add(row);
        }
        return table;
    }

    private static byte[][] pngs() throws IOException {
        byte[][] pngs = new byte[4][];
        for (int i = 0; i < pngs.length; i++) {
            BufferedImage img = new BufferedImage(8, 6, BufferedImage.TYPE_INT_RGB);
            Graphics2D g = img.createGraphics();
            g.setColor(new Color(0x102030 + i * 0x010101));
            g.fillRect(0, 0, 8, 6);
            g.setColor(Color.WHITE);
            g.fillRect(i, 1, 3, 3);
            g.dispose();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ImageIO.write(img, "png", out);
            pngs[i] = out.toByteArray();
        }
        return pngs;
    }

    private static Map<String, byte[]> parts(byte[] zip) throws IOException {
        Map<String, byte[]> parts = new LinkedHashMap<>();
        try (var in = new java.util.zip.ZipInputStream(new ByteArrayInputStream(zip))) {
            for (java.util.zip.ZipEntry e; (e = in.getNextEntry()) != null; ) {
                parts.put(e.getName(), in.readAllBytes());
            }
        }
        return parts;
    }

    private static String text(Map<String, byte[]> parts, String name) {
        byte[] part = parts.get(name);
        assertNotNull(part, () -> "missing part " + name + " in " + parts.keySet());
        return new String(part, StandardCharsets.UTF_8);
    }

    private static int occurrences(String text, String needle) {
        int count = 0;
        for (int i = text.indexOf(needle); i >= 0; i = text.indexOf(needle, i + needle.length())) {
            count++;
        }
        return count;
    }

    private static void assertWellFormed(byte[] xml) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", false);
        factory.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
        factory.newDocumentBuilder().parse(new ByteArrayInputStream(xml));
    }
}

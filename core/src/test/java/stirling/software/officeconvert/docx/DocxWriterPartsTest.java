package stirling.software.officeconvert.docx;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.pdmodel.interactive.action.PDActionURI;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.PdfToDocx;
import stirling.software.officeconvert.build.DocSink;
import stirling.software.officeconvert.model.Inline;
import stirling.software.officeconvert.model.Numbering;
import stirling.software.officeconvert.model.Paragraph;
import stirling.software.officeconvert.model.Picture;
import stirling.software.officeconvert.model.RunStyle;
import stirling.software.officeconvert.model.Section;
import stirling.software.officeconvert.model.StyleSheet;

// Parts are built once: styles/numbering/settings/fontTable and the document relationships
// are serialised a single time in finish(), and every subpart (header, footer, footnotes)
// remaps its rIds through one reverse index built after all subparts are rendered.
class DocxWriterPartsTest {

    @TempDir Path dir;

    private static final Pattern REL_REF = Pattern.compile("r:(?:id|embed)=\"(rId\\d+)\"");
    private static final Pattern REL_ID_ATTR = Pattern.compile("Id=\"(rId\\d+)\"");

    private static RunStyle style(String font, float size, boolean bold, boolean italic, int rgb) {
        return new RunStyle(font, size, bold, italic, false, false, rgb, -1, 0, false);
    }

    private static Section section(float width, float height) {
        Section s = new Section();
        s.pageWidth = width;
        s.pageHeight = height;
        s.marginTop = s.marginBottom = s.marginLeft = s.marginRight = 72;
        s.headerDistance = 36;
        s.footerDistance = 36;
        s.columns.add(new float[] {width - 144, 0});
        return s;
    }

    private static Paragraph para(Inline... inlines) {
        Paragraph p = new Paragraph();
        Collections.addAll(p.inlines, inlines);
        return p;
    }

    private static Inline.Text text(String text, RunStyle style, String link) {
        return new Inline.Text(text, style, link, -1);
    }

    private record Parts(List<String> order, Map<String, byte[]> byName) {}

    private static Parts parts(byte[] zipBytes) throws IOException {
        List<String> order = new ArrayList<>();
        Map<String, byte[]> byName = new LinkedHashMap<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(zipBytes))) {
            for (ZipEntry e; (e = zip.getNextEntry()) != null;) {
                order.add(e.getName());
                byName.put(e.getName(), zip.readAllBytes());
            }
        }
        return new Parts(order, byName);
    }

    private static Parts parts(Path docx) throws IOException {
        List<String> order = new ArrayList<>();
        Map<String, byte[]> byName = new LinkedHashMap<>();
        try (ZipFile zip = new ZipFile(docx.toFile())) {
            for (ZipEntry e : Collections.list(zip.entries())) {
                order.add(e.getName());
                byName.put(e.getName(), zip.getInputStream(e).readAllBytes());
            }
        }
        return new Parts(order, byName);
    }

    private static String text(Parts parts, String name) {
        byte[] bytes = parts.byName().get(name);
        assertNotNull(bytes, "missing part " + name);
        return new String(bytes, StandardCharsets.UTF_8);
    }

    private static Set<String> referencedIds(String xml) {
        Set<String> ids = new LinkedHashSet<>();
        Matcher m = REL_REF.matcher(xml);
        while (m.find()) {
            ids.add(m.group(1));
        }
        return ids;
    }

    @Test
    void subPartRelsMatchThePerIdMapScan() {
        PartContext ctx = new PartContext();
        List<String> ids = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            ids.add(ctx.imageRel(new Picture.MediaRef("image" + (i + 1) + ".png", "image/png", 10, 10)));
            ids.add(ctx.linkRel("https://example.com/page/" + i + "?a=1&b=2"));
        }
        List<String> used = new ArrayList<>(ids.subList(0, 31));
        Collections.shuffle(used, new Random(42));
        StringBuilder xml = new StringBuilder("<w:footnotes>");
        for (int i = 0; i < used.size(); i++) {
            xml.append(i % 2 == 0 ? "<a:blip r:embed=\"" : "<w:hyperlink r:id=\"")
                    .append(used.get(i)).append("\"/>");
            if (i % 7 == 3) {
                xml.append("<a:blip r:embed=\"").append(used.get(i)).append("\"/>");
            }
        }
        xml.append("<w:hyperlink r:id=\"rId999\"/></w:footnotes>");
        String expected = referenceSubPartRels(xml.toString(), ctx);
        assertEquals(expected, PackageParts.subPartRels(xml.toString(), ctx));
        assertEquals(expected, PackageParts.subPartRels(xml.toString(), PackageParts.relIndex(ctx)));
        assertTrue(expected.contains("Target=\"https://example.com/page/"),
                "link targets from the index keep escaping");
    }

    // The scan this replaces: for each distinct id in first-appearance order, walk both maps.
    private static String referenceSubPartRels(String xml, PartContext ctx) {
        StringBuilder sb = new StringBuilder();
        Matcher m = REL_REF.matcher(xml);
        Set<String> seen = new HashSet<>();
        while (m.find()) {
            String id = m.group(1);
            if (seen.add(id)) {
                ctx.linkRels.forEach((url, rel) -> {
                    if (rel.equals(id)) {
                        sb.append("<Relationship Id=\"").append(id).append("\" Type=\"")
                                .append(PackageParts.REL).append("hyperlink\" Target=\"")
                                .append(Xml.esc(url)).append("\" TargetMode=\"External\"/>");
                    }
                });
                ctx.imageRels.forEach((name, rel) -> {
                    if (rel.equals(id)) {
                        sb.append("<Relationship Id=\"").append(id).append("\" Type=\"")
                                .append(PackageParts.REL).append("image\" Target=\"media/").append(name)
                                .append("\"/>");
                    }
                });
            }
        }
        return sb.isEmpty() ? null : "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n"
                + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" + sb
                + "</Relationships>";
    }

    @Test
    void writerDirectPartsHaveStableRelationshipIds() throws Exception {
        RunStyle normal = style("Arial", 11, false, false, 0);
        StyleSheet styles = new StyleSheet(normal);
        styles.use("Heading1", style("Arial", 16, true, false, 0x204060));

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        DocxWriter writer = new DocxWriter(out);
        Picture.MediaRef body1 = writer.media("PNG-BODY-1".getBytes(StandardCharsets.UTF_8), "png", 48, 48, "b1");
        Picture.MediaRef body2 = writer.media("PNG-BODY-2".getBytes(StandardCharsets.UTF_8), "png", 48, 48, "b2");
        Picture.MediaRef note = writer.media("PNG-NOTE".getBytes(StandardCharsets.UTF_8), "png", 48, 48, "f1");
        Picture.MediaRef header = writer.media("PNG-HEADER".getBytes(StandardCharsets.UTF_8), "png", 48, 48, "h1");

        Paragraph headerPara = para(new Inline.Image(new Picture(header, 40, 40)),
                text("head link", normal, "https://example.com/header"));
        Paragraph footerPara = para(text("foot text", normal, null));
        Paragraph evenHeaderPara = para(text("even link", normal, "https://example.com/even"));
        Paragraph firstHeaderPara = para(text("first header", normal, null));
        DocSink.HeaderFooterSet running = new DocSink.HeaderFooterSet(
                List.of(headerPara), List.of(footerPara), List.of(evenHeaderPara), List.of(), true,
                List.of(firstHeaderPara), List.of());
        writer.begin(styles, running);

        Paragraph heading = para(text("Title words", style("Arial", 16, true, false, 0x204060), null));
        heading.style = "Heading1";
        writer.block(heading);

        writer.block(para(new Inline.Image(new Picture(body1, 48, 48)),
                text("body link", normal, "https://example.com/body"),
                new Inline.FootnoteRef(1, "1", false, normal)));

        writer.footnote(1, List.of(para(new Inline.Image(new Picture(note, 40, 40)),
                text("note link", normal, "https://example.com/note"))));

        Paragraph second = para(new Inline.Image(new Picture(body2, 48, 48)),
                text("body2 link", normal, "https://example.com/body2"));
        second.list = new Paragraph.ListRef(1, 0);
        writer.block(second);

        Paragraph sectionEnd = para(text("end of first section", normal, null));
        sectionEnd.endsSection = section(612, 792);
        writer.block(sectionEnd);

        writer.block(para(new Inline.Image(new Picture(body1, 48, 48)),
                text("body link", normal, "https://example.com/body"),
                new Inline.Image(new Picture(body2, 48, 48))));

        Numbering numbering = new Numbering();
        numbering.create();
        writer.finish(section(595, 842), running, numbering, styles, "Synth Title", "Synth Author");
        writer.close();

        Parts parts = parts(out.toByteArray());
        assertEquals(List.of(
                "word/document.xml",
                "word/header1.xml", "word/_rels/header1.xml.rels",
                "word/footer2.xml",
                "word/header3.xml", "word/_rels/header3.xml.rels",
                "word/header4.xml",
                "word/footer5.xml",
                "word/numbering.xml",
                "word/footnotes.xml", "word/_rels/footnotes.xml.rels",
                "word/styles.xml", "word/settings.xml", "word/fontTable.xml",
                "word/media/image1.png", "word/media/image2.png",
                "word/media/image3.png", "word/media/image4.png",
                "word/_rels/document.xml.rels", "[Content_Types].xml", "_rels/.rels",
                "docProps/core.xml", "docProps/app.xml"), parts.order());

        // Rel ids are assigned in first-render order from rId20; the header image and link are
        // rendered only in finish(), so they take the ids after body and footnote references.
        String documentRels = text(parts, "word/_rels/document.xml.rels");
        assertTrue(documentRels.contains("<Relationship Id=\"rId20\" Type=\""
                + PackageParts.REL + "image\" Target=\"media/image1.png\"/>"));
        assertTrue(documentRels.contains("<Relationship Id=\"rId21\" Type=\""
                + PackageParts.REL + "hyperlink\" Target=\"https://example.com/body\" TargetMode=\"External\"/>"));
        assertTrue(documentRels.contains("<Relationship Id=\"rId22\" Type=\""
                + PackageParts.REL + "image\" Target=\"media/image3.png\"/>"));
        assertTrue(documentRels.contains("<Relationship Id=\"rId23\" Type=\""
                + PackageParts.REL + "hyperlink\" Target=\"https://example.com/note\" TargetMode=\"External\"/>"));
        assertTrue(documentRels.contains("<Relationship Id=\"rId24\" Type=\""
                + PackageParts.REL + "image\" Target=\"media/image2.png\"/>"));
        assertTrue(documentRels.contains("<Relationship Id=\"rId26\" Type=\""
                + PackageParts.REL + "image\" Target=\"media/image4.png\"/>"));
        assertTrue(documentRels.contains("<Relationship Id=\"rId27\" Type=\""
                + PackageParts.REL + "hyperlink\" Target=\"https://example.com/header\" TargetMode=\"External\"/>"));
        assertTrue(documentRels.contains("<Relationship Id=\"rId28\" Type=\""
                + PackageParts.REL + "hyperlink\" Target=\"https://example.com/even\" TargetMode=\"External\"/>"));
        assertEveryReferenceResolves(parts);

        assertEquals("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n"
                + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                + "<Relationship Id=\"rId26\" Type=\"" + PackageParts.REL
                + "image\" Target=\"media/image4.png\"/>"
                + "<Relationship Id=\"rId27\" Type=\"" + PackageParts.REL
                + "hyperlink\" Target=\"https://example.com/header\" TargetMode=\"External\"/>"
                + "</Relationships>", text(parts, "word/_rels/header1.xml.rels"));
        assertEquals("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n"
                + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                + "<Relationship Id=\"rId28\" Type=\"" + PackageParts.REL
                + "hyperlink\" Target=\"https://example.com/even\" TargetMode=\"External\"/>"
                + "</Relationships>", text(parts, "word/_rels/header3.xml.rels"));
        assertEquals("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n"
                + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                + "<Relationship Id=\"rId22\" Type=\"" + PackageParts.REL
                + "image\" Target=\"media/image3.png\"/>"
                + "<Relationship Id=\"rId23\" Type=\"" + PackageParts.REL
                + "hyperlink\" Target=\"https://example.com/note\" TargetMode=\"External\"/>"
                + "</Relationships>", text(parts, "word/_rels/footnotes.xml.rels"));

        String document = text(parts, "word/document.xml");
        assertEquals(2, count(document, "<w:sectPr>"), "section end plus final section");
        for (String hfId : List.of("rIdHf0", "rIdHf1", "rIdHf2", "rIdHf3", "rIdHf4")) {
            assertEquals(1, count(document, "\"" + hfId + "\""), hfId);
            assertTrue(documentRels.contains("<Relationship Id=\"" + hfId + "\""), hfId + " in document rels");
        }
        assertEquals(5, count(text(parts, "word/styles.xml"), "<w:style "));
        assertEquals(1, count(text(parts, "word/numbering.xml"), "<w:num "));
        assertEquals("PNG-BODY-1", text(parts, "word/media/image1.png"));
        assertEquals("PNG-HEADER", text(parts, "word/media/image4.png"));
    }

    private static void assertEveryReferenceResolves(Parts parts) {
        String documentRels = text(parts, "word/_rels/document.xml.rels");
        Set<String> documentIds = new LinkedHashSet<>();
        Matcher ids = REL_ID_ATTR.matcher(documentRels);
        while (ids.find()) {
            assertTrue(documentIds.add(ids.group(1)), "duplicate document rel id " + ids.group(1));
        }
        for (String name : parts.order()) {
            if (!name.equals("word/document.xml") && !name.startsWith("word/header")
                    && !name.startsWith("word/footer") && !name.equals("word/footnotes.xml")) {
                continue;
            }
            Set<String> referenced = referencedIds(text(parts, name));
            String relsName = name.equals("word/document.xml") ? "word/_rels/document.xml.rels"
                    : name.substring(0, name.lastIndexOf('/')) + "/_rels/"
                            + name.substring(name.lastIndexOf('/') + 1) + ".rels";
            // Subparts carry only their own image/link rels in their own file; header/footer
            // rIdHf references in document.xml are asserted in the writer-direct test.
            Set<String> available = new LinkedHashSet<>();
            Matcher availableIds = REL_ID_ATTR.matcher(
                    name.equals("word/document.xml") ? documentRels : textOrEmpty(parts, relsName));
            while (availableIds.find()) {
                available.add(availableIds.group(1));
            }
            assertTrue(available.containsAll(referenced),
                    name + " references " + referenced + " but its rels hold " + available);
        }
    }

    private static String textOrEmpty(Parts parts, String name) {
        byte[] bytes = parts.byName().get(name);
        return bytes == null ? "" : new String(bytes, StandardCharsets.UTF_8);
    }

    private static int count(String haystack, String needle) {
        int n = 0;
        for (int i = haystack.indexOf(needle); i >= 0; i = haystack.indexOf(needle, i + needle.length())) {
            n++;
        }
        return n;
    }

    @Test
    void pdfSynthConvertsWithEachPartOnceAndResolvableRels() throws Exception {
        Path pdf = dir.resolve("synth.pdf");
        writeSynthPdf(pdf);
        Path docx = dir.resolve("synth.docx");
        PdfToDocx.convert(pdf, docx, PdfToDocx.Options.defaults());
        Parts parts = parts(docx);
        assertEquals(parts.order().size(), new HashSet<>(parts.order()).size(), "no part serialized twice");
        assertEquals("word/document.xml", parts.order().get(0));
        for (String once : List.of("word/styles.xml", "word/settings.xml", "word/fontTable.xml",
                "word/_rels/document.xml.rels", "[Content_Types].xml")) {
            assertEquals(1, Collections.frequency(parts.order(), once), once);
        }
        assertTrue(count(text(parts, "word/document.xml"), "<w:sectPr>") >= 2,
                "alternating page sizes make multiple sections");
        assertTrue(count(text(parts, "word/styles.xml"), "<w:style ") >= 5,
                "varied fonts, sizes and colours make multiple styles");
        assertTrue(parts.order().stream().filter(n -> n.startsWith("word/media/")).count() >= 12,
                "distinct page images plus the shared logo are stored");
        assertEveryReferenceResolves(parts);
        String rels = text(parts, "word/_rels/document.xml.rels");
        Matcher targets = Pattern.compile("Target=\"(media/[^\"]+)\"").matcher(rels);
        while (targets.find()) {
            assertTrue(parts.byName().containsKey("word/" + targets.group(1)),
                    "image rel target stored: " + targets.group(1));
        }
    }

    @Test
    void fixtureTrioOutputMatchesConversionOfFixtureInput() throws Exception {
        Path input = copyResource("/synth/docx-parts/input.pdf", "input.pdf");
        Path expected = copyResource("/synth/docx-parts/output.docx", "expected.docx");
        Path actual = dir.resolve("actual.docx");
        PdfToDocx.convert(input, actual, PdfToDocx.Options.defaults());
        Parts expectedParts = parts(expected);
        Parts actualParts = parts(actual);
        assertEquals(expectedParts.order(), actualParts.order());
        Map<String, byte[]> expectedByName = new TreeMap<>(expectedParts.byName());
        Map<String, byte[]> actualByName = new TreeMap<>(actualParts.byName());
        // docProps/core.xml carries the conversion timestamps; every other part must match.
        expectedByName.remove("docProps/core.xml");
        actualByName.remove("docProps/core.xml");
        assertEquals(expectedByName.keySet(), actualByName.keySet());
        for (String name : expectedByName.keySet()) {
            assertEquals(new String(expectedByName.get(name), StandardCharsets.UTF_8),
                    new String(actualByName.get(name), StandardCharsets.UTF_8), name);
        }
    }

    private Path copyResource(String resource, String name) throws IOException {
        try (InputStream in = getClass().getResourceAsStream(resource)) {
            assertNotNull(in, "missing fixture " + resource);
            Path target = dir.resolve(name);
            Files.copy(in, target);
            return target;
        }
    }

    // 12 pages in four size runs, varied fonts/sizes/colours, a distinct image pair and a
    // shared logo per page, one distinct hyperlink per page, running header and page numbers.
    static void writeSynthPdf(Path pdf) throws Exception {
        try (PDDocument doc = new PDDocument()) {
            PDImageXObject logo = LosslessFactory.createFromImage(doc, solid(0x204060));
            PDRectangle[] sizes = {PDRectangle.LETTER, PDRectangle.A4, new PDRectangle(792, 612)};
            String[] fonts = {"HELVETICA", "HELVETICA_BOLD", "HELVETICA_OBLIQUE", "TIMES_ROMAN", "COURIER"};
            for (int p = 0; p < 12; p++) {
                PDRectangle size = sizes[(p / 3) % 3];
                PDPage page = new PDPage(size);
                doc.addPage(page);
                try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                    show(cs, new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD), 9, 72,
                            size.getHeight() - 36, "Running Header Synth");
                    cs.setNonStrokingColor(new java.awt.Color(40 + p * 5 % 180, 60, 120));
                    show(cs, new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD), 16 + (p % 3) * 2, 72,
                            size.getHeight() - 72, "Section " + (p / 3) + " Heading Page " + (p + 1));
                    float y = size.getHeight() - 110;
                    for (int line = 0; line < 6; line++) {
                        var fname = Standard14Fonts.FontName.valueOf(fonts[(p + line) % fonts.length]);
                        cs.setNonStrokingColor(new java.awt.Color((p * 31 + line * 47) % 200,
                                (line * 53 + p) % 200, 90));
                        show(cs, new PDType1Font(fname), 9 + ((p + line) % 4), 72, y,
                                "Body line " + line + " styled text page " + (p + 1) + " words here now");
                        y -= 16;
                    }
                    cs.drawImage(LosslessFactory.createFromImage(doc, solid(0x102030 + p * 0x010101)),
                            72, y - 70, 60, 60);
                    cs.drawImage(LosslessFactory.createFromImage(doc, solid(0x804020 + p * 0x020202)),
                            150, y - 70, 60, 60);
                    cs.drawImage(logo, 230, y - 70, 40, 40);
                    show(cs, new PDType1Font(Standard14Fonts.FontName.HELVETICA), 10, 72, 40,
                            String.valueOf(p + 1));
                    PDAnnotationLink link = new PDAnnotationLink();
                    link.setRectangle(new PDRectangle(300, size.getHeight() - 78, 430, size.getHeight() - 60));
                    PDActionURI action = new PDActionURI();
                    action.setURI("https://example.com/page-" + (p + 1));
                    link.setAction(action);
                    page.getAnnotations().add(link);
                }
            }
            doc.save(pdf.toFile());
        }
    }

    private static BufferedImage solid(int rgb) {
        BufferedImage img = new BufferedImage(48, 48, BufferedImage.TYPE_INT_RGB);
        for (int yy = 0; yy < 48; yy++) {
            for (int xx = 0; xx < 48; xx++) {
                img.setRGB(xx, yy, rgb ^ (xx << 8) ^ yy);
            }
        }
        return img;
    }

    private static void show(PDPageContentStream cs, org.apache.pdfbox.pdmodel.font.PDFont font, float size,
            float x, float y, String s) throws Exception {
        cs.beginText();
        cs.setFont(font, size);
        cs.newLineAtOffset(x, y);
        cs.showText(s);
        cs.endText();
    }
}

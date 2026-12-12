package stirling.software.officeconvert.topdf.markdown;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipInputStream;

import javax.imageio.ImageIO;

import org.junit.jupiter.api.Test;

import stirling.software.officeconvert.topdf.html.HtmlDocument;

/**
 * Markdown laid out as a Word package (the same DOCX HtmlDocument writes for MarkdownPage's HTML):
 * the XML Word opens must carry the styles, lists, table and link formatting the Markdown asks for.
 */
class MarkdownDocxStylesTest {

    private static String pngDataUri() throws Exception {
        BufferedImage img = new BufferedImage(40, 20, BufferedImage.TYPE_INT_RGB);
        var g = img.createGraphics();
        g.setColor(Color.RED);
        g.fillRect(0, 0, 40, 20);
        g.dispose();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, "png", out);
        return "data:image/png;base64," + Base64.getEncoder().encodeToString(out.toByteArray());
    }

    private static Map<String, String> docxParts(String markdown) throws Exception {
        Path in = Files.createTempFile("mdf23-styles-", ".html");
        Files.writeString(in, MarkdownPage.html(markdown), StandardCharsets.UTF_8);
        ByteArrayOutputStream docx = new ByteArrayOutputStream();
        HtmlDocument.write(in, docx);
        Files.deleteIfExists(in);
        Map<String, String> parts = new LinkedHashMap<>();
        try (ZipInputStream z = new ZipInputStream(new ByteArrayInputStream(docx.toByteArray()))) {
            for (var e = z.getNextEntry(); e != null; e = z.getNextEntry()) {
                parts.put(e.getName(), new String(z.readAllBytes(), StandardCharsets.UTF_8));
            }
        }
        return parts;
    }

    private static String windowBefore(String xml, String needle) {
        int i = xml.indexOf(needle);
        assertTrue(i >= 0, "missing text: " + needle);
        return xml.substring(Math.max(0, i - 900), i);
    }

    private static String lastBefore(String xml, String needle, String marker) {
        int i = xml.indexOf(needle);
        assertTrue(i >= 0, "missing text: " + needle);
        int at = xml.lastIndexOf(marker, i);
        assertTrue(at >= 0, "missing " + marker + " before " + needle);
        return xml.substring(at, i);
    }

    private static String styleSegment(String styles, String styleId) {
        int i = styles.indexOf("w:styleId=\"" + styleId + "\"");
        assertTrue(i >= 0, "missing style " + styleId);
        int end = styles.indexOf("</w:style>", i);
        return styles.substring(i, end);
    }

    @Test
    void markdownStylesSurviveIntoDocxXml() throws Exception {
        String img = pngDataUri();
        String md = """
                # Heading One

                ## Heading Two

                ### Heading Three

                #### Heading Four

                ##### Heading Five

                ###### Heading Six

                Plain *emph one* and **strong one** and ***both one*** and `code span` end.

                > quoted text here

                - bullet one
                - bullet two

                1. first numbered
                2. second numbered

                Text.

                5. restart five
                6. restart six

                | LeftHead | CenterHead | RightHead |
                |:---------|:----------:|----------:|
                | leftcell | centercell | rightcell |

                A [example link](https://example.com/page) here.

                ![alt text here](%s)

                [![linked alt](%s)](https://example.com/pic)

                ```java
                code block line
                second line
                ```
                """.formatted(img, img);
        Map<String, String> parts = docxParts(md);
        String doc = parts.get("word/document.xml");
        String styles = parts.get("word/styles.xml");
        String numbering = parts.get("word/numbering.xml");
        String rels = parts.get("word/_rels/document.xml.rels");
        assertTrue(doc != null && styles != null && numbering != null && rels != null);

        // Headings: Heading1..6 paragraph styles, not Normal with a bigger font, each defined with its outline level
        Matcher stylesFound = Pattern.compile("<w:pStyle w:val=\"(Heading[1-6])\"/>").matcher(doc);
        StringBuilder found = new StringBuilder();
        while (stylesFound.find()) {
            found.append(stylesFound.group(1)).append(' ');
        }
        assertEquals("Heading1 Heading2 Heading3 Heading4 Heading5 Heading6 ", found.toString());
        for (int level = 1; level <= 6; level++) {
            assertTrue(styleSegment(styles, "Heading" + level)
                    .contains("<w:outlineLvl w:val=\"" + (level - 1) + "\"/>"), "Heading" + level);
        }

        // Emphasis and strong are direct run properties Word applies on top of the paragraph style
        assertTrue(windowBefore(doc, "emph one").contains("<w:i/><w:iCs/>"));
        String strong = lastBefore(doc, "strong one", "<w:r>");
        assertTrue(strong.contains("<w:b/><w:bCs/>") && !strong.contains("<w:i"), strong);
        String both = lastBefore(doc, "both one", "<w:r>");
        assertTrue(both.contains("<w:b/><w:bCs/>") && both.contains("<w:i/><w:iCs/>"), both);

        // Code span: monospace font and its shading as a run property
        String code = lastBefore(doc, "code span", "<w:r>");
        assertTrue(code.contains("w:ascii=\"Liberation Mono\""), code);
        assertTrue(code.contains("w:fill=\"EFF1F3\""), code);

        // Blockquote: left border and muted colour (single-cell table whose margins carry the indent)
        String quote = windowBefore(doc, "quoted text here");
        assertTrue(quote.contains("<w:left w:val=\"single\" w:sz=\"24\""), quote);
        assertTrue(quote.contains("w:color=\"D1D9E0\""), quote);
        assertTrue(lastBefore(doc, "quoted text here", "<w:r>").contains("<w:color w:val=\"59636E\"/>"));

        // Lists: bullet and decimal numbering definitions, and a restart carried by the number instance
        assertTrue(numbering.contains("<w:numFmt w:val=\"bullet\"/>"));
        assertTrue(numbering.contains("<w:lvlText w:val=\"•\"/>"));
        assertTrue(numbering.contains("<w:numFmt w:val=\"decimal\"/>"));
        assertTrue(numbering.contains("<w:lvlText w:val=\"%1.\"/>"));
        assertTrue(windowBefore(doc, "bullet one").contains("<w:numPr>"));
        assertTrue(windowBefore(doc, "first numbered").contains("<w:numPr>"));
        String restartPara = windowBefore(doc, "restart five");
        Matcher num = Pattern.compile("<w:numId w:val=\"(\\d+)\"/>").matcher(restartPara);
        String restartNumId = null;
        while (num.find()) {
            restartNumId = num.group(1);
        }
        assertTrue(restartNumId != null);
        String numSegment = numbering.substring(numbering.indexOf("<w:num w:numId=\"" + restartNumId + "\">"));
        numSegment = numSegment.substring(0, numSegment.indexOf("</w:num>"));
        assertTrue(numSegment.contains("<w:startOverride w:val=\"5\"/>"), numSegment);

        // Table: explicit default table style, a repeating header row flagged firstRow, per-column jc
        assertTrue(doc.contains("<w:tblStyle w:val=\"TableNormal\"/>"));
        int headRowStart = doc.indexOf("<w:tr>", doc.indexOf("LeftHead") - doc.substring(0, doc.indexOf("LeftHead")).lastIndexOf("<w:tbl>"));
        String firstRow = doc.substring(doc.lastIndexOf("<w:tr>", doc.indexOf("LeftHead")), doc.indexOf("LeftHead"));
        assertTrue(firstRow.contains("<w:tblHeader/>"), firstRow);
        assertTrue(doc.contains("w:firstRow=\"1\""), doc.substring(0, 2000));
        assertTrue(lastBefore(doc, "LeftHead", "<w:jc").contains("w:val=\"left\""));
        assertTrue(lastBefore(doc, "CenterHead", "<w:jc").contains("w:val=\"center\""));
        assertTrue(lastBefore(doc, "RightHead", "<w:jc").contains("w:val=\"right\""));
        assertTrue(lastBefore(doc, "centercell", "<w:jc").contains("w:val=\"center\""));
        assertTrue(lastBefore(doc, "rightcell", "<w:jc").contains("w:val=\"right\""));
        assertTrue(headRowStart >= 0);

        // Link: hyperlink element and external relationship, Hyperlink character style, colour, no underline override
        String linkRun = lastBefore(doc, "example link", "<w:r>");
        assertTrue(linkRun.contains("<w:rStyle w:val=\"Hyperlink\"/>"), linkRun);
        assertTrue(linkRun.contains("<w:color w:val=\"0969DA\"/>"), linkRun);
        assertTrue(linkRun.contains("<w:u w:val=\"none\"/>"), linkRun);
        String linkOpen = lastBefore(doc, "example link", "<w:hyperlink");
        Matcher rel = Pattern.compile("r:id=\"(rId\\d+)\"").matcher(linkOpen);
        assertTrue(rel.find(), linkOpen);
        assertTrue(rels.contains("Id=\"" + rel.group(1) + "\""), rels);
        assertTrue(rels.contains("Target=\"https://example.com/page\" TargetMode=\"External\""), rels);
        String hyperlinkStyle = styleSegment(styles, "Hyperlink");
        assertTrue(hyperlinkStyle.contains("<w:u w:val=\"single\"/>"), hyperlinkStyle);
        assertTrue(hyperlinkStyle.contains("<w:color w:val=\"0563C1\"/>"), hyperlinkStyle);

        // Image: inline at its natural size, alt text as descr on both nameplates
        String image = doc.substring(doc.indexOf("<wp:inline"), doc.indexOf("alt text here"));
        assertTrue(image.contains("<wp:extent cx=\"381000\" cy=\"190500\"/>"), image);
        assertTrue(doc.contains("descr=\"alt text here\""));
        int cNvAt = doc.indexOf("<pic:cNvPr", doc.indexOf("alt text here"));
        assertTrue(cNvAt >= 0 && doc.substring(cNvAt, Math.min(doc.length(), cNvAt + 220))
                .contains("descr=\"alt text here\""));

        // A linked picture stays a link in Word: the drawing sits inside w:hyperlink to the same target
        int linkedAt = doc.indexOf("linked alt");
        assertTrue(linkedAt >= 0);
        String linkedOpen = doc.substring(doc.lastIndexOf("<w:hyperlink", linkedAt), linkedAt);
        int linkedClose = doc.indexOf("</w:hyperlink>", doc.lastIndexOf("<w:hyperlink", linkedAt));
        assertTrue(linkedClose > linkedAt, doc.substring(Math.max(0, linkedAt - 400), linkedAt + 200));
        Matcher linkedRel = Pattern.compile("r:id=\"(rId\\d+)\"").matcher(linkedOpen);
        assertTrue(linkedRel.find(), linkedOpen);
        assertTrue(rels.contains("Id=\"" + linkedRel.group(1) + "\""), rels);
        assertTrue(rels.contains("Target=\"https://example.com/pic\" TargetMode=\"External\""), rels);

        // Code block: monospace runs on the shaded block background
        assertTrue(lastBefore(doc, "code block line", "<w:r>").contains("Liberation Mono"));
        assertTrue(doc.contains("F6F8FA"), "code block shading");
    }
}

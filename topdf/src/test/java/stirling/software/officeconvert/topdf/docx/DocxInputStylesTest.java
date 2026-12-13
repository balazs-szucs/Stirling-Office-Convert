package stirling.software.officeconvert.topdf.docx;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Objects;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DocxInputStylesTest {

    @TempDir
    Path dir;

    private static final String FONT = "Liberation Sans";

    private static final String DEFAULTS = "<w:docDefaults><w:rPrDefault><w:rPr><w:rFonts w:ascii=\"" + FONT
            + "\" w:hAnsi=\"" + FONT + "\"/><w:sz w:val=\"20\"/></w:rPr></w:rPrDefault><w:pPrDefault><w:pPr>"
            + "<w:spacing w:after=\"0\" w:line=\"240\" w:lineRule=\"auto\"/></w:pPr></w:pPrDefault></w:docDefaults>";

    static String stylesXml() {
        StringBuilder s = new StringBuilder();
        s.append(DEFAULTS);
        s.append("<w:style w:type=\"paragraph\" w:default=\"1\" w:styleId=\"Normal\"><w:name w:val=\"Normal\"/>"
                + "<w:pPr><w:spacing w:after=\"60\"/></w:pPr></w:style>");
        s.append("<w:style w:type=\"paragraph\" w:styleId=\"Anchor\"><w:name w:val=\"Anchor\"/>"
                + "<w:pPr><w:ind w:left=\"720\"/></w:pPr><w:rPr><w:caps/></w:rPr></w:style>");
        s.append("<w:style w:type=\"paragraph\" w:styleId=\"Mid1\"><w:name w:val=\"Mid1\"/>"
                + "<w:basedOn w:val=\"Anchor\"/><w:pPr><w:jc w:val=\"left\"/><w:spacing w:after=\"120\"/></w:pPr>"
                + "<w:rPr><w:color w:val=\"222222\"/></w:rPr></w:style>");
        s.append("<w:style w:type=\"paragraph\" w:styleId=\"Mid2\"><w:name w:val=\"Mid2\"/>"
                + "<w:basedOn w:val=\"Mid1\"/><w:pPr><w:ind w:left=\"1080\"/></w:pPr>"
                + "<w:rPr><w:i/></w:rPr></w:style>");
        for (int i = 0; i < 10; i++) {
            s.append("<w:style w:type=\"paragraph\" w:styleId=\"Leaf").append(i)
                    .append("\"><w:name w:val=\"Leaf").append(i).append("\"/><w:basedOn w:val=\"Mid2\"/>")
                    .append("<w:pPr><w:ind w:left=\"").append(720 + i * 100).append("\"/></w:pPr>")
                    .append("<w:rPr><w:sz w:val=\"").append(20 + i).append("\"/></w:rPr></w:style>");
        }
        s.append("<w:style w:type=\"character\" w:styleId=\"CharBase\"><w:name w:val=\"CharBase\"/>"
                + "<w:rPr><w:color w:val=\"0000AA\"/></w:rPr></w:style>");
        for (int i = 0; i < 5; i++) {
            s.append("<w:style w:type=\"character\" w:styleId=\"Char").append(i)
                    .append("\"><w:name w:val=\"Char").append(i).append("\"/><w:basedOn w:val=\"CharBase\"/>")
                    .append("<w:rPr>").append(i % 2 == 0 ? "<w:b/>" : "<w:i/>").append("</w:rPr></w:style>");
        }
        s.append("<w:style w:type=\"numbering\" w:styleId=\"HouseList\"><w:name w:val=\"House List\"/>"
                + "<w:pPr><w:numPr><w:numId w:val=\"1\"/></w:numPr></w:pPr></w:style>");
        return s.toString();
    }

    static String numberingXml() {
        StringBuilder n = new StringBuilder();
        n.append("<w:abstractNum w:abstractNumId=\"0\">");
        for (int ilvl = 0; ilvl < 3; ilvl++) {
            n.append("<w:lvl w:ilvl=\"").append(ilvl)
                    .append("\"><w:start w:val=\"1\"/><w:numFmt w:val=\"decimal\"/><w:lvlText w:val=\"%")
                    .append(ilvl + 1).append(".\"/><w:lvlJc w:val=\"left\"/><w:suff w:val=\"tab\"/>")
                    .append("<w:pPr><w:ind w:left=\"").append(720 * (ilvl + 1)).append("\" w:hanging=\"360\"/></w:pPr>")
                    .append("<w:rPr><w:b/></w:rPr></w:lvl>");
        }
        n.append("</w:abstractNum>");
        n.append("<w:abstractNum w:abstractNumId=\"1\"><w:numStyleLink w:val=\"HouseList\"/></w:abstractNum>");
        n.append("<w:num w:numId=\"1\"><w:abstractNumId w:val=\"0\"/></w:num>");
        n.append("<w:num w:numId=\"2\"><w:abstractNumId w:val=\"1\"/></w:num>");
        return n.toString();
    }

    static String deepStylesXml() {
        StringBuilder s = new StringBuilder(stylesXml());
        s.append("<w:style w:type=\"numbering\" w:styleId=\"NL0\"><w:name w:val=\"NL0\"/>"
                + "<w:pPr><w:numPr><w:numId w:val=\"1\"/></w:numPr><w:ind w:left=\"720\"/>"
                + "<w:spacing w:after=\"60\"/><w:jc w:val=\"left\"/></w:pPr></w:style>");
        for (int i = 1; i <= 11; i++) {
            s.append("<w:style w:type=\"numbering\" w:styleId=\"NL").append(i)
                    .append("\"><w:name w:val=\"NL").append(i).append("\"/><w:basedOn w:val=\"NL").append(i - 1)
                    .append("\"/><w:pPr><w:ind w:left=\"").append(720 + i * 10)
                    .append("\"/><w:spacing w:after=\"60\"/><w:jc w:val=\"left\"/></w:pPr></w:style>");
        }
        s.append("<w:style w:type=\"numbering\" w:styleId=\"HouseListDeep\"><w:name w:val=\"HouseListDeep\"/>"
                + "<w:basedOn w:val=\"NL11\"/><w:pPr><w:ind w:left=\"720\"/></w:pPr></w:style>");
        return s.toString();
    }

    static String deepNumberingXml() {
        return numberingXml().replace("HouseList", "HouseListDeep");
    }

    static String bodyXml(int count) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < count; i++) {
            int leaf = i % 10;
            int ilvl = i % 3;
            b.append("<w:p><w:pPr><w:pStyle w:val=\"Leaf").append(leaf).append("\"/>");
            if (i % 5 == 0) {
                b.append("<w:ind w:left=\"900\"/>");
            }
            b.append("<w:numPr><w:ilvl w:val=\"").append(ilvl)
                    .append("\"/><w:numId w:val=\"2\"/></w:numPr></w:pPr>");
            b.append("<w:r><w:rPr><w:rStyle w:val=\"Char").append(i % 5)
                    .append("\"/><w:b/></w:rPr><w:t xml:space=\"preserve\">Item").append(i)
                    .append(" alpha beta gamma delta </w:t></w:r>");
            b.append("<w:r><w:t xml:space=\"preserve\">tail").append(i).append("</w:t></w:r></w:p>");
        }
        return b.toString();
    }

    static byte[] synthDocx(int count) {
        return new DocxDoc().styles(stylesXml()).numbering(numberingXml()).body(bodyXml(count)).bytes();
    }

    private static XEl parse(String inner, String root) throws IOException {
        String xml = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?><" + root + " " + DocxDoc.NS
                + ">" + inner + "</" + root + ">";
        return XTree.parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void numberingStyleChainsAreWalkedOnceHoweverOftenLevelsAreAsked() throws IOException {
        Styles styles = new Styles(parse(deepStylesXml(), "w:styles"), Theme.DEFAULT);
        Numbering numbering = new Numbering(parse(deepNumberingXml(), "w:numbering"), styles, Theme.DEFAULT);
        for (int round = 0; round < 3; round++) {
            for (int ilvl = 0; ilvl < 9; ilvl++) {
                numbering.level(2, ilvl);
            }
        }
        assertEquals(1, numbering.abstractWalks);
        assertEquals(1, styles.listNumParses);
        assertNotNull(numbering.level(2, 0));
        assertEquals(1, styles.listNum("HouseListDeep"));
        assertEquals(1, numbering.abstractWalks);
        assertEquals(1, styles.listNumParses);
        // A mid-chain numbering style inherits the root's numId through the same walk
        assertEquals(Integer.valueOf(1), styles.listNum("NL5"));
        assertEquals(2, styles.listNumParses);
        assertEquals(Integer.valueOf(1), styles.listNum("NL5"));
        assertEquals(2, styles.listNumParses);
        // numId 1 sits on a plain abstract: one walk of its own, no style chain
        assertNotNull(numbering.level(1, 0));
        assertEquals(2, numbering.abstractWalks);
        assertEquals(2, styles.listNumParses);
        // Unknown and null styles never walk a chain
        assertNull(styles.listNum("MissingStyle"));
        assertNull(styles.listNum(null));
        assertEquals(2, styles.listNumParses);
        // A paragraph style with no numbering anywhere in its chain resolves to null, once
        assertNull(styles.listNum("Leaf3"));
        assertNull(styles.listNum("Leaf3"));
        assertEquals(3, styles.listNumParses);
    }

    @Test
    void styleChainInheritanceAndDirectOverridesBothApply() throws IOException {
        String body = "<w:p><w:pPr><w:pStyle w:val=\"Leaf3\"/></w:pPr>"
                + "<w:r><w:t>chainword</w:t></w:r></w:p>"
                + "<w:p><w:pPr><w:pStyle w:val=\"Leaf3\"/><w:ind w:left=\"720\"/></w:pPr>"
                + "<w:r><w:rPr><w:caps w:val=\"false\"/></w:rPr><w:t>directword</w:t></w:r></w:p>";
        DocxDoc.Rendered r = DocxDoc.render(dir, "chain", new DocxDoc().styles(stylesXml()).body(body).bytes());
        String text = r.text();
        // caps is set on Anchor, inherited through Mid1 and Mid2 into Leaf3
        assertTrue(text.contains("CHAINWORD"), text);
        // The direct run switches caps off again
        assertTrue(text.contains("directword"), text);
        // Leaf3's own indent (1020 twips = 51pt) beats Mid2's 1080-based chain value below it
        assertEquals(72 + 51, r.word("CHAINWORD").x(), 0.6f);
        // Direct paragraph indent (720 twips = 36pt) wins over the style chain
        assertEquals(72 + 36, r.word("directword").x(), 0.6f);
    }

    @Test
    void aStyleLinkedListSharesTheLinkedStylesCounters() throws IOException {
        String numbering = "<w:abstractNum w:abstractNumId=\"0\"><w:styleLink w:val=\"HouseList\"/><w:lvl w:ilvl=\"0\">"
                + "<w:start w:val=\"7\"/><w:numFmt w:val=\"decimal\"/><w:lvlText w:val=\"%1)\"/><w:lvlJc w:val=\"left\"/>"
                + "</w:lvl></w:abstractNum><w:abstractNum w:abstractNumId=\"1\"><w:numStyleLink w:val=\"HouseList\"/>"
                + "</w:abstractNum><w:num w:numId=\"1\"><w:abstractNumId w:val=\"0\"/></w:num><w:num w:numId=\"2\">"
                + "<w:abstractNumId w:val=\"1\"/></w:num>";
        String styles = "<w:style w:type=\"numbering\" w:styleId=\"HouseList\"><w:name w:val=\"House List\"/>"
                + "<w:pPr><w:numPr><w:numId w:val=\"1\"/></w:numPr></w:pPr></w:style>";
        String body = "<w:p><w:pPr><w:numPr><w:ilvl w:val=\"0\"/><w:numId w:val=\"2\"/></w:numPr></w:pPr>"
                + "<w:r><w:t>Linked</w:t></w:r></w:p>"
                + "<w:p><w:pPr><w:numPr><w:ilvl w:val=\"0\"/><w:numId w:val=\"1\"/></w:numPr></w:pPr>"
                + "<w:r><w:t>Plain</w:t></w:r></w:p>";
        String text = DocxDoc.render(dir, "linked", new DocxDoc().styles(styles).numbering(numbering).body(body)
                .bytes()).text();
        // numId 2 reaches abstract 0 through the HouseList style link, so both numbers share one counter
        assertTrue(text.contains("7)"), text);
        assertTrue(text.contains("8)"), text);
    }

    @Test
    void fiveHundredStyledNumberedParagraphsRender() throws IOException {
        DocxDoc.Rendered r = DocxDoc.render(dir, "synth500", synthDocx(500));
        String text = r.text();
        // caps is inherited from Anchor through every Leaf style, so the text arrives uppercased
        assertTrue(text.contains("ITEM0"), text.substring(0, Math.min(400, text.length())));
        assertTrue(text.contains("ITEM499"), text);
        assertTrue(text.contains("TAIL499"), text);
        assertTrue(r.pages() >= 2, "pages: " + r.pages());
    }

    @Test
    void theSynthFixtureRendersTheSameText() throws IOException {
        byte[] docx;
        try (InputStream in = Objects.requireNonNull(
                getClass().getResourceAsStream("/synth/docx-input-styles/input.docx"))) {
            docx = in.readAllBytes();
        }
        DocxDoc.Rendered r = DocxDoc.render(dir, "fixture", docx);
        String text = r.text();
        assertTrue(text.contains("ITEM0"), text.substring(0, Math.min(400, text.length())));
        assertTrue(text.contains("ITEM499"), text);
        assertTrue(r.pages() >= 2, "pages: " + r.pages());
    }
}

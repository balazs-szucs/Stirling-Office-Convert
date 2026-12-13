package stirling.software.officeconvert.docx;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.xml.parsers.DocumentBuilderFactory;

import org.junit.jupiter.api.Test;

import stirling.software.officeconvert.model.Numbering;
import stirling.software.officeconvert.model.RunStyle;
import stirling.software.officeconvert.model.StyleSheet;

class NumberingCachePartTest {

    private static final StyleSheet STYLES =
            new StyleSheet(new RunStyle("Calibri", 11, false, false, false, false, 0, -1, 0, false));

    @Test
    void identicalInstancesShareOneAbstractButKeepEveryNum() throws Exception {
        Numbering numbering = new Numbering();
        for (int i = 0; i < 3; i++) {
            Numbering.Instance inst = instance(numbering, level("decimal", "%1.", marker(false)), 1);
            assertEquals(1, inst.starts[0]);
        }
        String xml = NumberingPart.xml(numbering, STYLES);
        parse(xml);
        assertEquals(1, count(xml, "<w:abstractNum "), xml);
        assertEquals(3, count(xml, "<w:num "), xml);
        assertEquals(List.of("1=0", "2=0", "3=0"), numTargets(xml), xml);
        // Every num sharing the abstract carries a startOverride of 1 at level 0
        assertEquals(List.of(1, 1, 1), level0Overrides(xml), xml);
        assertEquals(27, count(xml, "<w:startOverride "), xml);
    }

    @Test
    void restartAtAnotherStartGetsItsOwnAbstractAndNum() throws Exception {
        Numbering numbering = new Numbering();
        instance(numbering, level("decimal", "%1.", marker(false)), 1);
        instance(numbering, level("decimal", "%1.", marker(false)), 1);
        instance(numbering, level("decimal", "%1.", marker(false)), 5);
        instance(numbering, level("decimal", "%1.", marker(false)), 5);
        String xml = NumberingPart.xml(numbering, STYLES);
        assertEquals(2, count(xml, "<w:abstractNum "), xml);
        assertEquals(4, count(xml, "<w:num "), xml);
        assertEquals(List.of("1=0", "2=0", "3=1", "4=1"), numTargets(xml), xml);
        assertEquals(List.of(1, 5), levelStarts(xml, 0), xml);
        // Sharing nums override their own start: 1 for the restart-at-1 pair, 5 for the other
        assertEquals(List.of(1, 1, 5, 5), level0Overrides(xml), xml);
    }

    @Test
    void distinctFormatsDoNotShare() {
        Numbering numbering = new Numbering();
        instance(numbering, level("decimal", "%1.", marker(false)), 1);
        instance(numbering, level("bullet", "\u2022", marker(false)), 1);
        instance(numbering, level("lowerLetter", "%1.", marker(false)), 1);
        instance(numbering, level("decimal", "%1)", marker(false)), 1);
        String xml = NumberingPart.xml(numbering, STYLES);
        assertEquals(4, count(xml, "<w:abstractNum "), xml);
        assertEquals(4, count(xml, "<w:num "), xml);
        assertEquals(List.of("1=0", "2=1", "3=2", "4=3"), numTargets(xml), xml);
        // Nothing is shared, so no num needs a startOverride
        assertEquals(List.of(), level0Overrides(xml), xml);
        assertEquals(0, count(xml, "<w:startOverride "), xml);
    }

    @Test
    void onlyRenderedMarkerDifferencesSplitAndIndentsRoundToTwips() {
        Numbering numbering = new Numbering();
        instance(numbering, level("decimal", "%1.", marker(false)), 1);
        // Underline/strike are never rendered into the numbering marker run.
        RunStyle unrendered = new RunStyle("Calibri", 11, false, false, true, true, 0, -1, 0, false);
        instance(numbering, new Numbering.Level("decimal", "%1.", unrendered, 36f, 18f), 1);
        // Sub-twips indent difference renders identically.
        instance(numbering, new Numbering.Level("decimal", "%1.", marker(false), 36.01f, 18.01f), 1);
        // Rendered differences: bold, colour, a non-base font, a visible indent.
        instance(numbering, level("decimal", "%1.", marker(true)), 1);
        instance(numbering, new Numbering.Level("decimal", "%1.",
                new RunStyle("Calibri", 11, false, false, false, false, 0x112233, -1, 0, false), 36f, 18f), 1);
        instance(numbering, new Numbering.Level("decimal", "%1.",
                new RunStyle("Arial", 11, false, false, false, false, 0, -1, 0, false), 36f, 18f), 1);
        instance(numbering, new Numbering.Level("decimal", "%1.", marker(false), 54f, 18f), 1);
        String xml = NumberingPart.xml(numbering, STYLES);
        assertEquals(5, count(xml, "<w:abstractNum "), xml);
        assertEquals(7, count(xml, "<w:num "), xml);
        assertEquals(List.of("1=0", "2=0", "3=0", "4=1", "5=2", "6=3", "7=4"), numTargets(xml), xml);
        // Only the three nums sharing abstract 0 carry overrides
        assertEquals(List.of(1, 1, 1), level0Overrides(xml), xml);
    }

    @Test
    void nestedLevelDifferenceSplits() {
        Numbering numbering = new Numbering();
        Numbering.Instance plain = instance(numbering, level("decimal", "%1.", marker(false)), 1);
        Numbering.Instance nested = instance(numbering, level("decimal", "%1.", marker(false)), 1);
        nested.definition.levels[1] = level("lowerLetter", "%2.", marker(false));
        Numbering.Instance nestedCopy = instance(numbering, level("decimal", "%1.", marker(false)), 1);
        nestedCopy.definition.levels[1] = level("lowerLetter", "%2.", marker(false));
        assertEquals(1, plain.starts[1]);
        String xml = NumberingPart.xml(numbering, STYLES);
        assertEquals(2, count(xml, "<w:abstractNum "), xml);
        assertEquals(List.of("1=0", "2=1", "3=1"), numTargets(xml), xml);
        assertEquals(List.of(1, 1), level0Overrides(xml), xml);
        assertEquals(List.of("decimal"), levelFormats(xml, 1).subList(0, 1), xml);
        assertTrue(levelFormats(xml, 1).contains("lowerLetter"), xml);
    }

    private static Numbering.Instance instance(Numbering numbering, Numbering.Level level0, int start0) {
        Numbering.Instance inst = numbering.create();
        inst.definition.levels[0] = level0;
        inst.starts[0] = start0;
        return inst;
    }

    private static Numbering.Level level(String format, String text, RunStyle markerStyle) {
        return new Numbering.Level(format, text, markerStyle, 36f, 18f);
    }

    private static RunStyle marker(boolean bold) {
        return new RunStyle("Calibri", 11, bold, false, false, false, 0, -1, 0, false);
    }

    private static int count(String xml, String needle) {
        int count = 0;
        for (int at = xml.indexOf(needle); at >= 0; at = xml.indexOf(needle, at + needle.length())) {
            count++;
        }
        return count;
    }

    private static List<String> numTargets(String xml) {
        List<String> targets = new ArrayList<>();
        Matcher m = Pattern.compile("<w:num w:numId=\"(\\d+)\"><w:abstractNumId w:val=\"(\\d+)\"/>")
                .matcher(xml);
        while (m.find()) {
            targets.add(m.group(1) + "=" + m.group(2));
        }
        return targets;
    }

    private static List<Integer> levelStarts(String xml, int level) {
        List<Integer> starts = new ArrayList<>();
        Matcher m = Pattern.compile("<w:lvl w:ilvl=\"" + level + "\">.*?<w:start w:val=\"(\\d+)\"")
                .matcher(xml);
        while (m.find()) {
            starts.add(Integer.parseInt(m.group(1)));
        }
        return starts;
    }

    private static List<Integer> level0Overrides(String xml) {
        List<Integer> overrides = new ArrayList<>();
        Matcher m = Pattern.compile("<w:lvlOverride w:ilvl=\"0\"><w:startOverride w:val=\"(\\d+)\"")
                .matcher(xml);
        while (m.find()) {
            overrides.add(Integer.parseInt(m.group(1)));
        }
        return overrides;
    }

    private static List<String> levelFormats(String xml, int level) {
        List<String> formats = new ArrayList<>();
        Matcher m = Pattern.compile("<w:lvl w:ilvl=\"" + level + "\">.*?<w:numFmt w:val=\"([^\"]+)\"")
                .matcher(xml);
        while (m.find()) {
            formats.add(m.group(1));
        }
        return formats;
    }

    private static void parse(String xml) throws Exception {
        DocumentBuilderFactory.newInstance().newDocumentBuilder()
                .parse(new ByteArrayInputStream(xml.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
    }
}

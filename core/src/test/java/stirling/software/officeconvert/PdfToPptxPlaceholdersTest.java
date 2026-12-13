package stirling.software.officeconvert;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import javax.xml.parsers.DocumentBuilderFactory;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PdfToPptxPlaceholdersTest {

    private static final String DIR = "/synth/pptx-placeholders/";

    @TempDir static Path dir;

    static Map<String, byte[]> parts;
    static Map<String, byte[]> golden;

    @BeforeAll
    static void convert() throws Exception {
        Path pdf = dir.resolve("input.pdf");
        try (InputStream in = PdfToPptxPlaceholdersTest.class.getResourceAsStream(DIR + "input.pdf")) {
            assertNotNull(in, "synth input.pdf missing");
            Files.copy(in, pdf);
        }
        Path pptx = dir.resolve("out.pptx");
        PdfToPptx.convert(pdf, pptx, PdfToPptx.Options.defaults());
        parts = SlideFixtures.parts(Files.readAllBytes(pptx));
        try (InputStream in = PdfToPptxPlaceholdersTest.class.getResourceAsStream(DIR + "output.pptx")) {
            assertNotNull(in, "synth output.pptx missing");
            golden = SlideFixtures.parts(in.readAllBytes());
        }
    }

    private static String part(String name) {
        String xml = SlideFixtures.text(parts, name);
        assertNotNull(xml, name + " missing");
        return xml;
    }

    private static String slide(int n) {
        return part("ppt/slides/slide" + n + ".xml");
    }

    private static String rels(int n) {
        return part("ppt/slides/_rels/slide" + n + ".xml.rels");
    }

    @Test
    void centredTitleAndSubtitleBecomeCtrTitleAndSub() {
        String slide = slide(1);
        assertTrue(slide.contains("<p:ph type=\"ctrTitle\"/>"), slide);
        assertTrue(slide.contains("<p:ph type=\"sub\" idx=\"1\"/>"), slide);
        assertTrue(slide.contains("name=\"Title "), slide);
        assertTrue(slide.contains("name=\"Subtitle "), slide);
        assertTrue(slide.contains(">Quarterly Review<"), slide);
        assertTrue(slide.contains(">Finance and Operations<"), slide);
        assertFalse(slide.contains("type=\"title\""), slide);
        assertTrue(rels(1).contains("../slideLayouts/slideLayout4.xml"), rels(1));
    }

    @Test
    void titledSlideWithBulletsGetsTitleAndBodyPlaceholders() {
        String slide = slide(2);
        assertTrue(slide.contains("<p:ph type=\"title\"/>"), slide);
        assertTrue(slide.contains("<p:ph type=\"body\" idx=\"1\"/>"), slide);
        assertTrue(slide.contains("name=\"Content Placeholder 2\""), slide);
        assertTrue(slide.contains(">Highlights<"), slide);
        assertTrue(slide.contains(">Revenue grew in every region<"), slide);
        assertTrue(rels(2).contains("../slideLayouts/slideLayout3.xml"), rels(2));
    }

    @Test
    void titleOnlySlideStaysOnTheTitleOnlyLayout() {
        String slide = slide(3);
        assertTrue(slide.contains("<p:ph type=\"title\"/>"), slide);
        assertFalse(slide.contains("type=\"body\""), slide);
        assertTrue(rels(3).contains("../slideLayouts/slideLayout1.xml"), rels(3));
    }

    @Test
    void bodyOnlySlideGetsABodyPlaceholderWithoutATitle() {
        String slide = slide(4);
        assertTrue(slide.contains("<p:ph type=\"body\" idx=\"1\"/>"), slide);
        assertFalse(slide.contains("type=\"title\""), slide);
        assertTrue(slide.contains("name=\"Content Placeholder 2\""), slide);
        assertTrue(slide.contains(">A plain paragraph block with enough<"), slide);
        assertTrue(slide.contains(">Source: internal survey results<"), slide);
        assertTrue(slide.contains("name=\"TextBox "), slide);
        assertTrue(rels(4).contains("../slideLayouts/slideLayout3.xml"), rels(4));
    }

    @Test
    void aCaptionLineIsNotPromotedToTheBody() {
        String slide = slide(5);
        assertTrue(slide.contains("<p:ph type=\"title\"/>"), slide);
        assertEquals(1, slide.split("<p:ph type=\"body\"", -1).length - 1, slide);
        assertTrue(slide.contains(">The first finding is described here<"), slide);
        assertTrue(slide.contains(">Figure 1: a caption<"), slide);
        assertTrue(slide.contains("name=\"TextBox "), slide);
    }

    @Test
    void placeholdersInheritFromLayoutAndMasterStyles() {
        String titleBody = part("ppt/slideLayouts/slideLayout3.xml");
        assertTrue(titleBody.contains("type=\"obj\""), titleBody);
        assertTrue(titleBody.contains("<p:ph type=\"title\"/>"), titleBody);
        assertTrue(titleBody.contains("<p:ph type=\"body\" idx=\"1\"/>"), titleBody);
        String titleSlide = part("ppt/slideLayouts/slideLayout4.xml");
        assertTrue(titleSlide.contains("type=\"title\""), titleSlide);
        assertTrue(titleSlide.contains("<p:ph type=\"ctrTitle\"/>"), titleSlide);
        assertTrue(titleSlide.contains("<p:ph type=\"sub\" idx=\"1\"/>"), titleSlide);
        String master = part("ppt/slideMasters/slideMaster1.xml");
        assertTrue(master.contains("<p:titleStyle>"), master);
        assertTrue(master.contains("<p:bodyStyle>"), master);
        String masterRels = part("ppt/slideMasters/_rels/slideMaster1.xml.rels");
        assertTrue(masterRels.contains("slideLayout3.xml"), masterRels);
        assertTrue(masterRels.contains("slideLayout4.xml"), masterRels);
        String types = part("[Content_Types].xml");
        assertTrue(types.contains("/ppt/slideLayouts/slideLayout3.xml"), types);
        assertTrue(types.contains("/ppt/slideLayouts/slideLayout4.xml"), types);
    }

    @Test
    void everyXmlPartParses() throws Exception {
        for (var e : parts.entrySet()) {
            if (e.getKey().endsWith(".xml") || e.getKey().endsWith(".rels")) {
                DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(new ByteArrayInputStream(e.getValue()));
            }
        }
    }

    @Test
    void regeneratedOutputMatchesTheStoredGolden() {
        assertEquals(golden.keySet(), parts.keySet());
        for (String name : golden.keySet()) {
            if (name.equals("docProps/core.xml")) {
                continue;
            }
            assertArrayEquals(golden.get(name), parts.get(name), name);
        }
        String readme = new String(golden.get("docProps/app.xml"), StandardCharsets.UTF_8);
        assertTrue(readme.contains("<Slides>5</Slides>"), readme);
    }

    @Test
    void placeholderShapesKeepTheirFramesWhileTextBoxesMayGrow() {
        String titled = slide(2);
        assertTrue(titled.contains("<a:noAutofit/>"), titled);
        assertFalse(titled.contains("<a:spAutoFit/>"), titled);
        String withCaption = slide(5);
        assertTrue(withCaption.contains("<a:noAutofit/>"), withCaption);
        assertTrue(withCaption.contains("<a:spAutoFit/>"), withCaption);
    }
}

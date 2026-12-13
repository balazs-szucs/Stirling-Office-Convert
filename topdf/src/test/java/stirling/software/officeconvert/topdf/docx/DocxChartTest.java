package stirling.software.officeconvert.topdf.docx;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import stirling.software.officeconvert.topdf.OfficeToPdf;
import stirling.software.officeconvert.topdf.testing.Fixtures;
import stirling.software.officeconvert.topdf.testing.TestFonts;

class DocxChartTest {

    private static final String C = "xmlns:c=\"http://schemas.openxmlformats.org/drawingml/2006/chart\""
            + " xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\""
            + " xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\"";

    @TempDir
    Path dir;

    private static String cache(String kind, String format, Object... values) {
        StringBuilder pts = new StringBuilder();
        for (int i = 0; i < values.length; i++) {
            pts.append("<c:pt idx=\"").append(i).append("\"><c:v>").append(values[i]).append("</c:v></c:pt>");
        }
        if (kind.equals("str")) {
            return "<c:strRef><c:f>S!$A$1</c:f><c:strCache><c:ptCount val=\"" + values.length + "\"/>" + pts
                    + "</c:strCache></c:strRef>";
        }
        return "<c:numRef><c:f>S!$A$1</c:f><c:numCache><c:formatCode>" + format + "</c:formatCode><c:ptCount val=\""
                + values.length + "\"/>" + pts + "</c:numCache></c:numRef>";
    }

    private static String lineChart(String cat, Object[] values, String catAx, String valAx) {
        return "<c:chartSpace " + C + "><c:chart><c:autoTitleDeleted val=\"1\"/><c:plotArea><c:layout/>"
                + "<c:lineChart><c:grouping val=\"standard\"/><c:ser><c:idx val=\"0\"/><c:order val=\"0\"/><c:tx>"
                + cache("str", null, "Serie") + "</c:tx><c:marker><c:symbol val=\"none\"/></c:marker><c:cat>" + cat
                + "</c:cat><c:val>" + cache("num", "General", values) + "</c:val><c:smooth val=\"1\"/></c:ser>"
                + "<c:axId val=\"1\"/><c:axId val=\"2\"/></c:lineChart>" + catAx + valAx
                + "</c:plotArea><c:legend><c:legendPos val=\"b\"/></c:legend></c:chart></c:chartSpace>";
    }

    private DocxDoc.Rendered render(String name, String chart) throws IOException {
        DocxDoc doc = new DocxDoc().chart("chart1.xml", "rIdChart", chart)
                .body("<w:p>" + DocxDoc.chartRun("rIdChart") + "</w:p>");
        return DocxDoc.render(dir, name, doc.bytes());
    }

    @Test
    void numberFormatsCoverDatesPercentagesAndLiteralText() {
        assertEquals("Jan-18", ChartFormat.format(43101, "mmm\\-yy", false));
        assertEquals("01/02/2018", ChartFormat.format(43132, "dd/mm/yyyy", false));
        assertEquals("25.6%", ChartFormat.format(0.256, "0.0%", false));
        assertEquals("1,234.50 k", ChartFormat.format(1234.5, "#,##0.00 \"k\"", false));
        assertEquals("(5)", ChartFormat.format(-5, "0;(0)", false));
        assertEquals("€1,200", ChartFormat.format(1200, "[$€-407]#,##0", false));
        assertEquals("12:30 PM", ChartFormat.format(0.5208333, "h:mm AM/PM", false));
        assertEquals("2023", ChartFormat.format(44927, "yyyy", false));
        assertEquals("Jan-00", ChartFormat.format(35065, "mmm-yy", true));
        assertEquals("1.5E+03", ChartFormat.format(1500, "0.0E+00", false));
        assertEquals("3", ChartFormat.format(3, "General", false));
    }

    @Test
    void dateCategoriesShowAsDatesAndCrowdedLabelsAreThinnedOut() throws IOException {
        Object[] dates = new Object[48];
        Object[] values = new Object[48];
        for (int i = 0; i < dates.length; i++) {
            dates[i] = 43101 + Math.round(30.44 * i);
            values[i] = 2 + i % 7;
        }
        String catAx = "<c:dateAx><c:axId val=\"1\"/><c:delete val=\"0\"/><c:axPos val=\"b\"/><c:numFmt"
                + " formatCode=\"mmm\\-yy\" sourceLinked=\"1\"/><c:crossAx val=\"2\"/></c:dateAx>";
        String valAx = "<c:valAx><c:axId val=\"2\"/><c:delete val=\"0\"/><c:axPos val=\"l\"/><c:majorGridlines/>"
                + "<c:crossAx val=\"1\"/></c:valAx>";
        String text = render("dates", lineChart(cache("num", "mmm\\-yy", dates), values, catAx, valAx)).text()
                .replaceAll("\\s", "");
        assertTrue(text.contains("Jan-18"), text);
        assertFalse(text.contains("43101"), text);
        assertFalse(text.contains("Feb-18"), "labels too crowded to fit are skipped: " + text);
    }

    @Test
    void theValueAxisPicksARoundUnitThatKeepsItsLabelsApart() throws IOException {
        String catAx = "<c:catAx><c:axId val=\"1\"/><c:delete val=\"0\"/><c:axPos val=\"b\"/><c:crossAx"
                + " val=\"2\"/></c:catAx>";
        String valAx = "<c:valAx><c:axId val=\"2\"/><c:scaling><c:orientation val=\"minMax\"/><c:max val=\"500\"/>"
                + "<c:min val=\"300\"/></c:scaling><c:delete val=\"0\"/><c:axPos val=\"l\"/><c:majorGridlines/>"
                + "<c:crossAx val=\"1\"/></c:valAx>";
        String text = render("unit", lineChart(cache("str", null, "One", "Two", "Three"), new Object[] {320, 410, 470},
                catAx, valAx)).text();
        assertTrue(text.contains("320") && text.contains("480") && text.contains("500"), text);
        assertFalse(text.contains("350"), text);
    }

    @Test
    void automaticGridlinesKeepWellClearOfEachOther() throws IOException {
        String catAx = "<c:catAx><c:axId val=\"1\"/><c:delete val=\"0\"/><c:axPos val=\"b\"/><c:crossAx"
                + " val=\"2\"/></c:catAx>";
        String valAx = "<c:valAx><c:axId val=\"2\"/><c:delete val=\"0\"/><c:axPos val=\"l\"/><c:majorGridlines/>"
                + "<c:crossAx val=\"1\"/></c:valAx>";
        String text = render("gridgap", lineChart(cache("str", null, "One", "Two", "Three"), new Object[] {1, 6, 3},
                catAx, valAx)).text();
        assertTrue(text.contains("7"), text);
        assertFalse(text.contains("6.5") || text.contains("5.5") || text.contains("0.5"), text);
    }

    @Test
    void aSetMaximumOffTheUnitEndsTheAxisBetweenGridlines() throws IOException {
        String catAx = "<c:catAx><c:axId val=\"1\"/><c:delete val=\"0\"/><c:axPos val=\"b\"/><c:crossAx"
                + " val=\"2\"/></c:catAx>";
        String valAx = "<c:valAx><c:axId val=\"2\"/><c:scaling><c:orientation val=\"minMax\"/><c:max val=\"55\"/>"
                + "<c:min val=\"0\"/></c:scaling><c:delete val=\"0\"/><c:axPos val=\"l\"/><c:majorGridlines/>"
                + "<c:majorUnit val=\"10\"/><c:crossAx val=\"1\"/></c:valAx>";
        String text = render("offunit", lineChart(cache("str", null, "One", "Two", "Three"), new Object[] {12, 31, 44},
                catAx, valAx)).text();
        assertTrue(text.contains("50"), text);
        assertFalse(text.contains("60"), text);
    }

    @Test
    void axisLabelsUseTheTypefaceTheirAxisSets() throws IOException {
        TestFonts.assumeInstalled("Liberation Serif", false, "Liberation Serif");
        String catAx = "<c:catAx><c:axId val=\"1\"/><c:delete val=\"0\"/><c:axPos val=\"b\"/><c:txPr><a:bodyPr/>"
                + "<a:p><a:pPr><a:defRPr sz=\"900\"><a:latin typeface=\"Liberation Serif\"/></a:defRPr></a:pPr>"
                + "</a:p></c:txPr><c:crossAx val=\"2\"/></c:catAx>";
        String valAx = "<c:valAx><c:axId val=\"2\"/><c:delete val=\"0\"/><c:axPos val=\"l\"/><c:majorGridlines/>"
                + "<c:crossAx val=\"1\"/></c:valAx>";
        DocxDoc.Rendered r = render("axisfont", lineChart(cache("str", null, "Alpha", "Beta", "Gamma"),
                new Object[] {1, 6, 3}, catAx, valAx));
        java.util.Map<String, String> fonts = new java.util.HashMap<>();
        try (org.apache.pdfbox.pdmodel.PDDocument d = r.open()) {
            new org.apache.pdfbox.text.PDFTextStripper() {
                @Override
                protected void writeString(String t, java.util.List<org.apache.pdfbox.text.TextPosition> ps) {
                    fonts.put(t.strip(), ps.get(0).getFont().getName());
                }
            }.getText(d);
        }
        assertTrue(fonts.get("Beta").contains("Serif"), fonts.toString());
        assertFalse(fonts.get("Serie").contains("Serif"), fonts.toString());
    }

    @Test
    void categoryLabelsWrapAfterTheHyphenOfALongWord() throws IOException {
        String catAx = "<c:catAx><c:axId val=\"1\"/><c:delete val=\"0\"/><c:axPos val=\"b\"/><c:txPr><a:bodyPr/>"
                + "<a:p><a:pPr><a:defRPr sz=\"800\"/></a:pPr></a:p></c:txPr><c:crossAx val=\"2\"/></c:catAx>";
        String valAx = "<c:valAx><c:axId val=\"2\"/><c:delete val=\"0\"/><c:axPos val=\"l\"/><c:majorGridlines/>"
                + "<c:crossAx val=\"1\"/></c:valAx>";
        Object[] cats = new Object[8];
        Object[] values = new Object[8];
        for (int i = 0; i < cats.length; i++) {
            cats[i] = "Self-Awareness " + i;
            values[i] = i + 1;
        }
        DocxDoc.Rendered r = render("hyphen", lineChart(cache("str", null, cats), values, catAx, valAx));
        java.util.List<String> lines = new java.util.ArrayList<>();
        try (org.apache.pdfbox.pdmodel.PDDocument d = r.open()) {
            new org.apache.pdfbox.text.PDFTextStripper() {
                @Override
                protected void writeString(String t, java.util.List<org.apache.pdfbox.text.TextPosition> ps) {
                    lines.add(ps.get(0).getDir() + " " + t.strip());
                }
            }.getText(d);
        }
        assertTrue(lines.contains("0.0 Self-"), lines.toString());
        assertTrue(lines.stream().anyMatch(l -> l.startsWith("0.0 Awareness")), lines.toString());
    }

    @Test
    void axisTitlesAndDataLabelsAreDrawn() throws IOException {
        String chart = "<c:chartSpace " + C + "><c:chart><c:autoTitleDeleted val=\"1\"/><c:plotArea><c:barChart>"
                + "<c:barDir val=\"col\"/><c:grouping val=\"clustered\"/><c:ser><c:idx val=\"0\"/><c:tx>"
                + cache("str", null, "Revenue") + "</c:tx><c:dLbls><c:numFmt formatCode=\"0.0\" sourceLinked=\"0\"/>"
                + "<c:showVal val=\"1\"/></c:dLbls><c:cat>" + cache("str", null, "North", "South") + "</c:cat><c:val>"
                + cache("num", "General", 12.25, 30) + "</c:val></c:ser><c:axId val=\"1\"/><c:axId val=\"2\"/>"
                + "</c:barChart><c:catAx><c:axId val=\"1\"/><c:title><c:tx><c:rich><a:bodyPr/><a:p><a:r><a:t>"
                + "RegionAxisTitle</a:t></a:r></a:p></c:rich></c:tx></c:title><c:crossAx val=\"2\"/></c:catAx><c:valAx>"
                + "<c:axId val=\"2\"/><c:title><c:tx><c:rich><a:bodyPr rot=\"-5400000\"/><a:p><a:r><a:t>AmountTitle"
                + "</a:t></a:r></a:p></c:rich></c:tx></c:title><c:crossAx val=\"1\"/></c:valAx></c:plotArea></c:chart>"
                + "</c:chartSpace>";
        String text = render("titles", chart).text().replaceAll("\\s", "");
        assertTrue(text.contains("RegionAxisTitle") && text.contains("AmountTitle"), text);
        assertTrue(text.contains("12.3") && text.contains("30.0"), text);
    }
    private static String plainChart(Object[] cats, Object[] values) {
        return "<c:chartSpace " + C + "><c:chart><c:plotArea><c:layout/><c:barChart><c:barDir val=\"col\"/>"
                + "<c:grouping val=\"clustered\"/><c:ser><c:idx val=\"0\"/><c:order val=\"0\"/><c:tx>"
                + cache("str", null, "Risk") + "</c:tx><c:cat>" + cache("str", null, cats) + "</c:cat><c:val>"
                + cache("num", "General", values) + "</c:val></c:ser><c:axId val=\"1\"/><c:axId val=\"2\"/>"
                + "</c:barChart><c:catAx><c:axId val=\"1\"/><c:axPos val=\"b\"/><c:crossAx val=\"2\"/></c:catAx>"
                + "<c:valAx><c:axId val=\"2\"/><c:axPos val=\"l\"/><c:majorGridlines/><c:crossAx val=\"1\"/>"
                + "</c:valAx></c:plotArea><c:legend><c:legendPos val=\"r\"/></c:legend></c:chart></c:chartSpace>";
    }

    @Test
    void longCategoryAndSeriesTextIsCappedWithoutSplittingASurrogatePair() throws IOException {
        String text = "c".repeat(ChartReader.MAX_TEXT_CHARS - 1) + "\uD83D\uDE00" + "c".repeat(30_000);
        String chart = plainChart(new Object[] {text, text, "B"}, new Object[] {1, 2, 3}).replace(
                cache("str", null, "Risk"), cache("str", null, text));
        XEl root = XTree.parse(new java.io.ByteArrayInputStream(chart.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        Chart read = ChartReader.read(root, Theme.DEFAULT);
        String capped = "c".repeat(ChartReader.MAX_TEXT_CHARS - 1);
        assertEquals(List.of(capped, capped, "B"), read.categories());
        assertEquals(capped, read.groups().get(0).series().get(0).name());
    }

    @Test
    void longMultiLevelCategoryTextIsCapped() throws IOException {
        String text = "m".repeat(32_767);
        String multi = "<c:multiLvlStrRef><c:f>S!$A$1:$B$2</c:f><c:multiLvlStrCache><c:ptCount val=\"2\"/><c:lvl>"
                + "<c:pt idx=\"0\"><c:v>" + text + "</c:v></c:pt><c:pt idx=\"1\"><c:v>B</c:v></c:pt></c:lvl>"
                + "</c:multiLvlStrCache></c:multiLvlStrRef>";
        String chart = plainChart(new Object[] {"x", "y"}, new Object[] {1, 2}).replace(
                cache("str", null, new Object[] {"x", "y"}), multi);
        XEl root = XTree.parse(new java.io.ByteArrayInputStream(chart.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        Chart read = ChartReader.read(root, Theme.DEFAULT);
        assertEquals(List.of("m".repeat(ChartReader.MAX_TEXT_CHARS), "B"), read.categories());
    }

    @Test
    void anUnformattedChartAreaFollowsTheApplication() throws IOException {
        XEl root = XTree.parse(new java.io.ByteArrayInputStream(plainChart(new Object[] {"A", "B"},
                new Object[] {1, 2}).getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        Chart sheet = ChartReader.read(root, Theme.DEFAULT);
        Chart slide = ChartReader.readSlide(root, Theme.DEFAULT);
        assertEquals(java.awt.Color.BLACK, sheet.textColor());
        assertEquals(java.awt.Color.WHITE, sheet.fill());
        assertTrue(sheet.border() != null);
        assertTrue(slide.fill() == null && slide.border() == null, "a slide chart area stays clear");
    }

    @Test
    void wordFramesAnUnformattedChartInTheAutomaticLineColour() throws IOException {
        DocxDoc.Rendered r = render("plain", plainChart(new Object[] {"North", "South"}, new Object[] {1, 2}));
        try (org.apache.pdfbox.pdmodel.PDDocument d = r.open()) {
            java.awt.image.BufferedImage page = new org.apache.pdfbox.rendering.PDFRenderer(d).renderImage(0, 2);
            int x = 2 * 72 + 2 * 200;
            int top = -1;
            for (int y = 0; y < page.getHeight() && top < 0; y++) {
                if ((page.getRGB(x, y) & 0xFFFFFF) != 0xFFFFFF) {
                    top = y;
                }
            }
            int darkest = 255;
            for (int y = top; y < top + 4; y++) {
                darkest = Math.min(darkest, new java.awt.Color(page.getRGB(x, y)).getRed());
            }
            assertTrue(darkest < 170 && darkest > 100, "chart frame " + darkest);
        }
    }

    @Test
    void categoriesPastTheLabelCacheStayBlank() throws IOException {
        DocxDoc.Rendered r = render("blank", plainChart(new Object[] {"North", "South"},
                new Object[] {0.1, 0.2, 0.3}));
        java.util.List<String> lines = new java.util.ArrayList<>();
        try (org.apache.pdfbox.pdmodel.PDDocument d = r.open()) {
            new org.apache.pdfbox.text.PDFTextStripper() {
                @Override
                protected void writeString(String t, java.util.List<org.apache.pdfbox.text.TextPosition> ps) {
                    lines.add(t.strip());
                }
            }.getText(d);
        }
        assertTrue(lines.contains("North") && lines.contains("South"), lines.toString());
        assertFalse(lines.contains("3"), lines.toString());
    }

    @Test
    void aChartShownTwiceIsDrawnOnceAndLooksTheSame() throws IOException {
        String catAx = "<c:catAx><c:axId val=\"1\"/><c:delete val=\"0\"/><c:axPos val=\"b\"/><c:crossAx"
                + " val=\"2\"/></c:catAx>";
        String valAx = "<c:valAx><c:axId val=\"2\"/><c:delete val=\"0\"/><c:axPos val=\"l\"/><c:majorGridlines/>"
                + "<c:crossAx val=\"1\"/></c:valAx>";
        String chart = lineChart(cache("str", null, "Alpha", "Beta", "Gamma"), new Object[] {1, 6, 3}, catAx, valAx);
        String brk = "<w:p><w:r><w:br w:type=\"page\"/></w:r></w:p>";
        String twice = "<w:p>" + DocxDoc.chartRun("rIdChart") + "</w:p>" + brk + "<w:p>" + DocxDoc.chartRun("rIdChart")
                + "</w:p>";
        String once = "<w:p>" + DocxDoc.chartRun("rIdChart") + "</w:p>" + brk + "<w:p/>";
        DocxDoc.Rendered shared = DocxDoc.render(dir, "twice", new DocxDoc().chart("chart1.xml", "rIdChart", chart)
                .body(twice).bytes());
        DocxDoc.Rendered inline = DocxDoc.render(dir, "once", new DocxDoc().chart("chart1.xml", "rIdChart", chart)
                .body(once).bytes());
        try (org.apache.pdfbox.pdmodel.PDDocument a = shared.open();
                org.apache.pdfbox.pdmodel.PDDocument b = inline.open()) {
            assertEquals(2, a.getNumberOfPages());
            java.util.List<Object> forms = new java.util.ArrayList<>();
            for (org.apache.pdfbox.pdmodel.PDPage page : a.getPages()) {
                for (org.apache.pdfbox.cos.COSName n : page.getResources().getXObjectNames()) {
                    forms.add(page.getResources().getXObject(n).getCOSObject());
                }
            }
            assertEquals(2, forms.size(), "each page places the chart once");
            assertTrue(forms.get(0) == forms.get(1), "both pages place the same form XObject");
            String text = new org.apache.pdfbox.text.PDFTextStripper().getText(a).replaceAll("\s", "");
            assertEquals(2, text.split("Beta", -1).length - 1, text);
            java.awt.image.BufferedImage x = new org.apache.pdfbox.rendering.PDFRenderer(a).renderImage(0, 1);
            java.awt.image.BufferedImage y = new org.apache.pdfbox.rendering.PDFRenderer(b).renderImage(0, 1);
            long differ = 0;
            for (int j = 0; j < x.getHeight(); j++) {
                for (int i = 0; i < x.getWidth(); i++) {
                    differ += x.getRGB(i, j) != y.getRGB(i, j) ? 1 : 0;
                }
            }
            assertTrue(differ <= x.getWidth() * x.getHeight() / 10_000, differ + " pixels differ; only rounding may");
        }
    }

    private static String doughnut(String ext) {
        StringBuilder sers = new StringBuilder();
        String[] colors = {"FF0000", "0000FF"};
        for (int k = 0; k < 2; k++) {
            sers.append("<c:ser><c:idx val=\"").append(k).append("\"/><c:order val=\"").append(k).append("\"/>");
            for (int i = 0; i < 2; i++) {
                sers.append("<c:dPt><c:idx val=\"").append(i).append("\"/><c:spPr><a:solidFill><a:srgbClr val=\"")
                        .append(colors[k]).append("\"/></a:solidFill></c:spPr></c:dPt>");
            }
            sers.append("<c:cat>").append(cache("str", null, "A", "B")).append("</c:cat><c:val>")
                    .append(cache("num", "General", 1, 1)).append("</c:val></c:ser>");
        }
        return "<c:chartSpace " + C + "><c:chart><c:autoTitleDeleted val=\"1\"/><c:plotArea><c:layout/>"
                + "<c:doughnutChart><c:varyColors val=\"1\"/>" + sers + "<c:firstSliceAng val=\"0\"/>"
                + "<c:holeSize val=\"50\"/>" + ext + "</c:doughnutChart></c:plotArea></c:chart><c:spPr><a:noFill/>"
                + "<a:ln><a:noFill/></a:ln></c:spPr></c:chartSpace>";
    }

    private int[] ringColours(String name, String chart) throws IOException {
        DocxDoc.Rendered r = render(name, chart);
        try (org.apache.pdfbox.pdmodel.PDDocument d = r.open()) {
            java.awt.image.BufferedImage page = new org.apache.pdfbox.rendering.PDFRenderer(d).renderImage(0, 2);
            int left = Integer.MAX_VALUE;
            int right = -1;
            int top = Integer.MAX_VALUE;
            int bottom = -1;
            for (int y = 0; y < page.getHeight(); y++) {
                for (int x = 0; x < page.getWidth(); x++) {
                    if ((page.getRGB(x, y) & 0xFFFFFF) != 0xFFFFFF) {
                        left = Math.min(left, x);
                        right = Math.max(right, x);
                        top = Math.min(top, y);
                        bottom = Math.max(bottom, y);
                    }
                }
            }
            int cx = (left + right) / 2;
            int cy = (top + bottom) / 2;
            int radius = (right - left) / 2;
            return new int[] {page.getRGB(cx + radius / 4, cy) & 0xFFFFFF,
                page.getRGB(cx + radius * 62 / 100, cy) & 0xFFFFFF, page.getRGB(cx + radius * 88 / 100, cy) & 0xFFFFFF};
        }
    }

    @Test
    void eachDoughnutSeriesIsItsOwnRingAroundAnEmptyHole() throws IOException {
        int[] c = ringColours("rings", doughnut(""));
        assertEquals(0xFFFFFF, c[0], "hole");
        assertEquals(0xFF0000, c[1], "inner ring is the first series");
        assertEquals(0x0000FF, c[2], "outer ring is the second series");
    }

    @Test
    void aReversedDoughnutPutsTheFirstSeriesOutside() throws IOException {
        int[] c = ringColours("reversed", doughnut("<c:extLst><c:ext uri=\"" + Charts.REVERSED_ORDER
                + "\"/></c:extLst>"));
        assertEquals(0xFFFFFF, c[0], "hole");
        assertEquals(0x0000FF, c[1]);
        assertEquals(0xFF0000, c[2]);
    }

    private static String radar(String style, String legend) {
        return "<c:chartSpace " + C + "><c:chart><c:autoTitleDeleted val=\"1\"/><c:plotArea><c:layout/>"
                + "<c:radarChart><c:radarStyle val=\"" + style + "\"/><c:ser><c:idx val=\"0\"/><c:order val=\"0\"/>"
                + "<c:spPr><a:solidFill><a:srgbClr val=\"FF0000\"/></a:solidFill><a:ln><a:solidFill><a:srgbClr"
                + " val=\"FF0000\"/></a:solidFill></a:ln></c:spPr><c:cat>" + cache("str", null, "N", "E", "S", "W")
                + "</c:cat><c:val>" + cache("num", "General", 4, 4, 4, 4) + "</c:val></c:ser><c:axId val=\"1\"/>"
                + "<c:axId val=\"2\"/></c:radarChart><c:catAx><c:axId val=\"1\"/><c:delete val=\"0\"/>"
                + "<c:axPos val=\"b\"/><c:crossAx val=\"2\"/></c:catAx><c:valAx><c:axId val=\"2\"/>"
                + "<c:delete val=\"0\"/><c:axPos val=\"l\"/><c:crossAx val=\"1\"/></c:valAx></c:plotArea>"
                + (legend == null ? "" : "<c:legend><c:legendPos val=\"r\"/>" + legend + "</c:legend>")
                + "</c:chart><c:spPr><a:noFill/>"
                + "<a:ln><a:noFill/></a:ln></c:spPr></c:chartSpace>";
    }

    private int[] box(String name, String chart, int rgb) throws IOException {
        DocxDoc.Rendered r = render(name, chart);
        try (org.apache.pdfbox.pdmodel.PDDocument d = r.open()) {
            java.awt.image.BufferedImage page = new org.apache.pdfbox.rendering.PDFRenderer(d).renderImage(0, 2);
            int[] b = {Integer.MAX_VALUE, Integer.MAX_VALUE, -1, -1};
            for (int y = 0; y < page.getHeight(); y++) {
                for (int x = 0; x < page.getWidth(); x++) {
                    if ((page.getRGB(x, y) & 0xFFFFFF) == rgb) {
                        b[0] = Math.min(b[0], x);
                        b[1] = Math.min(b[1], y);
                        b[2] = Math.max(b[2], x);
                        b[3] = Math.max(b[3], y);
                    }
                }
            }
            return b;
        }
    }

    @Test
    void aFilledRadarIsAPolygonAroundTheCentreOfTheWeb() throws IOException {
        int[] b = box("radar", radar("filled", null), 0xFF0000);
        int w = b[2] - b[0];
        int h = b[3] - b[1];
        assertTrue(w > 40 && Math.abs(w - h) <= w / 10, w + " x " + h);
        String text = render("radarText", radar("marker", "")).text();
        for (String c : new String[] {"N", "E", "S", "W"}) {
            assertTrue(text.contains(c), text);
        }
    }

    @Test
    void aLegendIsBoxedOnlyWhenItsShapeAsksForIt() throws IOException {
        String green = "<c:spPr><a:solidFill><a:srgbClr val=\"00FF00\"/></a:solidFill></c:spPr>";
        assertTrue(box("boxed", radar("marker", green), 0x00FF00)[2] > 0);
        assertEquals(-1, box("plain", radar("marker", ""), 0x00FF00)[2]);
    }

    private String tallChartText(String name, String ext) throws IOException {
        String catAx = "<c:catAx><c:axId val=\"1\"/><c:delete val=\"0\"/><c:axPos val=\"b\"/><c:crossAx val=\"2\"/>"
                + "</c:catAx>";
        String valAx = "<c:valAx><c:axId val=\"2\"/><c:delete val=\"0\"/><c:axPos val=\"l\"/><c:crossAx val=\"1\"/>"
                + "</c:valAx>";
        String chart = lineChart(cache("str", null, "a", "b"), new Object[] {3, 21}, catAx, valAx)
                .replace("</c:chartSpace>", ext + "</c:chartSpace>");
        String run = DocxDoc.chartRun("rIdChart").replace("cy=\"3048000\"", "cy=\"7000000\"");
        DocxDoc doc = new DocxDoc().chart("chart1.xml", "rIdChart", chart).body("<w:p>" + run + "</w:p>");
        return DocxDoc.render(dir, name, doc.bytes()).text();
    }

    @Test
    void aSeriesOfOneRepeatedValueStandsOnAZeroAxis() throws IOException {
        String catAx = "<c:catAx><c:axId val=\"1\"/><c:delete val=\"0\"/><c:axPos val=\"b\"/><c:crossAx val=\"2\"/>"
                + "</c:catAx>";
        String valAx = "<c:valAx><c:axId val=\"2\"/><c:delete val=\"0\"/><c:axPos val=\"l\"/><c:crossAx val=\"1\"/>"
                + "</c:valAx>";
        String text = render("flat", lineChart(cache("str", null, "a", "b"), new Object[] {4, 4}, catAx, valAx))
                .text();
        assertTrue(text.contains("0"), text);
    }

    @Test
    void aTightScaleStopsAtTenStepsWithNoHeadroom() throws IOException {
        String excel = tallChartText("excel", "");
        assertTrue(excel.contains("23") && !excel.contains("25"), excel);
        String tight = tallChartText("tight", "<c:extLst><c:ext uri=\"" + Charts.TIGHT_SCALE + "\"/></c:extLst>");
        assertTrue(tight.contains("25") && !tight.contains("23"), tight);
    }

    @Test
    void aDenseRadarWebKeepsItsGridWithinABudget() throws IOException {
        String chart = "<c:chartSpace " + C + "><c:chart><c:autoTitleDeleted val=\"1\"/><c:plotArea><c:layout/>"
                + "<c:radarChart><c:radarStyle val=\"marker\"/><c:ser><c:idx val=\"0\"/><c:order val=\"0\"/>"
                + "<c:val><c:numRef><c:numCache><c:ptCount val=\"4000\"/><c:pt idx=\"0\"><c:v>1</c:v></c:pt>"
                + "</c:numCache></c:numRef></c:val></c:ser><c:axId val=\"1\"/><c:axId val=\"2\"/></c:radarChart>"
                + "<c:catAx><c:axId val=\"1\"/><c:crossAx val=\"2\"/></c:catAx><c:valAx><c:axId val=\"2\"/>"
                + "<c:scaling><c:max val=\"1000\"/><c:min val=\"0\"/></c:scaling><c:majorGridlines/>"
                + "<c:crossAx val=\"1\"/><c:majorUnit val=\"1\"/></c:valAx></c:plotArea></c:chart></c:chartSpace>";
        DocxDoc.Rendered r = render("denseRadar", chart);
        long bytes = java.nio.file.Files.size(r.pdf());
        assertTrue(bytes < 5_000_000, bytes + " bytes");
    }

    @Test
    void aDoughnutOfManyDenseRingsStaysWithinABudget() throws IOException {
        StringBuilder sers = new StringBuilder();
        for (int k = 0; k < 256; k++) {
            sers.append("<c:ser><c:idx val=\"").append(k).append("\"/><c:order val=\"").append(k)
                    .append("\"/><c:val><c:numRef><c:numCache><c:ptCount val=\"4096\"/>");
            for (int i = 0; i < 4096; i++) {
                sers.append("<c:pt idx=\"").append(i).append("\"><c:v>1</c:v></c:pt>");
            }
            sers.append("</c:numCache></c:numRef></c:val></c:ser>");
        }
        String chart = "<c:chartSpace " + C + "><c:chart><c:autoTitleDeleted val=\"1\"/><c:plotArea><c:layout/>"
                + "<c:doughnutChart><c:varyColors val=\"1\"/>" + sers + "<c:holeSize val=\"50\"/></c:doughnutChart>"
                + "</c:plotArea></c:chart></c:chartSpace>";
        DocxDoc.Rendered r = render("denseDoughnut", chart);
        long bytes = java.nio.file.Files.size(r.pdf());
        assertTrue(bytes < 3_000_000, bytes + " bytes");
    }

    private static String chartDrawing(String id) {
        return "<w:drawing><wp:inline distT=\"0\" distB=\"0\" distL=\"0\" distR=\"0\">"
                + "<wp:extent cx=\"5080000\" cy=\"3048000\"/><wp:docPr id=\"7\" name=\"Chart\"/>"
                + "<a:graphic><a:graphicData uri=\"http://schemas.openxmlformats.org/drawingml/2006/chart\">"
                + "<c:chart xmlns:c=\"http://schemas.openxmlformats.org/drawingml/2006/chart\" r:id=\"" + id + "\"/>"
                + "</a:graphicData></a:graphic></wp:inline></w:drawing>";
    }

    private static String pictureDrawing(String id) {
        return "<w:drawing><wp:inline distT=\"0\" distB=\"0\" distL=\"0\" distR=\"0\">"
                + "<wp:extent cx=\"5080000\" cy=\"3048000\"/><wp:docPr id=\"8\" name=\"Picture\"/>"
                + "<a:graphic><a:graphicData uri=\"http://schemas.openxmlformats.org/drawingml/2006/picture\">"
                + "<pic:pic><pic:nvPicPr><pic:cNvPr id=\"9\" name=\"p\"/><pic:cNvPicPr/></pic:nvPicPr>"
                + "<pic:blipFill><a:blip r:embed=\"" + id + "\"/><a:stretch><a:fillRect/></a:stretch></pic:blipFill>"
                + "<pic:spPr><a:xfrm><a:off x=\"0\" y=\"0\"/><a:ext cx=\"5080000\" cy=\"3048000\"/></a:xfrm>"
                + "<a:prstGeom prst=\"rect\"/></pic:spPr></pic:pic></a:graphicData></a:graphic>"
                + "</wp:inline></w:drawing>";
    }

    private DocxDoc.Rendered renderRun(String name, String chart, String run) throws IOException {
        DocxDoc doc = new DocxDoc().chart("chart1.xml", "rIdChart", chart)
                .media("fb.png", Fixtures.png(4, 4, Color.MAGENTA), "rIdFb").body("<w:p>" + run + "</w:p>");
        return DocxDoc.render(dir, name, doc.bytes());
    }

    private static long countColour(DocxDoc.Rendered r, int rgb) throws IOException {
        long count = 0;
        try (org.apache.pdfbox.pdmodel.PDDocument d = r.open()) {
            var renderer = new org.apache.pdfbox.rendering.PDFRenderer(d);
            for (int p = 0; p < d.getNumberOfPages(); p++) {
                java.awt.image.BufferedImage page = renderer.renderImage(p, 2);
                for (int y = 0; y < page.getHeight(); y++) {
                    for (int x = 0; x < page.getWidth(); x++) {
                        if ((page.getRGB(x, y) & 0xFFFFFF) == rgb) {
                            count++;
                        }
                    }
                }
            }
        }
        return count;
    }

    @Test
    void theFallbackPictureOfAChartChoiceIsShownInsteadOfTheChart() throws IOException {
        String chart = plainChart(new Object[] {"North", "South"}, new Object[] {1, 2});
        String run = "<w:r><mc:AlternateContent><mc:Choice Requires=\"c\">" + chartDrawing("rIdChart")
                + "</mc:Choice><mc:Fallback>" + pictureDrawing("rIdFb") + "</mc:Fallback></mc:AlternateContent></w:r>";
        DocxDoc.Rendered r = renderRun("altfallback", chart, run);
        assertTrue(countColour(r, 0xFF00FF) > 300_000, "fallback picture fills the chart frame");
        assertFalse(r.text().contains("North"), "the chart behind the choice is not drawn");
    }

    @Test
    void theVmlFallbackOfAChartChoiceIsShownInsteadOfTheChart() throws IOException {
        String chart = plainChart(new Object[] {"North", "South"}, new Object[] {1, 2});
        String vml = "<w:pict><v:shape id=\"chartfb\" type=\"#_x0000_t75\" style=\"width:400pt;height:240pt\">"
                + "<v:imagedata r:id=\"rIdFb\"/></v:shape></w:pict>";
        String run = "<w:r><mc:AlternateContent><mc:Choice Requires=\"c\">" + chartDrawing("rIdChart")
                + "</mc:Choice><mc:Fallback>" + vml + "</mc:Fallback></mc:AlternateContent></w:r>";
        DocxDoc.Rendered r = renderRun("altvml", chart, run);
        assertTrue(countColour(r, 0xFF00FF) > 300_000, "VML fallback picture fills the chart frame");
        assertFalse(r.text().contains("North"), "the chart behind the choice is not drawn");
    }

    @Test
    void aChartChoiceWithoutAFallbackIsDrawnFromItsChartPart() throws IOException {
        String chart = plainChart(new Object[] {"North", "South"}, new Object[] {1, 2});
        String run = "<w:r><mc:AlternateContent><mc:Choice Requires=\"c\">" + chartDrawing("rIdChart")
                + "</mc:Choice></mc:AlternateContent></w:r>";
        String text = renderRun("altnofallback", chart, run).text();
        assertTrue(text.contains("North") && text.contains("South"), text);
    }

    @Test
    void aChartExChoiceWithoutAFallbackKeepsItsFrame() throws IOException {
        String cx = "<w:drawing><wp:inline distT=\"0\" distB=\"0\" distL=\"0\" distR=\"0\">"
                + "<wp:extent cx=\"5080000\" cy=\"3048000\"/><wp:docPr id=\"7\" name=\"Chart\"/>"
                + "<a:graphic><a:graphicData uri=\"http://schemas.microsoft.com/office/drawing/2014/chartex\">"
                + "<cx:chart xmlns:cx=\"http://schemas.microsoft.com/office/drawing/2014/chartex\" r:id=\"rIdChart\"/>"
                + "</a:graphicData></a:graphic></wp:inline></w:drawing>";
        String run = "<w:r><mc:AlternateContent><mc:Choice Requires=\"cx1\" "
                + "xmlns:cx1=\"http://schemas.microsoft.com/office/drawing/2014/chartex/waterfall\">" + cx
                + "</mc:Choice></mc:AlternateContent></w:r>";
        String chart = plainChart(new Object[] {"North", "South"}, new Object[] {1, 2});
        DocxDoc.Rendered r = renderRun("altcx", chart, run);
        assertEquals(0, countColour(r, 0xFF00FF));
        assertFalse(r.text().contains("North"), r.text());
        long framed = countColour(r, 0xD9D9D9);
        assertTrue(framed > 500, "placeholder frame pixels: " + framed);
    }

    @Test
    void theSynthDocxChartsTrioConvertsAsItsOutputPdfShows() throws IOException, java.net.URISyntaxException {
        String base = "/synth/docx-charts/";
        Path in = Path.of(getClass().getResource(base + "input.docx").toURI());
        Path expected = Path.of(getClass().getResource(base + "output.pdf").toURI());
        Path out = dir.resolve("synth-charts.pdf");
        OfficeToPdf.convert(in, out, OfficeToPdf.Options.defaults()
                .timeout(java.time.Duration.ofMinutes(2)));
        String text;
        long blue = 0;
        long green = 0;
        try (org.apache.pdfbox.pdmodel.PDDocument d = org.apache.pdfbox.Loader.loadPDF(
                java.nio.file.Files.readAllBytes(out))) {
            text = new org.apache.pdfbox.text.PDFTextStripper().getText(d).replaceAll("\\s", "");
            var renderer = new org.apache.pdfbox.rendering.PDFRenderer(d);
            for (int p = 0; p < d.getNumberOfPages(); p++) {
                java.awt.image.BufferedImage page = renderer.renderImage(p, 2);
                for (int y = 0; y < page.getHeight(); y++) {
                    for (int x = 0; x < page.getWidth(); x++) {
                        int rgb = page.getRGB(x, y) & 0xFFFFFF;
                        if (rgb == 0x4472C4) {
                            blue++;
                        } else if (rgb == 0x70AD47) {
                            green++;
                        }
                    }
                }
            }
        }
        assertTrue(text.contains("North") && text.contains("East"), text);
        assertFalse(text.contains("Alpha") || text.contains("West"), text);
        assertTrue(blue > 10_000, "classic chart fallback bars: " + blue);
        assertTrue(green > 10_000, "chartEx VML fallback bars: " + green);
        try (org.apache.pdfbox.pdmodel.PDDocument d = org.apache.pdfbox.Loader.loadPDF(
                java.nio.file.Files.readAllBytes(expected))) {
            String shown = new org.apache.pdfbox.text.PDFTextStripper().getText(d).replaceAll("\\s", "");
            assertEquals(shown, text);
        }
    }
}

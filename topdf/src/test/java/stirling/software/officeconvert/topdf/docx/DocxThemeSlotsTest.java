package stirling.software.officeconvert.topdf.docx;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// Theme font slots beyond the word-processing runs: chart text (axis, title, legend and data labels,
// in the latin, east Asia and complex-script slots and in every text-properties source) and the
// numbering label font. Header and footer paragraphs take their fonts from their styles, as body
// paragraphs do. The theme's major face is Courier New (monospaced, 0.6em advances) and its minor
// face is Liberation Sans, so a span of ten i advances to a marker letter tells the faces apart:
// at 20pt the major span is 120pt against about 44pt for the minor, at 10pt 66pt against about 25pt.
class DocxThemeSlotsTest {

    @TempDir
    Path dir;

    private record Glyph(String text, float x, float y) {}

    private static final String THEME = "<a:theme xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\""
            + " name=\"T\"><a:themeElements><a:fontScheme name=\"F\">"
            + "<a:majorFont><a:latin typeface=\"Courier New\"/><a:ea typeface=\"Courier New\"/>"
            + "<a:cs typeface=\"Courier New\"/></a:majorFont>"
            + "<a:minorFont><a:latin typeface=\"Liberation Sans\"/><a:ea typeface=\"Liberation Sans\"/>"
            + "<a:cs typeface=\"Liberation Sans\"/></a:minorFont>"
            + "</a:fontScheme></a:themeElements></a:theme>";

    private DocxDoc themed() {
        return new DocxDoc().part("theme/theme1.xml", "theme",
                "application/vnd.openxmlformats-officedocument.theme+xml", THEME);
    }

    private List<Glyph> glyphs(DocxDoc.Rendered r) throws IOException {
        List<Glyph> out = new ArrayList<>();
        try (PDDocument d = r.open()) {
            new PDFTextStripper() {
                @Override
                protected void writeString(String text, List<TextPosition> positions) {
                    for (TextPosition p : positions) {
                        out.add(new Glyph(p.getUnicode(), p.getXDirAdj(), p.getYDirAdj()));
                    }
                }
            }.getText(d);
        }
        return out;
    }

    // distance from the first i on the marker's line to the marker: ten i advances and a space
    private static float span(List<Glyph> glyphs, String marker) {
        float fy = -1;
        for (Glyph g : glyphs) {
            if (g.text().equals(marker)) {
                fy = g.y();
                break;
            }
        }
        if (fy < 0) {
            return -1;
        }
        float first = Float.MAX_VALUE;
        float mx = 0;
        for (Glyph g : glyphs) {
            if (Math.abs(g.y() - fy) < 3 && g.text().equals("i")) {
                first = Math.min(first, g.x());
            }
            if (Math.abs(g.y() - fy) < 3 && g.text().equals(marker)) {
                mx = g.x();
            }
        }
        return first == Float.MAX_VALUE ? -1 : mx - first;
    }

    private static String txPr(String inner) {
        return "<c:txPr><a:bodyPr/><a:lstStyle/><a:p><a:pPr><a:defRPr sz=\"2000\">" + inner
                + "</a:defRPr></a:pPr></a:p></c:txPr>";
    }

    private static final String MN_LT = txPr("<a:latin typeface=\"+mn-lt\"/>");

    private String chart(String titleTxPr, String richRPr, String legendTxPr, String catAxTxPr, String dLbls) {
        String title = "<c:title><c:tx><c:rich><a:bodyPr/><a:p><a:pPr><a:defRPr sz=\"1400\"/></a:pPr>"
                + "<a:r>" + (richRPr == null ? "" : "<a:rPr>" + richRPr + "</a:rPr>")
                + "<a:t>iiiiiiiiiiT</a:t></a:r></a:p></c:rich></c:tx>"
                + (titleTxPr == null ? "" : titleTxPr) + "</c:title>";
        return "<c:chartSpace xmlns:c=\"http://schemas.openxmlformats.org/drawingml/2006/chart\""
                + " xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\""
                + " xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\">"
                + MN_LT + "<c:chart>" + title
                + "<c:plotArea><c:barChart><c:barDir val=\"col\"/><c:ser><c:idx val=\"0\"/>"
                + "<c:tx><c:strRef><c:f>S!$B$1</c:f><c:strCache><c:ptCount val=\"1\"/><c:pt idx=\"0\">"
                + "<c:v>iiiiiiiiiiS</c:v></c:pt></c:strCache></c:strRef></c:tx>"
                + "<c:cat><c:strRef><c:f>S!$A$2</c:f><c:strCache><c:ptCount val=\"2\"/>"
                + "<c:pt idx=\"0\"><c:v>iiiiiiiiiiA</c:v></c:pt><c:pt idx=\"1\"><c:v>iiiiiiiiiiB</c:v></c:pt>"
                + "</c:strCache></c:strRef></c:cat>"
                + "<c:val><c:numRef><c:f>S!$B$2</c:f><c:numCache><c:formatCode>General</c:formatCode>"
                + "<c:ptCount val=\"2\"/><c:pt idx=\"0\"><c:v>2</c:v></c:pt><c:pt idx=\"1\"><c:v>5</c:v></c:pt>"
                + "</c:numCache></c:numRef></c:val>"
                + (dLbls == null ? "" : dLbls)
                + "</c:ser><c:axId val=\"1\"/><c:axId val=\"2\"/></c:barChart>"
                + "<c:catAx><c:axId val=\"1\"/><c:crossAx val=\"2\"/>"
                + (catAxTxPr == null ? "" : catAxTxPr) + "</c:catAx>"
                + "<c:valAx><c:axId val=\"2\"/><c:majorGridlines/><c:crossAx val=\"1\"/></c:valAx></c:plotArea>"
                + "<c:legend><c:legendPos val=\"b\"/>" + (legendTxPr == null ? "" : legendTxPr)
                + "</c:legend></c:chart></c:chartSpace>";
    }

    private List<Glyph> chartCase(String name, String chart) throws IOException {
        DocxDoc doc = themed().chart("chart1.xml", "rIdChart", chart)
                .body("<w:p>" + DocxDoc.chartRun("rIdChart") + "</w:p>");
        return glyphs(DocxDoc.render(dir, name, doc.bytes()));
    }

    @Test
    void axisFontComesFromListStyleRunAndParagraphEndProperties() throws IOException {
        String lst = "<c:txPr><a:bodyPr/><a:lstStyle><a:lvl1pPr><a:defRPr sz=\"2000\">"
                + "<a:latin typeface=\"+mj-lt\"/></a:defRPr></a:lvl1pPr></a:lstStyle>"
                + "<a:p><a:pPr><a:defRPr sz=\"2000\"/></a:pPr></a:p></c:txPr>";
        assertTrue(span(chartCase("axlst", chart(null, null, null, lst, null)), "A") > 100,
                "list style level defaults");
        String run = "<c:txPr><a:bodyPr/><a:lstStyle/><a:p><a:pPr><a:defRPr sz=\"2000\"/></a:pPr>"
                + "<a:r><a:rPr><a:latin typeface=\"+mj-lt\"/></a:rPr><a:t>x</a:t></a:r></a:p></c:txPr>";
        assertTrue(span(chartCase("axrun", chart(null, null, null, run, null)), "A") > 100, "run properties");
        String end = "<c:txPr><a:bodyPr/><a:lstStyle/><a:p><a:pPr><a:defRPr sz=\"2000\"/></a:pPr>"
                + "<a:endParaRPr><a:latin typeface=\"+mj-lt\"/></a:endParaRPr></a:p></c:txPr>";
        assertTrue(span(chartCase("axend", chart(null, null, null, end, null)), "A") > 100, "paragraph end");
    }

    @Test
    void axisAndChartFontsUseTheirEastAsiaAndComplexScriptSlots() throws IOException {
        assertTrue(span(chartCase("axea", chart(null, null, null,
                txPr("<a:ea typeface=\"+mj-ea\"/>"), null)), "A") > 100, "axis east Asia slot");
        assertTrue(span(chartCase("axcs", chart(null, null, null,
                txPr("<a:cs typeface=\"+mj-cs\"/>"), null)), "A") > 100, "axis complex script slot");
    }

    @Test
    void titleAndLegendUseTheirOwnThemeFonts() throws IOException {
        String titleTx = "<c:txPr><a:bodyPr/><a:lstStyle/><a:p><a:pPr><a:defRPr sz=\"1400\">"
                + "<a:latin typeface=\"+mj-lt\"/></a:defRPr></a:pPr></a:p></c:txPr>";
        assertTrue(span(chartCase("titletx", chart(titleTx, null, null, null, null)), "T") > 60,
                "title text properties");
        assertTrue(span(chartCase("titlerich", chart(null, "<a:latin typeface=\"+mj-lt\"/>", null, null, null)),
                "T") > 60, "title rich run");
        assertTrue(span(chartCase("legend", chart(null, null, txPr("<a:latin typeface=\"+mj-lt\"/>"), null, null)),
                "S") > 100, "legend text properties");
    }

    @Test
    void dataLabelsUseTheirRichRunThemeFont() throws IOException {
        String dLbls = "<c:dLbls><c:tx><c:rich><a:bodyPr/><a:p><a:r><a:rPr sz=\"2000\">"
                + "<a:latin typeface=\"+mj-lt\"/></a:rPr><a:t>iiiiiiiiiiD</a:t></a:r></a:p></c:rich></c:tx></c:dLbls>";
        assertTrue(span(chartCase("dlblrich", chart(null, null, null, null, dLbls)), "D") > 100,
                "data label rich run");
    }

    @Test
    void headerAndFooterStylesTakeTheirThemeFonts() throws IOException {
        String styles = "<w:docDefaults><w:rPrDefault><w:rPr><w:rFonts w:asciiTheme=\"minorHAnsi\""
                + " w:hAnsiTheme=\"minorHAnsi\"/><w:sz w:val=\"20\"/></w:rPr></w:rPrDefault></w:docDefaults>"
                + "<w:style w:type=\"paragraph\" w:default=\"1\" w:styleId=\"Normal\"><w:name w:val=\"Normal\"/>"
                + "<w:rPr><w:rFonts w:asciiTheme=\"minorHAnsi\" w:hAnsiTheme=\"minorHAnsi\"/></w:rPr></w:style>"
                + "<w:style w:type=\"paragraph\" w:styleId=\"Header\"><w:name w:val=\"Header\"/>"
                + "<w:basedOn w:val=\"Normal\"/><w:rPr><w:rFonts w:asciiTheme=\"majorHAnsi\""
                + " w:hAnsiTheme=\"majorHAnsi\"/><w:sz w:val=\"20\"/></w:rPr></w:style>"
                + "<w:style w:type=\"paragraph\" w:styleId=\"Footer\"><w:name w:val=\"Footer\"/>"
                + "<w:basedOn w:val=\"Normal\"/><w:rPr><w:rFonts w:asciiTheme=\"majorHAnsi\""
                + " w:hAnsiTheme=\"majorHAnsi\"/><w:sz w:val=\"20\"/></w:rPr></w:style>";
        String i = "iiiiiiiiii ";
        String hdr = "<w:p><w:pPr><w:pStyle w:val=\"Header\"/></w:pPr><w:r><w:rPr><w:sz w:val=\"20\"/></w:rPr>"
                + "<w:t>" + i + "A</w:t></w:r></w:p>";
        String ftr = "<w:p><w:pPr><w:pStyle w:val=\"Footer\"/></w:pPr><w:r><w:rPr><w:sz w:val=\"20\"/></w:rPr>"
                + "<w:t>" + i + "D</w:t></w:r></w:p>";
        String sect = "<w:sectPr><w:headerReference w:type=\"default\" r:id=\"rIdheader1xml\"/>"
                + "<w:footerReference w:type=\"default\" r:id=\"rIdfooter1xml\"/>"
                + "<w:pgSz w:w=\"12240\" w:h=\"15840\"/><w:pgMar w:top=\"1440\" w:right=\"1440\" w:bottom=\"1440\""
                + " w:left=\"1440\" w:header=\"720\" w:footer=\"720\" w:gutter=\"0\"/></w:sectPr>";
        List<Glyph> g = glyphs(DocxDoc.render(dir, "hf", themed().styles(styles)
                .header("header1.xml", hdr).footer("footer1.xml", ftr)
                .body("<w:p><w:r><w:t>body</w:t></w:r></w:p>").section(sect).bytes()));
        assertTrue(span(g, "A") > 55, "header style span " + span(g, "A"));
        assertTrue(span(g, "D") > 55, "footer style span " + span(g, "D"));
    }

    @Test
    void numberingLabelUsesTheLevelThemeFont() throws IOException {
        String styles = "<w:docDefaults><w:rPrDefault><w:rPr><w:rFonts w:asciiTheme=\"minorHAnsi\""
                + " w:hAnsiTheme=\"minorHAnsi\"/><w:sz w:val=\"20\"/></w:rPr></w:rPrDefault></w:docDefaults>"
                + "<w:style w:type=\"paragraph\" w:default=\"1\" w:styleId=\"Normal\"><w:name w:val=\"Normal\"/>"
                + "<w:rPr><w:rFonts w:asciiTheme=\"minorHAnsi\" w:hAnsiTheme=\"minorHAnsi\"/></w:rPr></w:style>";
        String numbering = "<w:abstractNum w:abstractNumId=\"0\"><w:lvl w:ilvl=\"0\"><w:start w:val=\"1\"/>"
                + "<w:numFmt w:val=\"bullet\"/><w:lvlText w:val=\"iiiiiiiiiiA\"/><w:lvlJc w:val=\"left\"/>"
                + "<w:pPr><w:ind w:left=\"1440\" w:hanging=\"720\"/></w:pPr>"
                + "<w:rPr><w:rFonts w:asciiTheme=\"majorHAnsi\" w:hAnsiTheme=\"majorHAnsi\"/>"
                + "<w:sz w:val=\"20\"/></w:rPr></w:lvl></w:abstractNum>"
                + "<w:num w:numId=\"1\"><w:abstractNumId w:val=\"0\"/></w:num>";
        String body = "<w:p><w:pPr><w:numPr><w:ilvl w:val=\"0\"/><w:numId w:val=\"1\"/></w:numPr></w:pPr>"
                + "<w:r><w:rPr><w:sz w:val=\"20\"/></w:rPr><w:t>item</w:t></w:r></w:p>";
        List<Glyph> g = glyphs(DocxDoc.render(dir, "numlabel", themed().styles(styles)
                .numbering(numbering).body(body).bytes()));
        assertTrue(span(g, "A") > 50, "numbering label span " + span(g, "A"));
    }
}

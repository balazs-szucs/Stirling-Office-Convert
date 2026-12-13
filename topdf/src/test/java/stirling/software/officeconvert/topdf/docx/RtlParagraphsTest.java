package stirling.software.officeconvert.topdf.docx;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.topdf.testing.Fixtures;

// Right-to-left paragraphs: w:bidi on pPr, w:rtl on runs, mirrored alignment and indents, and the visual
// order of mixed-direction chunks (numbers and punctuation keep their internal left-to-right order).
// Expected positions follow the Unicode bidi algorithm with the paragraph direction as base, as also
// rendered by LibreOffice: under w:bidi the default alignment is the right edge, jc left/start and
// ind-left act from the right (start) edge, and jc right/end act from the left.
class RtlParagraphsTest {

    @TempDir
    Path dir;

    @Test
    void mixedChunksArePlacedInVisualOrder() throws IOException {
        String body = para("<w:bidi/>", rtlRun("السعر ") + run("12.50") + rtlRun(" دولار") + run(" NINEMARK"));
        DocxDoc.Rendered r = render("mixed", body);
        float price = wordWith(r, '\u0639').x();
        float amount = r.word("12.50").x();
        float goods = wordWith(r, '\u0648').x();
        float marker = r.word("NINEMARK").x();
        assertTrue(price > amount && amount > goods && goods > marker,
                price + " " + amount + " " + goods + " " + marker);
        assertTrue(price > 450, "first logical chunk hugs the right edge at " + price);
    }

    @Test
    void alignmentIsMirroredUnderBidi() throws IOException {
        String body = para("<w:bidi/>", run("مرحبا WORLDONE"))
                + para("<w:bidi/><w:jc w:val=\"left\"/>", run("شكرا WORLDTWO"))
                + para("<w:bidi/><w:jc w:val=\"right\"/>", run("سلام WORLDTHREE"))
                + para("<w:bidi/><w:jc w:val=\"center\"/>", run("نور FOURMARK"));
        DocxDoc.Rendered r = render("align", body);
        assertTrue(r.word("WORLDONE").x() > 400, "default jc under bidi: " + r.word("WORLDONE"));
        assertTrue(r.word("WORLDTWO").x() > 400, "jc left under bidi starts at the right: " + r.word("WORLDTWO"));
        assertTrue(r.word("WORLDTHREE").x() < 150, "jc right under bidi starts at the left: "
                + r.word("WORLDTHREE"));
        float centre = r.word("FOURMARK").x();
        assertTrue(centre > 200 && centre < 380, "centred under bidi at " + centre);
    }

    @Test
    void leftToRightParagraphKeepsChunkAndWordOrder() throws IOException {
        String body = para("", run("HELLOFIVE ") + rtlRun("قمر") + run(" SIXEND"))
                + para("", run("BEGINMARK ") + rtlRun("THIRTEEN") + run(" ENDMARK"));
        DocxDoc.Rendered r = render("ltr", body);
        float hello = r.word("HELLOFIVE").x();
        float arabic = wordWith(r, '\u0642').x();
        float six = r.word("SIXEND").x();
        assertTrue(hello < arabic && arabic < six, hello + " " + arabic + " " + six);
        assertTrue(r.word("BEGINMARK").x() < r.word("THIRTEEN").x()
                && r.word("THIRTEEN").x() < r.word("ENDMARK").x(), r.words().toString());
    }

    @Test
    void indentsAreMeasuredFromTheStartEdgeUnderBidi() throws IOException {
        String body = para("<w:bidi/>", run("بحر ELEVEN"))
                + para("<w:bidi/><w:ind w:left=\"1440\"/>", run("جبل TWELVE"))
                + para("<w:bidi/><w:ind w:firstLine=\"720\"/>", run("نهر FOURTEEN"));
        DocxDoc.Rendered r = render("indents", body);
        float plain = wordWith(r, '\u062D').x();
        float indented = wordWith(r, '\u062C').x();
        float firstLine = wordWith(r, '\u0646').x();
        assertTrue(plain > indented + 40, plain + " vs indented " + indented);
        assertTrue(plain > firstLine + 15 && firstLine > indented + 15,
                plain + " " + firstLine + " " + indented);
    }

    @Test
    void hebrewAndArabicIndicDigitsFollowTheBidiAlgorithm() throws IOException {
        String body = para("<w:bidi/>", rtlRun("שלום ") + run("TENMARK ") + rtlRun("עולם"))
                + para("<w:bidi/>", rtlRun("عام ") + run("١٤٤٥") + rtlRun(" هجري") + run(" MARK31"));
        DocxDoc.Rendered r = render("hebrew", body);
        float shalom = wordWith(r, '\u05E9').x();
        float ten = r.word("TENMARK").x();
        float olam = wordWith(r, '\u05E2').x();
        assertTrue(shalom > ten && ten > olam, shalom + " " + ten + " " + olam);
        float year = wordWith(r, '\u0661').x();
        float mark = wordWith(r, '\u0645').x();
        assertTrue(mark > year && year > r.word("MARK31").x(), mark + " " + year);
    }

    @Test
    void bidiFromParagraphStyleApplies() throws IOException {
        String styles = "<w:style w:type=\"paragraph\" w:styleId=\"RTLStyle\"><w:name w:val=\"RTLStyle\"/>"
                + "<w:pPr><w:bidi/></w:pPr></w:style>";
        String body = para("<w:pStyle w:val=\"RTLStyle\"/>", run("مدرسة TWENTYTWO"));
        DocxDoc.Rendered r = DocxDoc.render(dir, "style",
                new DocxDoc().styles(styles).body(body).bytes());
        float arabic = wordWith(r, '\u0629').x();
        assertTrue(arabic > 450 && arabic > r.word("TWENTYTWO").x(),
                arabic + " vs " + r.word("TWENTYTWO").x());
    }

    @Test
    void listLabelSitsAtTheStartEdgeUnderBidi() throws IOException {
        String numbering = "<w:abstractNum w:abstractNumId=\"0\"><w:lvl w:ilvl=\"0\"><w:start w:val=\"1\"/>"
                + "<w:numFmt w:val=\"decimal\"/><w:lvlText w:val=\"%1.\"/><w:lvlJc w:val=\"left\"/>"
                + "<w:pPr><w:ind w:left=\"720\" w:hanging=\"360\"/></w:pPr></w:lvl></w:abstractNum>"
                + "<w:num w:numId=\"1\"><w:abstractNumId w:val=\"0\"/></w:num>";
        String body = para("<w:bidi/><w:numPr><w:ilvl w:val=\"0\"/><w:numId w:val=\"1\"/></w:numPr>",
                rtlRun("تفاح ") + run("LISTMARK"));
        DocxDoc.Rendered r = DocxDoc.render(dir, "list", new DocxDoc().numbering(numbering).body(body).bytes());
        List<DocxDoc.Word> words = r.words();
        float label = words.stream().filter(w -> w.text().length() <= 2 && w.text().contains("1"))
                .findFirst().orElseThrow(() -> new AssertionError(words.toString())).x();
        float arabic = wordWith(r, '\u062A').x();
        assertTrue(label > arabic && arabic > r.word("LISTMARK").x(),
                label + " " + arabic + " " + r.word("LISTMARK").x());
    }

    @Test
    void smartArtParagraphWithRtlAttributeIsRightToLeft() throws IOException {
        String shape = "<dsp:sp modelId=\"{RTL}\"><dsp:nvSpPr><dsp:cNvPr id=\"0\" name=\"\"/><dsp:cNvSpPr/>"
                + "</dsp:nvSpPr><dsp:spPr><a:xfrm><a:off x=\"0\" y=\"0\"/><a:ext cx=\"" + emu(300)
                + "\" cy=\"" + emu(100) + "\"/></a:xfrm><a:prstGeom prst=\"roundRect\"><a:avLst/></a:prstGeom>"
                + "<a:solidFill><a:srgbClr val=\"4472C4\"/></a:solidFill></dsp:spPr><dsp:txBody><a:bodyPr"
                + " anchor=\"ctr\"/><a:lstStyle/><a:p><a:pPr rtl=\"1\"/><a:r><a:rPr lang=\"ar\" sz=\"1400\">"
                + "<a:solidFill><a:srgbClr val=\"FFFFFF\"/></a:solidFill></a:rPr><a:t>تفاح</a:t></a:r>"
                + "<a:r><a:rPr lang=\"en\" sz=\"1400\"><a:solidFill><a:srgbClr val=\"FFFFFF\"/></a:solidFill>"
                + "</a:rPr><a:t> ARMARK</a:t></a:r></a:p></dsp:txBody><dsp:txXfrm><a:off x=\"0\" y=\"0\"/>"
                + "<a:ext cx=\"" + emu(300) + "\" cy=\"" + emu(100) + "\"/></dsp:txXfrm></dsp:sp>";
        String graphic = "<w:p><w:r><w:drawing><wp:inline distT=\"0\" distB=\"0\" distL=\"0\" distR=\"0\">"
                + "<wp:extent cx=\"" + emu(300) + "\" cy=\"" + emu(100) + "\"/><wp:docPr id=\"5\" name=\"d\"/>"
                + "<a:graphic><a:graphicData uri=\"http://schemas.openxmlformats.org/drawingml/2006/diagram\">"
                + "<dgm:relIds xmlns:dgm=\"http://schemas.openxmlformats.org/drawingml/2006/diagram\" r:dm=\"rIdDm\""
                + " r:lo=\"rIdLo\" r:qs=\"rIdQs\" r:cs=\"rIdCs\"/></a:graphicData></a:graphic></wp:inline>"
                + "</w:drawing></w:r></w:p>" + DocxDoc.p("Below");
        String data = "<dgm:dataModel xmlns:dgm=\"http://schemas.openxmlformats.org/drawingml/2006/diagram\""
                + " xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\"><dgm:ptLst/><dgm:extLst><a:ext"
                + " uri=\"http://schemas.microsoft.com/office/drawing/2008/diagram\"><dsp:dataModelExt"
                + " xmlns:dsp=\"http://schemas.microsoft.com/office/drawing/2008/diagram\" relId=\"rIdDsp\""
                + "/></a:ext></dgm:extLst></dgm:dataModel>";
        String drawing = "<dsp:drawing xmlns:dsp=\"http://schemas.microsoft.com/office/drawing/2008/diagram\""
                + " xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\"><dsp:spTree><dsp:nvGrpSpPr>"
                + "<dsp:cNvPr id=\"0\" name=\"\"/><dsp:cNvGrpSpPr/></dsp:nvGrpSpPr><dsp:grpSpPr/>" + shape
                + "</dsp:spTree></dsp:drawing>";
        DocxDoc d = new DocxDoc().body(graphic);
        d.zip().put("word/diagrams/data1.xml", data);
        d.zip().override("/word/diagrams/data1.xml",
                "application/vnd.openxmlformats-officedocument.drawingml.diagramData+xml");
        d.zip().put("word/diagrams/drawing1.xml", drawing);
        d.zip().override("/word/diagrams/drawing1.xml",
                "application/vnd.ms-office.drawingml.diagramDrawing+xml");
        d.relationship("rIdDm", Fixtures.REL + "diagramData", "diagrams/data1.xml", false);
        d.relationship("rIdDsp", "http://schemas.microsoft.com/office/2007/relationships/diagramDrawing",
                "diagrams/drawing1.xml", false);
        DocxDoc.Rendered r = DocxDoc.render(dir, "smartart", d.bytes());
        float arabic = wordWith(r, '\u062A').x();
        assertTrue(arabic > r.word("ARMARK").x() + 30,
                arabic + " vs " + r.word("ARMARK").x() + " in " + r.words());
    }

    private DocxDoc.Rendered render(String name, String body) throws IOException {
        return DocxDoc.render(dir, name, new DocxDoc().body(body).bytes());
    }

    // Shaped right-to-left words extract in visual (reversed) order, so find them by a distinctive letter
    private DocxDoc.Word wordWith(DocxDoc.Rendered r, int codePoint) throws IOException {
        List<DocxDoc.Word> words = r.words();
        for (DocxDoc.Word w : words) {
            if (w.text().codePoints().anyMatch(cp -> cp == codePoint)) {
                return w;
            }
        }
        return fail("no word containing U+" + Integer.toHexString(codePoint).toUpperCase() + " in " + words);
    }

    private static String para(String pPr, String runs) {
        return "<w:p>" + (pPr.isEmpty() ? "" : "<w:pPr>" + pPr + "</w:pPr>") + runs + "</w:p>";
    }

    private static String run(String text) {
        return "<w:r><w:t xml:space=\"preserve\">" + DocxDoc.escape(text) + "</w:t></w:r>";
    }

    private static String rtlRun(String text) {
        return "<w:r><w:rPr><w:rtl/></w:rPr><w:t xml:space=\"preserve\">" + DocxDoc.escape(text)
                + "</w:t></w:r>";
    }

    private static long emu(float pt) {
        return Math.round(pt * 12700);
    }
}

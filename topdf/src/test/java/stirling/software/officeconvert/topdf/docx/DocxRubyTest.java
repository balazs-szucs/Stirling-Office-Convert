package stirling.software.officeconvert.topdf.docx;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import stirling.software.officeconvert.topdf.OfficeToPdf;

class DocxRubyTest {

    private static final String STYLES = "<w:docDefaults><w:rPrDefault><w:rPr><w:rFonts w:ascii=\"Liberation Serif\""
            + " w:hAnsi=\"Liberation Serif\" w:eastAsia=\"Liberation Serif\"/><w:sz w:val=\"24\"/></w:rPr></w:rPrDefault>"
            + "<w:pPrDefault><w:pPr><w:spacing w:after=\"0\" w:line=\"240\" w:lineRule=\"auto\"/></w:pPr></w:pPrDefault>"
            + "</w:docDefaults>";

    @TempDir
    Path dir;

    private record Glyph(String text, float x, float y, float size) {}

    private static List<Glyph> glyphs(DocxDoc.Rendered out) throws IOException {
        List<Glyph> list = new ArrayList<>();
        try (PDDocument d = out.open()) {
            PDFTextStripper s = new PDFTextStripper() {
                @Override
                protected void writeString(String text, List<TextPosition> positions) {
                    for (TextPosition p : positions) {
                        list.add(new Glyph(p.getUnicode(), p.getXDirAdj(), p.getYDirAdj(), p.getFontSizeInPt()));
                    }
                }
            };
            s.getText(d);
        }
        return list;
    }

    private static Glyph at(List<Glyph> all, String text) {
        for (int i = 0; i + text.length() <= all.size(); i++) {
            StringBuilder sb = new StringBuilder();
            for (int k = 0; k < text.length(); k++) {
                sb.append(all.get(i + k).text());
            }
            if (sb.toString().equals(text)) {
                return all.get(i);
            }
        }
        throw new AssertionError("no " + text + " in " + all);
    }

    private static Glyph lastOf(List<Glyph> all, String text) {
        Glyph found = null;
        for (int i = 0; i + text.length() <= all.size(); i++) {
            StringBuilder sb = new StringBuilder();
            for (int k = 0; k < text.length(); k++) {
                sb.append(all.get(i + k).text());
            }
            if (sb.toString().equals(text)) {
                found = all.get(i + text.length() - 1);
            }
        }
        if (found == null) {
            throw new AssertionError("no " + text + " in " + all);
        }
        return found;
    }

    private static String ruby(String base, String text, String align, String szVal) {
        String pr = "<w:rubyPr>";
        if (align != null) {
            pr += "<w:rubyAlign w:val=\"" + align + "\"/>";
        }
        if (szVal != null) {
            pr += "<w:sz w:val=\"" + szVal + "\"/><w:szCs w:val=\"" + szVal + "\"/>";
        }
        pr += "</w:rubyPr>";
        return "<w:r><w:ruby>" + pr + "<w:rubyBase><w:r><w:t xml:space=\"preserve\">" + DocxDoc.escape(base)
                + "</w:t></w:r></w:rubyBase><w:rubyText><w:r><w:t xml:space=\"preserve\">"
                + DocxDoc.escape(text) + "</w:t></w:r></w:rubyText></w:ruby></w:r>";
    }

    private static String para(String... runs) {
        return "<w:p>" + String.join("", runs) + "</w:p>";
    }

    private static String run(String text) {
        return "<w:r><w:t xml:space=\"preserve\">" + DocxDoc.escape(text) + "</w:t></w:r>";
    }

    private DocxDoc.Rendered render(String name, String body) throws IOException {
        return DocxDoc.render(dir, name, new DocxDoc().styles(STYLES).body(body).bytes());
    }

    @Test
    void rubyTextStaysAboveItsBaseSmallerAndCentred() throws IOException {
        String body = para(run("Lineone"))
                + para(run("Before "), ruby("\u6F22\u5B57", "\u304B\u3093\u3058", "center", "12"),
                        run(" after"))
                + para(run("Nextline")) + para(run("Afterthat"));
        DocxDoc.Rendered out = render("ruby", body);
        List<Glyph> g = glyphs(out);
        Glyph base = at(g, "\u6F22\u5B57");
        Glyph ruby = at(g, "\u304B\u3093\u3058");
        assertTrue(ruby.y() < base.y() - 3, "ruby " + ruby + " base " + base);
        assertTrue(ruby.size() < base.size(), "ruby " + ruby + " base " + base);
        Glyph rubyEnd = lastOf(g, "\u304B\u3093\u3058");
        float rubyCentre = (ruby.x() + rubyEnd.x()) / 2;
        float baseCentre = (base.x() + lastOf(g, "\u6F22\u5B57").x()) / 2;
        assertTrue(Math.abs(rubyCentre - baseCentre) < 6,
                "ruby centre " + rubyCentre + " base centre " + baseCentre + " " + ruby + " " + base);
        assertTrue(at(g, "Before").x() < base.x(), "before " + base);
        assertTrue(at(g, "after").x() > base.x(), "after " + base);
        float first = at(g, "Lineone").y();
        float next = at(g, "Nextline").y();
        float normal = at(g, "Afterthat").y() - next;
        assertTrue(base.y() - first > normal + 4,
                "ruby line taller: first " + first + " base " + base.y() + " next " + next
                        + " normal " + normal);
        String text = out.text();
        assertTrue(text.contains("\u6F22\u5B57") && text.contains("\u304B\u3093\u3058"), text);
    }

    @Test
    void aWiderRubyAnnotationWidensTheCellAndCentresTheBase() throws IOException {
        String body = para(run("Say "), ruby("\u6F22", "hanzilong", "center", "12"), run(" now"));
        DocxDoc.Rendered out = render("wide", body);
        List<Glyph> g = glyphs(out);
        Glyph base = at(g, "\u6F22");
        Glyph ruby = at(g, "hanzilong");
        assertTrue(ruby.y() < base.y() - 3, ruby + " " + base);
        assertTrue(ruby.x() < base.x() - 4, "base centred over wider ruby: " + ruby + " " + base);
        assertTrue(at(g, "now").x() > ruby.x(), "now " + ruby);
        assertTrue(out.text().contains("hanzilong"), out.text());
    }

    @Test
    void leftAlignedRubyStartsAtItsBase() throws IOException {
        String body = para(run("Go "), ruby("baseword", "tiny", "left", "12"), run(" end"));
        DocxDoc.Rendered out = render("left", body);
        List<Glyph> g = glyphs(out);
        Glyph base = at(g, "baseword");
        Glyph ruby = at(g, "tiny");
        assertTrue(ruby.y() < base.y() - 3, ruby + " " + base);
        assertTrue(Math.abs(ruby.x() - base.x()) < 2.5f, ruby + " " + base);
    }

    @Test
    void distributedRubySpreadsAcrossItsBase() throws IOException {
        String body = para(run("Go "), ruby("BASEWIDE", "ab", "distribute", "12"), run(" end"));
        DocxDoc.Rendered out = render("distribute", body);
        List<Glyph> g = glyphs(out);
        Glyph base = at(g, "BASEWIDE");
        Glyph ruby = at(g, "ab");
        Glyph rubyLast = lastOf(g, "ab");
        float span = rubyLast.x() - ruby.x();
        float baseSpan = lastOf(g, "BASEWIDE").x() - base.x();
        assertTrue(span > baseSpan * 0.55f, "distributed span " + span + " base span " + baseSpan);
        assertTrue(ruby.y() < base.y() - 3, ruby + " " + base);
    }

    @Test
    void rubyWithoutAnnotationOrBaseStillShowsWhatItHas() throws IOException {
        String noRuby = "<w:p><w:r><w:ruby><w:rubyPr/><w:rubyBase><w:r><w:t>onlybase</w:t></w:r>"
                + "</w:rubyBase></w:ruby></w:r></w:p>";
        String noBase = "<w:p><w:r><w:ruby><w:rubyPr/><w:rubyText><w:r><w:t>onlyruby</w:t></w:r>"
                + "</w:rubyText></w:ruby></w:r></w:p>";
        DocxDoc.Rendered out = render("partial", noRuby + noBase);
        String text = out.text();
        assertTrue(text.contains("onlybase"), text);
        assertTrue(text.contains("onlyruby"), text);
    }

    @Test
    void rubySurvivesWrappingInALongParagraph() throws IOException {
        String words = "alpha beta gamma delta epsilon zeta eta theta iota kappa lambda mu nu xi ";
        String body = para(run(words), ruby("\u6F22\u5B57", "\u304B\u3093\u3058", "center", "12"),
                run(" " + words + words));
        DocxDoc.Rendered out = render("wrap", body);
        List<Glyph> g = glyphs(out);
        Glyph base = at(g, "\u6F22\u5B57");
        Glyph ruby = at(g, "\u304B\u3093\u3058");
        assertTrue(ruby.y() < base.y() - 3, ruby + " " + base);
        assertTrue(at(g, "alpha").x() < base.x() + 400, base.toString());
    }

    @Test
    void synthFixtureConvertsWithRubyAboveBase() throws IOException {
        try (InputStream in = getClass().getResourceAsStream("/synth/docx-ruby/input.docx")) {
            assertTrue(in != null, "synth docx-ruby/input.docx missing");
            Path src = dir.resolve("synth-ruby.docx");
            try (OutputStream out = Files.newOutputStream(src)) {
                in.transferTo(out);
            }
            Path pdf = dir.resolve("synth-ruby.pdf");
            OfficeToPdf.convert(src, pdf, OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
            List<Glyph> g = new ArrayList<>();
            try (PDDocument d = Loader.loadPDF(Files.readAllBytes(pdf))) {
                PDFTextStripper s = new PDFTextStripper() {
                    @Override
                    protected void writeString(String text, List<TextPosition> positions) {
                        for (TextPosition p : positions) {
                            g.add(new Glyph(p.getUnicode(), p.getXDirAdj(), p.getYDirAdj(), p.getFontSizeInPt()));
                        }
                    }
                };
                s.getText(d);
            }
            Glyph base = at(g, "\u6F22\u5B57");
            Glyph ruby = at(g, "\u304B\u3093\u3058");
            assertTrue(ruby.y() < base.y() - 3, ruby + " " + base);
            assertTrue(ruby.size() < base.size(), ruby + " " + base);
        }
        try (InputStream in = getClass().getResourceAsStream("/synth/docx-ruby/output.pdf")) {
            assertTrue(in != null, "synth docx-ruby/output.pdf missing");
            byte[] bytes = in.readAllBytes();
            try (PDDocument d = Loader.loadPDF(bytes)) {
                String text = new PDFTextStripper().getText(d);
                assertTrue(text.contains("kanji") && text.contains("\u6F22\u5B57")
                        && text.contains("\u304B\u3093\u3058"), text);
            }
        }
    }
}

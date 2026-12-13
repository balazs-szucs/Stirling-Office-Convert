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

    private static String rubyEl(String baseInner, String textInner, String align, String szVal) {
        String pr = "<w:rubyPr>";
        if (align != null) {
            pr += "<w:rubyAlign w:val=\"" + align + "\"/>";
        }
        if (szVal != null) {
            pr += "<w:sz w:val=\"" + szVal + "\"/><w:szCs w:val=\"" + szVal + "\"/>";
        }
        pr += "</w:rubyPr>";
        return "<w:r><w:ruby>" + pr + "<w:rubyBase>" + baseInner + "</w:rubyBase><w:rubyText>" + textInner
                + "</w:rubyText></w:ruby></w:r>";
    }

    private static float centre(Glyph first, Glyph last) {
        return (first.x() + last.x()) / 2;
    }

    @Test
    void distributedSingleGlyphIsCentredOverItsWideBase() throws IOException {
        String body = para(run("Go "), ruby("BASEWIDE", "x", "distribute", "12"), run(" end"));
        List<Glyph> g = glyphs(render("dist1", body));
        Glyph base = at(g, "BASEWIDE");
        Glyph ann = at(g, "x");
        assertTrue(ann.y() < base.y() - 3, ann + " " + base);
        float baseCentre = centre(base, lastOf(g, "BASEWIDE"));
        assertTrue(Math.abs(ann.x() - baseCentre) < 5,
                "single distributed glyph centred: ann=" + ann + " baseCentre=" + baseCentre);
    }

    @Test
    void widerAnnotationKeepsItsAlignmentAgainstTheBase() throws IOException {
        String body = para(run("Say "), ruby("\u6F22", "hanzilongword", "distribute", "12"), run(" now"))
                + para(run("Say "), ruby("\u6F22", "hanzilongword", "right", "12"), run(" now"));
        List<Glyph> g = glyphs(render("widealign", body));
        // distribute: the one-glyph base is centred under the wider annotation that widened the cell
        Glyph ann = at(g, "hanzilongword");
        Glyph base = at(g, "\u6F22");
        assertTrue(ann.y() < base.y() - 3, ann + " " + base);
        float annCentre = centre(ann, lastOf(g, "hanzilongword"));
        assertTrue(Math.abs(annCentre - base.x()) < 8,
                "base centred under wider distributed annotation: annCentre=" + annCentre + " base=" + base);
        // right: the base's right edge lines up with the wider annotation's right edge
        List<Glyph> bases = new ArrayList<>();
        for (Glyph p : g) {
            if (p.text().equals("\u6F22")) {
                bases.add(p);
            }
        }
        assertTrue(bases.size() == 2, bases.toString());
        assertTrue(bases.get(1).y() > bases.get(0).y(), bases.toString());
        Glyph annEnd = null;
        Glyph annStart = null;
        for (int i = 0; i + "hanzilongword".length() <= g.size(); i++) {
            StringBuilder sb = new StringBuilder();
            for (int k = 0; k < "hanzilongword".length(); k++) {
                sb.append(g.get(i + k).text());
            }
            if (sb.toString().equals("hanzilongword")) {
                annStart = g.get(i);
                annEnd = g.get(i + "hanzilongword".length() - 1);
            }
        }
        assertTrue(annStart != null, "second annotation found");
        float annRight = annEnd.x() + annEnd.size() * 0.5f;
        float baseRight = bases.get(1).x() + bases.get(1).size();
        assertTrue(Math.abs(annRight - baseRight) < 3.5f,
                "right edges aligned: annRight=" + annRight + " baseRight=" + baseRight);
        assertTrue(annEnd.y() < bases.get(1).y() - 3, annEnd + " " + bases.get(1));
    }

    @Test
    void explicitBreakInBaseStacksItsLinesWithTheAnnotationSlicedAcross() throws IOException {
        String base = run("lineone") + "<w:r><w:br/></w:r>" + run("linetwo");
        String body = para(run("A "), rubyEl(base, run("ann"), "center", "12"), run(" B"));
        DocxDoc.Rendered out = render("brbase", body);
        List<Glyph> g = glyphs(out);
        Glyph one = at(g, "lineone");
        Glyph two = at(g, "linetwo");
        assertTrue(two.y() > one.y() + 8, "base lines stacked: " + one + " " + two);
        assertTrue(Math.abs(two.x() - one.x()) < 2.5f, "base lines share their left edge: " + one + " " + two);
        long annGlyphs = g.stream().filter(p -> p.size() < one.size() && p.text().length() == 1
                && (p.text().equals("a") || p.text().equals("n"))).count();
        assertTrue(annGlyphs == 3, "annotation sliced across both lines, glyphs=" + g);
        assertTrue(g.stream().anyMatch(p -> p.size() < one.size() && p.y() < one.y() - 3),
                "annotation above the first line: " + g);
        assertTrue(g.stream().anyMatch(p -> p.size() < one.size() && p.y() > one.y() && p.y() < two.y()),
                "annotation slice between the lines: " + g);
        String text = out.text();
        assertTrue(text.contains("lineone") && text.contains("linetwo"), text);
    }

    @Test
    void longBaseWrapsInsideItsCellWithinTheTextColumn() throws IOException {
        String body = para(run("Start "), ruby("\u6F22".repeat(50), "\u30AB\u30F3\u30B8", "center", "12"),
                run(" tail words here"));
        DocxDoc.Rendered out = render("longbase", body);
        List<Glyph> g = glyphs(out);
        List<Glyph> base = new ArrayList<>();
        for (Glyph p : g) {
            if (p.text().equals("\u6F22")) {
                base.add(p);
            }
        }
        assertTrue(base.size() == 50, "all base glyphs kept: " + base.size());
        float minY = base.stream().map(Glyph::y).min(Float::compare).orElse(0f);
        float maxY = base.stream().map(Glyph::y).max(Float::compare).orElse(0f);
        assertTrue(maxY - minY > 15, "base wrapped onto a second line: " + minY + " to " + maxY);
        float rightmost = 0;
        for (Glyph p : base) {
            rightmost = Math.max(rightmost, p.x() + p.size());
        }
        assertTrue(rightmost <= 542, "no base glyph past the right margin: " + rightmost);
        assertTrue(g.stream().anyMatch(p -> p.text().equals("\u30AB") && p.size() < 12 && p.y() < minY - 3),
                "annotation slice above the first base line: " + g);
        assertTrue(g.stream().anyMatch(p -> p.text().equals("\u30B8") && p.size() < 12 && p.y() > minY && p.y() < maxY),
                "annotation slice above the second base line: " + g);
        assertTrue(out.text().contains("\u6F22".repeat(10)), out.text());
    }

    @Test
    void nestedRubyInBaseKeepsBothAnnotationsStacked() throws IOException {
        String inner = rubyEl(run("\u6771\u4EAC"), run("\u3068\u3046\u304D\u3087\u3046"), "center", "10");
        String body = para(run("X "), rubyEl(inner + run("\u5B57"), run("\u304B\u3093\u3058"), "center", "12"),
                run(" Y"));
        DocxDoc.Rendered out = render("nestedbase", body);
        List<Glyph> g = glyphs(out);
        Glyph base = at(g, "\u6771\u4EAC");
        Glyph innerAnn = at(g, "\u3068\u3046\u304D\u3087\u3046");
        Glyph outerAnn = at(g, "\u304B\u3093\u3058");
        Glyph lastBase = at(g, "\u5B57");
        assertTrue(Math.abs(lastBase.y() - base.y()) < 2, "outer base on one baseline: " + base + " " + lastBase);
        assertTrue(innerAnn.y() < base.y() - 3, innerAnn + " " + base);
        assertTrue(outerAnn.y() < innerAnn.y() - 3, "outer annotation stacked above the inner: "
                + outerAnn + " " + innerAnn);
        assertTrue(innerAnn.size() < outerAnn.size(), "inner annotation smaller: " + innerAnn + " " + outerAnn);
        assertTrue(out.text().contains("\u6771\u4EAC") && out.text().contains("\u3068\u3046\u304D\u3087\u3046")
                && out.text().contains("\u304B\u3093\u3058"), out.text());
    }

    @Test
    void nestedRubyInAnnotationKeepsBothAnnotationsStacked() throws IOException {
        String inner = rubyEl(run("\u304B\u3093"), run("kan"), "center", "8");
        String body = para(run("X "), rubyEl(run("\u6F22\u5B57"), inner, "center", "12"), run(" Y"));
        DocxDoc.Rendered out = render("nestedann", body);
        List<Glyph> g = glyphs(out);
        Glyph base = at(g, "\u6F22\u5B57");
        Glyph ann = at(g, "\u304B\u3093");
        Glyph innerAnn = at(g, "kan");
        assertTrue(ann.y() < base.y() - 3, ann + " " + base);
        assertTrue(innerAnn.y() < ann.y() - 3, "inner reading stacked above its base: " + innerAnn + " " + ann);
        assertTrue(innerAnn.size() < ann.size(), "inner reading smaller: " + innerAnn + " " + ann);
        assertTrue(out.text().contains("kan"), out.text());
    }

    @Test
    void synthRubyAlignFixtureConvertsWithAlignedAndStackedRuby() throws IOException {
        try (InputStream in = getClass().getResourceAsStream("/synth/ruby-align/input.docx")) {
            assertTrue(in != null, "synth ruby-align/input.docx missing");
            Path src = dir.resolve("synth-align.docx");
            try (OutputStream out = Files.newOutputStream(src)) {
                in.transferTo(out);
            }
            Path pdf = dir.resolve("synth-align.pdf");
            OfficeToPdf.convert(src, pdf, OfficeToPdf.Options.defaults().timeout(Duration.ofMinutes(2)));
            List<Glyph> g = new ArrayList<>();
            float pageW;
            try (PDDocument d = Loader.loadPDF(Files.readAllBytes(pdf))) {
                pageW = d.getPage(0).getMediaBox().getWidth();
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
            // the single distributed glyph is centred over BASEWIDE, not stuck to its left edge
            Glyph base = at(g, "BASEWIDE");
            Glyph annX = null;
            for (Glyph p : g) {
                if (p.text().equals("x") && p.y() < base.y() - 3) {
                    annX = p;
                }
            }
            assertTrue(annX != null, "distributed single glyph found above BASEWIDE");
            assertTrue(Math.abs(annX.x() - centre(base, lastOf(g, "BASEWIDE"))) < 5, annX + " " + base);
            // nothing runs past the right margin, and the 50-glyph base wrapped inside its cell
            float rightmost = 0;
            long han = g.stream().filter(p -> p.text().equals("\u6F22")).count();
            java.util.Set<Integer> hanYs = new java.util.HashSet<>();
            for (Glyph p : g) {
                rightmost = Math.max(rightmost, p.x() + p.size());
                if (p.text().equals("\u6F22")) {
                    hanYs.add(Math.round(p.y()));
                }
            }
            assertTrue(rightmost <= pageW - 70, "rightmost glyph " + rightmost + " on page " + pageW);
            assertTrue(han == 53, "the long base and the three single-glyph bases kept: " + han);
            assertTrue(hanYs.size() >= 3, "long base on more than one line: " + hanYs);
            String joined = g.stream().map(Glyph::text).reduce("", String::concat);
            assertTrue(joined.contains("hanzilongword") && joined.contains("lineone")
                    && joined.contains("linetwo") && joined.contains("\u3068\u3046\u304D\u3087\u3046")
                    && joined.contains("\u304B\u3093\u3058") && joined.contains("kan"), joined);
        }
        try (InputStream in = getClass().getResourceAsStream("/synth/ruby-align/output.pdf")) {
            assertTrue(in != null, "synth ruby-align/output.pdf missing");
            byte[] bytes = in.readAllBytes();
            try (PDDocument d = Loader.loadPDF(bytes)) {
                String text = new PDFTextStripper().getText(d);
                assertTrue(text.contains("hanzilongword") && text.contains("BASEWIDE")
                        && text.contains("lineone") && text.contains("linetwo"), text);
            }
        }
    }
}

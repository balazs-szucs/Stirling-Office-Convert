package stirling.software.officeconvert.pptx;

import java.awt.geom.PathIterator;
import java.util.IdentityHashMap;
import java.util.Map;

import stirling.software.officeconvert.model.Inline;
import stirling.software.officeconvert.model.Paragraph.Align;
import stirling.software.officeconvert.model.Picture;
import stirling.software.officeconvert.model.Scripts;
import stirling.software.officeconvert.slides.Frame;
import stirling.software.officeconvert.slides.LineShape;
import stirling.software.officeconvert.slides.PathShape;
import stirling.software.officeconvert.slides.PictureShape;
import stirling.software.officeconvert.slides.RectShape;
import stirling.software.officeconvert.slides.Slide;
import stirling.software.officeconvert.slides.SlideShape;
import stirling.software.officeconvert.slides.TableShape;
import stirling.software.officeconvert.slides.TextPara;
import stirling.software.officeconvert.slides.TextShape;

final class SlideXml {

    static final String TITLE_LAYOUT = "slideLayout1.xml";
    static final String BLANK_LAYOUT = "slideLayout2.xml";
    static final String TITLE_BODY_LAYOUT = "slideLayout3.xml";
    static final String TITLE_SLIDE_LAYOUT = "slideLayout4.xml";

    private static final float CENTRE_TOLERANCE = 0.12f;

    private static final float BODY_MIN_WIDTH = 0.25f;

    private static final float FOOTER_BAND = 0.9f;

    private enum Ph {
        TITLE,
        CTR_TITLE,
        SUB,
        BODY
    }

    private final SlideRels rels;
    private final TextXml text;
    private final TableXml tables;
    private final Map<TextShape, Ph> placeholders = new IdentityHashMap<>();
    private final Map<TextShape, Integer> bodyIndex = new IdentityHashMap<>();
    private int nextId = 2;

    SlideXml(
            Slide slide,
            TextXml.Links links,
            Map<String, Integer> fonts,
            Scripts.Profile scripts,
            float slideWidth,
            float slideHeight) {
        classify(slide, slideWidth, slideHeight);
        this.rels = new SlideRels(layout());
        this.text = new TextXml(rels, links, fonts, scripts);
        this.tables = new TableXml(text);
    }

    private String layout() {
        boolean titled = placeholders.values().stream().anyMatch(p -> p == Ph.TITLE || p == Ph.CTR_TITLE);
        boolean subtitled = placeholders.containsValue(Ph.SUB);
        boolean bodied = placeholders.containsValue(Ph.BODY);
        if (subtitled) {
            return TITLE_SLIDE_LAYOUT;
        }
        if (bodied) {
            return TITLE_BODY_LAYOUT;
        }
        return titled ? TITLE_LAYOUT : BLANK_LAYOUT;
    }

    private void classify(Slide slide, float width, float height) {
        TextShape title = null;
        for (SlideShape s : slide.shapes()) {
            if (s instanceof TextShape t && t.title() && !t.paras().isEmpty()) {
                title = t;
                break;
            }
        }
        TextShape sub = null;
        if (title != null && centred(title, width)) {
            placeholders.put(title, Ph.CTR_TITLE);
            sub = subtitle(slide, title, width, height);
            if (sub != null) {
                placeholders.put(sub, Ph.SUB);
            }
        } else if (title != null) {
            placeholders.put(title, Ph.TITLE);
        }
        int idx = 0;
        for (SlideShape s : slide.shapes()) {
            if (s instanceof TextShape t && !placeholders.containsKey(t) && bodyLike(t, title, width, height)) {
                placeholders.put(t, Ph.BODY);
                bodyIndex.put(t, ++idx);
            }
        }
    }

    private TextShape subtitle(Slide slide, TextShape title, float width, float height) {
        TextShape best = null;
        float gapLimit =
                Math.max(2f * title.frame().height(), height > 0 ? 0.35f * height : 2f * title.frame().height());
        for (SlideShape s : slide.shapes()) {
            if (!(s instanceof TextShape t) || t == title || !plain(t) || t.paras().size() > 3 || t.paras().isEmpty()) {
                continue;
            }
            if (!centred(t, width) || maxSize(t) >= maxSize(title) || chars(t) > 200) {
                continue;
            }
            if (t.paras().stream().anyMatch(p -> p.bullet() != null)) {
                continue;
            }
            float gap = t.frame().y() - title.frame().bottom();
            if (gap < -2f || gap > gapLimit) {
                continue;
            }
            if (best == null || t.frame().y() < best.frame().y()) {
                best = t;
            }
        }
        return best;
    }

    private static boolean plain(TextShape t) {
        return t.frame().rotation() == 0
                && !t.vertical()
                && !t.invisible()
                && !t.title()
                && t.fillRgb() < 0
                && t.lineRgb() < 0;
    }

    private boolean bodyLike(TextShape t, TextShape title, float width, float height) {
        if (!plain(t) || t.paras().isEmpty()) {
            return false;
        }
        if (width > 0 && t.frame().width() < BODY_MIN_WIDTH * width) {
            return false;
        }
        if (height > 0 && t.frame().y() >= FOOTER_BAND * height) {
            return false;
        }
        if (title != null && t.frame().y() < title.frame().y()) {
            return false;
        }
        int chars = chars(t);
        boolean listed = t.paras().stream().anyMatch(p -> p.bullet() != null);
        return chars >= 40 && (t.paras().size() >= 2 || listed || chars >= 120);
    }

    private static boolean centred(TextShape t, float width) {
        if (t.paras().isEmpty()) {
            return false;
        }
        if (width <= 0) {
            return t.paras().stream().allMatch(p -> p.align() == Align.CENTER);
        }
        float centre = t.frame().x() + t.frame().width() / 2f;
        if (Math.abs(centre - width / 2f) > CENTRE_TOLERANCE * width) {
            return false;
        }
        boolean aligned = t.paras().stream().allMatch(p -> p.align() == Align.CENTER);
        return aligned || t.frame().width() <= 0.75f * width;
    }

    private static float maxSize(TextShape t) {
        float size = 0;
        for (TextPara p : t.paras()) {
            size = Math.max(size, p.size());
        }
        return size;
    }

    private static int chars(TextShape t) {
        int n = 0;
        for (TextPara p : t.paras()) {
            for (Inline in : p.content().inlines) {
                if (in instanceof Inline.Text text) {
                    n += text.text().strip().length();
                }
            }
        }
        return n;
    }

    SlideRels rels() {
        return rels;
    }

    String xml(Slide slide) {
        StringBuilder sb = new StringBuilder(8192);
        sb.append(Ooxml.HEADER).append("<p:sld").append(Ooxml.NAMESPACES).append("><p:cSld>");
        if (slide.background() >= 0) {
            sb.append("<p:bg><p:bgPr>");
            Ooxml.solidFill(sb, slide.background());
            sb.append("<a:effectLst/></p:bgPr></p:bg>");
        }
        sb.append("<p:spTree><p:nvGrpSpPr><p:cNvPr id=\"1\" name=\"\"/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr>")
                .append("<p:grpSpPr><a:xfrm><a:off x=\"0\" y=\"0\"/><a:ext cx=\"0\" cy=\"0\"/><a:chOff x=\"0\" y=\"0\"/>")
                .append("<a:chExt cx=\"0\" cy=\"0\"/></a:xfrm></p:grpSpPr>");
        for (SlideShape s : slide.shapes()) {
            switch (s) {
                case TextShape t -> text(sb, t);
                case PictureShape p -> picture(sb, p);
                case TableShape t -> tables.table(sb, t, nextId++);
                case RectShape r -> rect(sb, r);
                case LineShape l -> line(sb, l);
                case PathShape p -> path(sb, p);
            }
        }
        sb.append("</p:spTree></p:cSld><p:clrMapOvr><a:masterClrMapping/></p:clrMapOvr></p:sld>");
        return sb.toString();
    }

    private static void xfrm(StringBuilder sb, Frame f, boolean flipH) {
        sb.append("<a:xfrm");
        if (f.rotation() != 0) {
            sb.append(" rot=\"").append(Ooxml.angle(f.rotation())).append('"');
        }
        if (flipH) {
            sb.append(" flipH=\"1\"");
        }
        sb.append("><a:off x=\"").append(Ooxml.offset(f.x())).append("\" y=\"").append(Ooxml.offset(f.y()))
                .append("\"/><a:ext cx=\"").append(Ooxml.emu(f.width())).append("\" cy=\"").append(Ooxml.emu(f.height()))
                .append("\"/></a:xfrm>");
    }

    private void text(StringBuilder sb, TextShape t) {
        int id = nextId++;
        Ph ph = placeholders.get(t);
        sb.append("<p:sp><p:nvSpPr><p:cNvPr id=\"").append(id).append("\" name=\"").append(name(ph, t, id)).append("\"/>");
        if (ph == null) {
            sb.append("<p:cNvSpPr txBox=\"1\"/><p:nvPr/>");
        } else {
            sb.append("<p:cNvSpPr><a:spLocks noGrp=\"1\"/></p:cNvSpPr><p:nvPr><p:ph type=\"")
                    .append(phType(ph))
                    .append('"');
            Integer idx = ph == Ph.BODY ? bodyIndex.get(t) : ph == Ph.SUB ? 1 : null;
            if (idx != null) {
                sb.append(" idx=\"").append(idx).append('"');
            }
            sb.append("/></p:nvPr>");
        }
        sb.append("</p:nvSpPr><p:spPr>");
        xfrm(sb, t.frame(), false);
        geometry(sb, t.frame(), t.radius());
        if (t.fillRgb() >= 0) {
            Ooxml.solidFill(sb, t.fillRgb());
        } else {
            sb.append("<a:noFill/>");
        }
        Ooxml.line(sb, t.lineRgb(), t.lineWidth());
        sb.append("</p:spPr><p:txBody><a:bodyPr vert=\"").append(t.vertical() ? "eaVert" : "horz").append("\" wrap=\"")
                .append(t.wrap() ? "square" : "none")
                .append("\" lIns=\"").append(Ooxml.emu(t.insetLeft()))
                .append("\" tIns=\"").append(Ooxml.emu(t.insetTop())).append("\" rIns=\"").append(Ooxml.emu(t.insetRight()))
                .append("\" bIns=\"0\" rtlCol=\"0\" anchor=\"t\" anchorCtr=\"0\">")
                .append(ph != null ? "<a:noAutofit/>" : "<a:spAutoFit/>").append("</a:bodyPr><a:lstStyle/>");
        for (TextPara p : t.paras()) {
            text.paragraph(sb, p, t.invisible());
        }
        sb.append("</p:txBody></p:sp>");
    }

    private String name(Ph ph, TextShape t, int id) {
        return switch (ph) {
            case TITLE, CTR_TITLE -> "Title " + (id - 1);
            case SUB -> "Subtitle " + (id - 1);
            case BODY -> "Content Placeholder " + (bodyIndex.getOrDefault(t, 0) + 1);
            case null -> "TextBox " + (id - 1);
        };
    }

    private static String phType(Ph ph) {
        return switch (ph) {
            case TITLE -> "title";
            case CTR_TITLE -> "ctrTitle";
            case SUB -> "sub";
            case BODY -> "body";
        };
    }

    private void picture(StringBuilder sb, PictureShape p) {
        Picture pic = p.picture();
        int id = nextId++;
        sb.append("<p:pic><p:nvPicPr><p:cNvPr id=\"").append(id).append("\" name=\"Picture ").append(id - 1)
                .append("\" descr=\"").append(String.join("&#10;", pic.description.lines().map(Ooxml::esc).toList())).append("\"/><p:cNvPicPr><a:picLocks noChangeAspect=\"1\"/>")
                .append("</p:cNvPicPr><p:nvPr/></p:nvPicPr><p:blipFill><a:blip r:embed=\"")
                .append(rels.image(pic.media.name())).append("\"/>");
        if (pic.cropLeft > 0 || pic.cropTop > 0 || pic.cropRight > 0 || pic.cropBottom > 0) {
            sb.append("<a:srcRect l=\"").append(Math.round(pic.cropLeft * 100000)).append("\" t=\"")
                    .append(Math.round(pic.cropTop * 100000)).append("\" r=\"").append(Math.round(pic.cropRight * 100000))
                    .append("\" b=\"").append(Math.round(pic.cropBottom * 100000)).append("\"/>");
        }
        sb.append("<a:stretch><a:fillRect/></a:stretch></p:blipFill><p:spPr>");
        xfrm(sb, p.frame(), pic.flipH);
        sb.append("<a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom></p:spPr></p:pic>");
    }

    private static void geometry(StringBuilder sb, Frame f, float radius) {
        if (radius <= 0.1f) {
            sb.append("<a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom>");
            return;
        }
        float side = Math.max(0.1f, Math.min(f.width(), f.height()));
        long adj = Math.clamp(Math.round(radius / side * 100000), 0, 50000);
        sb.append("<a:prstGeom prst=\"roundRect\"><a:avLst><a:gd name=\"adj\" fmla=\"val ").append(adj)
                .append("\"/></a:avLst></a:prstGeom>");
    }

    private void rect(StringBuilder sb, RectShape r) {
        int id = nextId++;
        sb.append("<p:sp><p:nvSpPr><p:cNvPr id=\"").append(id).append("\" name=\"Rectangle ").append(id - 1)
                .append("\"/><p:cNvSpPr/><p:nvPr/></p:nvSpPr><p:spPr>");
        xfrm(sb, r.frame(), false);
        geometry(sb, r.frame(), r.radius());
        if (r.fillRgb() >= 0) {
            Ooxml.solidFill(sb, r.fillRgb(), r.alpha());
        } else {
            sb.append("<a:noFill/>");
        }
        Ooxml.line(sb, r.lineRgb(), r.lineWidth());
        sb.append("</p:spPr></p:sp>");
    }

    private void path(StringBuilder sb, PathShape p) {
        int id = nextId++;
        Frame f = p.frame();
        long w = Math.max(1, Ooxml.emu(f.width()));
        long h = Math.max(1, Ooxml.emu(f.height()));
        sb.append("<p:sp><p:nvSpPr><p:cNvPr id=\"").append(id).append("\" name=\"Freeform ").append(id - 1)
                .append("\"/><p:cNvSpPr/><p:nvPr/></p:nvSpPr><p:spPr>");
        xfrm(sb, f, false);
        sb.append("<a:custGeom><a:avLst/><a:gdLst/><a:ahLst/><a:cxnLst/><a:rect l=\"0\" t=\"0\" r=\"r\" b=\"b\"/>")
                .append("<a:pathLst><a:path w=\"").append(w).append("\" h=\"").append(h).append("\">");
        double[] c = new double[6];
        for (PathIterator it = p.path().getPathIterator(null); !it.isDone(); it.next()) {
            switch (it.currentSegment(c)) {
                case PathIterator.SEG_MOVETO -> points(sb.append("<a:moveTo>"), f, c, 1, w, h).append("</a:moveTo>");
                case PathIterator.SEG_LINETO -> points(sb.append("<a:lnTo>"), f, c, 1, w, h).append("</a:lnTo>");
                case PathIterator.SEG_QUADTO -> points(sb.append("<a:quadBezTo>"), f, c, 2, w, h).append("</a:quadBezTo>");
                case PathIterator.SEG_CUBICTO -> points(sb.append("<a:cubicBezTo>"), f, c, 3, w, h).append("</a:cubicBezTo>");
                default -> sb.append("<a:close/>");
            }
        }
        sb.append("</a:path></a:pathLst></a:custGeom>");
        if (p.gradient() != null) {
            Ooxml.gradFill(sb, p.gradient(), p.alpha());
        } else {
            Ooxml.solidFill(sb, p.fillRgb(), p.alpha());
        }
        sb.append("<a:ln><a:noFill/></a:ln></p:spPr></p:sp>");
    }

    private static StringBuilder points(StringBuilder sb, Frame f, double[] c, int n, long w, long h) {
        for (int i = 0; i < n; i++) {
            sb.append("<a:pt x=\"").append(Math.clamp(Math.round((c[2 * i] - f.x()) * 12700.0), 0, w)).append("\" y=\"")
                    .append(Math.clamp(Math.round((c[2 * i + 1] - f.y()) * 12700.0), 0, h)).append("\"/>");
        }
        return sb;
    }

    private void line(StringBuilder sb, LineShape l) {
        int id = nextId++;
        float x = Math.min(l.x1(), l.x2());
        float y = Math.min(l.y1(), l.y2());
        boolean flipH = l.x2() < l.x1();
        boolean flipV = l.y2() < l.y1();
        sb.append("<p:cxnSp><p:nvCxnSpPr><p:cNvPr id=\"").append(id).append("\" name=\"Straight Connector ").append(id - 1)
                .append("\"/><p:cNvCxnSpPr/><p:nvPr/></p:nvCxnSpPr><p:spPr><a:xfrm")
                .append(flipH ? " flipH=\"1\"" : "").append(flipV ? " flipV=\"1\"" : "")
                .append("><a:off x=\"").append(Ooxml.offset(x)).append("\" y=\"").append(Ooxml.offset(y))
                .append("\"/><a:ext cx=\"").append(Ooxml.emu(Math.abs(l.x2() - l.x1()))).append("\" cy=\"")
                .append(Ooxml.emu(Math.abs(l.y2() - l.y1()))).append("\"/></a:xfrm><a:prstGeom prst=\"line\"><a:avLst/></a:prstGeom>")
                .append("<a:ln w=\"").append(Ooxml.emu(l.width())).append("\" cap=\"")
                .append(l.cap() == 1 ? "rnd" : l.cap() == 2 ? "sq" : "flat").append("\">");
        Ooxml.solidFill(sb, Math.max(0, l.rgb()));
        sb.append("</a:ln></p:spPr></p:cxnSp>");
    }
}

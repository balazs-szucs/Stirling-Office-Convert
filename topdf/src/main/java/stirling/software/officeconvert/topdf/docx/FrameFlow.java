package stirling.software.officeconvert.topdf.docx;

import java.awt.geom.Rectangle2D;
import java.util.ArrayList;
import java.util.List;

final class FrameFlow {

    private final Ctx ctx;

    FrameFlow(Ctx ctx) {
        this.ctx = ctx;
    }

    static boolean framed(Para p) {
        XEl f = p.pp.framePr;
        if (f == null) {
            return false;
        }
        String drop = f.attr("dropCap");
        if (drop != null && !drop.equals("none")) {
            return true;
        }
        boolean placed = f.attr("x") != null || f.attr("y") != null || f.attr("xAlign") != null
                || f.attr("yAlign") != null;
        boolean anchored = !"text".equals(f.attr("hAnchor", "text")) || !"text".equals(f.attr("vAnchor", "text"));
        return placed || anchored;
    }

    // A frame in a header or footer, such as a page number or a logo, takes no room in the stack
    static boolean floats(Para p) {
        return framed(p) && "none".equals(p.pp.framePr.attr("dropCap", "none"));
    }

    int place(List<Block> blocks, int from, StackLayout stack) {
        Para first = (Para) blocks.get(from);
        List<Block> group = new ArrayList<>();
        group.add(first);
        int i = from + 1;
        while (i < blocks.size() && blocks.get(i) instanceof Para p && sameFrame(first, p)) {
            group.add(p);
            i++;
        }
        XEl f = first.pp.framePr;
        SectionProps s = stack.page();
        boolean page = "page".equals(f.attr("hAnchor", "text"));
        float area = page ? s.pageW : stack.width();
        float width = Ooxml.twips(f.attr("w"), 0);
        if (width <= 1) {
            width = Math.min(area, natural(group) + 1);
        }
        StackLayout.Result r = StackLayout.layout(group, width, ctx);
        frameRelative(r.anchors());
        float height = r.height();
        Float h = Ooxml.twips(f.attr("h"));
        if (h != null && h > 1 && ("exact".equals(f.attr("hRule")) || height < h)) {
            height = h;
        }
        float x = (page ? 0 : stack.pageLeft()) + align(f.attr("xAlign"), area - width, f.attr("x"));
        String vAnchor = f.attr("vAnchor", "text");
        if (!vAnchor.equals("text")) {
            boolean onPage = vAnchor.equals("page");
            float top = onPage ? 0 : s.top;
            float areaH = onPage ? s.pageH : s.pageH - s.top - s.bottom;
            float y = top + align(f.attr("yAlign"), areaH - height, f.attr("y"));
            stack.placeOnPage(r.ops(), x, y);
            stack.anchorOnPage(r.anchors(), x, y);
            return i;
        }
        x -= stack.pageLeft();
        float y = stack.y + Ooxml.twips(f.attr("y"), 0);
        boolean wrapped = i < blocks.size() && !(blocks.get(i) instanceof Para next && next.empty());
        Strip strip = new Strip();
        strip.height = height;
        strip.ops.addAll(r.ops());
        for (Inline.NoteRef n : r.notes()) {
            strip.note(n);
        }
        // Objects anchored in the frame's paragraphs are drawn too
        r.anchors().forEach(strip::anchor);
        stack.placeFloating(strip, x, y);
        if (wrapped) {
            // Text after the frame would wrap around it; this stack cannot wrap, so the text goes below
            stack.y = Math.max(stack.y, y + height);
        }
        return i;
    }

    // Word places an object anchored in a frame at page offsets measured from the frame itself
    private static void frameRelative(List<Strip.Anchor> anchors) {
        for (Strip.Anchor a : anchors) {
            Drawing d = a.drawing();
            if (d.inline) {
                continue;
            }
            if ("page".equals(d.hRel) && d.hAlign == null && d.hPct == null) {
                d.hRel = "character";
            }
            if ("page".equals(d.vRel) && d.vAlign == null && d.vPct == null) {
                d.vRel = "paragraph";
            }
        }
    }

    private static float align(String how, float room, String offset) {
        if (how == null || how.equals("inline")) {
            return Ooxml.twips(offset, 0);
        }
        return switch (how) {
            case "center" -> room / 2;
            case "right", "outside", "bottom" -> room;
            default -> 0;
        };
    }

    static boolean sameFrame(Para a, Para b) {
        XEl x = a.pp.framePr;
        XEl y = b.pp.framePr;
        if (x == null || y == null) {
            return false;
        }
        for (String k : new String[] {"x", "y", "w", "h", "hAnchor", "vAnchor", "xAlign", "yAlign", "dropCap", "wrap"}) {
            if (!java.util.Objects.equals(x.attr(k), y.attr(k))) {
                return false;
            }
        }
        return true;
    }

    int place(List<Block> blocks, int from, PageFlow pf) {
        Para first = (Para) blocks.get(from);
        List<Block> group = new ArrayList<>();
        group.add(first);
        int i = from + 1;
        while (i < blocks.size() && blocks.get(i) instanceof Para p && sameFrame(first, p)) {
            group.add(p);
            i++;
        }
        XEl f = first.pp.framePr;
        String drop = f.attr("dropCap", "none");
        boolean dropCap = !drop.equals("none");
        List<Block> dropGroup = group;
        Para remainder = null;
        if (dropCap && group.size() == 1) {
            Split split = splitDrop(first);
            if (split != null) {
                dropGroup = List.of(split.letter());
                remainder = split.rest();
            }
        }
        Para anchor = remainder != null ? remainder : anchorPara(blocks, i);
        Span span = dropCap && anchor != null ? spanOf(anchor, dropLines(f), pf.width(), pf.gridPitch(), true) : null;
        float spanHeight = span == null ? 0 : span.height();
        float width = Ooxml.twips(f.attr("w"), 0);
        if (width <= 1) {
            width = dropCap ? natural(dropGroup) + 1 : pf.width();
        }
        StackLayout.Result r = StackLayout.layout(dropGroup, width, ctx);
        float height = r.height();
        boolean scaledApplied = false;
        if (dropCap && span != null && spanHeight > height + 0.5f && height > 0.5f) {
            float targetBaseline = span.firstBaseline() + (spanHeight - span.firstHeight());
            float dropBaseline = firstBaseline(dropGroup, width, pf.gridPitch());
            float k = dropBaseline > 0.5f && targetBaseline > 0 ? targetBaseline / dropBaseline : spanHeight / height;
            k = Math.max(1, Math.min(12, k));
            List<Block> scaled = scaledGroup(dropGroup, k, spanHeight);
            float scaledWidth = Ooxml.twips(f.attr("w"), 0) <= 1 ? natural(scaled) + 1 : width;
            StackLayout.Result sr = StackLayout.layout(scaled, scaledWidth, ctx);
            if (sr.height() > height) {
                r = sr;
                width = scaledWidth;
                height = sr.height();
                scaledApplied = true;
            }
        }
        frameRelative(r.anchors());
        Float h = Ooxml.twips(f.attr("h"));
        if (h != null && h > 1 && ("exact".equals(f.attr("hRule")) || height < h)) {
            height = h;
        }
        if (dropCap && scaledApplied && !("exact".equals(f.attr("hRule")) && h != null && h > 1)) {
            height = spanHeight;
        } else if (dropCap && spanHeight > height) {
            height = spanHeight;
        }
        float[] origin = pf.floatingOrigin(f.attr("hAnchor", dropCap ? "text" : "text"), f.attr("vAnchor", "text"));
        SectionProps s = pf.section();
        String hAnchor = f.attr("hAnchor", "text");
        float areaW = "page".equals(hAnchor) ? s.pageW : "margin".equals(hAnchor) ? s.textWidth() : pf.width();
        float x = origin[0];
        if (drop.equals("margin")) {
            x -= width + Ooxml.twips(f.attr("hSpace"), 0);
        } else if (f.attr("xAlign") != null) {
            x += switch (f.attr("xAlign")) {
                case "center" -> (areaW - width) / 2;
                case "right", "outside" -> areaW - width;
                default -> 0;
            };
        } else {
            x += Ooxml.twips(f.attr("x"), 0);
        }
        String vAnchor = f.attr("vAnchor", "text");
        float areaH = "page".equals(vAnchor) ? s.pageH : s.pageH - s.top - s.bottom;
        float y = origin[1];
        if (f.attr("yAlign") != null && !"inline".equals(f.attr("yAlign"))) {
            y += switch (f.attr("yAlign")) {
                case "center" -> (areaH - height) / 2;
                case "bottom", "outside" -> areaH - height;
                default -> 0;
            };
        } else if (!dropCap) {
            y += Ooxml.twips(f.attr("y"), 0);
        }
        Strip strip = new Strip();
        strip.height = height;
        strip.ops.addAll(r.ops());
        for (Inline.NoteRef n : r.notes()) {
            strip.note(n);
        }
        r.anchors().forEach(strip::anchor);
        pf.placeFixed(strip, x, y);
        String wrap = f.attr("wrap", "around");
        if (!wrap.equals("none") && !wrap.equals("through")) {
            float hs = Ooxml.twips(f.attr("hSpace"), dropCap ? 0 : 9);
            float vs = Ooxml.twips(f.attr("vSpace"), 0);
            Rectangle2D.Float box = new Rectangle2D.Float(x - hs, y - vs, width + 2 * hs, height + 2 * vs);
            if (wrap.equals("notBeside") || wrap.equals("topAndBottom")) {
                pf.excludeBand(box);
            } else {
                pf.exclude(box);
            }
        }
        if (!dropCap && "text".equals(vAnchor) && f.attr("y") == null && f.attr("yAlign") == null) {
            pf.y = Math.max(pf.y, y + height);
        }
        if (remainder != null) {
            new ParaFlow(ctx).place(remainder, pf, i < blocks.size() ? blocks.get(i) : null);
        }
        return i;
    }

    private record Split(Para letter, Para rest) {}

    private static int dropLines(XEl f) {
        int lines = Ooxml.integer(f.attr("lines"), 1);
        return Math.max(1, Math.min(50, lines));
    }

    private static Para anchorPara(List<Block> blocks, int i) {
        return i < blocks.size() && blocks.get(i) instanceof Para p && !framed(p) ? p : null;
    }

    private record Span(float height, float firstHeight, float firstBaseline) {}

    // The height of the anchor paragraph's first lines: a drop cap's height is measured in those lines
    private Span spanOf(Para anchor, int lines, float width, float grid, boolean paginated) {
        ParaItems pi = new ParaItems(ctx, anchor, null, paginated, paginated);
        ShapeRules.fit(pi, width - anchor.pp.left() - anchor.pp.right());
        LineBreaker lb = new LineBreaker(pi, anchor.pp, ctx.settings.defaultTabStop, width);
        float total = 0;
        float firstHeight = 0;
        float firstBaseline = 0;
        for (int count = 0; count < lines; count++) {
            float left = anchor.pp.left() + (lb.first() ? anchor.pp.first() : 0);
            Line line = lb.next(left, Math.max(left + 1, width - anchor.pp.right()));
            LineMetrics.measure(line, pi, anchor.pp, grid, paginated);
            if (count == 0) {
                firstHeight = line.height;
                firstBaseline = line.baseline;
            }
            total += line.height;
            if ("end".equals(line.breakType) || "page".equals(line.breakType) || "column".equals(line.breakType)) {
                break;
            }
        }
        return new Span(total, firstHeight, firstBaseline);
    }

    private float firstBaseline(List<Block> group, float width, float grid) {
        for (Block b : group) {
            if (b instanceof Para p) {
                ParaItems pi = new ParaItems(ctx, p, null, true, true);
                ShapeRules.fit(pi, width - p.pp.left() - p.pp.right());
                LineBreaker lb = new LineBreaker(pi, p.pp, ctx.settings.defaultTabStop, width);
                float left = p.pp.left() + p.pp.first();
                Line line = lb.next(left, Math.max(left + 1, width - p.pp.right()));
                LineMetrics.measure(line, pi, p.pp, grid, true);
                return line.baseline;
            }
        }
        return 0;
    }

    private static List<Block> scaledGroup(List<Block> group, float k, float span) {
        List<Block> out = new ArrayList<>();
        for (Block b : group) {
            out.add(b instanceof Para p ? scaledPara(p, k, span) : b);
        }
        return out;
    }

    private static Para scaledPara(Para p, float k, float span) {
        ParaProps pp = p.pp.copy();
        if (pp.lineRule == ParaProps.Rule.EXACT && span > 0) {
            pp.line = span;
        }
        List<Inline> items = new ArrayList<>();
        for (Inline in : p.items) {
            items.add(scaledInline(in, k));
        }
        Para q = new Para(pp, scaledRp(p.mark, k), items, p.styleId, p.label, scaledRp(p.labelProps, k), p.level);
        q.section = p.section;
        q.heading = p.heading;
        q.joinsNext = p.joinsNext;
        q.docPrev = p.docPrev;
        q.docNext = p.docNext;
        return q;
    }

    private static Inline scaledInline(Inline in, float k) {
        return switch (in) {
            case Inline.Text t -> new Inline.Text(t.text(), scaledRp(t.rp(), k), t.link());
            case Inline.Tab t -> new Inline.Tab(scaledRp(t.rp(), k), t.link());
            case Inline.Break b -> new Inline.Break(b.type(), scaledRp(b.rp(), k));
            case Inline.Field fld -> new Inline.Field(fld.name(), scaledRp(fld.rp(), k), fld.cached(), fld.link(),
                    fld.format(), fld.argument());
            case Inline.NoteRef n -> new Inline.NoteRef(n.endnote(), n.id(), scaledRp(n.rp(), k), n.customMark());
            case Inline.NoteMark m -> new Inline.NoteMark(scaledRp(m.rp(), k));
            case Inline.Obj o -> new Inline.Obj(o.drawing(), scaledRp(o.rp(), k), o.link());
            case Inline.PTab pt -> new Inline.PTab(pt.alignment(), pt.relativeTo(), pt.leader(), scaledRp(pt.rp(), k));
            case Inline.Bookmark bm -> bm;
        };
    }

    private static RunProps scaledRp(RunProps rp, float k) {
        if (rp == null) {
            return null;
        }
        RunProps c = rp.copy();
        c.size = Math.min(1638, rp.fontSize() * k);
        c.sizeCs = Math.min(1638, rp.fontSizeCs() * k);
        if (c.position != null) {
            c.position *= k;
        }
        if (c.spacing != null) {
            c.spacing *= k;
        }
        if (c.lineHeight != null) {
            c.lineHeight *= k;
        }
        return c;
    }

    // Some writers put the whole paragraph in the drop-cap frame, first letter included; Word gives the letter a
    // paragraph of its own and the rest to the paragraph that follows
    private static Split splitDrop(Para p) {
        int at = -1;
        Inline.Text firstText = null;
        for (int i = 0; i < p.items.size(); i++) {
            Inline in = p.items.get(i);
            if (in instanceof Inline.Bookmark) {
                continue;
            }
            if (in instanceof Inline.Text t && !t.rp().hidden()) {
                at = i;
                firstText = t;
            }
            break;
        }
        if (firstText == null) {
            return null;
        }
        String text = firstText.text();
        int start = 0;
        while (start < text.length() && text.charAt(start) == ' ') {
            start++;
        }
        if (start >= text.length()) {
            return null;
        }
        int end = start + Character.charCount(text.codePointAt(start));
        while (end < text.length()) {
            int type = Character.getType(text.codePointAt(end));
            if (type != Character.NON_SPACING_MARK && type != Character.ENCLOSING_MARK
                    && type != Character.COMBINING_SPACING_MARK) {
                break;
            }
            end += Character.charCount(text.codePointAt(end));
        }
        String restText = text.substring(0, start) + text.substring(end);
        boolean restVisible = !restText.isBlank();
        for (int i = at + 1; i < p.items.size() && !restVisible; i++) {
            restVisible = p.items.get(i) instanceof Inline.Text t && !t.rp().hidden() && !t.text().isBlank();
        }
        if (!restVisible) {
            return null;
        }
        List<Inline> letterItems = new ArrayList<>(p.items.subList(0, at));
        letterItems.add(new Inline.Text(text.substring(start, end), firstText.rp(), firstText.link()));
        List<Inline> restItems = new ArrayList<>();
        if (!restText.isEmpty()) {
            restItems.add(new Inline.Text(restText, firstText.rp(), firstText.link()));
        }
        restItems.addAll(p.items.subList(at + 1, p.items.size()));
        Para letter = new Para(p.pp, p.mark, letterItems, p.styleId, null, null, null);
        letter.docPrev = p.docPrev;
        letter.docNext = p.docNext;
        ParaProps restPp = p.pp.copy();
        restPp.framePr = null;
        Para rest = new Para(restPp, p.mark, restItems, p.styleId, p.label, p.labelProps, p.level);
        rest.section = p.section;
        rest.heading = p.heading;
        rest.joinsNext = p.joinsNext;
        rest.docPrev = p.docPrev;
        rest.docNext = p.docNext;
        return new Split(letter, rest);
    }

    private float natural(List<Block> group) {
        float max = 0;
        for (Block b : group) {
            if (b instanceof Para p) {
                ParaItems pi = new ParaItems(ctx, p, null);
                float w = 0;
                for (Item it : pi.items) {
                    w += it.width(0, it.length());
                }
                max = Math.max(max, w);
            }
        }
        return max;
    }
}

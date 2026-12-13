package stirling.software.officeconvert.topdf.docx;

import java.awt.Color;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.Node;
import org.jsoup.nodes.TextNode;

import stirling.software.officeconvert.topdf.io.ActiveContent;
import stirling.software.officeconvert.topdf.io.OfficeZip;
import stirling.software.officeconvert.topdf.io.Relationship;
import stirling.software.officeconvert.topdf.pdf.Crop;
import stirling.software.officeconvert.topdf.pdf.SafeLinks;

/**
 * A {@code w:altChunk} that points at an HTML part inside the package, shown where it stands as Word shows it.
 *
 * <p>Only HTML and XHTML chunks are shown. The bytes are parsed with the same Jsoup parser the HTML converter uses,
 * without running any script and without fetching anything: an {@code http:}, {@code file:} or UNC reference is never
 * followed. A picture whose {@code src} is relative is resolved against the chunk part itself inside the package
 * ({@code word/afchunk.htm} naming {@code media/x.png} is read as {@code /word/media/x.png}) and is drawn when that
 * part is a picture; any other picture, and every linked style sheet, is left out and its {@code alt} text is shown
 * instead. Simple style rules written in the chunk ({@code <style>} blocks and {@code style} attributes) are applied;
 * positioning, floats and media queries are not. RTF, MHT and embedded-document chunks, and chunks whose part is
 * missing or external, are left out with a warning rather than dropped silently.
 */
final class AltChunkReader {

    static final long MAX_CHUNK_BYTES = 8L << 20;

    private static final long MAX_TOTAL_BYTES = 32L << 20;

    private static final int MAX_CHUNKS = 64;

    private static final int MAX_NODES = 50_000;

    private static final int MAX_DEPTH = 100;

    private static final Set<String> SKIP = Set.of("script", "style", "head", "meta", "link", "base", "title",
            "noscript", "template", "iframe", "object", "embed", "svg", "math");

    private static final Set<String> CONTAINERS = Set.of("html", "body", "div", "section", "article", "header",
            "footer", "main", "nav", "figure", "fieldset", "details", "dl", "center", "hgroup", "search", "form");

    private record Rule(String selector, Map<String, String> decls) {}

    private static final class ListState {
        final boolean ordered;
        int next;

        ListState(boolean ordered, int next) {
            this.ordered = ordered;
            this.next = next;
        }
    }

    private final DocxPackage pkg;

    private final String sourcePart;

    private String chunkPart;

    private final ContentReader.Layer layer;

    private final List<Rule> rules = new ArrayList<>();

    private final Deque<ListState> lists = new ArrayDeque<>();

    private List<Block> sink;

    private ParaProps blockPp;

    private RunProps blockRun;

    private ParaProps paraContext;

    private List<Inline> items;

    private boolean paraOpen;

    private boolean paraForced;

    private boolean pre;

    private int nodes;

    private boolean truncated;

    AltChunkReader(DocxPackage pkg, String sourcePart, ContentReader.Layer layer) {
        this.pkg = pkg;
        this.sourcePart = sourcePart;
        this.layer = layer;
    }

    void read(XEl altChunk, List<Block> out) {
        if (pkg == null || pkg.zip == null) {
            return;
        }
        this.sink = out;
        Relationship rel = pkg.relationship(sourcePart, altChunk.attr("r:id"));
        if (rel == null) {
            pkg.leftOut("An embedded document (altChunk) was not shown: its relationship could not be found");
            return;
        }
        if (rel.external() || rel.part() == null) {
            pkg.leftOut("An embedded document (altChunk) was not shown: external chunks are not fetched");
            return;
        }
        if (!pkg.zip.exists(rel.part())) {
            pkg.leftOut("An embedded document (altChunk) was not shown: its part is missing");
            return;
        }
        chunkPart = rel.part();
        ActiveContent.Kind kind = ActiveContent.ofPart(pkg.zip, rel.part());
        if (kind != null && kind != ActiveContent.Kind.ALT_CHUNK) {
            pkg.leftOut("An embedded document (altChunk) was not shown: its part is not an HTML chunk");
            return;
        }
        if (++pkg.altChunks > MAX_CHUNKS) {
            pkg.leftOut("An embedded document (altChunk) was not shown: the document holds too many chunks");
            return;
        }
        long size = pkg.zip.size(rel.part());
        if (size < 0 || size > MAX_CHUNK_BYTES || pkg.altChunkBytes + Math.max(size, 0) > MAX_TOTAL_BYTES) {
            pkg.leftOut("An embedded document (altChunk) was not shown: the chunk is too large");
            return;
        }
        byte[] bytes;
        try {
            if (pkg.job != null) {
                pkg.job.checkpoint();
            }
            bytes = pkg.zip.read(rel.part());
        } catch (InterruptedIOException e) {
            Thread.currentThread().interrupt();
            return;
        } catch (IOException | RuntimeException e) {
            pkg.leftOut("An embedded document (altChunk) was not shown: its HTML could not be read");
            return;
        }
        pkg.altChunkBytes += bytes.length;
        if (!html(pkg.zip.contentType(rel.part()), bytes)) {
            pkg.leftOut("An embedded document (altChunk) was not shown:"
                    + " only HTML chunks are shown, RTF, MHT and embedded-document chunks are left out");
            return;
        }
        Document doc;
        try {
            doc = Jsoup.parse(new ByteArrayInputStream(bytes), null, "");
        } catch (IOException | RuntimeException | StackOverflowError e) {
            pkg.leftOut("An embedded document (altChunk) was not shown: its HTML could not be read");
            return;
        }
        for (Element sheet : doc.select("style")) {
            rules.addAll(parseSheet(sheet.data()));
        }
        Element body = doc.body();
        if (body == null) {
            return;
        }
        try {
            walkChildren(body, baseRun(), basePara(), null, 0);
            flush(false);
        } catch (StackOverflowError e) {
            truncated = true;
        }
        if (truncated) {
            pkg.leftOut("An embedded document (altChunk) was only partly shown: its HTML is too deeply nested");
        }
    }

    // Package counters live on DocxPackage so a body and its headers share one budget
    private RunProps baseRun() {
        RunProps rp = pkg.styles.defaultRun.copy();
        if (layer != null && layer.rPr() != null) {
            rp.mergeFrom(layer.rPr());
        }
        String styleId = pkg.styles.defaultParagraphStyle();
        if (styleId != null) {
            rp.mergeFrom(pkg.styles.paragraphRun(styleId));
        }
        rp.styleId = null;
        return rp;
    }

    private ParaProps basePara() {
        ParaProps pp = new ParaProps();
        pp.mergeFrom(pkg.styles.defaultPara);
        if (layer != null && layer.pPr() != null) {
            pp.mergeFrom(layer.pPr());
        }
        String styleId = pkg.styles.defaultParagraphStyle();
        if (styleId != null && pkg.styles.exists(styleId)) {
            pp.mergeFrom(pkg.styles.paragraph(styleId));
        }
        pp.styleId = styleId;
        return pp;
    }

    private void walkChildren(Element parent, RunProps run, ParaProps pp, Inline.Link link, int depth) {
        if (truncated || depth > MAX_DEPTH) {
            truncated |= depth > MAX_DEPTH;
            return;
        }
        ParaProps saved = paraContext;
        paraContext = pp;
        try {
            for (Node child : parent.childNodes()) {
                if (truncated) {
                    return;
                }
                if (++nodes > MAX_NODES) {
                    truncated = true;
                    pkg.leftOut("An embedded document (altChunk) was only partly shown: its HTML is too large");
                    return;
                }
                walk(child, run, pp, link, depth);
            }
        } finally {
            paraContext = saved;
        }
    }

    private void walk(Node node, RunProps run, ParaProps pp, Inline.Link link, int depth) {
        if (node instanceof TextNode text) {
            if (pre) {
                addPre(text.getWholeText(), run, link);
            } else {
                addText(text.getWholeText(), run, link);
            }
            return;
        }
        if (!(node instanceof Element el)) {
            return;
        }
        String tag = el.normalName();
        if (SKIP.contains(tag)) {
            return;
        }
        Map<String, String> decls = declarations(el);
        String display = decls.getOrDefault("display", "").strip().toLowerCase(Locale.ROOT);
        String visibility = decls.getOrDefault("visibility", "").strip().toLowerCase(Locale.ROOT);
        if (display.equals("none") || visibility.equals("hidden") || visibility.equals("collapse")) {
            return;
        }
        RunProps elRun = runFrom(run, tag, decls);
        Inline.Link elLink = tag.equals("a") ? link(el, link) : link;
        switch (tag) {
            case "ul", "ol" -> {
                flush(false);
                int start = 1;
                if (tag.equals("ol")) {
                    Integer given = Ooxml.integer(el.attr("start"));
                    start = given == null ? 1 : given;
                }
                lists.push(new ListState(tag.equals("ol"), start));
                walkChildren(el, elRun, pp, elLink, depth + 1);
                lists.pop();
                flush(false);
            }
            case "table" -> {
                flush(false);
                table(el, elRun, pp, depth);
            }
            case "hr" -> {
                flush(false);
                startPara(basePara(), elRun, true);
                items.add(new Inline.Break("textWrapping", elRun.copy()));
            }
            case "br" -> addBreak(elRun);
            case "img" -> picture(el, elRun, elLink, decls);
            case "p", "h1", "h2", "h3", "h4", "h5", "h6", "blockquote", "pre", "li", "dt", "dd", "caption",
                    "figcaption", "summary", "legend" -> block(el, tag, elRun, pp, elLink, decls, depth);
            default -> {
                if (CONTAINERS.contains(tag)) {
                    flush(false);
                    walkChildren(el, elRun, lowerPp(pp, decls, elRun), elLink, depth + 1);
                    flush(false);
                } else {
                    boolean wasPre = pre;
                    if (tag.equals("pre")) {
                        pre = true;
                    }
                    walkChildren(el, elRun, pp, elLink, depth + 1);
                    pre = wasPre;
                }
            }
        }
    }

    private void block(Element el, String tag, RunProps run, ParaProps inherited, Inline.Link link,
            Map<String, String> decls, int depth) {
        ParaProps pp = basePara();
        if (inherited != null) {
            pp.mergeFrom(inherited);
        }
        float size = run.fontSize();
        switch (tag) {
            case "h1" -> heading(pp, run, 0, size, 0.67f);
            case "h2" -> heading(pp, run, 1, size, 0.83f);
            case "h3" -> heading(pp, run, 2, size, 1f);
            case "h4" -> heading(pp, run, 3, size, 1.33f);
            case "h5" -> heading(pp, run, 4, size, 1.67f);
            case "h6" -> heading(pp, run, 5, size, 2.33f);
            case "blockquote" -> {
                pp.indLeft = (pp.indLeft == null ? 0 : pp.indLeft) + 30;
                pp.indRight = (pp.indRight == null ? 0 : pp.indRight) + 30;
                pp.before = size;
                pp.after = size;
            }
            case "pre" -> {
                pp.before = size;
                pp.after = size;
            }
            case "p", "figcaption" -> {
                pp.before = size;
                pp.after = size;
            }
            case "dd" -> pp.indLeft = (pp.indLeft == null ? 0 : pp.indLeft) + 30;
            case "li" -> {
                int level = Math.max(1, lists.size());
                pp.indLeft = (pp.indLeft == null ? 0 : pp.indLeft) + level * 30f;
                pp.indFirst = pp.indFirst == null ? -(level * 12f) : Math.min(pp.indFirst, -level * 12f);
            }
            default -> {
            }
        }
        applyBlockDecls(pp, decls, size);
        boolean wasPre = pre;
        pre = tag.equals("pre");
        startPara(pp, run, true);
        if (tag.equals("li") && !lists.isEmpty()) {
            ListState list = lists.peek();
            String label = list.ordered ? list.next++ + ". " : "\u2022 ";
            addText(label, run, link);
        }
        walkChildren(el, run, pp, link, depth + 1);
        pre = wasPre;
        flush(true);
    }

    private void heading(ParaProps pp, RunProps run, int level, float em, float marginEm) {
        pp.outlineLvl = level;
        pp.keepNext = true;
        pp.before = em * marginEm;
        pp.after = em * marginEm;
        run.bold = true;
    }

    // A container's own block declarations (alignment, indents) flow into the paragraphs inside it
    private ParaProps lowerPp(ParaProps inherited, Map<String, String> decls, RunProps run) {
        ParaProps pp = new ParaProps();
        pp.mergeFrom(inherited);
        applyBlockDecls(pp, decls, run.fontSize());
        return pp;
    }

    private void table(Element table, RunProps run, ParaProps pp, int depth) {
        List<Element> rowEls = new ArrayList<>();
        collectRows(table, rowEls, depth);
        if (rowEls.isEmpty()) {
            return;
        }
        TableProps tp = new TableProps();
        Map<String, String> decls = declarations(table);
        applyTableDecls(tp, table, decls, run);
        TableBlock block = new TableBlock(tp, new float[0]);
        for (Element rowEl : rowEls) {
            TableBlock.Row row = new TableBlock.Row(new RowProps());
            List<Element> cells = new ArrayList<>();
            for (Node child : rowEl.childNodes()) {
                if (child instanceof Element cell && (cell.normalName().equals("td")
                        || cell.normalName().equals("th"))) {
                    cells.add(cell);
                }
            }
            if (cells.isEmpty()) {
                continue;
            }
            boolean headerRow = rowEl.hasParent() && rowEl.parent().normalName().equals("thead");
            int col = 0;
            for (Element cellEl : cells) {
                String cellTag = cellEl.normalName();
                Map<String, String> cellDecls = declarations(cellEl);
                RunProps cellRun = runFrom(run, cellTag, cellDecls);
                if (cellTag.equals("th")) {
                    cellRun.bold = true;
                    headerRow = true;
                }
                List<Block> savedSink = sink;
                List<Block> cellBlocks = new ArrayList<>();
                sink = cellBlocks;
                ParaProps cellPp = basePara();
                cellPp.mergeFrom(pp);
                applyBlockDecls(cellPp, cellDecls, cellRun.fontSize());
                if (cellTag.equals("th") && cellDecls.get("text-align") == null) {
                    cellPp.jc = "center";
                }
                walkChildren(cellEl, cellRun, cellPp, null, depth + 1);
                flush(false);
                sink = savedSink;
                if (cellBlocks.isEmpty()) {
                    cellBlocks.add(new Para(cellPp.copy(), cellRun.copy(), new ArrayList<>(), cellPp.styleId,
                            null, null, null));
                }
                CellProps cp = new CellProps();
                int span = colspan(cellEl);
                cp.gridSpan = span;
                applyCellDecls(cp, cellEl, cellDecls);
                TableBlock.Cell cell = new TableBlock.Cell(cp, cellBlocks);
                cell.col = col;
                cell.span = span;
                col += span;
                row.cells.add(cell);
            }
            if (headerRow) {
                row.rp.header = true;
            }
            if (!row.cells.isEmpty()) {
                block.rows.add(row);
            }
        }
        if (!block.rows.isEmpty()) {
            sink.add(block);
        }
    }

    private void collectRows(Element table, List<Element> into, int depth) {
        if (depth > MAX_DEPTH) {
            return;
        }
        for (Node child : table.childNodes()) {
            if (!(child instanceof Element el)) {
                continue;
            }
            switch (el.normalName()) {
                case "tr" -> into.add(el);
                case "thead", "tbody", "tfoot" -> collectRows(el, into, depth + 1);
                default -> {
                }
            }
        }
    }

    private static int colspan(Element cell) {
        Integer span = Ooxml.integer(cell.attr("colspan"));
        return span == null ? 1 : Math.max(1, Math.min(1000, span));
    }

    private void applyTableDecls(TableProps tp, Element table, Map<String, String> decls, RunProps run) {
        String border = decls.getOrDefault("border", table.attr("border")).strip().toLowerCase(Locale.ROOT);
        if (!border.isEmpty() && !border.equals("0") && !border.equals("none")) {
            Color borderColor = cssColor(decls.get("border-color"));
            Border b = new Border("single", 0.5f, 0, borderColor == null ? Color.BLACK : borderColor);
            tp.top = b;
            tp.left = b;
            tp.bottom = b;
            tp.right = b;
            tp.insideH = b;
            tp.insideV = b;
        }
        String width = decls.get("width");
        if (width == null) {
            width = table.attr("width");
        }
        if (width != null) {
            String w = width.strip().toLowerCase(Locale.ROOT);
            if (w.endsWith("%")) {
                Float pct = parseFloat(w.substring(0, w.length() - 1));
                if (pct != null) {
                    tp.widthType = "pct";
                    tp.width = pct;
                }
            } else {
                Float pt = lengthPt(w, run.fontSize(), run.fontSize());
                if (pt != null) {
                    tp.widthType = "dxa";
                    tp.width = pt;
                }
            }
        }
        String align = decls.getOrDefault("text-align", "").strip().toLowerCase(Locale.ROOT);
        if (align.equals("center")) {
            tp.jc = "center";
        } else if (align.equals("right")) {
            tp.jc = "right";
        }
    }

    private void applyCellDecls(CellProps cp, Element cell, Map<String, String> decls) {
        String valign = decls.getOrDefault("vertical-align", cell.attr("valign")).strip().toLowerCase(Locale.ROOT);
        if (valign.equals("top") || valign.equals("middle") || valign.equals("baseline")) {
            cp.vAlign = valign.equals("middle") ? "center" : valign;
        } else if (valign.equals("bottom")) {
            cp.vAlign = "bottom";
        }
        Color bg = cssColor(firstValue(decls, "background-color", "background"));
        if (bg != null) {
            cp.shading = bg;
        }
        String width = decls.get("width");
        if (width == null) {
            width = cell.attr("width");
        }
        if (width != null && !width.strip().endsWith("%")) {
            Float pt = lengthPt(width.strip(), 12, 12);
            if (pt != null) {
                cp.widthType = "dxa";
                cp.width = pt;
            }
        }
    }

    private void picture(Element img, RunProps run, Inline.Link link, Map<String, String> decls) {
        ensurePara(run, null);
        String src = img.attr("src").strip();
        String resolved = src.isEmpty() || src.startsWith("data:") ? null
                : OfficeZip.resolve(chunkPart, src);
        Drawing drawing = null;
        if (resolved != null && pkg.zip.exists(resolved) && imagePart(resolved)) {
            float[] size = imageSize(img, decls, run, resolved);
            if (size != null && size[0] > 0 && size[1] > 0) {
                drawing = new Drawing();
                drawing.inline = true;
                drawing.wrap = "inline";
                drawing.width = size[0];
                drawing.height = size[1];
                drawing.graphic = new Drawing.Picture(resolved, Crop.NONE, 0, false, false, 1, null, null);
            }
        }
        if (drawing != null) {
            items.add(new Inline.Obj(drawing, run.copy(), link));
        } else {
            String alt = img.attr("alt");
            if (alt != null && !alt.isBlank()) {
                RunProps altRun = run.copy();
                altRun.italic = true;
                addText(alt, altRun, link);
            }
        }
    }

    private boolean imagePart(String part) {
        String type = pkg.zip.contentType(part);
        if (type != null) {
            return type.strip().toLowerCase(Locale.ROOT).startsWith("image/");
        }
        String lower = part.toLowerCase(Locale.ROOT);
        return lower.endsWith(".png") || lower.endsWith(".jpg") || lower.endsWith(".jpeg") || lower.endsWith(".gif")
                || lower.endsWith(".bmp") || lower.endsWith(".webp") || lower.endsWith(".svg")
                || lower.endsWith(".tif") || lower.endsWith(".tiff") || lower.endsWith(".emf") || lower.endsWith(".wmf");
    }

    private float[] imageSize(Element img, Map<String, String> decls, RunProps run, String part) {
        Float w = dimension(value(decls, "width"), img.attr("width"), run);
        Float h = dimension(value(decls, "height"), img.attr("height"), run);
        if (w != null && h != null) {
            return new float[] {w, h};
        }
        float[] natural = naturalSize(part);
        if (natural == null) {
            return null;
        }
        if (w != null) {
            return new float[] {w, w * natural[1] / natural[0]};
        }
        if (h != null) {
            return new float[] {h * natural[0] / natural[1], h};
        }
        float scale = Math.min(1, 432f / Math.max(natural[0], 1));
        return new float[] {natural[0] * scale, natural[1] * scale};
    }

    private Float dimension(String styled, String attr, RunProps run) {
        String value = styled != null ? styled : attr;
        if (value == null) {
            return null;
        }
        String v = value.strip().toLowerCase(Locale.ROOT);
        if (v.isEmpty() || v.equals("auto") || v.endsWith("%")) {
            return null;
        }
        Float pt = lengthPt(v, run.fontSize(), run.fontSize());
        if (pt == null) {
            pt = parseFloat(v);
        }
        return pt == null || pt <= 0 ? null : Math.min(pt, 14_400f);
    }

    // PNG, GIF and JPEG sizes from their headers, so a picture with no width still takes its natural size
    private float[] naturalSize(String part) {
        byte[] head;
        try {
            head = pkg.zip.head(part, 1 << 16);
        } catch (IOException | RuntimeException e) {
            return null;
        }
        if (head.length >= 24 && (head[0] & 0xFF) == 0x89 && head[1] == 'P' && head[2] == 'N' && head[3] == 'G') {
            int w = be32(head, 16);
            int h = be32(head, 20);
            return w > 0 && h > 0 ? new float[] {w * 0.75f, h * 0.75f} : null;
        }
        if (head.length >= 10 && head[0] == 'G' && head[1] == 'I' && head[2] == 'F') {
            int w = head[6] & 0xFF | (head[7] & 0xFF) << 8;
            int h = head[8] & 0xFF | (head[9] & 0xFF) << 8;
            return w > 0 && h > 0 ? new float[] {w * 0.75f, h * 0.75f} : null;
        }
        if (head.length >= 4 && (head[0] & 0xFF) == 0xFF && (head[1] & 0xFF) == 0xD8) {
            int at = 2;
            while (at + 9 < head.length) {
                if ((head[at] & 0xFF) != 0xFF) {
                    return null;
                }
                int marker = head[at + 1] & 0xFF;
                int len = ((head[at + 2] & 0xFF) << 8) | head[at + 3] & 0xFF;
                if (len < 2) {
                    return null;
                }
                boolean frame = marker >= 0xC0 && marker <= 0xCF && marker != 0xC4 && marker != 0xC8
                        && marker != 0xCC;
                if (frame) {
                    int h = ((head[at + 5] & 0xFF) << 8) | head[at + 6] & 0xFF;
                    int w = ((head[at + 7] & 0xFF) << 8) | head[at + 8] & 0xFF;
                    return w > 0 && h > 0 ? new float[] {w * 0.75f, h * 0.75f} : null;
                }
                at += 2 + len;
            }
        }
        return null;
    }

    private static int be32(byte[] b, int at) {
        return (b[at] & 0xFF) << 24 | (b[at + 1] & 0xFF) << 16 | (b[at + 2] & 0xFF) << 8 | b[at + 3] & 0xFF;
    }

    private Inline.Link link(Element el, Inline.Link inherited) {
        String href = el.attr("href").strip();
        if (href.isEmpty()) {
            return inherited;
        }
        if (href.startsWith("#")) {
            String anchor = href.substring(1);
            return anchor.isEmpty() ? inherited : new Inline.Link(null, anchor);
        }
        String url = SafeLinks.safeUrl(href);
        return url == null ? inherited : new Inline.Link(url, null);
    }

    private void startPara(ParaProps pp, RunProps run, boolean forced) {
        flush(false);
        blockPp = pp.copy();
        blockRun = run.copy();
        items = new ArrayList<>();
        paraOpen = true;
        paraForced = forced;
    }

    private void ensurePara(RunProps run, ParaProps pp) {
        if (!paraOpen) {
            startPara(pp == null ? (paraContext == null ? basePara() : paraContext) : pp, run, false);
        }
    }

    private void flush(boolean forced) {
        if (!paraOpen) {
            return;
        }
        boolean keep = forced || paraForced || !items.isEmpty();
        if (keep) {
            trimTail();
            Para para = new Para(blockPp.copy(), blockRun.copy(), new ArrayList<>(items), blockPp.styleId, null,
                    null, null);
            if (blockPp.outlineLvl != null) {
                para.heading = pkg.heading(sourcePart, blockPp.outlineLvl);
            }
            sink.add(para);
        }
        items = null;
        blockPp = null;
        blockRun = null;
        paraOpen = false;
        paraForced = false;
    }

    private void trimTail() {
        while (!items.isEmpty() && items.get(items.size() - 1) instanceof Inline.Text t) {
            String text = t.text().stripTrailing();
            if (text.isEmpty()) {
                items.remove(items.size() - 1);
            } else {
                if (!text.equals(t.text())) {
                    items.set(items.size() - 1, new Inline.Text(text, t.rp(), t.link()));
                }
                break;
            }
        }
    }

    private void addText(String raw, RunProps run, Inline.Link link) {
        if (raw == null || raw.isEmpty()) {
            return;
        }
        String s = raw.replace('\u00A0', ' ').replaceAll("\\s+", " ");
        if (s.isEmpty()) {
            return;
        }
        ensurePara(run, null);
        if (items.isEmpty() || endsWithSpace()) {
            s = s.stripLeading();
            if (s.isEmpty()) {
                return;
            }
        }
        s = clean(s);
        if (!s.isEmpty()) {
            items.add(new Inline.Text(s, run.copy(), link));
        }
    }

    private boolean endsWithSpace() {
        for (int i = items.size() - 1; i >= 0; i--) {
            if (items.get(i) instanceof Inline.Text t) {
                return t.text().endsWith(" ");
            }
            if (items.get(i) instanceof Inline.Break) {
                return false;
            }
        }
        return true;
    }

    private void addPre(String raw, RunProps run, Inline.Link link) {
        if (raw == null || raw.isEmpty()) {
            return;
        }
        String s = raw.replace('\u00A0', ' ').replace("\t", "    ");
        ensurePara(run, null);
        String[] lines = s.split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            if (i > 0) {
                items.add(new Inline.Break("textWrapping", run.copy()));
            }
            String clean = clean(lines[i].replace('\r', ' '));
            if (!clean.isEmpty()) {
                items.add(new Inline.Text(clean, run.copy(), link));
            }
        }
    }

    private void addBreak(RunProps run) {
        ensurePara(run, null);
        items.add(new Inline.Break("textWrapping", run.copy()));
    }

    private static String clean(String s) {
        StringBuilder sb = null;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            char r = c < 0x20 && c != '\t' ? 0 : c;
            if (r != c && sb == null) {
                sb = new StringBuilder(s.length());
                sb.append(s, 0, i);
            }
            if (sb != null && r != 0) {
                sb.append(r);
            }
        }
        return sb == null ? s : sb.toString();
    }

    private RunProps runFrom(RunProps parent, String tag, Map<String, String> decls) {
        RunProps rp = parent.copy();
        switch (tag) {
            case "b", "strong" -> rp.bold = true;
            case "i", "em", "cite", "dfn" -> rp.italic = true;
            case "u", "ins" -> rp.underline = "single";
            case "s", "strike", "del" -> rp.strike = true;
            case "code", "kbd", "samp", "tt", "pre" -> {
                rp.ascii = "Courier New";
                rp.hAnsi = "Courier New";
                rp.asciiTheme = null;
                rp.hAnsiTheme = null;
            }
            case "small" -> rp.size = rp.fontSize() * 0.8f;
            case "big" -> rp.size = rp.fontSize() * 1.2f;
            case "sub" -> {
                rp.vertAlign = "subscript";
                rp.size = rp.fontSize() * 0.8f;
            }
            case "sup" -> {
                rp.vertAlign = "superscript";
                rp.size = rp.fontSize() * 0.8f;
            }
            case "mark" -> rp.highlight = new Color(0xFFFF00);
            case "h1" -> rp.size = parent.fontSize() * 2;
            case "h2" -> rp.size = parent.fontSize() * 1.5f;
            case "h3" -> rp.size = parent.fontSize() * 1.17f;
            case "h5" -> rp.size = parent.fontSize() * 0.83f;
            case "h6" -> rp.size = parent.fontSize() * 0.67f;
            default -> {
            }
        }
        float parentSize = parent.fontSize();
        String weight = value(decls, "font-weight");
        if (weight != null) {
            String w = weight.strip().toLowerCase(Locale.ROOT);
            if (w.equals("bold") || w.equals("bolder")) {
                rp.bold = true;
            } else if (w.equals("normal") || w.equals("lighter")) {
                rp.bold = false;
            } else {
                Integer n = Ooxml.integer(w);
                if (n != null) {
                    rp.bold = n >= 600;
                }
            }
        }
        String style = value(decls, "font-style");
        if (style != null) {
            String s = style.strip().toLowerCase(Locale.ROOT);
            rp.italic = s.equals("italic") || s.equals("oblique");
        }
        String fontSize = value(decls, "font-size");
        if (fontSize != null) {
            Float size = fontSizePt(fontSize, parentSize, baseRunSize());
            if (size != null && size > 0) {
                rp.size = Math.min(size, 1638);
                rp.sizeCs = rp.size;
            }
        }
        String family = value(decls, "font-family");
        if (family != null) {
            String first = family.split(",", 2)[0].strip().replaceAll("^['\"]|['\"]$", "");
            if (!first.isEmpty()) {
                rp.ascii = first;
                rp.hAnsi = first;
                rp.asciiTheme = null;
                rp.hAnsiTheme = null;
            }
        }
        Color color = cssColor(value(decls, "color"));
        if (color != null) {
            rp.color = color;
        }
        Color bg = cssColor(firstValue(decls, "background-color", "background"));
        if (bg != null) {
            rp.shading = bg;
        }
        String decoration = value(decls, "text-decoration");
        if (decoration == null) {
            decoration = value(decls, "text-decoration-line");
        }
        if (decoration != null) {
            String d = decoration.strip().toLowerCase(Locale.ROOT);
            if (d.contains("underline")) {
                rp.underline = "single";
            }
            if (d.contains("line-through")) {
                rp.strike = true;
            }
            if (d.equals("none")) {
                rp.underline = null;
                rp.strike = false;
            }
        }
        String align = value(decls, "vertical-align");
        if (align != null) {
            String a = align.strip().toLowerCase(Locale.ROOT);
            if (a.equals("super") || a.equals("top")) {
                rp.vertAlign = "superscript";
            } else if (a.equals("sub") || a.equals("bottom")) {
                rp.vertAlign = "subscript";
            } else if (a.equals("baseline") || a.equals("middle")) {
                rp.vertAlign = null;
            }
        }
        String spacing = value(decls, "letter-spacing");
        if (spacing != null && !spacing.strip().equalsIgnoreCase("normal")) {
            Float pt = lengthPt(spacing.strip(), rp.fontSize(), rp.fontSize());
            if (pt != null) {
                rp.spacing = pt;
            }
        }
        String variant = value(decls, "font-variant");
        if (variant != null && variant.strip().toLowerCase(Locale.ROOT).contains("small-caps")) {
            rp.smallCaps = true;
        }
        return rp;
    }

    private float baseRunSize() {
        RunProps base = layer != null && layer.rPr() != null ? layer.rPr() : pkg.styles.defaultRun;
        return base.fontSize();
    }

    private void applyBlockDecls(ParaProps pp, Map<String, String> decls, float fontSize) {
        String align = value(decls, "text-align");
        if (align != null) {
            pp.jc = switch (align.strip().toLowerCase(Locale.ROOT)) {
                case "center" -> "center";
                case "right", "end" -> "right";
                case "justify" -> "both";
                case "left", "start" -> "left";
                default -> null;
            };
        }
        Float top = marginPt(decls, fontSize, "margin-top", "margin");
        if (decls.containsKey("margin-top") || decls.containsKey("margin")) {
            pp.before = top == null ? pp.before : top;
        }
        Float bottom = marginPt(decls, fontSize, "margin-bottom", "margin");
        if (decls.containsKey("margin-bottom") || decls.containsKey("margin")) {
            pp.after = bottom == null ? pp.after : bottom;
        }
        Float left = marginPt(decls, fontSize, "margin-left", "margin");
        if ((decls.containsKey("margin-left") || decls.containsKey("margin")) && left != null) {
            pp.indLeft = left;
        }
        Float right = marginPt(decls, fontSize, "margin-right", "margin");
        if ((decls.containsKey("margin-right") || decls.containsKey("margin")) && right != null) {
            pp.indRight = right;
        }
        Float padTop = lengthPt(value(decls, "padding-top"), fontSize, fontSize);
        if (padTop != null) {
            pp.before = (pp.before == null ? 0 : pp.before) + padTop;
        }
        Float padBottom = lengthPt(value(decls, "padding-bottom"), fontSize, fontSize);
        if (padBottom != null) {
            pp.after = (pp.after == null ? 0 : pp.after) + padBottom;
        }
        Float padLeft = lengthPt(value(decls, "padding-left"), fontSize, fontSize);
        if (padLeft != null) {
            pp.indLeft = (pp.indLeft == null ? 0 : pp.indLeft) + padLeft;
        }
        Float padRight = lengthPt(value(decls, "padding-right"), fontSize, fontSize);
        if (padRight != null) {
            pp.indRight = (pp.indRight == null ? 0 : pp.indRight) + padRight;
        }
        String lineHeight = value(decls, "line-height");
        if (lineHeight != null) {
            String lh = lineHeight.strip().toLowerCase(Locale.ROOT);
            if (!lh.equals("normal")) {
                Float number = parseFloat(lh);
                if (number != null && number > 0) {
                    pp.line = number;
                    pp.lineRule = ParaProps.Rule.AUTO;
                } else {
                    Float pt = lengthPt(lh, fontSize, fontSize);
                    if (pt != null && pt > 0) {
                        pp.line = pt;
                        pp.lineRule = ParaProps.Rule.AT_LEAST;
                    }
                }
            }
        }
    }

    private Float marginPt(Map<String, String> decls, float fontSize, String side, String shorthand) {
        String direct = decls.get(side);
        if (direct != null) {
            return lengthPt(direct.strip(), fontSize, fontSize);
        }
        String all = decls.get(shorthand);
        if (all == null) {
            return null;
        }
        String[] parts = all.strip().split("\\s+");
        int index = switch (side) {
            case "margin-top" -> 0;
            case "margin-right" -> parts.length > 1 ? 1 : 0;
            case "margin-bottom" -> parts.length > 2 ? 2 : 0;
            case "margin-left" -> parts.length > 3 ? 3 : parts.length > 1 ? 1 : 0;
            default -> 0;
        };
        return index < parts.length ? lengthPt(parts[index], fontSize, fontSize) : null;
    }

    private Map<String, String> declarations(Element el) {
        Map<String, String> out = new LinkedHashMap<>();
        for (Rule rule : rules) {
            boolean matches;
            try {
                matches = el.is(rule.selector());
            } catch (RuntimeException e) {
                continue;
            }
            if (matches) {
                out.putAll(rule.decls());
            }
        }
        String inline = el.attr("style");
        if (inline != null && !inline.isBlank()) {
            out.putAll(parseDeclarations(inline));
        }
        return out;
    }

    private List<Rule> parseSheet(String css) {
        List<Rule> out = new ArrayList<>();
        String text = css.replaceAll("(?s)/\\*.*?\\*/", " ");
        int i = 0;
        while (i < text.length()) {
            int open = text.indexOf('{', i);
            if (open < 0) {
                break;
            }
            String prelude = text.substring(i, open).strip();
            int semi = prelude.lastIndexOf(';');
            if (prelude.startsWith("@") && semi >= 0) {
                prelude = prelude.substring(semi + 1).strip();
            }
            int close = matchingBrace(text, open);
            if (close < 0) {
                break;
            }
            if (!prelude.isEmpty() && !prelude.startsWith("@")) {
                Map<String, String> decls = parseDeclarations(text.substring(open + 1, close));
                if (!decls.isEmpty()) {
                    for (String selector : prelude.split(",")) {
                        String sel = selector.strip();
                        if (!sel.isEmpty() && !sel.contains("::") && out.size() < 2000) {
                            out.add(new Rule(sel, decls));
                        }
                    }
                }
            }
            i = close + 1;
        }
        return out;
    }

    private static int matchingBrace(String text, int open) {
        int depth = 0;
        for (int i = open; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '{') {
                depth++;
            } else if (c == '}' && --depth == 0) {
                return i;
            }
        }
        return -1;
    }

    private Map<String, String> parseDeclarations(String text) {
        Map<String, String> out = new LinkedHashMap<>();
        for (String part : text.split(";")) {
            int colon = part.indexOf(':');
            if (colon < 0) {
                continue;
            }
            String name = part.substring(0, colon).strip().toLowerCase(Locale.ROOT);
            String value = part.substring(colon + 1).strip();
            if (value.toLowerCase(Locale.ROOT).endsWith("!important")) {
                value = value.substring(0, value.length() - "!important".length()).strip();
            }
            if (!name.isEmpty() && !value.isEmpty()) {
                out.put(name, value);
            }
        }
        return out;
    }

    private static String value(Map<String, String> decls, String name) {
        String v = decls.get(name);
        return v == null || v.isBlank() ? null : v;
    }

    private static String firstValue(Map<String, String> decls, String first, String second) {
        String v = value(decls, first);
        return v != null ? v : value(decls, second);
    }

    private static boolean html(String contentType, byte[] bytes) {
        if (contentType != null) {
            String type = contentType.strip().toLowerCase(Locale.ROOT);
            int semi = type.indexOf(';');
            if (semi >= 0) {
                type = type.substring(0, semi).strip();
            }
            if (type.equals("text/html") || type.equals("application/xhtml+xml") || type.equals("application/html")) {
                return true;
            }
        }
        return sniff(bytes);
    }

    private static boolean sniff(byte[] bytes) {
        String head = new String(bytes, 0, Math.min(bytes.length, 2048), StandardCharsets.UTF_8)
                .stripLeading().toLowerCase(Locale.ROOT);
        if (head.startsWith("\uFEFF")) {
            head = head.substring(1).stripLeading();
        }
        if (head.startsWith("<?xml")) {
            int end = head.indexOf("?>");
            head = end >= 0 ? head.substring(end + 2).stripLeading() : "";
        }
        if (head.startsWith("<!doctype")) {
            int end = head.indexOf('>');
            head = end >= 0 ? head.substring(end + 1).stripLeading() : "";
        }
        return head.startsWith("<html") || head.contains("<html") || head.startsWith("<body")
                || head.startsWith("<p") || head.startsWith("<div") || head.startsWith("<h1")
                || head.startsWith("<table");
    }

    static Color cssColor(String value) {
        if (value == null) {
            return null;
        }
        String v = value.strip().toLowerCase(Locale.ROOT);
        if (v.isEmpty() || v.equals("transparent") || v.equals("inherit") || v.equals("initial")
                || v.equals("currentcolor")) {
            return null;
        }
        Color hex = Colors.hex(v);
        if (hex != null) {
            return hex;
        }
        if (v.startsWith("rgb(") || v.startsWith("rgba(")) {
            int open = v.indexOf('(');
            int close = v.indexOf(')', open);
            if (open >= 0 && close > open) {
                String[] parts = v.substring(open + 1, close).split("[,\\s/]+");
                if (parts.length >= 3) {
                    int[] rgb = new int[3];
                    boolean ok = true;
                    for (int i = 0; i < 3; i++) {
                        rgb[i] = rgbPart(parts[i]);
                        ok &= rgb[i] >= 0;
                    }
                    if (ok) {
                        return new Color(rgb[0], rgb[1], rgb[2]);
                    }
                }
            }
            return null;
        }
        String token = v.split("[\\s,;]+", 2)[0];
        Color named = Colors.preset(token);
        return named != null ? named : Colors.highlight(token);
    }

    private static int rgbPart(String part) {
        String p = part.strip();
        try {
            if (p.endsWith("%")) {
                Float f = parseFloat(p.substring(0, p.length() - 1));
                return f == null ? -1 : Math.max(0, Math.min(255, Math.round(f * 255 / 100f)));
            }
            Float f = parseFloat(p);
            return f == null ? -1 : Math.max(0, Math.min(255, Math.round(f)));
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static Float fontSizePt(String value, float parentSize, float rootSize) {
        String v = value.strip().toLowerCase(Locale.ROOT);
        switch (v) {
            case "xx-small":
                return 7f;
            case "x-small":
                return 7.5f;
            case "small":
                return 0.8f * rootSize;
            case "medium":
                return 12f;
            case "large":
                return 13.5f;
            case "x-large":
                return 18f;
            case "xx-large":
                return 24f;
            case "larger":
                return parentSize * 1.2f;
            case "smaller":
                return parentSize / 1.2f;
            default:
                if (v.endsWith("%")) {
                    Float pct = parseFloat(v.substring(0, v.length() - 1));
                    return pct == null ? null : parentSize * pct / 100f;
                }
                return lengthPt(v, parentSize, rootSize);
        }
    }

    static Float lengthPt(String value, float emSize, float remSize) {
        if (value == null) {
            return null;
        }
        String v = value.strip().toLowerCase(Locale.ROOT).replace("!important", "").strip();
        if (v.isEmpty() || v.equals("auto") || v.equals("none") || v.equals("normal")) {
            return null;
        }
        try {
            if (v.endsWith("rem")) {
                Float n = parseFloat(v.substring(0, v.length() - 3));
                return n == null ? null : n * remSize;
            }
            if (v.endsWith("px")) {
                Float n = parseFloat(v.substring(0, v.length() - 2));
                return n == null ? null : n * 0.75f;
            }
            if (v.endsWith("pt")) {
                return parseFloat(v.substring(0, v.length() - 2));
            }
            if (v.endsWith("em")) {
                Float n = parseFloat(v.substring(0, v.length() - 2));
                return n == null ? null : n * emSize;
            }
            if (v.endsWith("in")) {
                Float n = parseFloat(v.substring(0, v.length() - 2));
                return n == null ? null : n * 72f;
            }
            if (v.endsWith("cm")) {
                Float n = parseFloat(v.substring(0, v.length() - 2));
                return n == null ? null : n * 72f / 2.54f;
            }
            if (v.endsWith("mm")) {
                Float n = parseFloat(v.substring(0, v.length() - 2));
                return n == null ? null : n * 72f / 25.4f;
            }
            if (v.endsWith("%")) {
                return null;
            }
            Float n = parseFloat(v);
            return n != null && n == 0 ? 0f : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static Float parseFloat(String value) {
        try {
            float f = Float.parseFloat(value.strip());
            return Float.isFinite(f) ? f : null;
        } catch (NumberFormatException | NullPointerException e) {
            return null;
        }
    }
}

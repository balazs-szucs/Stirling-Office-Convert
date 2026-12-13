package stirling.software.officeconvert.html;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import stirling.software.officeconvert.fonts.SymbolCodes;
import stirling.software.officeconvert.model.Block;
import stirling.software.officeconvert.model.Inline;
import stirling.software.officeconvert.model.Paragraph;
import stirling.software.officeconvert.model.Picture;
import stirling.software.officeconvert.model.RunStyle;
import stirling.software.officeconvert.model.StyleSheet;
import stirling.software.officeconvert.model.Table;
import stirling.software.officeconvert.sink.Links;
import stirling.software.officeconvert.sink.MediaStore;

/** Paragraphs and tables as flowing HTML: floating pictures and text boxes join the flow next to their paragraph. */
final class HtmlBlocks {

    static final char MARK = '\0';

    // Small repeated pictures (logos, icons) are encoded once
    private static final int CACHED_URI_CHARS = 64 << 10;

    private static final float HALF_PAGE = 297f;

    private static final float CELL_SLACK = 1f;

    private final MediaStore media;
    private final Map<String, String> dataUris = new HashMap<>();
    private StyleSheet styles;
    private int section = -1;
    private boolean relative;
    private PictureFiles files;
    private PdfWebFonts fonts;
    private float cellRoom = Float.NaN;

    interface PictureFiles {
        String source(Picture.MediaRef ref) throws IOException;
    }

    HtmlBlocks(MediaStore media) {
        this.media = media;
    }

    void styles(StyleSheet styles) {
        this.styles = styles;
    }

    void pictureFiles(PictureFiles files) {
        this.files = files;
    }

    void fonts(PdfWebFonts fonts) {
        this.fonts = fonts;
    }

    void relativeSizes(boolean on) {
        this.relative = on;
    }

    static String styleClass(String id) {
        StringBuilder sb = new StringBuilder(id.length() + 2);
        appendStyleClass(sb, id);
        return sb.toString();
    }

    static void appendStyleClass(StringBuilder sb, String id) {
        sb.append("s-");
        for (int i = 0; i < id.length(); i++) {
            char c = id.charAt(i);
            if (c >= 'A' && c <= 'Z' || c >= 'a' && c <= 'z' || c >= '0' && c <= '9' || c == '_' || c == '-') {
                sb.append(c);
            }
        }
    }

    void paragraph(StringBuilder sb, Paragraph p, int section) throws IOException {
        int was = this.section;
        this.section = section;
        try {
            paragraph(sb, p);
        } finally {
            this.section = was;
        }
    }

    void paragraph(StringBuilder sb, Paragraph p) throws IOException {
        List<Inline> before = new ArrayList<>();
        List<Inline> after = new ArrayList<>();
        for (Inline in : p.inlines) {
            if (floating(in)) {
                (below(in, p) ? after : before).add(in);
            }
        }
        boolean pageTop = true;
        for (Inline in : before) {
            if (takesRoom(in)) {
                pageTop = false;
                break;
            }
        }
        final boolean atPageTop = pageTop;
        List<Inline.Shape> shapes = section < 0 ? List.of()
                : shapes(p).stream().filter(sh -> atPageTop || !fromPageTop(p, sh)).toList();
        int drawingSection = section;
        section = -1;
        floats(sb, before);
        String tag = tag(p.style);
        sb.append('<').append(tag);
        if (p.bookmark != null) {
            sb.append(" id=\"");
            HtmlText.escape(sb, p.bookmark);
            sb.append('"');
        }
        if (!"Normal".equals(p.style)) {
            sb.append(" class=\"");
            appendStyleClass(sb, p.style);
            sb.append('"');
        }
        if (p.bidi) {
            sb.append(" dir=\"rtl\"");
        }
        boolean gaps = justified(p);
        Paragraph.TabStop rightTab = rightTab(p);
        int styleStart = sb.length();
        sb.append(" style=\"");
        int cssStart = sb.length();
        paragraphCss(sb, p, base(p).size());
        if (columnBreak(p)) {
            sb.append("break-after:column;");
        }
        if (!shapes.isEmpty()) {
            sb.append("position:relative;");
        }
        if (rightTab != null) {
            sb.append("display:flex;align-items:baseline;");
        }
        if (sb.length() == cssStart) {
            sb.setLength(styleStart);
        } else {
            sb.append('"');
        }
        sb.append('>');
        if (!shapes.isEmpty()) {
            List<Inline.Shape> placed = shapes.stream().filter(sh -> !fromPageTop(p, sh)).toList();
            List<Inline.Shape> paged = shapes.stream().filter(sh -> fromPageTop(p, sh)).toList();
            if (!placed.isEmpty()) {
                drawing(sb, p, placed, drawingSection, false);
            }
            if (!paged.isEmpty()) {
                drawing(sb, p, paged, drawingSection, true);
            }
        }
        if (p.list != null) {
            sb.append("<span class=\"marker\">").append(MARK).append('L').append(p.list.numId()).append(':')
                    .append(p.list.level()).append(MARK).append("</span>");
        }
        int start = sb.length();
        int tab = runs(sb, p, base(p), gaps);
        if (rightTab != null) {
            leader(sb, start, tab, rightTab.leader());
        }
        if (sb.length() == start && p.list == null) {
            sb.append("<br>");
        }
        sb.append("</").append(tag).append(">\n");
        floats(sb, after);
    }

    private static Paragraph.TabStop rightTab(Paragraph p) {
        if (p.tabs.isEmpty() || p.bidi || p.inlines.stream().noneMatch(in -> in instanceof Inline.Tab)) {
            return null;
        }
        Paragraph.TabStop last = null;
        for (Paragraph.TabStop t : p.tabs) {
            if (last == null || t.pos() > last.pos()) {
                last = t;
            }
        }
        return last.kind() == Paragraph.TabStop.Kind.RIGHT ? last : null;
    }

    private static void leader(StringBuilder sb, int start, int tab, char leader) {
        if (tab < start) {
            return;
        }
        String head = sb.substring(start, tab);
        String tail = sb.substring(tab + 1);
        String line = switch (leader) {
            case '.' -> "border-bottom:1pt dotted;";
            case '-' -> "border-bottom:1pt dashed;";
            case '_' -> "border-bottom:0.75pt solid;";
            default -> "";
        };
        sb.setLength(start);
        sb.append("<span>").append(head).append("</span><span style=\"flex:1;min-width:6pt;margin:0 2pt;")
                .append(line).append("\"></span><span>").append(tail).append("</span>");
    }

    private RunStyle base(Paragraph p) {
        return styles.get(p.style).run();
    }

    private static String tag(String style) {
        if (style.length() == 8 && style.startsWith("Heading") && style.charAt(7) >= '1' && style.charAt(7) <= '6') {
            return "h" + style.charAt(7);
        }
        return "Title".equals(style) ? "h1" : "p";
    }

    private void paragraphCss(StringBuilder sb, Paragraph p, float textSize) {
        if (p.align != Paragraph.Align.LEFT) {
            sb.append("text-align:").append(p.align.name().toLowerCase(java.util.Locale.ROOT)).append(';');
        }
        length(sb, "margin-left", p.indentLeft);
        length(sb, "margin-right", indentRight(p));
        length(sb, "text-indent", p.indentFirst);
        length(sb, "margin-top", p.spaceBefore);
        length(sb, "margin-bottom", p.spaceAfter);
        if (relative) {
            if (p.lineRule == Paragraph.LineRule.EXACT && p.lineHeight > 0 && textSize > 0) {
                sb.append("line-height:");
                HtmlText.ratio(sb, Math.clamp(p.lineHeight / textSize, 1f, 2f));
                sb.append(';');
            }
        } else if (p.lineRule != Paragraph.LineRule.AUTO && p.lineHeight > 0) {
            sb.append(p.lineRule == Paragraph.LineRule.EXACT ? "line-height:" : "min-height:");
            HtmlText.pt(sb, p.lineHeight);
            sb.append(';');
        }
        if (p.shading >= 0) {
            sb.append("background-color:");
            HtmlText.hex(sb, p.shading);
            sb.append(';');
        }
        if (p.borderBottom > 0) {
            sb.append("border-bottom:");
            HtmlText.pt(sb, p.borderBottom);
            sb.append(" solid ");
            HtmlText.hex(sb, p.borderBottomRgb);
            sb.append(';');
        }
        if (p.pageBreakBefore) {
            sb.append("break-before:page;");
        }
    }

    private float indentRight(Paragraph p) {
        if (Float.isNaN(cellRoom) || p.textWidth <= 0) {
            return p.indentRight;
        }
        float missing = p.indentLeft + Math.max(0, p.indentFirst) + p.indentRight + p.textWidth + CELL_SLACK - cellRoom;
        return missing > 0 ? p.indentRight - missing : p.indentRight;
    }

    private static void length(StringBuilder sb, String name, float v) {
        if (Math.abs(v) >= 0.05f) {
            sb.append(name).append(':');
            HtmlText.pt(sb, v);
            sb.append(';');
        }
    }

    private int runs(StringBuilder sb, Paragraph p, RunStyle base, boolean gaps) throws IOException {
        int lastTab = -1;
        List<Inline> list = p.inlines;
        for (int i = 0; i < list.size(); i++) {
            Inline in = list.get(i);
            switch (in) {
                case Inline.Text t -> {
                    String first = SymbolCodes.plain(t.text(), t.style() == null ? null : t.style().font());
                    StringBuilder text = null;
                    while (i + 1 < list.size() && list.get(i + 1) instanceof Inline.Text n
                            && Objects.equals(n.style(), t.style()) && Objects.equals(n.link(), t.link())
                            && n.anchorPage() == t.anchorPage()) {
                        if (text == null) {
                            text = new StringBuilder(first);
                        }
                        text.append(SymbolCodes.plain(n.text(), n.style() == null ? null : n.style().font()));
                        i++;
                    }
                    run(sb, text == null ? first : text.toString(), t.style(), base, Links.target(t));
                }
                case Inline.Tab tab -> {
                    lastTab = gaps ? -1 : sb.length();
                    sb.append(gaps ? ' ' : '\t');
                }
                case Inline.Break br -> sb.append("<br>");
                case Inline.PageBreak br -> sb.append("<br class=\"page-break\">");
                case Inline.Image im -> {
                    if (!floating(in)) {
                        image(sb, im.picture(), true);
                    }
                }
                case Inline.FootnoteRef ref -> {
                    sb.append("<sup><a class=\"footnote-ref\" href=\"#fn-").append(ref.id())
                            .append("\" id=\"fnref-").append(ref.id()).append("\">");
                    HtmlText.escape(sb, ref.marker() == null ? "" : ref.marker());
                    sb.append("</a></sup>");
                }
                case Inline.FootnoteMark mark -> {
                    sb.append("<sup>");
                    HtmlText.escape(sb, mark.marker() == null ? "" : mark.marker());
                    sb.append("</sup> ");
                }
                default -> { }
            }
        }
        return lastTab;
    }

    private static List<Inline.Shape> shapes(Paragraph p) {
        List<Inline.Shape> out = new ArrayList<>();
        boolean pageTop = p.bookmark != null && p.bookmark.startsWith(Links.PAGE_PREFIX);
        for (Inline in : p.inlines) {
            if (in instanceof Inline.Shape s && s.width() > 0 && s.height() > 0
                    && (s.rgb() >= 0 || s.lineRgb() >= 0 && s.lineWidth() > 0)
                    && (s.fromParagraph() || !Float.isNaN(p.sourceTop) || pageTop)) {
                out.add(s);
            }
        }
        return out;
    }

    private static boolean takesRoom(Inline in) {
        if (in instanceof Inline.Image im) {
            return im.picture().wrap != Picture.Wrap.SQUARE && !im.picture().backdrop;
        }
        return in instanceof Inline.TextBox box && hasText(box.paragraphs());
    }

    private static boolean fromPageTop(Paragraph p, Inline.Shape s) {
        return !s.fromParagraph() && Float.isNaN(p.sourceTop);
    }

    static boolean columnBreak(Paragraph p) {
        for (Inline in : p.inlines) {
            if (in instanceof Inline.ColumnBreak) {
                return true;
            }
        }
        return false;
    }

    static boolean justified(Paragraph p) {
        if (p.align != Paragraph.Align.JUSTIFY) {
            return false;
        }
        for (Paragraph.TabStop t : p.tabs) {
            if (t.leader() != 0 && t.leader() != ' ') {
                return false;
            }
        }
        for (Inline in : p.inlines) {
            if (in instanceof Inline.Tab) {
                return true;
            }
        }
        return false;
    }

    private static void drawing(StringBuilder sb, Paragraph p, List<Inline.Shape> shapes, int section, boolean paged) {
        float left = Float.MAX_VALUE;
        float top = Float.MAX_VALUE;
        float right = -Float.MAX_VALUE;
        float bottom = -Float.MAX_VALUE;
        for (Inline.Shape s : shapes) {
            float pad = s.lineRgb() >= 0 ? s.lineWidth() / 2 : 0;
            float y = paged ? s.y() : top(p, s);
            left = Math.min(left, s.x() - pad);
            top = Math.min(top, y - pad);
            right = Math.max(right, s.x() + s.width() + pad);
            bottom = Math.max(bottom, y + s.height() + pad);
        }
        float w = right - left;
        float h = bottom - top;
        sb.append("<svg class=\"drawing\" aria-hidden=\"true\" viewBox=\"0 0 ");
        appendNum(sb, w);
        sb.append(' ');
        appendNum(sb, h);
        sb.append("\" style=\"left:").append(MARK).append('X').append(section).append(':').append(left).append(':')
                .append(p.indentLeft).append(MARK).append(";top:");
        if (paged) {
            sb.append(MARK).append('Y').append(section).append(':').append(top - Math.max(0, p.spaceBefore)).append(MARK);
        } else {
            HtmlText.pt(sb, top);
        }
        sb.append(";width:");
        HtmlText.pt(sb, w);
        sb.append(";height:");
        HtmlText.pt(sb, h);
        sb.append("\">");
        for (Inline.Shape s : shapes) {
            float x = s.x() - left;
            float y = (paged ? s.y() : top(p, s)) - top;
            if (s.ellipse()) {
                sb.append("<ellipse cx=\"");
                appendNum(sb, x + s.width() / 2);
                sb.append("\" cy=\"");
                appendNum(sb, y + s.height() / 2);
                sb.append("\" rx=\"");
                appendNum(sb, s.width() / 2);
                sb.append("\" ry=\"");
                appendNum(sb, s.height() / 2);
                sb.append('"');
            } else {
                sb.append("<rect x=\"");
                appendNum(sb, x);
                sb.append("\" y=\"");
                appendNum(sb, y);
                sb.append("\" width=\"");
                appendNum(sb, s.width());
                sb.append("\" height=\"");
                appendNum(sb, s.height());
                sb.append('"');
                if (s.rounded()) {
                    sb.append(" rx=\"");
                    appendNum(sb, Math.min(6, Math.min(s.width(), s.height()) / 2));
                    sb.append('"');
                }
            }
            sb.append(" fill=\"");
            if (s.rgb() >= 0) {
                HtmlText.hex(sb, s.rgb());
            } else {
                sb.append("none");
            }
            sb.append('"');
            if (s.lineRgb() >= 0 && s.lineWidth() > 0) {
                sb.append(" stroke=\"");
                HtmlText.hex(sb, s.lineRgb());
                sb.append("\" stroke-width=\"");
                appendNum(sb, s.lineWidth());
                sb.append('"');
            }
            sb.append("/>");
        }
        sb.append("</svg>");
    }

    private static float top(Paragraph p, Inline.Shape s) {
        return s.fromParagraph() ? s.y() - Math.max(0, p.spaceBefore) : s.y() - p.sourceTop;
    }

    private static void appendNum(StringBuilder sb, float v) {
        HtmlText.number(sb, v);
    }

    private void run(StringBuilder sb, String text, RunStyle s, RunStyle base, String href) {
        if (text.isEmpty()) {
            return;
        }
        boolean link = href != null;
        boolean styled = false;
        boolean bold = false;
        boolean italic = false;
        boolean underline = false;
        boolean strike = false;
        boolean sup = false;
        boolean sub = false;
        if (link) {
            sb.append("<a href=\"");
            HtmlText.escape(sb, href);
            sb.append("\">");
        }
        if (s != null) {
            int spanStart = sb.length();
            sb.append("<span style=\"");
            int cssStart = sb.length();
            HtmlText.appendDiff(sb, s, base, relative);
            if (sb.length() == cssStart) {
                sb.setLength(spanStart);
            } else {
                sb.append("\">");
                styled = true;
            }
            bold = s.bold() && !base.bold();
            if (bold) {
                sb.append("<b>");
            }
            italic = s.italic() && !base.italic();
            if (italic) {
                sb.append("<i>");
            }
            underline = s.underline() && href == null;
            if (underline) {
                sb.append("<u>");
            }
            strike = s.strike();
            if (strike) {
                sb.append("<s>");
            }
            sup = s.vertAlign() > 0;
            if (sup) {
                sb.append("<sup>");
            }
            sub = s.vertAlign() < 0;
            if (sub) {
                sb.append("<sub>");
            }
        }
        if (fonts != null) {
            RunStyle look = s != null ? s : base;
            fonts.use(look.font() != null ? look.font() : base.font(), look.bold(), look.italic(), text);
        }
        HtmlText.escape(sb, text);
        if (sub) {
            sb.append("</sub>");
        }
        if (sup) {
            sb.append("</sup>");
        }
        if (strike) {
            sb.append("</s>");
        }
        if (underline) {
            sb.append("</u>");
        }
        if (italic) {
            sb.append("</i>");
        }
        if (bold) {
            sb.append("</b>");
        }
        if (styled) {
            sb.append("</span>");
        }
        if (link) {
            sb.append("</a>");
        }
    }

    private static boolean floating(Inline in) {
        if (in instanceof Inline.Image im) {
            return im.picture().wrap != Picture.Wrap.INLINE;
        }
        return in instanceof Inline.TextBox;
    }

    private static boolean below(Inline in, Paragraph p) {
        if (Float.isNaN(p.sourceBottom)) {
            return false;
        }
        if (in instanceof Inline.TextBox t) {
            return t.y() >= p.sourceBottom;
        }
        return in instanceof Inline.Image im && !im.picture().fromParagraph && im.picture().y >= p.sourceBottom;
    }

    private void floats(StringBuilder sb, List<Inline> inlines) throws IOException {
        for (Inline in : inlines) {
            if (in instanceof Inline.Image im && im.picture().wrap == Picture.Wrap.SQUARE && !im.picture().backdrop) {
                // Text wraps a picture in the PDF, so it floats on the side of the page it sat on
                boolean right = im.picture().x + im.picture().width / 2 > HALF_PAGE;
                sb.append(right ? "<div class=\"float-right\">" : "<div class=\"float-left\">");
                image(sb, im.picture(), false);
                words(sb, im.picture());
                sb.append("</div>\n");
            } else if (in instanceof Inline.Image im && !im.picture().backdrop) {
                sb.append("<p class=\"figure\">");
                image(sb, im.picture(), false);
                words(sb, im.picture());
                sb.append("</p>\n");
            } else if (in instanceof Inline.TextBox box && hasText(box.paragraphs())) {
                sb.append("<div class=\"box\"");
                int styleStart = sb.length();
                sb.append(" style=\"");
                int cssStart = sb.length();
                if (box.fillRgb() >= 0) {
                    sb.append("background-color:");
                    HtmlText.hex(sb, box.fillRgb());
                    sb.append(';');
                }
                if (box.lineRgb() >= 0 && box.lineWidth() > 0) {
                    sb.append("border:");
                    HtmlText.pt(sb, box.lineWidth());
                    sb.append(" solid ");
                    HtmlText.hex(sb, box.lineRgb());
                    sb.append(';');
                }
                if (box.rounded()) {
                    sb.append("border-radius:6pt;");
                }
                if (sb.length() == cssStart) {
                    sb.setLength(styleStart);
                } else {
                    sb.append('"');
                }
                sb.append(">\n");
                for (Paragraph bp : box.paragraphs()) {
                    paragraph(sb, bp);
                }
                sb.append("</div>\n");
            }
        }
    }

    private static void words(StringBuilder sb, Picture pic) {
        String text = pic.description == null ? "" : pic.description.strip();
        if (text.isEmpty()) {
            return;
        }
        int lines = 1;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\n' || c == '\r') {
                lines++;
                if (c == '\r' && i + 1 < text.length() && text.charAt(i + 1) == '\n') {
                    i++;
                }
            }
        }
        float size = Math.max(4, Math.min(14, pic.height / Math.max(1, lines) / 1.15f));
        sb.append("<span class=\"picture-text\" aria-hidden=\"true\" style=\"width:");
        HtmlText.pt(sb, pic.width);
        sb.append(";height:");
        HtmlText.pt(sb, pic.height);
        sb.append(";font-size:");
        HtmlText.pt(sb, size);
        sb.append("\">");
        HtmlText.escape(sb, text);
        sb.append("</span>");
    }

    private static boolean hasText(List<Paragraph> paragraphs) {
        for (Paragraph p : paragraphs) {
            for (Inline in : p.inlines) {
                if (in instanceof Inline.Text t && !t.text().isBlank() || in instanceof Inline.Image) {
                    return true;
                }
            }
        }
        return false;
    }

    private void image(StringBuilder sb, Picture pic, boolean inline) throws IOException {
        Picture.MediaRef ref = media.shaped(pic);
        String uri = files != null ? files.source(ref) : dataUris.get(ref.name());
        if (uri == null) {
            uri = "data:" + ref.contentType() + ";base64," + Base64.getEncoder().encodeToString(media.bytes(ref));
            if (uri.length() <= CACHED_URI_CHARS) {
                dataUris.put(ref.name(), uri);
            }
        }
        sb.append("<img src=\"").append(uri).append("\" alt=\"");
        HtmlText.escape(sb, pic.description == null ? "" : pic.description);
        sb.append("\" style=\"width:");
        HtmlText.pt(sb, pic.width);
        sb.append(";height:");
        HtmlText.pt(sb, pic.height);
        if (inline && Math.abs(pic.baselineShift) >= 0.5f) {
            sb.append(";vertical-align:");
            HtmlText.pt(sb, -pic.baselineShift);
        }
        sb.append("\">");
    }

    void table(StringBuilder sb, Table t) throws IOException {
        float width = 0;
        for (float w : t.columnWidths) {
            width += w;
        }
        sb.append("<table");
        if (t.rightToLeft) {
            sb.append(" dir=\"rtl\"");
        }
        sb.append(" style=\"width:");
        HtmlText.pt(sb, width);
        sb.append(';');
        length(sb, "margin-left", t.indent);
        if (t.pageBreakBefore) {
            sb.append("break-before:page;");
        }
        sb.append("\"><colgroup>");
        for (float w : t.columnWidths) {
            sb.append("<col style=\"width:");
            HtmlText.pt(sb, w);
            sb.append("\">");
        }
        sb.append("</colgroup>\n");
        for (int r = 0; r < t.rows.size(); r++) {
            Table.Row row = t.rows.get(r);
            sb.append("<tr");
            if (row.height > 0) {
                sb.append(" style=\"height:");
                HtmlText.pt(sb, row.height);
                sb.append('"');
            }
            sb.append('>');
            int col = 0;
            for (Table.Cell cell : row.cells) {
                if (cell.vMerge != 2) {
                    cell(sb, t, r, col, cell, row.header);
                }
                col += Math.max(1, cell.gridSpan);
            }
            sb.append("</tr>\n");
        }
        sb.append("</table>\n");
    }

    private void cell(StringBuilder sb, Table t, int r, int col, Table.Cell cell, boolean header) throws IOException {
        String tag = header ? "th" : "td";
        sb.append('<').append(tag);
        if (cell.gridSpan > 1) {
            sb.append(" colspan=\"").append(cell.gridSpan).append('"');
        }
        int span = cell.vMerge == 1 ? t.rowSpan(r, col) : 1;
        if (span > 1) {
            sb.append(" rowspan=\"").append(span).append('"');
        }
        sb.append(" style=\"");
        border(sb, "top", cell.top);
        border(sb, "bottom", cell.bottom);
        border(sb, "left", cell.left);
        border(sb, "right", cell.right);
        if (cell.shading >= 0) {
            sb.append("background-color:");
            HtmlText.hex(sb, cell.shading);
            sb.append(';');
        }
        if (cell.vAlign != Table.VAlign.TOP) {
            sb.append("vertical-align:").append(cell.vAlign == Table.VAlign.CENTER ? "middle" : "bottom").append(';');
        }
        sb.append("padding:0 ");
        HtmlText.pt(sb, t.cellMarginRight);
        sb.append(" 0 ");
        HtmlText.pt(sb, t.cellMarginLeft);
        sb.append("\">");
        float was = cellRoom;
        cellRoom = room(t, col, cell);
        try {
            for (Block b : cell.blocks()) {
                switch (b) {
                    case Paragraph p -> paragraph(sb, p);
                    case Table nested -> table(sb, nested);
                }
            }
        } finally {
            cellRoom = was;
        }
        sb.append("</").append(tag).append('>');
    }

    private static float room(Table t, int col, Table.Cell cell) {
        int end = Math.min(t.columnWidths.size(), col + Math.max(1, cell.gridSpan));
        if (col >= end) {
            return Float.NaN;
        }
        float width = 0;
        for (int i = col; i < end; i++) {
            width += t.columnWidths.get(i);
        }
        return width - t.cellMarginLeft - t.cellMarginRight - (cell.left.width() + cell.right.width()) / 2f;
    }

    private static void border(StringBuilder sb, String side, Table.Border b) {
        if (b != null && b.visible()) {
            sb.append("border-").append(side).append(':');
            HtmlText.pt(sb, b.width());
            sb.append(" solid ");
            HtmlText.hex(sb, b.rgb());
            sb.append(';');
        }
    }
}

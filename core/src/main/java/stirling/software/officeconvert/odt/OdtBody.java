package stirling.software.officeconvert.odt;

import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import stirling.software.officeconvert.model.Inline;
import stirling.software.officeconvert.model.Paragraph;
import stirling.software.officeconvert.model.RunStyle;
import stirling.software.officeconvert.model.StyleSheet;
import stirling.software.officeconvert.sink.Borders;
import stirling.software.officeconvert.sink.Links;
import stirling.software.officeconvert.sink.NoteHold;

final class OdtBody {

    private static final int MAX_TABS = 64;

    private static final float JUSTIFY_ROOM = 3f;

    enum Place {
        FLOW,
        NESTED,
        NOTE
    }

    private final OdtStyles styles;
    private final StyleSheet sheet;
    private final OdtFrames frames;
    private final NoteHold notes;
    private final OdtLists lists;
    private final OdtTables tables;
    private FontUse fontUse = (font, bold, italic, text, optional) -> { };

    // Interned style names keyed by the exact inputs that serialise them, so a
    // repeated signature resolves without rebuilding its props string. A miss
    // still goes through OdtStyles at the same point in the stream, so style
    // names and first-seen order are unchanged. "Own" (first-in-section)
    // paragraphs bypass paraStyles: settle() mutates those definitions.
    private final Map<SpanKey, String> spanStyles = new HashMap<>();
    private final Map<ParaKey, String> paraStyles = new HashMap<>();

    // Past this many distinct signatures, stop memoising (still resolve via
    // OdtStyles per span, as before) so pathological all-distinct documents
    // do not retain a key per paragraph/span for the whole conversion.
    private static final int MAX_CACHED_STYLES = 16384;

    private record SpanKey(RunStyle style, RunStyle base) {}

    private record ParaKey(String styleId, Place place, RunStyle base, boolean styleKeepNext,
            Paragraph.Align align, boolean bidi, boolean hasList, float indentLeft, float indentRight,
            float indentFirst, float spaceBefore, float spaceAfter, float lineHeight,
            Paragraph.LineRule lineRule, boolean pageBreakBefore, boolean keepNext,
            boolean noHangingPunctuation, int shading, float borderBottom, int borderBottomRgb,
            boolean hasBreak, boolean hasColumnBreak, RunStyle markStyle,
            List<Paragraph.TabStop> tabs) {}

    private static final String DIGITS = "0123456789";

    interface FontUse {
        void use(String font, boolean bold, boolean italic, String text, boolean optional);
    }

    OdtBody(OdtStyles styles, StyleSheet sheet, OdtMedia media, NoteHold notes, OdtLists lists) {
        this.styles = styles;
        this.sheet = sheet;
        this.notes = notes;
        this.lists = lists;
        this.frames = new OdtFrames(styles, media, this);
        this.tables = new OdtTables(styles, this);
    }

    void fontUse(FontUse use) {
        fontUse = use;
    }

    OdtTables tables() {
        return tables;
    }

    static String styleName(String id) {
        if (id.startsWith("Heading")) {
            return "Heading_20_" + id.substring(7);
        }
        return switch (id) {
            case "Normal" -> "Standard";
            case "ListParagraph" -> "List_20_Paragraph";
            default -> id.replaceAll("[^A-Za-z0-9_]", "_");
        };
    }

    String paragraph(StringBuilder sb, Paragraph p, Place place, boolean own) throws IOException {
        int cut = place == Place.FLOW ? p.inlines.indexOf(new Inline.PageBreak()) : -1;
        String name = written(sb, p, cut < 0 ? p.inlines : p.inlines.subList(0, cut), place, own);
        if (cut >= 0) {
            paragraph(sb, rest(p, cut), place, false);
        }
        return name;
    }

    private String written(StringBuilder sb, Paragraph p, List<Inline> inlines, Place place, boolean own) throws IOException {
        StyleSheet.Style style = sheet.get(p.style);
        RunStyle base = style.run();
        if (place == Place.FLOW) {
            if (p.list != null) {
                lists.item(sb, p.list.numId(), p.list.level());
            } else {
                lists.close(sb);
            }
        }
        String parent = place == Place.NOTE && "Normal".equals(p.style) ? "Footnote" : styleName(p.style);
        String name;
        if (own) {
            String inner = paragraphProps(p, style, place) + markProps(p, base);
            name = styles.own("paragraph", parent, inner);
        } else {
            ParaKey key = paraKey(p, style, base, place);
            name = paraStyles.get(key);
            if (name == null) {
                String inner = paragraphProps(p, style, place) + markProps(p, base);
                name = styles.get("paragraph", parent, inner);
                if (paraStyles.size() < MAX_CACHED_STYLES) {
                    paraStyles.put(key, name);
                }
            }
        }
        int outline = place == Place.FLOW ? style.outlineLevel() : -1;
        if (outline >= 0) {
            sb.append("<text:h text:style-name=\"").append(name).append("\" text:outline-level=\"")
                    .append(Math.min(10, outline + 1)).append("\">");
        } else {
            sb.append("<text:p text:style-name=\"").append(name).append("\">");
        }
        if (p.bookmark != null) {
            sb.append("<text:bookmark text:name=\"").append(OdtXml.esc(p.bookmark)).append("\"/>");
        }
        inlines(sb, inlines, base);
        sb.append(outline >= 0 ? "</text:h>" : "</text:p>");
        return own ? name : null;
    }

    // Every field paragraphProps/markProps read, plus the inline-shape flags
    // they scan for. Extra fields only split entries (a miss re-serialises and
    // OdtStyles returns the same name); a missing field would be a wrong hit.
    private static ParaKey paraKey(Paragraph p, StyleSheet.Style style, RunStyle base, Place place) {
        boolean hasBreak = false;
        boolean hasColumnBreak = false;
        boolean hasText = false;
        for (Inline in : p.inlines) {
            if (in instanceof Inline.Break) {
                hasBreak = true;
            } else if (in instanceof Inline.ColumnBreak) {
                hasColumnBreak = true;
            }
            if (in instanceof Inline.Text || in instanceof Inline.Tab || in instanceof Inline.PageNumber
                    || in instanceof Inline.FootnoteRef) {
                hasText = true;
            }
        }
        List<Paragraph.TabStop> tabs = p.tabs.isEmpty() ? List.of()
                : List.copyOf(p.tabs.subList(0, Math.min(p.tabs.size(), MAX_TABS)));
        // Normalised to the values paragraphProps/markProps actually emit, so
        // paragraphs differing only in inert fields still share one entry.
        RunStyle mark = p.markStyle != null && !hasText ? p.markStyle : null;
        float lineHeight = p.lineRule == Paragraph.LineRule.AUTO ? 0f : Math.max(1f, p.lineHeight);
        return new ParaKey(p.style, place, base, style.keepNext(), p.align, p.bidi, p.list != null,
                p.indentLeft, p.indentRight, p.indentFirst, clamp(p.spaceBefore), clamp(p.spaceAfter), lineHeight,
                p.lineRule, p.pageBreakBefore, p.keepNext, p.noHangingPunctuation,
                p.shading >= 0 ? p.shading : -1, p.borderBottom > 0 ? p.borderBottom : 0f,
                p.borderBottom > 0 ? p.borderBottomRgb : 0,
                p.align == Paragraph.Align.JUSTIFY && hasBreak, hasColumnBreak, mark, tabs);
    }

    private static Paragraph rest(Paragraph p, int cut) {
        Paragraph r = new Paragraph();
        r.inlines.addAll(p.inlines.subList(cut + 1, p.inlines.size()));
        r.tabs.addAll(p.tabs);
        r.style = p.style;
        r.align = p.align;
        r.indentLeft = p.indentLeft;
        r.indentRight = p.indentRight;
        r.spaceAfter = p.spaceAfter;
        r.lineHeight = p.lineHeight;
        r.lineRule = p.lineRule;
        r.bidi = p.bidi;
        r.noHangingPunctuation = p.noHangingPunctuation;
        r.shading = p.shading;
        r.borderBottom = p.borderBottom;
        r.borderBottomRgb = p.borderBottomRgb;
        r.markStyle = p.markStyle;
        r.pageBreakBefore = true;
        return r;
    }

    private String paragraphProps(Paragraph p, StyleSheet.Style style, Place place) {
        StringBuilder a = new StringBuilder();
        float physicalRight = p.indentRight - (p.align == Paragraph.Align.JUSTIFY && hasBreak(p) ? JUSTIFY_ROOM : 0);
        float left = p.bidi ? physicalRight : p.indentLeft;
        float right = p.bidi ? p.indentLeft : physicalRight;
        if (left != 0 || p.list != null) {
            a.append(" fo:margin-left=\"").append(OdtXml.pt(left)).append('"');
        }
        if (right != 0) {
            a.append(" fo:margin-right=\"").append(OdtXml.pt(right)).append('"');
        }
        if (p.indentFirst != 0 || p.list != null) {
            a.append(" fo:text-indent=\"").append(OdtXml.pt(p.indentFirst)).append('"');
        }
        a.append(" fo:margin-top=\"").append(OdtXml.pt(clamp(p.spaceBefore))).append("\" fo:margin-bottom=\"")
                .append(OdtXml.pt(clamp(p.spaceAfter))).append('"');
        switch (p.lineRule) {
            case EXACT -> a.append(" fo:line-height=\"").append(OdtXml.pt(Math.max(1f, p.lineHeight))).append('"');
            case AT_LEAST -> a.append(" style:line-height-at-least=\"").append(OdtXml.pt(Math.max(1f, p.lineHeight))).append('"');
            default -> a.append(" fo:line-height=\"100%\"");
        }
        String align = switch (p.align) {
            case CENTER -> "center";
            case RIGHT -> p.bidi ? "start" : "end";
            case JUSTIFY -> "justify";
            default -> p.bidi ? "end" : "start";
        };
        a.append(" fo:text-align=\"").append(align).append('"');
        if (p.align == Paragraph.Align.JUSTIFY) {
            a.append(" fo:text-align-last=\"start\" loext:word-spacing-minimum=\"75%\"");
        }
        if (p.bidi) {
            a.append(" style:writing-mode=\"rl-tb\"");
        }
        if (p.noHangingPunctuation) {
            a.append(" style:punctuation-wrap=\"simple\"");
        }
        if (p.pageBreakBefore) {
            a.append(" fo:break-before=\"page\"");
        }
        if (!p.inlines.isEmpty() && p.inlines.stream().anyMatch(in -> in instanceof Inline.ColumnBreak)) {
            a.append(" fo:break-after=\"column\"");
        }
        if (p.keepNext) {
            a.append(" fo:keep-with-next=\"always\"");
        } else if (style.keepNext() && place == Place.FLOW) {
            a.append(" fo:keep-with-next=\"auto\" fo:keep-together=\"auto\"");
        }
        if (p.shading >= 0) {
            a.append(" fo:background-color=\"").append(OdtXml.colour(p.shading)).append('"');
        }
        if (p.borderBottom > 0) {
            a.append(" fo:border-bottom=\"").append(OdtXml.pt(Borders.width(p.borderBottom))).append(" solid ")
                    .append(OdtXml.colour(p.borderBottomRgb)).append("\" fo:padding-bottom=\"1pt\"");
        }
        String tabs = tabStops(p);
        return tabs.isEmpty() ? "<style:paragraph-properties" + a + "/>"
                : "<style:paragraph-properties" + a + ">" + tabs + "</style:paragraph-properties>";
    }

    private static String tabStops(Paragraph p) {
        if (p.tabs.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder("<style:tab-stops>");
        for (Paragraph.TabStop t : p.tabs.subList(0, Math.min(p.tabs.size(), MAX_TABS))) {
            sb.append("<style:tab-stop style:position=\"").append(OdtXml.pt(t.pos() - p.indentLeft)).append('"');
            switch (t.kind()) {
                case CENTER -> sb.append(" style:type=\"center\"");
                case RIGHT -> sb.append(" style:type=\"right\"");
                case DECIMAL -> sb.append(" style:type=\"char\" style:char=\".\"");
                default -> { }
            }
            if (t.leader() != 0) {
                String leader = switch (t.leader()) {
                    case '_' -> "solid";
                    case '-' -> "dash";
                    default -> "dotted";
                };
                String text = t.leader() == '_' || t.leader() == '-' ? String.valueOf(t.leader())
                        : t.leader() == '\u00B7' ? "\u00B7" : ".";
                sb.append(" style:leader-style=\"").append(leader).append("\" style:leader-text=\"").append(text).append('"');
            }
            sb.append("/>");
        }
        return sb.append("</style:tab-stops>").toString();
    }

    private String markProps(Paragraph p, RunStyle base) {
        if (p.markStyle == null || hasText(p)) {
            return "";
        }
        String t = OdtProps.text(p.markStyle, base, styles.fonts);
        return t.isEmpty() ? "" : "<style:text-properties" + t + "/>";
    }

    private static boolean hasText(Paragraph p) {
        for (Inline in : p.inlines) {
            if (in instanceof Inline.Text || in instanceof Inline.Tab || in instanceof Inline.PageNumber
                    || in instanceof Inline.FootnoteRef) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasBreak(Paragraph p) {
        for (Inline in : p.inlines) {
            if (in instanceof Inline.Break) {
                return true;
            }
        }
        return false;
    }

    private static float clamp(float pt) {
        return Math.max(0, Math.min(1584, pt));
    }

    private void inlines(StringBuilder sb, List<Inline> inlines, RunStyle base) throws IOException {
        OdtText text = new OdtText();
        String openLink = null;
        for (Inline in : inlines) {
            String link = in instanceof Inline.Text t ? Links.target(t) : null;
            if (!Objects.equals(link, openLink)) {
                if (openLink != null) {
                    sb.append("</text:a>");
                }
                if (link != null) {
                    sb.append("<text:a xlink:type=\"simple\" xlink:href=\"").append(OdtXml.esc(link)).append("\">");
                }
                openLink = link;
            }
            switch (in) {
                case Inline.Text t -> span(sb, t.style(), base, t.text(), () -> text.append(sb, t.text()));
                case Inline.Tab tab -> span(sb, tab.style(), base, () -> text.tab(sb));
                case Inline.Break br -> text.lineBreak(sb);
                case Inline.ColumnBreak cb -> { }
                case Inline.PageBreak pb -> { }
                case Inline.PageNumber pn -> span(sb, pageNumberStyle(pn.style(), base), base, () -> {
                    sb.append(pn.total() ? "<text:page-count>1</text:page-count>"
                            : "<text:page-number text:select-page=\"current\">1</text:page-number>");
                    text.content();
                });
                case Inline.RunningText rt -> span(sb, rt.style(), base, rt.fallback(),
                        () -> text.append(sb, rt.fallback()));
                case Inline.Image img -> frames.picture(sb, img.picture());
                case Inline.Shape shape -> frames.shape(sb, shape);
                case Inline.TextBox box -> frames.textBox(sb, box);
                case Inline.FormControl f -> inlines(sb, f.shown().inlines, base);
                case Inline.FootnoteRef ref -> {
                    note(sb, ref);
                    text.content();
                }
                case Inline.FootnoteMark mark -> { }
            }
        }
        if (openLink != null) {
            sb.append("</text:a>");
        }
    }

    private interface Content {
        void write() throws IOException;
    }

    private void span(StringBuilder sb, RunStyle style, RunStyle base, Content content) throws IOException {
        span(sb, style, base, null, content);
    }

    private void span(StringBuilder sb, RunStyle style, RunStyle base, String text, Content content) throws IOException {
        RunStyle used = style != null ? style : base;
        if (text != null && used != null) {
            fontUse.use(used.font() != null || base == null ? used.font() : base.font(), used.bold(), used.italic(), text,
                    false);
        }
        String name = spanStyle(style, base, text);
        if (name.isEmpty()) {
            content.write();
            return;
        }
        sb.append("<text:span text:style-name=\"").append(name).append("\">");
        content.write();
        sb.append("</text:span>");
    }

    // For western (or absent) text OdtProps.text is independent of the exact
    // text: Scripts.fonts returns the family triple and beyond() filters the
    // western language back to null, so its result depends only on
    // (style, base). Those spans intern once per pair; non-western text keeps
    // the per-span computation, whose languages/fonts depend on the census.
    private String spanStyle(RunStyle style, RunStyle base, String text) {
        if (style == null) {
            return "";
        }
        if (text != null && !western(text)) {
            String props = OdtProps.text(style, base, styles.fonts, text, sheet.scripts);
            return props.isEmpty() ? "" : styles.get("text", null, "<style:text-properties" + props + "/>");
        }
        SpanKey key = new SpanKey(style, base);
        String name = spanStyles.get(key);
        if (name != null) {
            return name;
        }
        String props = OdtProps.text(style, base, styles.fonts, text, sheet.scripts);
        name = props.isEmpty() ? "" : styles.get("text", null, "<style:text-properties" + props + "/>");
        if (spanStyles.size() < MAX_CACHED_STYLES) {
            spanStyles.put(key, name);
        }
        return name;
    }

    private static boolean western(String text) {
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) >= 0x0370) {
                return false;
            }
        }
        return true;
    }

    private RunStyle pageNumberStyle(RunStyle style, RunStyle base) {
        RunStyle used = style != null ? style : base;
        if (used != null) {
            fontUse.use(used.font() != null || base == null ? used.font() : base.font(), used.bold(), used.italic(), DIGITS,
                    true);
        }
        return style;
    }

    private void note(StringBuilder sb, Inline.FootnoteRef ref) throws IOException {
        RunStyle mark = ref.style() != null ? ref.style() : sheet.normal;
        fontUse.use(mark.font(), mark.bold(), mark.italic(), ref.marker(), false);
        fontUse.use(mark.font(), mark.bold(), mark.italic(), DIGITS, true);
        List<Paragraph> body = notes == null ? null : notes.take(ref.id());
        if (body == null) {
            RunStyle s = ref.style() == null ? sheet.normal.withVertAlign(1) : ref.style().withVertAlign(1);
            span(sb, s, sheet.normal, () -> OdtXml.esc(sb, ref.marker()));
            return;
        }
        sb.append("<text:note text:id=\"ftn").append(ref.id()).append("\" text:note-class=\"footnote\"><text:note-citation");
        if (ref.custom()) {
            sb.append(" text:label=\"").append(OdtXml.esc(ref.marker())).append('"');
        }
        sb.append('>');
        OdtXml.esc(sb, ref.marker());
        sb.append("</text:note-citation><text:note-body>");
        if (body.isEmpty()) {
            sb.append("<text:p text:style-name=\"Footnote\"/>");
        }
        for (Paragraph p : body) {
            paragraph(sb, p, Place.NOTE, false);
        }
        sb.append("</text:note-body></text:note>");
    }
}

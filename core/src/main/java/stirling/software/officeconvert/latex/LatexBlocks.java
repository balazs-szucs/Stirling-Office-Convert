package stirling.software.officeconvert.latex;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;

import stirling.software.officeconvert.fonts.SymbolCodes;
import stirling.software.officeconvert.model.Inline;
import stirling.software.officeconvert.model.Paragraph;
import stirling.software.officeconvert.model.Picture;
import stirling.software.officeconvert.model.RunStyle;
import stirling.software.officeconvert.model.Table;
import stirling.software.officeconvert.sink.Links;

/**
 * Renders the shared document model (the same blocks {@code MarkdownBlocks} renders) as LaTeX.
 * Slice limits, all deliberate: math runs keep their plain text (see {@link #run}), ordered lists
 * become itemize items, footnotes are collected at the end, and non-Latin scripts pass through
 * unchanged for XeLaTeX/LuaLaTeX pipelines.
 */
final class LatexBlocks {

    interface Pictures {
        String path(Picture picture) throws IOException;
    }

    private static final Pattern MONO = Pattern.compile("(?i).*(mono|courier|consol|menlo|code).*");

    private static final int CODE_CHARS = 1 << 20;

    private static final String[] HEADINGS = {
        "\\section", "\\subsection", "\\subsubsection", "\\paragraph", "\\subparagraph", "\\subparagraph"
    };

    private final Pictures pictures;
    private final boolean singleFile;
    private final List<String> codeLines = new ArrayList<>();
    private int codeLength;
    private boolean codeBlocks = true;
    private final List<Integer> footnotes = new ArrayList<>();
    private boolean listOpen;
    private boolean first = true;
    private String title;

    LatexBlocks(Pictures pictures, boolean singleFile) {
        this.pictures = pictures;
        this.singleFile = singleFile;
    }

    void bodyFont(String font) {
        codeBlocks = font == null || !MONO.matcher(font).matches();
    }

    List<Integer> footnotes() {
        return footnotes;
    }

    String title() {
        return title;
    }

    void paragraph(StringBuilder sb, Paragraph p) throws IOException {
        if (p.pageBreakBefore) {
            closeList(sb);
            flush(sb);
            block(sb, "\\newpage", false);
        }
        if (codeBlocks && codeLine(p)) {
            closeList(sb);
            code(sb, p);
            return;
        }
        flush(sb);
        if ("Title".equals(p.style) && title == null) {
            String text = inline(p, " ", false, true).strip();
            if (!text.isEmpty()) {
                title = text;
                return;
            }
        }
        if (p.list == null) {
            closeList(sb);
        }
        List<Inline> before = new ArrayList<>();
        List<Inline> after = new ArrayList<>();
        for (Inline in : p.inlines) {
            if (isFloat(in)) {
                (below(in, p) ? after : before).add(in);
            }
        }
        floats(sb, before);
        flush(sb);
        int heading = heading(p.style);
        String text = inline(p, " ", false, heading > 0);
        if (!text.isBlank()) {
            String targets = targets(p);
            if (heading > 0) {
                block(sb, targets + HEADINGS[heading - 1] + "{" + text.strip() + "}", false);
            } else if (p.list != null) {
                if (!listOpen) {
                    block(sb, "\\begin{itemize}", false);
                    listOpen = true;
                }
                block(sb, targets + "\\item " + text.strip(), true);
            } else {
                block(sb, targets + text.strip(), false);
            }
        }
        floats(sb, after);
    }

    void table(StringBuilder sb, Table t) throws IOException {
        flush(sb);
        closeList(sb);
        int columns = 0;
        for (Table.Row row : t.rows) {
            int n = 0;
            for (Table.Cell c : row.cells) {
                n += Math.max(1, c.gridSpan);
            }
            columns = Math.max(columns, n);
        }
        if (columns == 0 || t.rows.isEmpty()) {
            return;
        }
        StringBuilder out = new StringBuilder();
        out.append("\\begin{tabular}{");
        out.append("|l".repeat(columns)).append("|}\n");
        for (int r = 0; r < t.rows.size(); r++) {
            Table.Row row = t.rows.get(r);
            List<String> cells = new ArrayList<>();
            for (Table.Cell c : row.cells) {
                String content = c.vMerge == 2 ? "" : cell(c);
                if (c.gridSpan > 1) {
                    // multicolumn itself covers the span, so no padding cells follow it
                    content = "\\multicolumn{" + c.gridSpan + "}{|l|}{" + content + "}";
                }
                cells.add(content);
            }
            while (cells.size() < columns) {
                cells.add("");
            }
            out.append(String.join(" & ", cells)).append(" \\\\\\hline\n");
        }
        out.append("\\end{tabular}");
        block(sb, out.toString(), false);
    }

    private String cell(Table.Cell c) throws IOException {
        List<String> parts = new ArrayList<>();
        for (Paragraph p : c.paragraphs) {
            for (Inline in : p.inlines) {
                if (in instanceof Inline.Image im && pictures != null) {
                    String img = figure(im.picture(), false);
                    if (img != null) {
                        parts.add(img);
                    }
                }
            }
            String s = inline(p, "\\newline ", true, false).strip();
            if (!s.isEmpty()) {
                parts.add(s);
            }
        }
        return String.join("\\newline ", parts).replace("\n", " ");
    }

    void note(StringBuilder sb, int id, List<Paragraph> paragraphs) throws IOException {
        flush(sb);
        closeList(sb);
        List<String> parts = new ArrayList<>();
        for (Paragraph p : paragraphs) {
            String s = inline(p, " ", false, false).strip();
            if (!s.isEmpty()) {
                parts.add(s);
            }
        }
        if (!parts.isEmpty()) {
            block(sb, "\\noindent\\textsuperscript{" + id + "} " + String.join(" ", parts), false);
        }
    }

    private void floats(StringBuilder sb, List<Inline> inlines) throws IOException {
        for (Inline in : inlines) {
            if (in instanceof Inline.Image im) {
                String img = figure(im.picture(), true);
                if (img != null) {
                    block(sb, img, false);
                }
            } else if (in instanceof Inline.TextBox box) {
                for (Paragraph bp : box.paragraphs()) {
                    paragraph(sb, bp);
                }
            }
        }
    }

    private String figure(Picture pic, boolean floating) throws IOException {
        if (pictures == null) {
            return null;
        }
        String path = pictures.path(pic);
        if (path == null) {
            return null;
        }
        String graphic = "\\includegraphics[width=\\linewidth]{" + path + "}";
        if (!floating) {
            return graphic;
        }
        StringBuilder out = new StringBuilder();
        if (singleFile) {
            out.append("% figure file is not embedded in single-file LaTeX output; use the package layout\n");
        }
        out.append("\\begin{figure}[htbp]\n\\centering\n").append(graphic);
        String caption = pic.description == null ? "" : pic.description.replaceAll("\\s+", " ").strip();
        if (!caption.isEmpty()) {
            out.append("\n\\caption{").append(escape(caption, false)).append('}');
        }
        out.append("\n\\end{figure}");
        return out.toString();
    }

    private void block(StringBuilder sb, String text, boolean list) {
        if (!first) {
            sb.append(list && listOpen ? "\n" : "\n\n");
        }
        sb.append(text);
        first = false;
    }

    private void closeList(StringBuilder sb) {
        if (listOpen) {
            sb.append("\n\\end{itemize}");
            listOpen = false;
        }
    }

    private String inline(Paragraph p, String lineBreak, boolean inTable, boolean plainWeight) throws IOException {
        StringBuilder sb = new StringBuilder();
        List<Inline> list = p.inlines;
        for (int i = 0; i < list.size(); i++) {
            Inline in = list.get(i);
            switch (in) {
                case Inline.Text t -> {
                    if (t.style() != null && t.style().math() != null) {
                        mathRun(sb, list, i, inTable);
                        while (i + 1 < list.size() && list.get(i + 1) instanceof Inline.Text n
                                && n.style() != null && Objects.equals(n.style().math(), t.style().math())) {
                            i++;
                        }
                    } else {
                        StringBuilder text = new StringBuilder(clean(SymbolCodes.plain(t.text(),
                                t.style() == null ? null : t.style().font())));
                        while (i + 1 < list.size() && list.get(i + 1) instanceof Inline.Text n
                                && sameMarkup(n.style(), t.style()) && Objects.equals(n.link(), t.link())
                                && n.anchorPage() == t.anchorPage()
                                && (n.style() == null || n.style().math() == null)) {
                            text.append(clean(SymbolCodes.plain(n.text(), n.style() == null ? null : n.style().font())));
                            i++;
                        }
                        run(sb, text.toString(), t.style(), Links.target(t), inTable, plainWeight);
                    }
                }
                case Inline.Tab tab -> sb.append(' ');
                case Inline.Break br -> sb.append(" ");
                case Inline.PageBreak pb -> sb.append("\n\\newpage\n");
                case Inline.ColumnBreak cb -> sb.append(" ");
                case Inline.Image im -> {
                    if (!isFloat(in) && !inTable) {
                        String img = figure(im.picture(), false);
                        if (img != null) {
                            sb.append(img);
                        }
                    }
                }
                case Inline.FootnoteRef ref -> {
                    footnotes.add(ref.id());
                    sb.append("\\textsuperscript{").append(ref.id()).append('}');
                }
                default -> { }
            }
        }
        return sb.toString();
    }

    private void mathRun(StringBuilder sb, List<Inline> list, int from, boolean inTable) {
        StringBuilder body = new StringBuilder();
        for (int i = from; i < list.size(); i++) {
            if (!(list.get(i) instanceof Inline.Text t) || t.style() == null || t.style().math() == null) {
                break;
            }
            String text = clean(SymbolCodes.plain(t.text(), t.style().font()));
            String core = escapeMath(text);
            if (t.style().vertAlign() > 0) {
                body.append("^{").append(core.strip()).append('}');
            } else if (t.style().vertAlign() < 0) {
                body.append("_{").append(core.strip()).append('}');
            } else {
                body.append(core);
            }
            if (i + 1 >= list.size() || !(list.get(i + 1) instanceof Inline.Text n)
                    || n.style() == null || !Objects.equals(n.style().math(), t.style().math())) {
                break;
            }
        }
        sb.append('$').append(body).append('$');
    }

    private static void run(StringBuilder sb, String text, RunStyle s, String href, boolean inTable,
            boolean plainWeight) {
        if (text.isBlank()) {
            sb.append(text.isEmpty() ? "" : " ");
            return;
        }
        int lead = 0;
        while (lead < text.length() && Character.isWhitespace(text.charAt(lead))) {
            lead++;
        }
        int trail = text.length();
        while (trail > lead && Character.isWhitespace(text.charAt(trail - 1))) {
            trail--;
        }
        String core = text.substring(lead, trail);
        String body;
        boolean code = s != null && s.font() != null && MONO.matcher(s.font()).matches();
        if (code) {
            body = "\\texttt{" + escape(core, false) + "}";
        } else {
            body = escape(core, false);
            if (s != null) {
                if (s.smallCaps()) {
                    body = "\\textsc{" + body + "}";
                }
                if (s.strike()) {
                    body = "\\sout{" + body + "}";
                }
                if (s.italic()) {
                    body = "\\textit{" + body + "}";
                }
                if (s.bold() && !plainWeight) {
                    body = "\\textbf{" + body + "}";
                }
                if (s.underline()) {
                    body = "\\underline{" + body + "}";
                }
                if (s.vertAlign() > 0) {
                    body = "\\textsuperscript{" + body + "}";
                } else if (s.vertAlign() < 0) {
                    body = "\\textsubscript{" + body + "}";
                }
            }
        }
        if (href != null && href.startsWith("#")) {
            body = "\\hyperlink{" + anchor(href.substring(1)) + "}{" + body + "}";
        } else if (href != null) {
            body = "\\href{" + url(href) + "}{" + body + "}";
        }
        sb.append(lead > 0 ? " " : "").append(body).append(trail < text.length() ? " " : "");
    }

    private static boolean sameMarkup(RunStyle a, RunStyle b) {
        if (Objects.equals(a, b)) {
            return true;
        }
        return a != null && b != null && a.bold() == b.bold() && a.italic() == b.italic() && a.strike() == b.strike()
                && a.smallCaps() == b.smallCaps() && a.underline() == b.underline()
                && Integer.signum(a.vertAlign()) == Integer.signum(b.vertAlign()) && mono(a) == mono(b);
    }

    private static boolean mono(RunStyle s) {
        return s.font() != null && MONO.matcher(s.font()).matches();
    }

    private static String targets(Paragraph p) {
        StringBuilder sb = new StringBuilder();
        if (p.bookmark != null && !p.bookmark.isBlank() && !p.bookmark.strip().startsWith(Links.PAGE_PREFIX)) {
            sb.append("\\hypertarget{").append(anchor(p.bookmark.strip())).append("}{}\n");
        }
        for (String a : p.anchors) {
            // internal page anchors are SOC bookkeeping, not document destinations worth a target
            if (a != null && !a.isBlank() && !a.strip().startsWith(Links.PAGE_PREFIX)) {
                sb.append("\\hypertarget{").append(anchor(a.strip())).append("}{}\n");
            }
        }
        return sb.toString();
    }

    static String anchor(String a) {
        StringBuilder sb = new StringBuilder(a.length());
        for (int i = 0; i < a.length(); i++) {
            char c = a.charAt(i);
            sb.append(Character.isLetterOrDigit(c) || c == '_' || c == '-' || c == ':' ? c : '_');
        }
        return sb.toString();
    }

    static String url(String href) {
        return href.replace("%", "\\%").replace("#", "\\#");
    }

    static String escape(String s, boolean math) {
        StringBuilder sb = new StringBuilder(s.length() + 8);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '√' && i + 1 < s.length() && !Character.isWhitespace(s.charAt(i + 1))) {
                String radicand = escape(String.valueOf(s.charAt(i + 1)), true);
                sb.append(math ? "\\sqrt{" + radicand + "}" : "$\\sqrt{" + radicand + "}$");
                i++;
                continue;
            }
            String symbol = symbol(c, math);
            if (symbol != null) {
                sb.append(symbol);
                continue;
            }
            switch (c) {
                case '\\' -> sb.append(math ? "\\backslash" : "\\textbackslash{}");
                case '#' -> sb.append("\\#");
                case '$' -> sb.append(math ? "\\textdollar{}" : "\\$");
                case '%' -> sb.append("\\%");
                case '&' -> sb.append("\\&");
                case '_' -> sb.append(math ? "\\textunderscore{}" : "\\_");
                case '{' -> sb.append("\\{");
                case '}' -> sb.append("\\}");
                case '~' -> sb.append(math ? "\\sim{}" : "\\textasciitilde{}");
                case '^' -> sb.append("\\textasciicircum{}");
                case '|' -> sb.append(math ? "\\mid{}" : "\\textbar{}");
                case '<' -> sb.append(math ? "<" : "\\textless{}");
                case '>' -> sb.append(math ? ">" : "\\textgreater{}");
                case '"' -> sb.append(math ? "\\textquotedbl{}" : "''");
                default -> sb.append(c);
            }
        }
        return sb.toString();
    }

    static String escapeMath(String s) {
        return escape(s, true);
    }

    private static String symbol(char c, boolean math) {
        String command = switch (c) {
            case 'α' -> "\\alpha{}";
            case 'β' -> "\\beta{}";
            case 'γ' -> "\\gamma{}";
            case 'δ' -> "\\delta{}";
            case 'ε', 'ϵ' -> "\\epsilon{}";
            case 'ζ' -> "\\zeta{}";
            case 'η' -> "\\eta{}";
            case 'θ', 'ϑ' -> "\\theta{}";
            case 'ι' -> "\\iota{}";
            case 'κ' -> "\\kappa{}";
            case 'λ' -> "\\lambda{}";
            case 'μ' -> "\\mu{}";
            case 'ν' -> "\\nu{}";
            case 'ξ' -> "\\xi{}";
            case 'π' -> "\\pi{}";
            case 'ρ' -> "\\rho{}";
            case 'σ', 'ς' -> "\\sigma{}";
            case 'τ' -> "\\tau{}";
            case 'υ' -> "\\upsilon{}";
            case 'φ', 'ϕ' -> "\\phi{}";
            case 'χ' -> "\\chi{}";
            case 'ψ' -> "\\psi{}";
            case 'ω' -> "\\omega{}";
            case 'Γ' -> "\\Gamma{}";
            case 'Δ' -> "\\Delta{}";
            case 'Θ' -> "\\Theta{}";
            case 'Λ' -> "\\Lambda{}";
            case 'Ξ' -> "\\Xi{}";
            case 'Π' -> "\\Pi{}";
            case 'Σ' -> "\\Sigma{}";
            case 'Φ' -> "\\Phi{}";
            case 'Ψ' -> "\\Psi{}";
            case 'Ω' -> "\\Omega{}";
            case '≤' -> "\\le{}";
            case '≥' -> "\\ge{}";
            case '≠' -> "\\ne{}";
            case '≈' -> "\\approx{}";
            case '≡' -> "\\equiv{}";
            case '∝' -> "\\propto{}";
            case '∈' -> "\\in{}";
            case '∉' -> "\\notin{}";
            case '∋' -> "\\ni{}";
            case '⊂' -> "\\subset{}";
            case '⊃' -> "\\supset{}";
            case '⊆' -> "\\subseteq{}";
            case '⊇' -> "\\supseteq{}";
            case '∪' -> "\\cup{}";
            case '∩' -> "\\cap{}";
            case '∅' -> "\\varnothing{}";
            case '∑' -> "\\sum{}";
            case '∏' -> "\\prod{}";
            case '∫', '⌡' -> "\\int{}";
            case '√' -> "\\sqrt{}";
            case '∮' -> "\\oint{}";
            case '∂' -> "\\partial{}";
            case '∇' -> "\\nabla{}";
            case '∞' -> "\\infty{}";
            case '±' -> "\\pm{}";
            case '∓' -> "\\mp{}";
            case '×' -> "\\times{}";
            case '÷' -> "\\div{}";
            case '·', '⋅' -> "\\cdot{}";
            case '→' -> "\\to{}";
            case '←' -> "\\leftarrow{}";
            case '↔' -> "\\leftrightarrow{}";
            case '⇒' -> "\\Rightarrow{}";
            case '⇐' -> "\\Leftarrow{}";
            case '⇔' -> "\\Leftrightarrow{}";
            case '∀' -> "\\forall{}";
            case '∃' -> "\\exists{}";
            case '¬' -> "\\neg{}";
            case '∧' -> "\\wedge{}";
            case '∨' -> "\\vee{}";
            case '⊕' -> "\\oplus{}";
            case '⊗' -> "\\otimes{}";
            case '⊥' -> "\\perp{}";
            case '∥' -> "\\parallel{}";
            case '∠' -> "\\angle{}";
            case '′' -> "^\\prime{}";
            case '″' -> "^\\prime{}^\\prime{}";
            case '°' -> math ? "^\\circ{}" : "\\textdegree{}";
            case '•' -> math ? "\\bullet{}" : "\\textbullet{}";
            case '–' -> "--";
            case '—' -> "---";
            case '“' -> "``";
            case '”' -> "''";
            case '‘' -> "`";
            case '’' -> "'";
            case '…' -> math ? "\\dots{}" : "\\ldots{}";
            case '©' -> "\\textcopyright{}";
            case '®' -> "\\textregistered{}";
            case '™' -> "\\texttrademark{}";
            case '½' -> "\\frac{1}{2}";
            case '¼' -> "\\frac{1}{4}";
            case '¾' -> "\\frac{3}{4}";
            default -> null;
        };
        if (command == null) {
            if (c >= '⁰' && c <= '⁹') {
                return math ? "^" + (char) ('0' + c - '⁰') : "\\textsuperscript{" + (char) ('0' + c - '⁰') + "}";
            }
            if (c >= '₀' && c <= '₉') {
                return math ? "_" + (char) ('0' + c - '₀') : "\\textsubscript{" + (char) ('0' + c - '₀') + "}";
            }
            return null;
        }
        return math ? command : (isTextCommand(command) ? command : "$" + command + "$");
    }

    private static boolean isTextCommand(String command) {
        return command.startsWith("\\text") || command.equals("--") || command.equals("---")
                || command.startsWith("`") || command.startsWith("'") || command.startsWith("\\ldots")
                || command.startsWith("\\textsuperscript") || command.startsWith("\\textsubscript");
    }

    private static String clean(String s) {
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c != '­' && c != '\0' && c != '\r' && c != '￾' && c != '￿') {
                sb.append(c == '\t' ? ' ' : c);
            }
        }
        return sb.toString();
    }

    private static boolean codeLine(Paragraph p) {
        if (heading(p.style) > 0 || p.list != null) {
            return false;
        }
        boolean any = false;
        for (Inline in : p.inlines) {
            if (in instanceof Inline.Text t) {
                if (t.text().isBlank()) {
                    continue;
                }
                if (t.style() == null || t.style().font() == null || !MONO.matcher(t.style().font()).matches()) {
                    return false;
                }
                any = true;
            } else if (in instanceof Inline.Image || in instanceof Inline.TextBox || in instanceof Inline.FootnoteRef) {
                return false;
            }
        }
        return any;
    }

    private void code(StringBuilder sb, Paragraph p) {
        StringBuilder line = new StringBuilder();
        for (Inline in : p.inlines) {
            if (in instanceof Inline.Text t) {
                line.append(clean(SymbolCodes.plain(t.text(), t.style() == null ? null : t.style().font())));
            } else if (in instanceof Inline.Tab) {
                line.append("    ");
            } else if (in instanceof Inline.Break) {
                line.append('\n');
            }
        }
        for (String l : line.toString().split("\n", -1)) {
            String kept = l.stripTrailing().replace("\\end{verbatim}", "\\ end{verbatim}");
            codeLines.add(kept);
            codeLength += kept.length() + 1;
        }
        if (codeLength > CODE_CHARS) {
            flush(sb);
        }
    }

    void flush(StringBuilder sb) {
        if (codeLines.isEmpty()) {
            return;
        }
        block(sb, "\\begin{verbatim}\n" + String.join("\n", codeLines) + "\n\\end{verbatim}", false);
        codeLines.clear();
        codeLength = 0;
    }

    void finishList(StringBuilder sb) {
        flush(sb);
        closeList(sb);
    }

    static int heading(String style) {
        if (style != null && style.matches("Heading[1-6]")) {
            return style.charAt(7) - '0';
        }
        return "Title".equals(style) ? 1 : 0;
    }

    private static boolean isFloat(Inline in) {
        return in instanceof Inline.TextBox || in instanceof Inline.Image im && !im.picture().fromParagraph;
    }

    private static boolean below(Inline in, Paragraph p) {
        if (Float.isNaN(p.sourceBottom)) {
            return false;
        }
        if (in instanceof Inline.TextBox t) {
            return t.y() >= p.sourceBottom;
        }
        return in instanceof Inline.Image im && im.picture().y >= p.sourceBottom;
    }
}
